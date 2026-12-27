package com.dravorax.essentialsdx.integration.vault;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.economy.EconomyService;
import java.math.BigDecimal;
import java.util.UUID;
import org.bukkit.OfflinePlayer;
import org.junit.jupiter.api.Test;

class EssentialsDxVaultProviderTest {
    @Test void offlinePlayerOverloadsKeepTheOriginalUuidEvenWhenNameIsUnknown() {
        var service = mock(EconomyService.class);
        var player = mock(OfflinePlayer.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.getName()).thenReturn(null);
        when(service.balance(player)).thenReturn(BigDecimal.TEN);
        when(service.deposit(eq(player), any())).thenReturn(EconomyService.Transaction.success(BigDecimal.ONE, BigDecimal.TEN));
        when(service.withdraw(eq(player), any())).thenReturn(EconomyService.Transaction.success(BigDecimal.ONE, BigDecimal.TEN));
        var bridge = new EssentialsDxVaultProvider(service, mock(ConfigurationManager.class));
        assertTrue(bridge.hasAccount(player)); assertTrue(bridge.hasAccount(player, "world"));
        assertEquals(10, bridge.getBalance(player)); assertEquals(10, bridge.getBalance(player, "world"));
        assertTrue(bridge.has(player, 1)); assertTrue(bridge.has(player, "world", 1));
        assertTrue(bridge.createPlayerAccount(player)); assertTrue(bridge.createPlayerAccount(player, "world"));
        assertTrue(bridge.depositPlayer(player, 1).transactionSuccess());
        assertTrue(bridge.depositPlayer(player, "world", 1).transactionSuccess());
        assertTrue(bridge.withdrawPlayer(player, 1).transactionSuccess());
        assertTrue(bridge.withdrawPlayer(player, "world", 1).transactionSuccess());
        verify(player, never()).getName();
        verify(service, times(2)).deposit(eq(player), any());
        verify(service, times(2)).withdraw(eq(player), any());
    }

    @Test void nonFiniteAndNegativeAmountsNeverReachTheEconomy() {
        var service = mock(EconomyService.class);
        var player = mock(OfflinePlayer.class);
        var bridge = new EssentialsDxVaultProvider(service, mock(ConfigurationManager.class));
        for (double amount : new double[] {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, -1, Double.MAX_VALUE}) {
            assertFalse(bridge.depositPlayer(player, amount).transactionSuccess());
            assertFalse(bridge.withdrawPlayer(player, amount).transactionSuccess());
            assertFalse(bridge.has(player, amount));
            assertFalse(bridge.depositPlayer("Player", amount).transactionSuccess());
            assertFalse(bridge.withdrawPlayer("Player", amount).transactionSuccess());
        }
        verifyNoInteractions(service);
    }
}
