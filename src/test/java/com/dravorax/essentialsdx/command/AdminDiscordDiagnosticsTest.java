package com.dravorax.essentialsdx.command;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.dravorax.essentialsdx.EssentialsDxPlugin;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.storage.LocationRepository;
import com.dravorax.essentialsdx.teleport.CooldownService;
import com.dravorax.essentialsdx.teleport.TeleportCoordinator;
import com.dravorax.essentialsdx.tpa.DefaultTpaService;
import java.util.Map;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.Test;

class AdminDiscordDiagnosticsTest {
    @Test void debugIncludesSafeBridgeSnapshotWithoutStartingDelivery() {
        final EssentialsDxPlugin plugin = mock(EssentialsDxPlugin.class);
        final MessageService messages = mock(MessageService.class);
        final CommandSender sender = mock(CommandSender.class);
        when(sender.hasPermission("essentialsdx.admin.performance")).thenReturn(true);
        when(plugin.discordDiagnostics()).thenReturn("Discord: queued=2, delivered=3, discarded=1, rate-limited=0");
        final AdminCommands commands = commands(plugin, messages);

        commands.execute(new CommandContext(sender, "edx", new String[] {"debug"}, messages));

        verify(plugin).discordDiagnostics();
        verify(messages).sendUnprefixed(sender, "admin.line", Map.of("label", "Outbound bridge",
                "value", "Discord: queued=2, delivered=3, discarded=1, rate-limited=0"));
        verify(messages).sendUnprefixed(sender, "admin.line", Map.of("label", "Storage model",
                "value", "YAML balances; local SQLite kits/moderation/speeds; cached YAML profiles/locations"));
        verify(messages).sendUnprefixed(sender, "admin.line", Map.of("label", "Kit database counters",
                "value", "Not instrumented; economy counters exclude the kit ledger"));
    }

    @Test void missingPerformancePermissionDoesNotReadBridgeDiagnostics() {
        final EssentialsDxPlugin plugin = mock(EssentialsDxPlugin.class);
        final MessageService messages = mock(MessageService.class);
        final CommandSender sender = mock(CommandSender.class);
        when(sender.hasPermission(anyString())).thenReturn(false);

        commands(plugin, messages).execute(new CommandContext(sender, "edx", new String[] {"debug"}, messages));

        verify(plugin, never()).discordDiagnostics();
        verify(messages).send(sender, "error.no-permission");
    }

    private static AdminCommands commands(final EssentialsDxPlugin plugin, final MessageService messages) {
        return new AdminCommands(plugin, null, null, mock(PlatformScheduler.class), null,
                mock(TeleportCoordinator.class), mock(DefaultTpaService.class), mock(CooldownService.class),
                mock(LocationRepository.class), messages, null, null, null, null);
    }
}
