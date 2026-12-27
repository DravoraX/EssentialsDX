package com.dravorax.essentialsdx.economy;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.bukkit.OfflinePlayer;

public interface EconomyService {
    BigDecimal balance(OfflinePlayer player);

    Transaction deposit(OfflinePlayer player, BigDecimal amount);

    Transaction withdraw(OfflinePlayer player, BigDecimal amount);

    Transaction transfer(OfflinePlayer from, OfflinePlayer to, BigDecimal amount);

    List<BalanceEntry> top(int limit);

    String format(BigDecimal amount);

    String providerName();

    /** SQL implementations require the caller to dispatch balance work away from region threads. */
    default boolean requiresAsyncStorage() { return false; }

    /** Ranking a local cache can be expensive even when individual balance reads are cheap. */
    default boolean requiresAsyncLeaderboard() { return requiresAsyncStorage(); }

    default Transaction set(OfflinePlayer player, BigDecimal amount) {
        BigDecimal current = balance(player);
        if (current.compareTo(amount) == 0) return Transaction.success(BigDecimal.ZERO, current);
        return current.compareTo(amount) > 0 ? withdraw(player, current.subtract(amount)) : deposit(player, amount.subtract(current));
    }

    record Transaction(boolean successful, BigDecimal amount, BigDecimal balance, String error) {
        public static Transaction failure(final BigDecimal amount, final BigDecimal balance, final String error) {
            return new Transaction(false, amount, balance, error);
        }

        public static Transaction success(final BigDecimal amount, final BigDecimal balance) {
            return new Transaction(true, amount, balance, "");
        }
    }

    record BalanceEntry(UUID playerId, String playerName, BigDecimal balance) {
        public static final java.util.Comparator<BalanceEntry> RANKING = java.util.Comparator
                .comparing(BalanceEntry::balance).reversed()
                .thenComparing(BalanceEntry::playerName, java.util.Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER))
                .thenComparing(entry -> entry.playerId().toString());
    }
}
