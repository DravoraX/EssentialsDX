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

    private static ItemStack stack(final Material material, final int amount) {
        final ItemStack stack = mock(ItemStack.class);
        when(stack.getType()).thenReturn(material);
        when(stack.getAmount()).thenReturn(amount);
        when(stack.hasItemMeta()).thenReturn(false);
        return stack;
    }
}
