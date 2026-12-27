package com.dravorax.essentialsdx.regional;

import com.dravora.multiregion.api.DravoraMultiRegionApi;
import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.economy.EconomyService;
import com.dravorax.essentialsdx.economy.MoneyAmounts;
import com.dravorax.essentialsdx.economy.SqlEconomyLedger;
import com.dravorax.essentialsdx.economy.SqlEconomyLedger.Account;
import com.dravorax.essentialsdx.economy.SqlEconomyLedger.Action;
import com.dravorax.essentialsdx.settings.PlayerPreferences;
import com.dravorax.essentialsdx.settings.Preference;
import com.dravorax.essentialsdx.settings.RegionalPreferenceStore;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.bukkit.OfflinePlayer;

/** Shared PostgreSQL account access. Player writes use the same queue as transfer capture. */
public final class RegionalEconomy implements EconomyService, AutoCloseable {
    public static final String PAYMENTS_DISABLED = "recipient has disabled incoming payments";
    static final String FILE = "modules/economy/config.yml";
    private static final int PAYMENT_POLICY_LOCK = 1942218503;
    private final DravoraMultiRegionApi api;
    private final String serverId;
    private final ConfigurationManager configs;
    private final PlayerWriteQueue writes;
    private final SqlEconomyLedger accounts;
    private volatile boolean closed;

    RegionalEconomy(DravoraMultiRegionApi api, String serverId, ConfigurationManager configs,
                    RegionalLedger ledger, PlayerWriteQueue writes) {
        this.api = api;
        this.serverId = serverId;
        this.configs = configs;
        this.writes = writes;
        this.accounts = SqlEconomyLedger.sharedPostgres(new SqlEconomyLedger.TransactionHost() {
            @Override public <T> T transaction(SqlEconomyLedger.SqlWork<T> work) {
                return ledger.transaction(work::run);
            }
        });
    }

    RegionalSaleStore saleStore(RegionalLedger ledger) {
        return new RegionalSaleStore(ledger, accounts, serverId);
    }

    RegionalKitStore.Charge kitCharge(UUID player, String name) {
        var policy = configs.fileSnapshot(FILE);
        var file = policy.file();
        var start = new BigDecimal(file.getString("starting-balance", "0"));
        var maximum = new BigDecimal(file.getString("maximum-balance", "1000000000000"));
        var buyer = new Account(player, name);
        return (connection, operation, amount) -> {
            if (closed || configs.revision() != policy.revision() || !file.getBoolean("enabled", true)) return false;
            var charged = MoneyAmounts.normalize(amount, file.getInt("decimal-places", 2), RoundingMode.UNNECESSARY);
            return accounts.debitBoundGrant(connection, operation, buyer, charged, start, maximum);
        };
    }

    /** Called by authorized command paths on admission. A null actor is a trusted console adjustment. */
    public CompletableFuture<Transaction> change(UUID actor, UUID transactionId, Action action, Account source,
                                                  Account target, BigDecimal amount) {
        Objects.requireNonNull(transactionId);
        Objects.requireNonNull(action);
        Objects.requireNonNull(source);
        if (action == Action.TRANSFER && (actor == null || !actor.equals(source.id()) || target == null)
                || action != Action.TRANSFER && target != null) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("Invalid regional account operation"));
        }
        final var snapshot = configs.fileSnapshot(FILE);
        final var economy = snapshot.file();
        if (closed || !economy.getBoolean("enabled", true)) {
            return CompletableFuture.failedFuture(new IllegalStateException("Regional economy is unavailable"));
        }
        final var admitted = actor == null ? Optional.<FencedPlayerWrite>empty() : authority(actor);
        if (actor != null && admitted.isEmpty()) {
            return CompletableFuture.failedFuture(new IllegalStateException("Player session is transferring or unavailable"));
        }
        final var normalized = MoneyAmounts.normalize(amount, economy.getInt("decimal-places", 2), RoundingMode.HALF_UP);
        final var start = new BigDecimal(economy.getString("starting-balance", "0"));
        final var maximum = new BigDecimal(economy.getString("maximum-balance", "1000000000000"));
        UUID lane = actor == null ? source.id() : actor;
        return writes.submit(lane, () -> {
            requireCurrent(snapshot.revision(), actor, admitted);
            try {
                return accounts.mutate(transactionId, action, source, target, normalized, start, maximum,
                        new SqlEconomyLedger.MutationGuard() {
                            @Override public void authorize(Connection connection) throws SQLException {
                                requireCurrent(snapshot.revision(), actor, admitted);
                                if (actor != null) RegionalLedger.fence(connection, actor, admitted.orElseThrow());
                                requireCurrent(snapshot.revision(), actor, admitted);
                            }

                            @Override public Optional<String> rejection(Connection connection) throws SQLException {
                                if (action != Action.TRANSFER) return Optional.empty();
                                var settings = configs.file(PlayerPreferences.CONFIG);
                                if (!settings.getBoolean("enabled", true)
                                        || !settings.getBoolean("options.payments.enabled", true)) return Optional.empty();
                                UUID recipient = target.id();
                                lockPaymentPolicy(connection, recipient);
                                requireCurrent(snapshot.revision(), actor, admitted);
                                boolean fallback = settings.getBoolean("options.payments.default", true);
                                boolean allowed = RegionalPreferenceStore.read(connection, recipient)
                                        .getOrDefault(Preference.PAYMENTS, fallback);
                                return allowed ? Optional.empty() : Optional.of(PAYMENTS_DISABLED);
                            }
                        });
            } catch (IllegalStateException failure) {
                throw new IllegalStateException("Regional economy reference " + transactionId
                        + ". Transaction outcome could not be confirmed.", failure);
            }
        });
    }

    /** Lock order is initiator fence, recipient policy, then account rows. Settings takes its fence first as well. */
    static void lockPaymentPolicy(Connection connection, UUID recipient) throws SQLException {
        try (var statement = connection.prepareStatement("SELECT pg_advisory_xact_lock(?, ?)")) {
            statement.setInt(1, PAYMENT_POLICY_LOCK);
            statement.setInt(2, recipient.hashCode());
            statement.execute();
        }
    }

    private Optional<FencedPlayerWrite> authority(UUID player) {
        return api.authority().currentWrite(player).filter(write -> serverId.equals(write.serverId()));
    }

    private void requireCurrent(long revision, UUID actor, Optional<FencedPlayerWrite> admitted) {
        if (closed || configs.revision() != revision || actor != null && !authority(actor).equals(admitted)) {
            throw new IllegalStateException("Player session or economy configuration changed");
        }
    }

    @Override public BigDecimal balance(OfflinePlayer player) { return balance(player.getUniqueId()); }

    /** Blocking storage read. Use a worker thread and pass a detached UUID. */
    public BigDecimal balance(UUID player) {
        var start = new BigDecimal(configs.file(FILE).getString("starting-balance", "0"));
        return accounts.lookupBalance(player, start);
    }

    @Override public List<BalanceEntry> top(int limit) { return accounts.top(limit); }
    @Override public String format(BigDecimal amount) {
        var file = configs.file(FILE);
        return file.getString("symbol", "$")
                + MoneyAmounts.normalize(amount, file.getInt("decimal-places", 2), RoundingMode.HALF_UP).toPlainString();
    }
    @Override public String providerName() { return "EssentialsDX Regional Economy"; }
    @Override public boolean requiresAsyncStorage() { return true; }

    @Override public Transaction deposit(OfflinePlayer player, BigDecimal amount) { throw missingAuthority(); }
    @Override public Transaction withdraw(OfflinePlayer player, BigDecimal amount) { throw missingAuthority(); }
    @Override public Transaction set(OfflinePlayer player, BigDecimal amount) { throw missingAuthority(); }
    @Override public Transaction transfer(OfflinePlayer from, OfflinePlayer to, BigDecimal amount) { throw missingAuthority(); }

    private static IllegalStateException missingAuthority() {
        return new IllegalStateException("Regional economy changes require an authorized regional operation");
    }

    @Override public void close() {
        closed = true;
        accounts.close();
    }
}
