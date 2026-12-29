package com.dravorax.essentialsdx.economy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import java.math.BigDecimal;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SellServiceTest {
    private final EconomyService economy = mock(EconomyService.class);
    private final ConfigurationManager configurations = mock(ConfigurationManager.class);
    private final Player player = mock(Player.class);
    private SellService selling;
    private YamlConfiguration worth;

    @BeforeEach
    void setUp() {
        final YamlConfiguration config = new YamlConfiguration();
        config.set("selling.enabled", true);
        config.set("selling.price-source", "ESSENTIALSDX");
        config.set("selling.protect-custom-items", true);
        final YamlConfiguration prices = new YamlConfiguration();
        prices.set("enabled", true);
        prices.set("prices.DIAMOND", "12.50");
        when(configurations.file("modules/economy/config.yml")).thenReturn(config);
        when(configurations.file("modules/economy/sell-prices.yml")).thenReturn(prices);
        worth = new YamlConfiguration();
        when(configurations.sellPricing()).thenAnswer(call -> SellPricing.load(config, prices, worth));
        selling = new SellService(economy, configurations);
    }

    @Test
    void depositsBeforeRemovingPricedItems() {
        final ItemStack diamonds = stack(Material.DIAMOND, 4);
        when(economy.deposit(any(), any())).thenAnswer(invocation -> {
            verify(diamonds, never()).setAmount(any(Integer.class));
            assertEquals(new BigDecimal("50.00"), invocation.getArgument(1));
            return EconomyService.Transaction.success(new BigDecimal("50.00"), new BigDecimal("125.00"));
        });

        final SellService.Sale sale = selling.sell(player, List.of(diamonds));

        assertTrue(sale.successful());
        assertEquals(4, sale.items());
        verify(diamonds).setAmount(0);
    }

    @Test
    void providerFailureNeverConsumesItems() {
        final ItemStack diamonds = stack(Material.DIAMOND, 2);
        when(economy.deposit(any(), any())).thenReturn(EconomyService.Transaction.failure(
                new BigDecimal("25.00"), BigDecimal.ZERO, "provider offline"));

        final SellService.Sale sale = selling.sell(player, List.of(diamonds));

        assertFalse(sale.successful());
        assertEquals("provider offline", sale.error());
        verify(diamonds, never()).setAmount(any(Integer.class));
    }

    @Test
    void unlistedMaterialsHaveNoValue() {
        final SellService.Quote quote = selling.quote(List.of(stack(Material.DIRT, 64)));
        assertEquals(0, quote.items());
        assertEquals(BigDecimal.ZERO, quote.total());
    }

    @Test void subPrecisionQuoteCannotConsumeItems() {
        configurations.file("modules/economy/sell-prices.yml").set("prices.DIAMOND", "0.001");
        final ItemStack item = stack(Material.DIAMOND, 1);
        assertTrue(selling.sell(player, List.of(item)).hasNoItems());
        verify(item, never()).setAmount(any(Integer.class));
        verify(economy, never()).deposit(any(), any());
    }

    @Test void providerNeverReceivesAQuoteWhenTheMenuIsInvalidatedDuringPriceRead() {
        var active = new java.util.concurrent.atomic.AtomicBoolean(true);
        final ItemStack diamonds = stack(Material.DIAMOND, 4);
        when(player.hasPermission("essentialsdx.command.sell")).thenReturn(true);
        when(diamonds.getAmount()).thenAnswer(call -> {
            active.set(false);
            return 4;
        });
        var results = new java.util.ArrayList<SellService.Sale>();
        selling.sellAsync(player, () -> List.of(diamonds), "essentialsdx.command.sell",
                active::get, () -> { }, results::add);
        assertFalse(results.getFirst().successful());
        verify(economy, never()).deposit(any(), any());
        verify(diamonds, never()).setAmount(any(Integer.class));
    }

    @Test
    void worthUsesTheSameConfiguredUnitPricesAndStackTotalAsSelling() {
        worth.set("prices.DIAMOND_PICKAXE", "30.00");
        worth.set("prices.DIRT", "30.00");
        worth.set("prices.DIAMOND", "0");
        final SellPricing snapshot = selling.worthPricing().orElseThrow();

        assertEquals(new BigDecimal("30.00"), snapshot.stackValue("minecraft:diamond_pickaxe", 1));
        assertEquals(new BigDecimal("60.00"), snapshot.stackValue("DIRT", 2));
        assertEquals("$60.00", snapshot.format(snapshot.stackValue("DIRT", 2)));
        final var dirt = stack(Material.DIRT, 2);
        final var dirtValue = snapshot.stackValue("DIRT", 2);
        assertEquals(dirtValue, selling.quote(List.of(dirt)).total());
        when(economy.deposit(player, dirtValue)).thenReturn(EconomyService.Transaction.success(dirtValue, dirtValue));
        assertEquals(dirtValue, selling.sell(player, List.of(dirt)).total());
        verify(dirt).setAmount(0);
        assertEquals(snapshot.stackValue("minecraft:diamond_pickaxe", 1),
                selling.quote(List.of(stack(Material.DIAMOND_PICKAXE, 1))).total());
        assertEquals(BigDecimal.ZERO, selling.price(stack(Material.DIAMOND, 3)));
    }

    @Test
    void worthRoundsTheStackAtTheSamePrecisionAsASale() {
        worth.set("prices.DIRT", "0.015");
        final SellPricing snapshot = selling.worthPricing().orElseThrow();
        assertEquals(new BigDecimal("0.01"), snapshot.stackValue("DIRT", 1));
        assertEquals(new BigDecimal("0.03"), snapshot.stackValue("DIRT", 2));
        assertEquals(snapshot.stackValue("DIRT", 2), selling.quote(List.of(stack(Material.DIRT, 2))).total());
    }

    @Test
    void disablingWorthLeavesConfiguredEssentialsDxSalesAvailable() {
        worth.set("prices.DIRT", "30");
        worth.set("enabled", false);
        assertTrue(selling.worthPricing().isEmpty());
        assertTrue(selling.enabled());
        assertEquals(new BigDecimal("30.00"), selling.quote(List.of(stack(Material.DIRT, 1))).total());
    }

    @Test
    void worthStillDisplaysConfiguredPricesWithEssentialsDxSellingOff() {
        worth.set("prices.DIRT", "30");
        final var config = configurations.file(SellPricing.ECONOMY_FILE);
        config.set("selling.enabled", false);
        assertFalse(selling.enabled());
        final var dirt = stack(Material.DIRT, 2);
        assertFalse(selling.sell(player, List.of(dirt)).successful());
        verify(economy, never()).deposit(any(), any());
        verify(dirt, never()).setAmount(any(Integer.class));

        config.set("selling.price-source", "DISABLED");
        config.set("enabled", false);
        config.set("commands.sell", false);
        config.set("commands.sellall", false);
        configurations.file(SellPricing.SELL_PRICES_FILE).set("enabled", false);

        final SellPricing snapshot = selling.worthPricing().orElseThrow();
        assertEquals("$60.00", snapshot.format(snapshot.stackValue("DIRT", 2)));
        assertEquals("$25.00", snapshot.format(snapshot.stackValue("DIAMOND", 2)));
    }

    @Test
    void regionalWorthDoesNotRequireSharedSales() {
        worth.set("prices.DIRT", "30");
        final var regional = new SellService(economy, configurations, () -> false);
        assertFalse(regional.enabled());
        assertEquals(new BigDecimal("60.00"), regional.worthPricing().orElseThrow().stackValue("DIRT", 2));
    }

    private static ItemStack stack(final Material material, final int amount) {
        final ItemStack stack = mock(ItemStack.class);
        when(stack.getType()).thenReturn(material);
        when(stack.getAmount()).thenReturn(amount);
        when(stack.hasItemMeta()).thenReturn(false);
        return stack;
    }
}
