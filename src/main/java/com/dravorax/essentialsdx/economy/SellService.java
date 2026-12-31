package com.dravorax.essentialsdx.economy;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/** Prices and commits item sales independently from the selected balance provider. */
public final class SellService implements org.bukkit.event.Listener {
    private static final String CONFIG = SellPricing.ECONOMY_FILE;
    private final EconomyService economy;
    private final ConfigurationManager configurations;
    private final java.util.function.BooleanSupplier available;
    private SqlSaleCoordinator sqlSales;

    @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.MONITOR)
    public void onJoin(org.bukkit.event.player.PlayerJoinEvent event) {
        if (sqlSales != null) sqlSales.reconcile(event.getPlayer());
    }

    public SellService(final EconomyService economy, final ConfigurationManager configurations) {
        this(economy, configurations, () -> true);
    }

    public SellService(EconomyService economy, ConfigurationManager configurations,
                       java.util.function.BooleanSupplier available) {
        this.economy = economy;
        this.configurations = configurations;
        this.available = java.util.Objects.requireNonNull(available);
    }

    public void enableSqlSales(com.dravorax.essentialsdx.platform.PlatformScheduler scheduler,
                               com.dravorax.essentialsdx.storage.PlayerDataCheckpoint checkpoint) {
        if (economy instanceof SqlEconomyService sql) sqlSales = new SqlSaleCoordinator(sql, this, scheduler, checkpoint);
    }

    public SqlSaleCoordinator enableRegionalSales(SqlSaleCoordinator.Backend backend,
                                                   com.dravorax.essentialsdx.platform.PlatformScheduler scheduler,
                                                   com.dravorax.essentialsdx.storage.PlayerDataCheckpoint checkpoint) {
        sqlSales = new SqlSaleCoordinator(backend, this, scheduler, checkpoint);
        return sqlSales;
    }

    public void sellAsync(Player player, java.util.function.Supplier<List<ItemStack>> items, String permission,
                          java.util.function.BooleanSupplier sessionActive, Runnable beforeCheckpoint,
                          java.util.function.Consumer<Sale> complete) {
        final java.util.function.BooleanSupplier enabled = () -> enabled()
                && configurations.file(CONFIG).getBoolean("enabled", true)
                && configurations.file(CONFIG).getBoolean("commands." + permission.substring(permission.lastIndexOf('.') + 1), true)
                && sessionActive.getAsBoolean();
        if (!player.hasPermission(permission) || !enabled.getAsBoolean()) {
            complete.accept(Sale.failure("Permission or selling configuration changed.")); return;
        }
        if (sqlSales != null) sqlSales.sell(player, items, permission, enabled, beforeCheckpoint, complete);
        else complete.accept(sell(player, items.get(), () -> player.hasPermission(permission) && enabled.getAsBoolean()));
    }

    public boolean busy(java.util.UUID player) { return sqlSales != null && sqlSales.busy(player); }

    public boolean enabled() {
        return available.getAsBoolean() && pricePolicy().sellingEnabled();
    }

    /** A packet callback can read prices without touching Bukkit or mutable configuration state. */
    public Optional<SellPricing> worthPricing() {
        final SellPricing prices = pricePolicy();
        return prices.worthEnabled() ? Optional.of(prices) : Optional.empty();
    }

    SellPricing pricePolicy() {
        return configurations.sellPricing();
    }

    public Quote quote(final Collection<ItemStack> stacks) {
        return quote(stacks, pricePolicy());
    }

    Quote quote(final Collection<ItemStack> stacks, final SellPricing prices) {
        BigDecimal total = BigDecimal.ZERO;
        int items = 0;
        int stacksCount = 0;
        for (final ItemStack stack : stacks) {
            final BigDecimal unitPrice = price(stack, prices);
            if (unitPrice.signum() <= 0) {
                continue;
            }
            total = total.add(unitPrice.multiply(BigDecimal.valueOf(stack.getAmount())));
            items += stack.getAmount();
            stacksCount++;
        }
        // Never remove items for an amount that rounds to zero at the configured precision.
        return new Quote(items, stacksCount, prices.round(total));
    }

    /** Deposits first, then removes exactly the priced stacks so failures cannot eat items. */
    public Sale sell(final Player player, final Collection<ItemStack> stacks) {
        return sell(player, stacks, this::enabled);
    }

    private Sale sell(final Player player, final Collection<ItemStack> stacks,
                      final java.util.function.BooleanSupplier authorized) {
        if (economy.requiresAsyncStorage()) return Sale.failure("SQL sales must use the asynchronous sale coordinator.");
        final SellPricing prices = pricePolicy();
        if (!prices.sellingEnabled() || !available.getAsBoolean()) {
            return Sale.failure("Selling is disabled or no EssentialsDX price source is selected.");
        }
        final List<ItemStack> sellable = new ArrayList<>();
        for (final ItemStack stack : stacks) {
            if (price(stack, prices).signum() > 0) {
                sellable.add(stack);
            }
        }
        final Quote quote = quote(sellable, prices);
        // Price reads may cross a reload. Recheck the reviewed window only when
        // no later settings read can change the amount that will be credited.
        if (!authorized.getAsBoolean() || !prices.equals(pricePolicy())) {
            return Sale.failure("Permission or selling configuration changed. No items sold.");
        }
        if (quote.total().signum() <= 0) {
            return Sale.noItems();
        }
        final EconomyService.Transaction transaction = economy.deposit(player, quote.total());
        if (!transaction.successful()) {
            return Sale.failure(transaction.error());
        }
        sellable.forEach(stack -> stack.setAmount(0));
        return new Sale(true, quote.items(), quote.stacks(), quote.total(), transaction.balance(), "");
    }

    public BigDecimal price(final ItemStack stack) {
        return price(stack, pricePolicy());
    }

    BigDecimal price(final ItemStack stack, final SellPricing prices) {
        if (stack == null || stack.getType() == Material.AIR || stack.getAmount() <= 0 || prices.protects(stack)) {
            return BigDecimal.ZERO;
        }
        return prices.unitPrice(stack.getType().name());
    }

    public String format(final BigDecimal value) {
        return economy.format(value);
    }

    public record Quote(int items, int stacks, BigDecimal total) { }

    public record Sale(boolean successful, int items, int stacks, BigDecimal total,
                       BigDecimal balance, String error) {
        public static Sale noItems() {
            return new Sale(false, 0, 0, BigDecimal.ZERO, BigDecimal.ZERO, "");
        }

        public static Sale failure(final String error) {
            return new Sale(false, 0, 0, BigDecimal.ZERO, BigDecimal.ZERO, error == null ? "" : error);
        }

        public boolean hasNoItems() {
            return !successful && error.isBlank();
        }
    }
}
