package com.dravorax.essentialsdx.economy;

import com.dravorax.essentialsdx.diagnostics.OperationMetrics;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.*;
import java.util.*;

/** Durable, idempotent, exact-decimal economy. No Bukkit objects; callers choose the appropriate worker thread. */
public final class SqlEconomyLedger implements AutoCloseable {
    public enum Action { DEPOSIT, WITHDRAW, TRANSFER, SET }
    /** Checks the owner's fence and optional business checks on the balance transaction's own connection. */
    @FunctionalInterface
    public interface MutationGuard {
        void authorize(Connection connection) throws SQLException;
        default Optional<String> rejection(Connection connection) throws SQLException { return Optional.empty(); }
    }

    /** A PostgreSQL owner already responsible for connection admission, transactions and shutdown. */
    public interface TransactionHost {
        <T> T transaction(SqlWork<T> work);
    }

    @FunctionalInterface
    public interface SqlWork<T> {
        T run(Connection connection) throws SQLException;
    }

    public record Account(UUID id, String name) {
        public Account {
            Objects.requireNonNull(id);
            name = name == null || name.isBlank() ? id.toString() : name;
            if (name.length() > 64) throw new IllegalArgumentException("Account name is too long");
        }
    }
    private static final MutationGuard NO_GUARD = connection -> { };
    private final HikariDataSource pool;
    private final TransactionHost host;
    private final boolean sqlite;
    private final OperationMetrics metrics = OperationMetrics.named("sql-transaction");
    private volatile boolean closed;

    public SqlEconomyLedger(String url, String username, String password, int poolSize) {
        if (!url.startsWith("jdbc:sqlite:") && !url.startsWith("jdbc:postgresql:"))
            throw new IllegalArgumentException("Only SQLite and PostgreSQL URLs are supported.");
        host = null;
        sqlite = url.startsWith("jdbc:sqlite:");
        final HikariConfig config = new HikariConfig();
        config.setPoolName("EssentialsDX-Economy");
        config.setJdbcUrl(url);
        config.setDriverClassName(sqlite ? "org.sqlite.JDBC" : "org.postgresql.Driver");
        config.setUsername(username); config.setPassword(password);
        config.setMaximumPoolSize(sqlite ? 1 : Math.max(1, Math.min(16, poolSize)));
        config.setMinimumIdle(sqlite ? 1 : 0);
        config.setConnectionTimeout(5000);
        config.setValidationTimeout(2000);
        if (sqlite) {
            config.addDataSourceProperty("journal_mode", "WAL");
            config.addDataSourceProperty("synchronous", "FULL");
            config.addDataSourceProperty("busy_timeout", "5000");
            config.addDataSourceProperty("transaction_mode", "IMMEDIATE");
        } else {
            config.addDataSourceProperty("connectTimeout", "5");
            config.addDataSourceProperty("socketTimeout", "10");
            config.setConnectionInitSql("SET statement_timeout = 5000");
        }
        pool = new HikariDataSource(config);
        try { initialize(); }
        catch (RuntimeException failure) { pool.close(); throw failure; }
    }

    private SqlEconomyLedger(TransactionHost host) {
        this.host = Objects.requireNonNull(host);
        pool = null;
        sqlite = false;
        initialize();
    }

    /** Initializes the shared schema without opening or owning another pool. */
    public static SqlEconomyLedger sharedPostgres(TransactionHost host) {
        return new SqlEconomyLedger(host);
    }

    private void initialize() {
        transaction(connection -> {
            try (Statement sql = connection.createStatement()) {
                if (!sqlite) sql.execute("SELECT pg_advisory_xact_lock(1942218502)");
                sql.executeUpdate("CREATE TABLE IF NOT EXISTS edx_economy_schema (id INTEGER PRIMARY KEY, version INTEGER NOT NULL)");
                sql.executeUpdate("INSERT INTO edx_economy_schema(id,version) VALUES(1,1) ON CONFLICT(id) DO NOTHING");
                try (ResultSet version = sql.executeQuery("SELECT version FROM edx_economy_schema WHERE id=1")) {
                    if (!version.next() || version.getInt(1) != 1) throw new SQLException("Unsupported economy schema; migration required.");
                }
                // Store decimals as TEXT on both engines. SQLite NUMERIC affinity would silently round large values.
                sql.executeUpdate("CREATE TABLE IF NOT EXISTS edx_accounts (id VARCHAR(36) PRIMARY KEY, name VARCHAR(64) NOT NULL, balance TEXT NOT NULL)");
                if (!sqlite) sql.executeUpdate("CREATE INDEX IF NOT EXISTS edx_accounts_rank"
                        + " ON edx_accounts ((CAST(balance AS NUMERIC)) DESC,(lower(name) COLLATE \"C\"),id COLLATE \"C\")");
                sql.executeUpdate("CREATE TABLE IF NOT EXISTS edx_transactions (id VARCHAR(36) PRIMARY KEY, action VARCHAR(16) NOT NULL,"
                        + " source_id VARCHAR(36) NOT NULL, target_id VARCHAR(36) NOT NULL, amount TEXT NOT NULL,"
                        + " resulting_balance TEXT NOT NULL, successful INTEGER NOT NULL, error TEXT NOT NULL, created_at BIGINT NOT NULL)");
                sql.executeUpdate("CREATE INDEX IF NOT EXISTS edx_transactions_source ON edx_transactions(source_id,created_at)");
                sql.executeUpdate("CREATE INDEX IF NOT EXISTS edx_transactions_target ON edx_transactions(target_id,created_at)");
                sql.executeUpdate("CREATE TABLE IF NOT EXISTS edx_sales (id VARCHAR(36) PRIMARY KEY, player_id VARCHAR(36) NOT NULL,"
                        + " player_name VARCHAR(64) NOT NULL, items TEXT NOT NULL, amount TEXT NOT NULL, state VARCHAR(32) NOT NULL, created_at BIGINT NOT NULL)");
                if (!sqlite) {
                    sql.executeUpdate("ALTER TABLE edx_sales ADD COLUMN IF NOT EXISTS origin_worker VARCHAR(64),"
                            + " ADD COLUMN IF NOT EXISTS origin_session UUID, ADD COLUMN IF NOT EXISTS origin_token BIGINT");
                }
                sql.executeUpdate("CREATE INDEX IF NOT EXISTS edx_sales_pending ON edx_sales(created_at,id) WHERE state NOT IN ('COMPLETE','CANCELLED')");
                sql.executeUpdate("CREATE INDEX IF NOT EXISTS edx_sales_owner_pending ON edx_sales(player_id) WHERE state NOT IN ('COMPLETE','CANCELLED')");
                // A separate owner row serializes admission across server pools without creating
                // an economy account or discarding multiple unresolved legacy recovery records.
                sql.executeUpdate("CREATE TABLE IF NOT EXISTS edx_sale_admission (player_id VARCHAR(36) PRIMARY KEY)");
                // Additive migration for databases created by earlier 0.2.x builds. An operator's
                // recovery decision commits in the same transaction as the sale credit/state.
                sql.executeUpdate("CREATE TABLE IF NOT EXISTS edx_sale_recovery_audit (id VARCHAR(36) PRIMARY KEY,"
                        + " sale_id VARCHAR(36) NOT NULL, actor_id VARCHAR(36) NOT NULL, actor_name VARCHAR(64) NOT NULL,"
                        + " outcome VARCHAR(32) NOT NULL, created_at BIGINT NOT NULL)");
                sql.executeUpdate("CREATE INDEX IF NOT EXISTS edx_sale_recovery_by_sale ON edx_sale_recovery_audit(sale_id,created_at,id)");
            }
            return null;
        });
    }

    public BigDecimal balance(Account account, BigDecimal starting) {
        MoneyAmounts.requireNonNegative(starting);
        return transaction(connection -> { ensure(connection, account, starting); return read(connection, account.id, false); });
    }

    /** Absent accounts read as their configured starting balance without creating any row. */
    public BigDecimal lookupBalance(UUID account, BigDecimal starting) {
        Objects.requireNonNull(account);
        MoneyAmounts.requireNonNegative(starting);
        return transaction(connection -> findBalance(connection, account, false).orElse(starting));
    }

    public boolean hasAccounts() {
        return transaction(connection -> {
            try (var statement = connection.createStatement(); var rows = statement.executeQuery("SELECT id FROM edx_accounts LIMIT 1")) {
                return rows.next();
            }
        });
    }

    public record SaleRecord(UUID id, UUID playerId, String playerName, String items, BigDecimal amount, String state) { }
    public record SaleOrigin(String worker, UUID session, long token) {
        public SaleOrigin {
            Objects.requireNonNull(session);
            if (worker == null || worker.isBlank() || worker.length() > 64 || token <= 0)
                throw new IllegalArgumentException("Invalid regional sale origin");
        }
    }
    public record SalePage(long total, int page, int pageSize, List<SaleRecord> records) {
        public SalePage { records = List.copyOf(records); }
    }
    public record RecoveryActor(UUID id, String name) {
        public RecoveryActor {
            Objects.requireNonNull(id, "recovery actor ID");
            if (name == null || name.isBlank() || name.length() > 64)
                throw new IllegalArgumentException("Recovery actor name must be 1..64 characters");
        }
    }
    public enum RecoveryAction { APPLIED, ALREADY_COMPLETE, CREDIT_REJECTED, CANCELLED_UNSTARTED }
    public record RecoveryOutcome(EconomyService.Transaction transaction, RecoveryAction action) { }
    public record RecoveryAudit(UUID id, UUID saleId, UUID actorId, String actorName,
                                RecoveryAction action, long createdAt) { }
    public void prepareSale(SaleRecord sale) {
        MoneyAmounts.requireNonNegative(sale.amount);
        if (sale.items.length() > 1_048_576) throw new IllegalArgumentException("Sale item data exceeds 1 MiB");
        transaction(connection -> {
            insertPreparedSale(connection, sale); return null;
        });
    }

    /** Built-in sale admission: check and reservation are ONE cross-server transaction.
     * The lower-level prepareSale method remains available for legacy recovery/import fixtures. */
    public boolean prepareSaleIfIdle(SaleRecord sale) {
        validateSale(sale);
        return transaction(connection -> {
            lockSaleAdmission(connection, sale.playerId);
            if (hasPendingSale(connection, sale.playerId)) return false;
            insertPreparedSale(connection, sale);
            return true;
        });
    }

    /** Inserts the bound debit intent on the caller's already-fenced regional transaction. */
    public boolean beginBoundSale(Connection connection, SaleRecord sale, SaleOrigin origin) throws SQLException {
        requireBoundTransaction(connection);
        validateSale(sale);
        Objects.requireNonNull(origin);
        if (sale.amount.signum() == 0) throw new IllegalArgumentException("Regional sale amount must be positive");
        lockSaleAdmission(connection, sale.playerId);
        if (hasPendingSale(connection, sale.playerId)) return false;
        try (var statement = connection.prepareStatement("""
                INSERT INTO edx_sales(id,player_id,player_name,items,amount,state,created_at,origin_worker,origin_session,origin_token)
                VALUES(?,?,?,?,?,'DEBIT_INTENT',?,?,?,?)
                """)) {
            statement.setString(1, sale.id.toString()); statement.setString(2, sale.playerId.toString());
            statement.setString(3, sale.playerName); statement.setString(4, sale.items);
            statement.setString(5, sale.amount.toPlainString()); statement.setLong(6, System.currentTimeMillis());
            statement.setString(7, origin.worker); statement.setObject(8, origin.session); statement.setLong(9, origin.token);
            statement.executeUpdate();
        }
        return true;
    }

    private static void validateSale(SaleRecord sale) {
        Objects.requireNonNull(sale); Objects.requireNonNull(sale.playerId);
        MoneyAmounts.requireNonNegative(sale.amount);
        if (sale.items.length() > 1_048_576) throw new IllegalArgumentException("Sale item data exceeds 1 MiB");
    }

    private void lockSaleAdmission(Connection connection, UUID player) throws SQLException {
        try (var insert = connection.prepareStatement(
                "INSERT INTO edx_sale_admission(player_id) VALUES(?) ON CONFLICT(player_id) DO NOTHING")) {
            insert.setString(1, player.toString()); insert.executeUpdate();
        }
        // SQLite already owns an IMMEDIATE writer transaction. PostgreSQL serializes on the owner row.
        try (var lock = connection.prepareStatement("SELECT player_id FROM edx_sale_admission WHERE player_id=?"
                + (sqlite ? "" : " FOR UPDATE"))) {
            lock.setString(1, player.toString());
            try (var rows = lock.executeQuery()) {
                if (!rows.next()) throw new SQLException("Missing sale admission owner");
            }
        }
    }

    private void requireBoundTransaction(Connection connection) throws SQLException {
        if (host == null || closed || connection.getAutoCommit())
            throw new SQLException("Bound sales require an active regional transaction");
    }

    private static void insertPreparedSale(Connection connection, SaleRecord sale) throws SQLException {
        try (var statement = connection.prepareStatement("INSERT INTO edx_sales(id,player_id,player_name,items,amount,state,created_at) VALUES(?,?,?,?,?,'PREPARED',?)")) {
            statement.setString(1, sale.id.toString()); statement.setString(2, sale.playerId.toString());
            statement.setString(3, sale.playerName); statement.setString(4, sale.items);
            statement.setString(5, sale.amount.toPlainString()); statement.setLong(6, System.currentTimeMillis());
            statement.executeUpdate();
        }
    }
    public void saleState(UUID id, String state) {
        final String predecessors = switch (state) {
            case "DEBIT_INTENT" -> "'PREPARED'";
            case "ITEMS_SAVED" -> "'DEBIT_INTENT'";
            case "COMPLETE" -> throw new IllegalArgumentException("Use completeSale to commit credit and completion together");
            case "CANCELLED" -> "'PREPARED','DEBIT_INTENT'";
            case "REVIEW" -> "'DEBIT_INTENT','ITEMS_SAVED'";
            default -> throw new IllegalArgumentException("Unknown sale state");
        };
        transaction(connection -> {
            // Only the fixed literals above enter SQL. The condition prevents late callbacks from
            // regressing a completed/cancelled record; repeating the same transition is idempotent.
            try (var statement = connection.prepareStatement("UPDATE edx_sales SET state=? WHERE id=? AND (state=? OR state IN ("
                    + predecessors + "))" + unboundSaleGuard())) {
                statement.setString(1, state); statement.setString(2, id.toString());
                statement.setString(3, state);
                if (statement.executeUpdate() != 1) throw new SQLException("Sale record missing or unsafe state transition rejected");
                return null;
            }
        });
    }
    private String unboundSaleGuard() { return sqlite ? "" : " AND origin_worker IS NULL"; }

    /** Compatibility view used by diagnostics/tests; use pendingSalePage for the full backlog. */
    public List<SaleRecord> pendingSales() { return pendingSalePage(1, 100).records(); }

    public SalePage pendingSalePage(int page, int pageSize) {
        if (page < 1 || pageSize < 1 || pageSize > 100)
            throw new IllegalArgumentException("Pending-sale page must be positive and page size must be 1..100");
        final long offset = Math.multiplyExact((long) page - 1L, pageSize);
        return transaction(connection -> {
            final long total;
            try (var statement = connection.prepareStatement(
                    "SELECT COUNT(*) FROM edx_sales WHERE state NOT IN ('COMPLETE','CANCELLED')");
                 var rows = statement.executeQuery()) {
                if (!rows.next()) throw new SQLException("Unable to count pending sales");
                total = rows.getLong(1);
            }
            var pending = new ArrayList<SaleRecord>();
            if (offset < total) {
                try (var statement = connection.prepareStatement("SELECT id,player_id,player_name,'' AS items,amount,state"
                        + " FROM edx_sales WHERE state NOT IN ('COMPLETE','CANCELLED') ORDER BY created_at,id LIMIT ? OFFSET ?")) {
                    statement.setInt(1, pageSize); statement.setLong(2, offset);
                    try (var rows = statement.executeQuery()) {
                        while (rows.next()) pending.add(new SaleRecord(UUID.fromString(rows.getString(1)), UUID.fromString(rows.getString(2)),
                                rows.getString(3), rows.getString(4), new BigDecimal(rows.getString(5)), rows.getString(6)));
                    }
                }
            }
            return new SalePage(total, page, pageSize, pending);
        });
    }

    public List<RecoveryAudit> recoveryAudits(UUID saleId, int limit) {
        Objects.requireNonNull(saleId);
        if (limit < 1 || limit > 100) throw new IllegalArgumentException("Recovery audit limit must be 1..100");
        return transaction(connection -> {
            var audits = new ArrayList<RecoveryAudit>();
            try (var statement = connection.prepareStatement("SELECT id,actor_id,actor_name,outcome,created_at"
                    + " FROM edx_sale_recovery_audit WHERE sale_id=? ORDER BY created_at DESC,id DESC LIMIT ?")) {
                statement.setString(1, saleId.toString()); statement.setInt(2, limit);
                try (var rows = statement.executeQuery()) {
                    while (rows.next()) audits.add(new RecoveryAudit(UUID.fromString(rows.getString(1)), saleId,
                            UUID.fromString(rows.getString(2)), rows.getString(3),
                            RecoveryAction.valueOf(rows.getString(4)), rows.getLong(5)));
                }
            }
            return List.copyOf(audits);
        });
    }

    public Optional<SaleRecord> findSale(UUID id) {
        return transaction(connection -> {
            try (var statement = connection.prepareStatement("SELECT player_id,player_name,items,amount,state FROM edx_sales WHERE id=?")) {
                statement.setString(1, id.toString());
                try (var rows = statement.executeQuery()) {
                    return rows.next() ? Optional.of(new SaleRecord(id, UUID.fromString(rows.getString(1)), rows.getString(2),
                            rows.getString(3), new BigDecimal(rows.getString(4)), rows.getString(5))) : Optional.empty();
                }
            }
        });
    }

    /** Prevent overwriting the only native receipt while an earlier sale is unresolved. */
    public boolean hasPendingSale(UUID owner) {
        Objects.requireNonNull(owner);
        return transaction(connection -> hasPendingSale(connection, owner));
    }

    private static boolean hasPendingSale(Connection connection, UUID owner) throws SQLException {
        try (var statement = connection.prepareStatement("SELECT 1 FROM edx_sales WHERE player_id=?"
                + " AND state NOT IN ('COMPLETE','CANCELLED') LIMIT 1")) {
            statement.setString(1, owner.toString());
            try (var rows = statement.executeQuery()) { return rows.next(); }
        }
    }

    /** PREPARED precedes the durable debit intent, so cancellation cannot erase an inventory debit.
     * Race with the live intent transition under the same row lock; never guess about later states. */
    public boolean cancelPreparedSale(UUID id, RecoveryActor actor) {
        Objects.requireNonNull(id); Objects.requireNonNull(actor);
        return transaction(connection -> {
            final String state;
            try (var statement = connection.prepareStatement("SELECT state FROM edx_sales WHERE id=?" + unboundSaleGuard()
                    + (sqlite ? "" : " FOR UPDATE"))) {
                statement.setString(1, id.toString());
                try (var rows = statement.executeQuery()) {
                    if (!rows.next()) throw new SQLException("Unknown sale reference");
                    state = rows.getString(1);
                }
            }
            if (state.equals("CANCELLED")) return false;
            if (!state.equals("PREPARED"))
                throw new SQLException("Only PREPARED sales can be cancelled without inventory review: " + state);
            // A transaction at this identity would contradict the unstarted state. Fail closed.
            try (var statement = connection.prepareStatement("SELECT 1 FROM edx_transactions WHERE id=?")) {
                statement.setString(1, id.toString());
                try (var rows = statement.executeQuery()) {
                    if (rows.next()) throw new SQLException("Sale already has a transaction; cancellation refused");
                }
            }
            try (var statement = connection.prepareStatement("UPDATE edx_sales SET state='CANCELLED' WHERE id=? AND state='PREPARED'")) {
                statement.setString(1, id.toString());
                if (statement.executeUpdate() != 1) throw new SQLException("Sale advanced during cancellation");
            }
            auditRecovery(connection, id, actor, RecoveryAction.CANCELLED_UNSTARTED);
            return true;
        });
    }

    /** Commit the exact recorded credit and final sale state together; never replay an inventory debit. */
    public EconomyService.Transaction completeSale(UUID id, BigDecimal starting, BigDecimal maximum) {
        return completeSale(id, starting, maximum, null).transaction();
    }

    /** Staff-confirmed completion also stores the actor and actual outcome atomically. */
    public RecoveryOutcome completeSale(UUID id, BigDecimal starting, BigDecimal maximum, RecoveryActor actor) {
        validateSaleCredit(id, starting, maximum);
        return transaction(connection -> completeSale(connection, id, starting, maximum, actor, null, null));
    }

    /** Verifies the already-proven checkpoint and credits it within the same regional transaction. */
    public EconomyService.Transaction completeBoundSale(Connection connection, UUID id, UUID player, SaleOrigin origin,
                                                        BigDecimal starting, BigDecimal maximum) throws SQLException {
        requireBoundTransaction(connection);
        validateSaleCredit(id, starting, maximum);
        return completeSale(connection, id, starting, maximum, null,
                Objects.requireNonNull(player), Objects.requireNonNull(origin)).transaction();
    }

    /** Used by a fenced Regional operation that commits its paid grant in this same connection. */
    public boolean debitBoundGrant(Connection connection, UUID operation, Account buyer, BigDecimal amount,
                                   BigDecimal starting, BigDecimal maximum) throws SQLException {
        requireBoundTransaction(connection);
        Objects.requireNonNull(operation);
        Objects.requireNonNull(buyer);
        MoneyAmounts.requireNonNegative(amount);
        validateSaleCredit(operation, starting, maximum);
        if (amount.signum() == 0) throw new IllegalArgumentException("A kit payment must be positive");
        return mutate(connection, operation, Action.WITHDRAW, buyer, buyer, amount, starting, maximum).successful();
    }

    private static void validateSaleCredit(UUID id, BigDecimal starting, BigDecimal maximum) {
        Objects.requireNonNull(id);
        MoneyAmounts.requireNonNegative(starting);
        MoneyAmounts.requireNonNegative(maximum);
        if (starting.compareTo(maximum) > 0) throw new IllegalArgumentException("Starting balance exceeds maximum");
    }

    private RecoveryOutcome completeSale(Connection connection, UUID id, BigDecimal starting, BigDecimal maximum,
                                         RecoveryActor actor, UUID expectedPlayer, SaleOrigin expectedOrigin) throws SQLException {
        final Account account;
        final BigDecimal amount;
        String state;
        String originColumns = expectedOrigin == null ? "" : ",origin_worker,origin_session,origin_token";
        String originGuard = expectedOrigin == null ? unboundSaleGuard() : "";
        // Serialize ordinary completion, bound checkpoint promotion and staff recovery.
        try (var statement = connection.prepareStatement("SELECT player_id,player_name,amount,state" + originColumns
                + " FROM edx_sales WHERE id=?" + originGuard + (sqlite ? "" : " FOR UPDATE"))) {
            statement.setString(1, id.toString());
            try (var rows = statement.executeQuery()) {
                if (!rows.next()) throw new SQLException("Unknown sale reference or unverified regional origin");
                account = new Account(UUID.fromString(rows.getString(1)), rows.getString(2));
                amount = new BigDecimal(rows.getString(3));
                state = rows.getString(4);
                if (expectedOrigin != null && (!expectedPlayer.equals(account.id())
                        || !expectedOrigin.worker.equals(rows.getString(5))
                        || !expectedOrigin.session.equals(rows.getObject(6, UUID.class))
                        || expectedOrigin.token != rows.getLong(7))) {
                    throw new SQLException("Regional sale origin changed");
                }
            }
        }
        MoneyAmounts.requireNonNegative(amount);
        if (state.equals("COMPLETE")) {
            var prior = existing(connection, id, Action.DEPOSIT, account.id(), account.id(), amount)
                    .orElseThrow(() -> new SQLException("Completed sale has no matching credit; manual review required"));
            if (!prior.successful()) throw new SQLException("Completed sale has a rejected credit; manual review required");
            if (actor != null) auditRecovery(connection, id, actor, RecoveryAction.ALREADY_COMPLETE);
            return new RecoveryOutcome(prior, RecoveryAction.ALREADY_COMPLETE);
        }
        if (expectedOrigin != null && state.equals("DEBIT_INTENT")) {
            try (var statement = connection.prepareStatement(
                    "UPDATE edx_sales SET state='ITEMS_SAVED' WHERE id=? AND state='DEBIT_INTENT'")) {
                statement.setString(1, id.toString());
                if (statement.executeUpdate() != 1) throw new SQLException("Regional sale checkpoint changed");
            }
            state = "ITEMS_SAVED";
        }
        if (!state.equals("ITEMS_SAVED"))
            throw new SQLException("Sale has no eligible inventory checkpoint; manual review required: " + state);
        var result = mutate(connection, id, Action.DEPOSIT, account, account, amount, starting, maximum);
        try (var statement = connection.prepareStatement("UPDATE edx_sales SET state=? WHERE id=? AND state='ITEMS_SAVED'")) {
            statement.setString(1, result.successful() ? "COMPLETE" : "REVIEW");
            statement.setString(2, id.toString());
            if (statement.executeUpdate() != 1) throw new SQLException("Sale checkpoint changed during completion");
        }
        final RecoveryAction action = result.successful() ? RecoveryAction.APPLIED : RecoveryAction.CREDIT_REJECTED;
        if (actor != null) auditRecovery(connection, id, actor, action);
        return new RecoveryOutcome(result, action);
    }

    private static void auditRecovery(Connection connection, UUID saleId, RecoveryActor actor,
                                      RecoveryAction action) throws SQLException {
        try (var statement = connection.prepareStatement("INSERT INTO edx_sale_recovery_audit"
                + "(id,sale_id,actor_id,actor_name,outcome,created_at) VALUES(?,?,?,?,?,?)")) {
            statement.setString(1, UUID.randomUUID().toString());
            statement.setString(2, saleId.toString());
            statement.setString(3, actor.id().toString());
            statement.setString(4, actor.name());
            statement.setString(5, action.name());
            statement.setLong(6, System.currentTimeMillis());
            statement.executeUpdate();
        }
    }

    public EconomyService.Transaction mutate(UUID transactionId, Action action, Account source, Account target,
                                              BigDecimal amount, BigDecimal starting, BigDecimal maximum) {
        return mutate(transactionId, action, source, target, amount, starting, maximum, NO_GUARD);
    }

    public EconomyService.Transaction mutate(UUID transactionId, Action action, Account source, Account target,
                                              BigDecimal amount, BigDecimal starting, BigDecimal maximum,
                                              MutationGuard guard) {
        Objects.requireNonNull(transactionId); Objects.requireNonNull(action); Objects.requireNonNull(source);
        Objects.requireNonNull(amount); Objects.requireNonNull(starting); Objects.requireNonNull(maximum);
        Objects.requireNonNull(guard);
        MoneyAmounts.requireNonNegative(amount);
        MoneyAmounts.requireNonNegative(starting);
        MoneyAmounts.requireNonNegative(maximum);
        if (starting.compareTo(maximum) > 0)
            throw new IllegalArgumentException("Invalid amount, scale, precision, or starting balance.");
        final Account recipient = target == null ? source : target;
        return transaction(connection -> {
            guard.authorize(connection);
            if (action == Action.TRANSFER && source.id.equals(recipient.id)) {
                if (guard == NO_GUARD) ensure(connection, source, starting);
                return EconomyService.Transaction.failure(amount,
                        findBalance(connection, source.id, false).orElse(starting), "cannot pay yourself");
            }
            return mutate(connection, transactionId, action, source, recipient, amount, starting, maximum, guard);
        });
    }

    private EconomyService.Transaction mutate(Connection connection, UUID transactionId, Action action,
                                              Account source, Account recipient, BigDecimal amount,
                                              BigDecimal starting, BigDecimal maximum) throws SQLException {
        return mutate(connection, transactionId, action, source, recipient, amount, starting, maximum, NO_GUARD);
    }

    private EconomyService.Transaction mutate(Connection connection, UUID transactionId, Action action,
                                              Account source, Account recipient, BigDecimal amount,
                                              BigDecimal starting, BigDecimal maximum, MutationGuard guard) throws SQLException {
            if (guard != NO_GUARD) {
                final var replay = existing(connection, transactionId, action, source.id, recipient.id, amount);
                if (replay.isPresent()) return replay.get();
                final var rejection = guard.rejection(connection);
                if (rejection.isPresent()) {
                    EconomyService.Transaction declined = EconomyService.Transaction.failure(amount,
                            findBalance(connection, source.id, false).orElse(starting), rejection.get());
                    recordMutation(connection, transactionId, action, source, recipient, declined);
                    return declined;
                }
            }
            // Sorted row creation/locking avoids opposite-direction payment deadlocks across servers.
            for (Account account : java.util.stream.Stream.of(source, recipient)
                    .distinct().sorted(Comparator.comparing(account -> account.id.toString())).toList())
                ensure(connection, account, starting);
            for (UUID id : java.util.stream.Stream.of(source.id, recipient.id).distinct().sorted().toList())
                read(connection, id, true);
            final var prior = existing(connection, transactionId, action, source.id, recipient.id, amount);
            if (prior.isPresent()) return prior.get();
            BigDecimal current = read(connection, source.id, false);
            BigDecimal destination = read(connection, recipient.id, false);
            BigDecimal next = switch (action) {
                case DEPOSIT -> current.add(amount);
                case WITHDRAW, TRANSFER -> current.subtract(amount);
                case SET -> amount;
            };
            String error = next.signum() < 0 ? "insufficient funds" : next.compareTo(maximum) > 0 ? "maximum balance exceeded" : "";
            if (action == Action.TRANSFER && destination.add(amount).compareTo(maximum) > 0)
                error = "recipient maximum balance exceeded";
            final EconomyService.Transaction result;
            if (!error.isEmpty()) result = EconomyService.Transaction.failure(amount, current, error);
            else {
                update(connection, source, next);
                if (action == Action.TRANSFER) update(connection, recipient, destination.add(amount));
                result = EconomyService.Transaction.success(amount, next);
            }
            recordMutation(connection, transactionId, action, source, recipient, result);
            return result;
    }

    private void recordMutation(Connection connection, UUID transactionId, Action action, Account source,
                                Account recipient, EconomyService.Transaction result) throws SQLException {
            try (PreparedStatement sql = connection.prepareStatement(
                    "INSERT INTO edx_transactions(id,action,source_id,target_id,amount,resulting_balance,successful,error,created_at) VALUES(?,?,?,?,?,?,?,?,?)")) {
                sql.setString(1, transactionId.toString()); sql.setString(2, action.name());
                sql.setString(3, source.id.toString()); sql.setString(4, recipient.id.toString());
                sql.setString(5, result.amount().toPlainString()); sql.setString(6, result.balance().toPlainString());
                sql.setInt(7, result.successful() ? 1 : 0); sql.setString(8, result.error());
                sql.setLong(9, System.currentTimeMillis()); sql.executeUpdate();
            }
    }

    public List<EconomyService.BalanceEntry> top(int limit) {
        return transaction(connection -> {
            var values = new ArrayList<EconomyService.BalanceEntry>();
            // TEXT decimals cannot be cast to SQLite REAL without precision loss. Bound output with a heap.
            final int cap = Math.max(1, Math.min(100, limit));
            if (!sqlite) {
                try (var statement = connection.prepareStatement("""
                        SELECT id,name,balance FROM edx_accounts
                        ORDER BY CAST(balance AS NUMERIC) DESC,lower(name) COLLATE "C",id COLLATE "C" LIMIT ?
                        """)) {
                    statement.setInt(1, cap);
                    try (var rows = statement.executeQuery()) {
                        while (rows.next()) values.add(balanceEntry(rows));
                    }
                }
                return List.copyOf(values);
            }
            final var ranking = EconomyService.BalanceEntry.RANKING;
            var heap = new PriorityQueue<EconomyService.BalanceEntry>(ranking.reversed());
            try (PreparedStatement statement = connection.prepareStatement("SELECT id,name,balance FROM edx_accounts")) {
                statement.setFetchSize(256);
                try (ResultSet rows = statement.executeQuery()) {
                    while (rows.next()) {
                        var value = balanceEntry(rows);
                        heap.offer(value); if (heap.size() > cap) heap.poll();
                    }
                }
            }
            values.addAll(heap);
            values.sort(ranking);
            return List.copyOf(values);
        });
    }

    private static EconomyService.BalanceEntry balanceEntry(ResultSet rows) throws SQLException {
        return new EconomyService.BalanceEntry(UUID.fromString(rows.getString(1)), rows.getString(2),
                new BigDecimal(rows.getString(3)));
    }

    /** Imports only into a completely empty economy; transaction rollback prevents a partial migration. */
    public int importEmpty(Map<UUID, EconomyService.BalanceEntry> accounts) {
        return transaction(connection -> {
            try (var statement = connection.createStatement()) {
                if (!sqlite) statement.execute("LOCK TABLE edx_accounts IN EXCLUSIVE MODE");
                try (var rows = statement.executeQuery("SELECT COUNT(*) FROM edx_accounts")) {
                    if (!rows.next() || rows.getLong(1) != 0) throw new SQLException("Target economy is not empty; import refused.");
                }
            }
            for (var entry : accounts.values()) {
                MoneyAmounts.requireNonNegative(entry.balance());
                ensure(connection, new Account(entry.playerId(), entry.playerName()), entry.balance());
            }
            return accounts.size();
        });
    }

    /** SQLite's own consistent backup operation, followed by a database integrity check. */
    public Path backupSqlite(Path destination) {
        if (!sqlite) throw new IllegalStateException("Use PostgreSQL pg_dump/restore with your database administrator.");
        if (Files.exists(destination)) throw new IllegalArgumentException("Backup target already exists");
        try {
            Files.createDirectories(destination.toAbsolutePath().getParent());
            try (var connection = pool.getConnection();
                 var backup = connection.prepareStatement("VACUUM INTO ?")) {
                backup.setString(1, destination.toAbsolutePath().toString()); backup.execute();
            }
            try (var connection = DriverManager.getConnection("jdbc:sqlite:" + destination.toAbsolutePath());
                 var statement = connection.createStatement(); var integrity = statement.executeQuery("PRAGMA integrity_check")) {
                if (!integrity.next() || !"ok".equals(integrity.getString(1))) throw new SQLException("Backup integrity check failed");
            }
            return destination;
        } catch (java.io.IOException | SQLException failure) { throw new IllegalStateException("SQLite backup failed", failure); }
    }

    public Optional<EconomyService.Transaction> find(UUID id) {
        return transaction(connection -> {
            try (var statement = connection.prepareStatement("SELECT amount,resulting_balance,successful,error FROM edx_transactions WHERE id=?")) {
                statement.setString(1, id.toString());
                try (var rows = statement.executeQuery()) {
                    return rows.next() ? Optional.of(new EconomyService.Transaction(rows.getInt(3) == 1,
                            new BigDecimal(rows.getString(1)), new BigDecimal(rows.getString(2)), rows.getString(4))) : Optional.empty();
                }
            }
        });
    }
    private Optional<EconomyService.Transaction> existing(Connection connection, UUID id, Action action,
                                                         UUID source, UUID target, BigDecimal amount) throws SQLException {
        try (var sql = connection.prepareStatement("SELECT action,source_id,target_id,amount,resulting_balance,successful,error FROM edx_transactions WHERE id=?")) {
            sql.setString(1, id.toString());
            try (var rows = sql.executeQuery()) {
                if (!rows.next()) return Optional.empty();
                if (!rows.getString(1).equals(action.name()) || !rows.getString(2).equals(source.toString())
                        || !rows.getString(3).equals(target.toString()) || new BigDecimal(rows.getString(4)).compareTo(amount) != 0)
                    throw new SQLException("Transaction ID reused with different details");
                return Optional.of(new EconomyService.Transaction(rows.getInt(6) == 1, amount,
                        new BigDecimal(rows.getString(5)), rows.getString(7)));
            }
        }
    }
    private void ensure(Connection connection, Account account, BigDecimal starting) throws SQLException {
        try (var statement = connection.prepareStatement("INSERT INTO edx_accounts(id,name,balance) VALUES(?,?,?) ON CONFLICT(id) DO NOTHING")) {
            statement.setString(1, account.id.toString()); statement.setString(2, account.name);
            statement.setString(3, starting.toPlainString()); statement.executeUpdate();
        }
    }
    private BigDecimal read(Connection connection, UUID id, boolean lock) throws SQLException {
        return findBalance(connection, id, lock).orElseThrow(() -> new SQLException("Missing locked account"));
    }
    private Optional<BigDecimal> findBalance(Connection connection, UUID id, boolean lock) throws SQLException {
        try (var statement = connection.prepareStatement("SELECT balance FROM edx_accounts WHERE id=?" + (lock && !sqlite ? " FOR UPDATE" : ""))) {
            statement.setString(1, id.toString());
            try (var rows = statement.executeQuery()) {
                if (!rows.next()) return Optional.empty();
                final BigDecimal balance = new BigDecimal(rows.getString(1));
                MoneyAmounts.requireNonNegative(balance);
                return Optional.of(balance);
            }
        }
    }
    private void update(Connection connection, Account account, BigDecimal balance) throws SQLException {
        try (var statement = connection.prepareStatement("UPDATE edx_accounts SET name=?,balance=? WHERE id=?")) {
            statement.setString(1, account.name); statement.setString(2, balance.toPlainString());
            statement.setString(3, account.id.toString());
            if (statement.executeUpdate() != 1) throw new SQLException("Account disappeared during transaction");
        }
    }
    private <T> T transaction(SqlWork<T> work) {
        if (closed) throw new IllegalStateException("Economy database is closed");
        long start = System.nanoTime(); boolean success = false; metrics.queue();
        try {
            if (host != null) {
                T result = host.transaction(work);
                success = true;
                return result;
            }
            try (var connection = pool.getConnection()) {
                connection.setAutoCommit(false);
                try {
                    T result = work.run(connection);
                    connection.commit(); success = true; return result;
                } catch (SQLException | RuntimeException failure) {
                    try { connection.rollback(); } catch (SQLException rollback) { failure.addSuppressed(rollback); }
                    // Never automatically retry a commit with an unknown outcome using a new transaction ID.
                    throw new IllegalStateException("Economy transaction failed or outcome is unknown; inspect its reference before retrying.", failure);
                }
            }
        } catch (SQLException failure) { throw new IllegalStateException("Economy database unavailable", failure); }
        finally { metrics.dequeue(); metrics.record(System.nanoTime() - start, success); }
    }
    @Override public void close() {
        closed = true;
        if (pool != null) pool.close();
    }
}
