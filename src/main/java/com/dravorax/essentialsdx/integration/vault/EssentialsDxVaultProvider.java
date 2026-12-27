package com.dravorax.essentialsdx.integration.vault;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.economy.EconomyService;
import java.math.BigDecimal;
import java.util.List;
import net.milkbowl.vault.economy.AbstractEconomy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;

@SuppressWarnings("deprecation")
final class EssentialsDxVaultProvider extends AbstractEconomy {
    private static final String CONFIG = "modules/economy/config.yml";
    private final EconomyService economy;
    private final ConfigurationManager configurations;

    EssentialsDxVaultProvider(final EconomyService economy, final ConfigurationManager configurations) {
        this.economy = economy;
        this.configurations = configurations;
    }

    @Override
    public boolean isEnabled() {
        return true;
    }

    @Override
    public String getName() {
        return "EssentialsDX";
    }

    @Override
    public boolean hasBankSupport() {
        return false;
    }

    @Override
    public int fractionalDigits() {
        return Math.max(0, Math.min(8, configurations.file(CONFIG).getInt("decimal-places", 2)));
    }

    @Override
    public String format(final double amount) {
        if (!Double.isFinite(amount)) return "0";
        return economy.format(BigDecimal.valueOf(amount));
    }

    @Override
    public String currencyNamePlural() {
        return configurations.file(CONFIG).getString("currency-plural", "coins");
    }

    @Override
    public String currencyNameSingular() {
        return configurations.file(CONFIG).getString("currency-singular", "coin");
    }

    @Override
    public boolean hasAccount(final String playerName) {
        return playerName != null && !playerName.isBlank();
    }

    @Override
    public boolean hasAccount(final String playerName, final String worldName) {
        return hasAccount(playerName);
    }

    @Override
    public double getBalance(final String playerName) {
        return economy.balance(offline(playerName)).doubleValue();
    }

    @Override
    public double getBalance(final String playerName, final String worldName) {
        return getBalance(playerName);
    }

    @Override
    public boolean has(final String playerName, final double amount) {
        return validAmount(amount) && getBalance(playerName) >= amount;
    }

    @Override
    public boolean has(final String playerName, final String worldName, final double amount) {
        return has(playerName, amount);
    }

    @Override
    public EconomyResponse withdrawPlayer(final String playerName, final double amount) {
        if (!validAmount(amount)) return invalidAmount();
        return response(economy.withdraw(offline(playerName), BigDecimal.valueOf(amount)));
    }

    @Override
    public EconomyResponse withdrawPlayer(final String playerName, final String worldName, final double amount) {
        return withdrawPlayer(playerName, amount);
    }

    @Override
    public EconomyResponse depositPlayer(final String playerName, final double amount) {
        if (!validAmount(amount)) return invalidAmount();
        return response(economy.deposit(offline(playerName), BigDecimal.valueOf(amount)));
    }

    @Override
    public EconomyResponse depositPlayer(final String playerName, final String worldName, final double amount) {
        return depositPlayer(playerName, amount);
    }

    @Override
    public EconomyResponse createBank(final String name, final String player) {
        return unsupported();
    }

    @Override
    public EconomyResponse deleteBank(final String name) {
        return unsupported();
    }

    @Override
    public EconomyResponse bankBalance(final String name) {
        return unsupported();
    }

    @Override
    public EconomyResponse bankHas(final String name, final double amount) {
        return unsupported();
    }

    @Override
    public EconomyResponse bankWithdraw(final String name, final double amount) {
        return unsupported();
    }

    @Override
    public EconomyResponse bankDeposit(final String name, final double amount) {
        return unsupported();
    }

    @Override
    public EconomyResponse isBankOwner(final String name, final String playerName) {
        return unsupported();
    }

    @Override
    public EconomyResponse isBankMember(final String name, final String playerName) {
        return unsupported();
    }

    @Override
    public List<String> getBanks() {
        return List.of();
    }

    @Override
    public boolean createPlayerAccount(final String playerName) {
        economy.balance(offline(playerName));
        return true;
    }

    @Override
    public boolean createPlayerAccount(final String playerName, final String worldName) {
        return createPlayerAccount(playerName);
    }

    // AbstractEconomy delegates these overloads to getName(). Unknown offline players may
    // have no name, and name-based lookup can select a different UUID after a rename.
    @Override public boolean hasAccount(final OfflinePlayer player) { return player != null; }
    @Override public boolean hasAccount(final OfflinePlayer player, final String world) { return hasAccount(player); }
    @Override public double getBalance(final OfflinePlayer player) { return economy.balance(player).doubleValue(); }
    @Override public double getBalance(final OfflinePlayer player, final String world) { return getBalance(player); }
    @Override public boolean has(final OfflinePlayer player, final double amount) {
        return validAmount(amount) && getBalance(player) >= amount;
    }
    @Override public boolean has(final OfflinePlayer player, final String world, final double amount) { return has(player, amount); }
    @Override public EconomyResponse withdrawPlayer(final OfflinePlayer player, final double amount) {
        return validAmount(amount) ? response(economy.withdraw(player, BigDecimal.valueOf(amount))) : invalidAmount();
    }
    @Override public EconomyResponse withdrawPlayer(final OfflinePlayer player, final String world, final double amount) {
        return withdrawPlayer(player, amount);
    }
    @Override public EconomyResponse depositPlayer(final OfflinePlayer player, final double amount) {
        return validAmount(amount) ? response(economy.deposit(player, BigDecimal.valueOf(amount))) : invalidAmount();
    }
    @Override public EconomyResponse depositPlayer(final OfflinePlayer player, final String world, final double amount) {
        return depositPlayer(player, amount);
    }
    @Override public boolean createPlayerAccount(final OfflinePlayer player) { economy.balance(player); return true; }
    @Override public boolean createPlayerAccount(final OfflinePlayer player, final String world) { return createPlayerAccount(player); }
    @Override public EconomyResponse createBank(final String name, final OfflinePlayer player) { return unsupported(); }
    @Override public EconomyResponse isBankOwner(final String name, final OfflinePlayer player) { return unsupported(); }
    @Override public EconomyResponse isBankMember(final String name, final OfflinePlayer player) { return unsupported(); }

    private static boolean validAmount(final double amount) {
        return Double.isFinite(amount) && amount >= 0 && amount < 1.0e30;
    }

    private static EconomyResponse invalidAmount() {
        return new EconomyResponse(0, 0, EconomyResponse.ResponseType.FAILURE, "Amount must be finite, non-negative and within the supported range");
    }

    private static EconomyResponse response(final EconomyService.Transaction transaction) {
        return new EconomyResponse(transaction.amount().doubleValue(), transaction.balance().doubleValue(),
                transaction.successful() ? EconomyResponse.ResponseType.SUCCESS
                        : EconomyResponse.ResponseType.FAILURE, transaction.error());
    }

    private static EconomyResponse unsupported() {
        return new EconomyResponse(0, 0, EconomyResponse.ResponseType.NOT_IMPLEMENTED,
                "EssentialsDX does not provide shared bank accounts");
    }

    private static OfflinePlayer offline(final String name) {
        return Bukkit.getOfflinePlayer(name);
    }
}
