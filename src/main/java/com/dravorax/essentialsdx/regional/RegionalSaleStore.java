package com.dravorax.essentialsdx.regional;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravorax.essentialsdx.economy.EconomyService;
import com.dravorax.essentialsdx.economy.SqlEconomyLedger;
import com.dravorax.essentialsdx.economy.SqlEconomyLedger.SaleOrigin;
import com.dravorax.essentialsdx.economy.SqlEconomyLedger.SaleRecord;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** Bound inventory receipts are confirmed only on their origin worker, against its current write lease. */
final class RegionalSaleStore {
    record Pending(UUID id, UUID player, String state, String worker, UUID session, long token) { }
    record Review(UUID id, UUID player, String playerName, BigDecimal amount, String state,
                  String worker, UUID session, long token, long createdAt) {
        private SaleOrigin origin() { return new SaleOrigin(worker, session, token); }
    }
    record ReviewPage(long total, int page, int pageSize, List<Review> records) {
        ReviewPage { records = List.copyOf(records); }
    }
    record ReviewAudit(UUID id, UUID saleId, UUID actor, String actorName, String reason, long createdAt) { }

    private static final UUID CONSOLE = new UUID(0L, 0L);
    private static final String BOUND = "origin_worker IS NOT NULL";
    private static final String OPEN = BOUND + " AND state NOT IN ('COMPLETE','CANCELLED')";
    private static final String REVIEW_FIELDS =
            "id,player_id,player_name,amount,state,origin_worker,origin_session,origin_token,created_at";

    private final RegionalLedger ledger;
    private final SqlEconomyLedger accounts;
    private final String serverId;

    RegionalSaleStore(RegionalLedger ledger, SqlEconomyLedger accounts, String serverId) {
        this.ledger = Objects.requireNonNull(ledger);
        this.accounts = Objects.requireNonNull(accounts);
        this.serverId = Objects.requireNonNull(serverId);
        ledger.transaction(connection -> {
            try (var statement = connection.createStatement()) {
                statement.execute("SELECT pg_advisory_xact_lock(1942218502)");
                statement.execute("""
                        CREATE TABLE IF NOT EXISTS edx_region_sale_cancel_audit (
                            id UUID PRIMARY KEY, sale_id VARCHAR(36) NOT NULL REFERENCES edx_sales(id),
                            actor UUID NOT NULL, actor_name VARCHAR(64) NOT NULL, reason TEXT NOT NULL,
                            created_at BIGINT NOT NULL
                        )
                        """);
                statement.execute("CREATE INDEX IF NOT EXISTS edx_region_sale_cancel_owner"
                        + " ON edx_region_sale_cancel_audit(sale_id,created_at,id)");
            }
            return null;
        });
    }

    boolean begin(SaleRecord sale, FencedPlayerWrite authority, BooleanSupplier current) {
        requireLocal(authority);
        return ledger.transaction(connection -> {
            fence(connection, sale.playerId(), authority, current);
            boolean admitted = accounts.beginBoundSale(connection, sale, origin(authority));
            requireCurrent(current);
            return admitted;
        });
    }

    /** The owner has already verified the exact native receipt before calling this method. */
    EconomyService.Transaction confirm(UUID player, UUID id, FencedPlayerWrite authority,
                                       BooleanSupplier current, BigDecimal starting, BigDecimal maximum) {
        requireLocal(authority);
        return ledger.transaction(connection -> {
            fence(connection, player, authority, current);
            var sale = review(connection, id, true).orElseThrow(() -> new SQLException("Unknown regional sale"));
            if (!player.equals(sale.player) || !serverId.equals(sale.worker) || authority.fencingToken() < sale.token
                    || authority.fencingToken() == sale.token && !authority.sessionId().equals(sale.session)) {
                throw new SQLException("Regional sale belongs to another owner, worker or newer session");
            }
            requireCurrent(current);
            var result = accounts.completeBoundSale(connection, id, player, sale.origin(), starting, maximum);
            requireCurrent(current);
            return result;
        });
    }

    /**
     * Only a caller that can prove its native mutation never started may release a live intent.
     * The birth lease may have frozen by now. Lock and compare its durable binding without changing the current fence.
     */
    void cancelUnstarted(UUID player, UUID id, FencedPlayerWrite original) {
        requireLocal(original);
        ledger.transaction(connection -> {
            var sale = review(connection, id, true).orElseThrow(() -> new SQLException("Unknown regional sale"));
            if (!player.equals(sale.player) || !origin(original).equals(sale.origin()))
                throw new SQLException("Regional sale authority changed before cancellation");
            if (sale.state.equals("CANCELLED")) return null;
            if (!sale.state.equals("DEBIT_INTENT") || hasTransaction(connection, id, false))
                throw new SQLException("Regional sale can no longer be cancelled as unstarted");
            cancel(connection, id, sale.state);
            return null;
        });
    }

    boolean blocksTransfer(UUID player) { return pending(player).isPresent(); }

    Optional<Pending> pending(UUID player) {
        return ledger.transaction(connection -> pending(connection, player));
    }

    static Optional<Pending> pending(Connection connection, UUID player) throws SQLException {
        try (var query = connection.prepareStatement("SELECT id,state,origin_worker,origin_session,origin_token"
                + " FROM edx_sales WHERE player_id=? AND " + OPEN + " ORDER BY created_at,id LIMIT 1")) {
            query.setString(1, player.toString());
            try (var rows = query.executeQuery()) {
                return rows.next() ? Optional.of(new Pending(UUID.fromString(rows.getString(1)), player,
                        rows.getString(2), rows.getString(3), rows.getObject(4, UUID.class), rows.getLong(5))) : Optional.empty();
            }
        }
    }

    Optional<SaleRecord> findSale(UUID player, UUID id) {
        return ledger.transaction(connection -> {
            try (var query = connection.prepareStatement("""
                    SELECT player_name,items,amount,state FROM edx_sales WHERE id=? AND player_id=? AND origin_worker=?
                    """)) {
                query.setString(1, id.toString()); query.setString(2, player.toString()); query.setString(3, serverId);
                try (var rows = query.executeQuery()) {
                    return rows.next() ? Optional.of(new SaleRecord(id, player, rows.getString(1), rows.getString(2),
                            new BigDecimal(rows.getString(3)), rows.getString(4))) : Optional.empty();
                }
            }
        });
    }

    Optional<Review> review(UUID id) {
        return ledger.transaction(connection -> review(connection, id, false));
    }

    boolean isOriginWorker(Review sale) { return serverId.equals(sale.worker()); }

    ReviewPage pendingPage(int page, int pageSize) {
        if (page < 1 || pageSize < 1 || pageSize > 100)
            throw new IllegalArgumentException("Regional sale page must be positive with 1..100 entries");
        long offset = Math.multiplyExact((long) page - 1, pageSize);
        return ledger.transaction(connection -> {
            long total;
            try (var count = connection.prepareStatement("SELECT COUNT(*) FROM edx_sales WHERE " + OPEN);
                 var rows = count.executeQuery()) {
                if (!rows.next()) throw new SQLException("Could not count regional sales");
                total = rows.getLong(1);
            }
            var records = new ArrayList<Review>();
            if (offset < total) {
                try (var query = connection.prepareStatement("SELECT " + REVIEW_FIELDS + " FROM edx_sales WHERE "
                        + OPEN + " ORDER BY created_at,id LIMIT ? OFFSET ?")) {
                    query.setInt(1, pageSize); query.setLong(2, offset);
                    try (var rows = query.executeQuery()) {
                        while (rows.next()) records.add(review(rows));
                    }
                }
            }
            return new ReviewPage(total, page, pageSize, records);
        });
    }

    List<ReviewAudit> recoveryAudits(UUID sale, int limit) {
        if (limit < 1 || limit > 100) throw new IllegalArgumentException("Regional sale audit limit must be 1..100");
        return ledger.transaction(connection -> {
            var records = new ArrayList<ReviewAudit>();
            try (var query = connection.prepareStatement("""
                    SELECT id,actor,actor_name,reason,created_at FROM edx_region_sale_cancel_audit
                    WHERE sale_id=? ORDER BY created_at DESC,id DESC LIMIT ?
                    """)) {
                query.setString(1, sale.toString()); query.setInt(2, limit);
                try (var rows = query.executeQuery()) {
                    while (rows.next()) {
                        records.add(new ReviewAudit(rows.getObject(1, UUID.class), sale, rows.getObject(2, UUID.class),
                                rows.getString(3), rows.getString(4), rows.getLong(5)));
                    }
                }
            }
            return List.copyOf(records);
        });
    }

    /** Console-only acknowledged abandonment never repeats an inventory debit or credits money. */
    boolean cancelReviewed(Review reviewed, UUID actor, String actorName, String reason, BooleanSupplier stillOffline) {
        Objects.requireNonNull(reviewed);
        Objects.requireNonNull(stillOffline);
        var auditor = new SqlEconomyLedger.RecoveryActor(actor, actorName);
        if (!CONSOLE.equals(actor) || !isOriginWorker(reviewed)
                || reason == null || reason.isBlank() || reason.length() > 1_000 || reason.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Invalid regional sale cancellation review");
        if (!cancelReviewable(reviewed.state) || !stillOffline.getAsBoolean()) return false;
        return ledger.transaction(connection -> {
            var state = review(connection, reviewed.id, true);
            if (state.filter(reviewed::equals).isEmpty() || !stillOffline.getAsBoolean()
                    || hasTransaction(connection, reviewed.id, true)) return false;
            cancel(connection, reviewed.id, reviewed.state);
            try (var audit = connection.prepareStatement("""
                    INSERT INTO edx_region_sale_cancel_audit(id,sale_id,actor,actor_name,reason,created_at)
                    VALUES(?,?,?,?,?,?)
                    """)) {
                audit.setObject(1, UUID.randomUUID()); audit.setString(2, reviewed.id.toString());
                audit.setObject(3, auditor.id()); audit.setString(4, auditor.name()); audit.setString(5, reason);
                audit.setLong(6, System.currentTimeMillis()); audit.executeUpdate();
            }
            // If admission changed during the write, roll back the state and its audit together.
            if (!stillOffline.getAsBoolean()) throw new IllegalStateException("Player session changed during sale cancellation");
            return true;
        });
    }

    private static boolean cancelReviewable(String state) {
        return "DEBIT_INTENT".equals(state) || "REVIEW".equals(state);
    }

    private static boolean hasTransaction(Connection connection, UUID id, boolean successfulOnly) throws SQLException {
        try (var query = connection.prepareStatement("SELECT 1 FROM edx_transactions WHERE id=?"
                + (successfulOnly ? " AND successful<>0" : ""))) {
            query.setString(1, id.toString());
            try (var rows = query.executeQuery()) { return rows.next(); }
        }
    }

    private static void cancel(Connection connection, UUID id, String expected) throws SQLException {
        try (var write = connection.prepareStatement("UPDATE edx_sales SET state='CANCELLED' WHERE id=? AND state=?")) {
            write.setString(1, id.toString()); write.setString(2, expected);
            if (write.executeUpdate() != 1) throw new SQLException("Regional sale changed during cancellation");
        }
    }

    private static Optional<Review> review(Connection connection, UUID id, boolean lock) throws SQLException {
        try (var query = connection.prepareStatement("SELECT " + REVIEW_FIELDS + " FROM edx_sales WHERE id=? AND "
                + BOUND + (lock ? " FOR UPDATE" : ""))) {
            query.setString(1, id.toString());
            try (var rows = query.executeQuery()) { return rows.next() ? Optional.of(review(rows)) : Optional.empty(); }
        }
    }

    private static Review review(ResultSet rows) throws SQLException {
        return new Review(UUID.fromString(rows.getString(1)), UUID.fromString(rows.getString(2)), rows.getString(3),
                new BigDecimal(rows.getString(4)), rows.getString(5), rows.getString(6), rows.getObject(7, UUID.class),
                rows.getLong(8), rows.getLong(9));
    }

    private void requireLocal(FencedPlayerWrite authority) {
        if (authority == null || !serverId.equals(authority.serverId()))
            throw new IllegalStateException("Regional sale requires authority on this worker");
    }

    private static void fence(Connection connection, UUID player, FencedPlayerWrite authority, BooleanSupplier current)
            throws SQLException {
        requireCurrent(current);
        RegionalLedger.fence(connection, player, authority);
        requireCurrent(current);
    }

    private static void requireCurrent(BooleanSupplier current) {
        if (!current.getAsBoolean()) throw new IllegalStateException("Regional sale worker session changed");
    }

    private static SaleOrigin origin(FencedPlayerWrite authority) {
        return new SaleOrigin(authority.serverId(), authority.sessionId(), authority.fencingToken());
    }
}
