package com.dravorax.essentialsdx.menu;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.moderation.*;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class HistoryMenuControllerTest {
    @Test void archivedViewRequiresItsOwnPermissionBeforeInventoryCreation() {
        var configs = mock(ConfigurationManager.class);
        when(configs.file(anyString())).thenReturn(new YamlConfiguration());
        var messages = mock(MessageService.class);
        var player = mock(org.bukkit.entity.Player.class);
        when(player.hasPermission("essentialsdx.command.history")).thenReturn(true);
        var controller = new HistoryMenuController(configs, messages, mock(PunishmentService.class), mock(PlatformScheduler.class));
        controller.open(player, mock(org.bukkit.OfflinePlayer.class), false, true);
        verify(messages).send(player, "error.no-permission");
        verify(player, never()).openInventory(any(org.bukkit.inventory.Inventory.class));
    }
    @Test void archiveMetadataIsRenderedAsValuesWithoutParsingUserMarkup() {
        var configs = mock(ConfigurationManager.class);
        when(configs.file(anyString())).thenReturn(new YamlConfiguration());
        var messages = mock(MessageService.class);
        when(messages.menuLegacy(anyString(), anyMap())).thenReturn("rendered");
        var service = mock(PunishmentService.class);
        var record = new PunishmentRecord(UUID.randomUUID(), UUID.randomUUID(), "Player", UUID.randomUUID(), "Staff",
                PunishmentType.WARN, "Reason", 0, 1, 0, "", "", false, 0, "");
        var archive = new HistoryArchive(record.id(), UUID.randomUUID(), record.playerId(), record.staffId(), "Staff", "<red>literal</red>", 10);
        when(service.archiveInfo(record.id())).thenReturn(Optional.of(archive));
        var controller = new HistoryMenuController(configs, messages, service, mock(PlatformScheduler.class));
        assertEquals(4, controller.recordLore(record, Map.of()).size());
        verify(messages).menuLegacy(eq("<muted>Reason: <reason></muted>"), argThat(values -> values.get("reason").equals("<red>literal</red>")));
    }
    @Test void revokedRecordLoreSerializesExactlyOnce() {
        var configs = mock(ConfigurationManager.class);
        var config = new YamlConfiguration(); config.set("record-lore", List.of("<gray><reason></gray>"));
        when(configs.file(anyString())).thenReturn(config);
        var messages = mock(MessageService.class);
        when(messages.menuLegacy(anyString(), anyMap())).thenAnswer(call -> {
            String template = call.getArgument(0);
            assertFalse(template.contains("§"), "Serialized legacy text must never be parsed as MiniMessage");
            return "§r" + template;
        });
        var record = new PunishmentRecord(UUID.randomUUID(), UUID.randomUUID(), "Player", UUID.randomUUID(), "Staff",
                PunishmentType.TEMP_MUTE, "Reason", 30_000, 10_000, 40_000, "", "case notes", true, 0, "")
                .revoked("Admin", 20_000);
        var controller = new HistoryMenuController(configs, messages, mock(PunishmentService.class), mock(PlatformScheduler.class));
        var lines = controller.recordLore(record, Map.of("reason", "<click:run_command:'/op bad'>literal evidence</click>"));
        assertEquals(4, lines.size());
        verify(messages, times(4)).menuLegacy(anyString(), anyMap());
    }
}
