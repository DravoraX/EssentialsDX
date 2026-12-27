package com.dravorax.essentialsdx.economy;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Locale;
import org.bukkit.OfflinePlayer;

public final class BuiltInEconomyService implements EconomyService {
    private static final String CONFIG = "modules/economy/config.yml";
    private final EconomyRepository repository;
    private final ConfigurationManager configurations;

    public BuiltInEconomyService(final EconomyRepository repository, final ConfigurationManager configurations) {
        this.repository = repository;
        this.configurations = configurations;
    }

    @Override
    public BigDecimal balance(final OfflinePlayer player) {
        return repository.balance(player.getUniqueId(), name(player), startingBalance());
    }

    @Override
    public Transaction deposit(final OfflinePlayer player, final BigDecimal amount) {
        final BigDecimal normalized = normalize(amount);
        if (normalized.signum() <= 0) {
            return Transaction.failure(normalized, balance(player), "amount must be positive");
        }
        return repository.deposit(player.getUniqueId(), name(player), normalized, startingBalance(), maximumBalance());
    }

    @Override
    public Transaction withdraw(final OfflinePlayer player, final BigDecimal amount) {
        final BigDecimal normalized = normalize(amount);
        if (normalized.signum() <= 0) {
            return Transaction.failure(normalized, balance(player), "amount must be positive");
        }
        return repository.withdraw(player.getUniqueId(), name(player), normalized, startingBalance());
    }

    @Override
    public Transaction transfer(final OfflinePlayer from, final OfflinePlayer to, final BigDecimal amount) {
        final BigDecimal normalized = normalize(amount);
        if (from.getUniqueId().equals(to.getUniqueId())) {
            return Transaction.failure(normalized, balance(from), "cannot pay yourself");
        }
        if (normalized.signum() <= 0) {
            return Transaction.failure(normalized, balance(from), "amount must be positive");
        }
        return repository.transfer(from.getUniqueId(), name(from), to.getUniqueId(), name(to), normalized,
                startingBalance(), maximumBalance());
    }

    @Override
    public List<BalanceEntry> top(final int limit) {
        return repository.top(limit);
    }

    @Override public boolean requiresAsyncLeaderboard() { return true; }

    @Override
    public Transaction set(final OfflinePlayer player, final BigDecimal amount) {
        return repository.set(player.getUniqueId(), name(player), normalize(amount), startingBalance(), maximumBalance());
    }

    @Override
    public String format(final BigDecimal amount) {
        final int decimals = decimals();
        final BigDecimal normalized = MoneyAmounts.normalize(amount, decimals, RoundingMode.HALF_UP);
        return configurations.file(CONFIG).getString("symbol", "$") + normalized.toPlainString();
    }

    @Override
    public String providerName() {
        return "EssentialsDX Built-in";
    }

    private BigDecimal normalize(final BigDecimal amount) {
        if (amount == null) {
            return BigDecimal.ZERO.setScale(decimals(), RoundingMode.HALF_UP);
        }
        return MoneyAmounts.normalize(amount, decimals(), RoundingMode.HALF_UP);
    }

    private BigDecimal startingBalance() {
        return decimal("starting-balance", "0").max(BigDecimal.ZERO);
    }

    private BigDecimal maximumBalance() {
        return decimal("maximum-balance", "1000000000000").max(BigDecimal.ONE);
    }

    private BigDecimal decimal(final String key, final String fallback) {
        try {
            return new BigDecimal(configurations.file(CONFIG).getString(key, fallback));
        } catch (final NumberFormatException exception) {
            return new BigDecimal(fallback);
        }
    }

    private int decimals() {
        return Math.max(0, Math.min(8, configurations.file(CONFIG).getInt("decimal-places", 2)));
    }

    private static String name(final OfflinePlayer player) {
        return player.getName() == null ? player.getUniqueId().toString() : player.getName();
    }
}
