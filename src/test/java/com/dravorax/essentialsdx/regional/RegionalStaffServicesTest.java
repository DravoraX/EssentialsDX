package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.user.UserStateService;
import java.util.Optional;
import java.util.UUID;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

class RegionalStaffServicesTest {
    @Test
    void requiresBothTheSdkAuthorityAndTheLocalWorkerSession() {
        var owner = mock(RegionalPreferences.class);
        var users = new UserStateService();
        UUID id = UUID.randomUUID();
        var lease = new FencedPlayerWrite(UUID.randomUUID(), "eu-1", "eu", 1, 0);
        when(owner.authority(id)).thenReturn(Optional.of(lease));

        try (var services = new RegionalStaffServices(mock(Plugin.class), users, mock(ConfigurationManager.class),
                mock(PlatformScheduler.class), mock(MessageService.class), owner)) {
            assertNull(services.authority(id));
            users.beginSession(id);
            Object before = services.authority(id);
            assertNotNull(before);
            assertEquals(before, services.authority(id));
            when(owner.authority(id)).thenReturn(Optional.empty());
            assertNull(services.authority(id));

            users.removeEphemeral(id);
            users.beginSession(id);
            when(owner.authority(id)).thenReturn(Optional.of(lease));
            assertNotEquals(before, services.authority(id), "Rollback can restore the original SDK lease");

            services.close();
            assertNull(services.authority(id));
        }
    }
}
