package com.dravorax.essentialsdx.integration.vault;

import com.dravorax.essentialsdx.economy.EconomyService;
import com.dravorax.essentialsdx.economy.MoneyAmounts;
import java.math.BigDecimal;
import java.util.List;
import java.util.logging.Logger;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.OfflinePlayer;

@SuppressWarnings("deprecation") // Compatibility adapter for Vault and VaultUnlocked classic providers.
final class VaultBackedEconomyService implements EconomyService {
    private final Economy economy;
    private final Logger logger;

    VaultBackedEconomyService(final Economy economy, final Logger logger) {
        this.economy = economy;
        this.logger = logger;
    }

    @Override
    public BigDecimal balance(final OfflinePlayer player) {
        return BigDecimal.valueOf(economy.getBalance(player));
    }

    @Override
    public Transaction deposit(final OfflinePlayer player, final BigDecimal amount) {
        MoneyAmounts.requireNonNegative(amount);
        return transaction(economy.depositPlayer(player, amount.doubleValue()));
    }

    @Override
    public Transaction withdraw(final OfflinePlayer player, final BigDecimal amount) {
        MoneyAmounts.requireNonNegative(amount);
        return transaction(economy.withdrawPlayer(player, amount.doubleValue()));
    }

    @Override
    public Transaction transfer(final OfflinePlayer from, final OfflinePlayer to, final BigDecimal amount) {
        MoneyAmounts.requireNonNegative(amount);
        if (from.getUniqueId().equals(to.getUniqueId())) {
            return Transaction.failure(amount, balance(from), "cannot pay yourself");
        }
        final EconomyResponse withdrawal = economy.withdrawPlayer(from, amount.doubleValue());
        if (!withdrawal.transactionSuccess()) {
            return transaction(withdrawal);
        }
        final EconomyResponse deposit;
        try { deposit = economy.depositPlayer(to, amount.doubleValue()); }
        catch (RuntimeException failure) {
            // An exception does not prove that the provider failed before its commit. Refunding
            // automatically could create money after an uncertain successful recipient credit.
            auditUncertain(from, to, amount, "recipient credit threw " + failure.getClass().getSimpleName());
            return Transaction.failure(amount, BigDecimal.valueOf(withdrawal.balance),
                    "recipient credit outcome is unknown; staff must review the external economy log before retrying");
        }
        if (deposit.transactionSuccess()) {
            return Transaction.success(amount, BigDecimal.valueOf(withdrawal.balance));
        }
        final EconomyResponse refund;
        try { refund = economy.depositPlayer(from, amount.doubleValue()); }
        catch (RuntimeException failure) {
            auditUncertain(from, to, amount, "compensating refund threw " + failure.getClass().getSimpleName());
            return Transaction.failure(amount, BigDecimal.valueOf(withdrawal.balance),
                    "recipient deposit failed and refund outcome is unknown; staff review is required");
        }
        if (!refund.transactionSuccess()) {
            auditUncertain(from, to, amount, "compensating refund was rejected");
            return Transaction.failure(amount, BigDecimal.valueOf(refund.balance),
                    "recipient deposit and compensating refund failed; staff review is required");
        }
        return Transaction.failure(amount, BigDecimal.valueOf(refund.balance),
                deposit.errorMessage == null ? "recipient deposit failed; sender refunded" : deposit.errorMessage);
    }

    @Override
    public List<BalanceEntry> top(final int limit) {
        // Vault intentionally has no safe account-enumeration API. Scanning every
        // offline player would be unbounded on large networks, so this degrades safely.
        return List.of();
    }

    @Override
    public String format(final BigDecimal amount) {
        MoneyAmounts.requireStored(amount);
        return economy.format(amount.doubleValue());
    }

    @Override
    public String providerName() {
        return economy.getName();
    }

    private void auditUncertain(final OfflinePlayer from, final OfflinePlayer to, final BigDecimal amount, final String reason) {
        // Never include provider exception messages: a provider may embed its database credentials.
        logger.severe("External economy payment requires manual review: source=" + from.getUniqueId()
                + ", target=" + to.getUniqueId() + ", amount=" + amount.toPlainString() + "; " + reason
                + ". Do not retry automatically.");
    }

    private static Transaction transaction(final EconomyResponse response) {
        final BigDecimal amount = BigDecimal.valueOf(response.amount);
        final BigDecimal balance = BigDecimal.valueOf(response.balance);
        return response.transactionSuccess() ? Transaction.success(amount, balance)
                : Transaction.failure(amount, balance,
                response.errorMessage == null ? "economy provider rejected the transaction" : response.errorMessage);
    }
}
