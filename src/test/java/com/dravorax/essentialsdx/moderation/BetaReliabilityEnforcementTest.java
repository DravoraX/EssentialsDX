package com.dravorax.essentialsdx.moderation;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
class BetaReliabilityEnforcementTest {
    @Test void disablingModulePausesCachedEnforcementWithoutMutatingDurableRecords() {
        var configs=mock(ConfigurationManager.class);var file=new YamlConfiguration();when(configs.file(anyString())).thenReturn(file);
        var repository=mock(ModerationRepository.class);var id=UUID.randomUUID();
        when(repository.active(eq(id),anySet(),anyLong())).thenReturn(Optional.of(mock(PunishmentRecord.class)));
        var service=new PunishmentService(repository,configs,mock(PlatformScheduler.class),mock(MessageService.class));
        assertTrue(service.activeBan(id).isPresent());assertTrue(service.activeMute(id).isPresent());assertTrue(service.frozen(id));assertTrue(service.jailed(id));
        assertEquals("moderation.frozen",service.teleportRestriction(id));
        file.set("prevent-frozen-movement",false);assertEquals("moderation.jailed",service.teleportRestriction(id));
        file.set("prevent-jailed-teleports",false);assertNull(service.teleportRestriction(id));
        clearInvocations(repository);file.set("enabled",false);
        assertTrue(service.activeBan(id).isEmpty());assertTrue(service.activeMute(id).isEmpty());assertFalse(service.frozen(id));assertFalse(service.jailed(id));
        assertNull(service.teleportRestriction(id));
        verifyNoInteractions(repository);file.set("enabled",true);
        assertTrue(service.activeBan(id).isPresent());assertTrue(service.activeMute(id).isPresent());assertTrue(service.frozen(id));assertTrue(service.jailed(id));
    }
}
