package com.dravorax.essentialsdx.integration.vault;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.math.BigDecimal;
import java.util.UUID;
import java.util.logging.Logger;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.OfflinePlayer;
import org.junit.jupiter.api.Test;

@SuppressWarnings("deprecation")
class VaultBackedEconomyServiceTest {
    @Test void failedRefundIsReportedAndAudited() {
        var economy = mock(Economy.class); var logger = mock(Logger.class);
        var sender = player();
        var recipient = player();
        when(economy.withdrawPlayer(sender, 10)).thenReturn(result(true, 90));
        when(economy.depositPlayer(recipient, 10)).thenReturn(result(false, 0));
        when(economy.depositPlayer(sender, 10)).thenReturn(result(false, 90));
        var service = new VaultBackedEconomyService(economy, logger);
        var transaction = service.transfer(sender, recipient, BigDecimal.TEN);
        assertFalse(transaction.successful()); assertTrue(transaction.error().contains("refund failed"));
        verify(logger).severe(contains(sender.getUniqueId().toString()));
        verify(economy, times(1)).depositPlayer(sender, 10);
    }

    @Test void unknownRecipientCommitIsNeverAutomaticallyRefunded() {
        var economy = mock(Economy.class); var logger = mock(Logger.class);
        var sender = player();
        var recipient = player();
        when(economy.withdrawPlayer(sender, 10)).thenReturn(result(true, 90));
        when(economy.depositPlayer(recipient, 10)).thenThrow(new IllegalStateException("private JDBC password"));
        var transaction = new VaultBackedEconomyService(economy, logger).transfer(sender, recipient, BigDecimal.TEN);
        assertFalse(transaction.successful()); assertTrue(transaction.error().contains("unknown"));
        verify(economy, never()).depositPlayer(sender, 10);
        verify(logger).severe(argThat((String message) -> message.contains("recipient credit") && !message.contains("password")));
    }

    private static OfflinePlayer player() { var player = mock(OfflinePlayer.class); when(player.getUniqueId()).thenReturn(UUID.randomUUID()); return player; }
    private static EconomyResponse result(boolean success, double balance) {
        return new EconomyResponse(10, balance, success ? EconomyResponse.ResponseType.SUCCESS : EconomyResponse.ResponseType.FAILURE, "rejected");
    }
}
