package com.dravorax.essentialsdx.economy;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.UUID;
import org.bukkit.OfflinePlayer;

/** Blocking core used on worker threads by EssentialsDX; legacy Vault callers remain synchronous by contract. */
public final class SqlEconomyService implements EconomyService {
    private static final String FILE = "modules/economy/config.yml";
    private final SqlEconomyLedger ledger;
    private final ConfigurationManager configs;
    public SqlEconomyService(SqlEconomyLedger ledger, ConfigurationManager configs) { this.ledger = ledger; this.configs = configs; }
    public SqlEconomyLedger ledger() { return ledger; }
    public Transaction completeSale(UUID id) { return ledger.completeSale(id, starting(), maximum()); }
    @Override public boolean requiresAsyncStorage() { return true; }
    @Override public BigDecimal balance(OfflinePlayer player) { return balance(player.getUniqueId(), player.getName()); }
    /** Balance read from an identity captured on the player owner. */
    public BigDecimal balance(UUID playerId, String name) {
        return ledger.balance(new SqlEconomyLedger.Account(playerId, name), starting());
    }
    @Override public Transaction deposit(OfflinePlayer player, BigDecimal amount) {
        return change(UUID.randomUUID(), SqlEconomyLedger.Action.DEPOSIT, player, null, amount);
    }
    public Transaction deposit(UUID id, OfflinePlayer player, BigDecimal amount) {
        // Sale quotes are already normalized. Preserve their durable amount exactly across restarts.
        return ledger.mutate(id, SqlEconomyLedger.Action.DEPOSIT, account(player), null, amount, starting(), maximum());
    }
    @Override public Transaction withdraw(OfflinePlayer player, BigDecimal amount) {
        return change(UUID.randomUUID(), SqlEconomyLedger.Action.WITHDRAW, player, null, amount);
    }
    @Override public Transaction set(OfflinePlayer player, BigDecimal amount) {
        return change(UUID.randomUUID(), SqlEconomyLedger.Action.SET, player, null, amount);
    }
    @Override public Transaction transfer(OfflinePlayer from, OfflinePlayer to, BigDecimal amount) {
        return change(UUID.randomUUID(), SqlEconomyLedger.Action.TRANSFER, from, to, amount);
    }
    private Transaction change(UUID id, SqlEconomyLedger.Action action, OfflinePlayer player, OfflinePlayer to, BigDecimal amount) {
        try {
            return ledger.mutate(id, action, account(player), to == null ? null : account(to),
                    MoneyAmounts.normalize(amount, decimals(), RoundingMode.HALF_UP), starting(), maximum());
        } catch (IllegalStateException failure) {
            throw new IllegalStateException("Transaction reference " + id + ". Outcome uncertain; inspect before retrying.", failure);
        }
    }
    @Override public List<BalanceEntry> top(int limit) { return ledger.top(limit); }
    @Override public String format(BigDecimal amount) {
        return configs.file(FILE).getString("symbol", "$") + MoneyAmounts.normalize(amount, decimals(), RoundingMode.HALF_UP).toPlainString();
    }
    @Override public String providerName() { return "EssentialsDX SQL"; }
    private int decimals() { return Math.max(0, Math.min(8, configs.file(FILE).getInt("decimal-places", 2))); }
    private BigDecimal starting() { return new BigDecimal(configs.file(FILE).getString("starting-balance", "0")); }
    private BigDecimal maximum() { return new BigDecimal(configs.file(FILE).getString("maximum-balance", "1000000000000")); }
    private static SqlEconomyLedger.Account account(OfflinePlayer player) {
        return new SqlEconomyLedger.Account(player.getUniqueId(), player.getName());
    }
}
