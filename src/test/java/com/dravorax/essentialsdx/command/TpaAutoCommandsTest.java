package com.dravorax.essentialsdx.command;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.dravorax.essentialsdx.api.service.TpaService;
import com.dravorax.essentialsdx.api.service.TpaService.Direction;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.menu.MenuController;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.region.RegionProviderRegistry;
import com.dravorax.essentialsdx.teleport.TeleportCoordinator;
import com.dravorax.essentialsdx.user.UserStateService;
import java.util.*;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class TpaAutoCommandsTest {
    private static final class Fixture {
        final TpaService service = mock(TpaService.class);
        final PlatformScheduler scheduler = mock(PlatformScheduler.class);
        final MessageService messages = mock(MessageService.class);
        final UserStateService users = new UserStateService();
        final Player sender = player("Sender"), target = player("Target");
        final YamlConfiguration config = new YamlConfiguration();
        final ArrayDeque<Runnable> recipientTasks = new ArrayDeque<>();
        final TpaService.PendingRequest reviewed = new TpaService.PendingRequest(UUID.randomUUID(),
                sender.getUniqueId(), "Sender", target.getUniqueId(), "Target", Direction.TO_TARGET, Long.MAX_VALUE);
        final TpaCommands commands;
        Fixture() {
            var configurations = mock(ConfigurationManager.class);
            when(configurations.file("modules/teleport/config.yml")).thenReturn(config);
            when(service.request(any(), any(), any())).thenReturn(TpaService.RequestResult.CREATED);
            when(service.pendingFor(target.getUniqueId())).thenReturn(List.of(reviewed));
            when(sender.canSee(target)).thenReturn(true);
            doAnswer(call -> { recipientTasks.add(call.getArgument(1)); return null; })
                    .when(scheduler).runEntity(eq(target), any(), any());
            commands = new TpaCommands(service, mock(TeleportCoordinator.class), mock(RegionProviderRegistry.class),
                    scheduler, messages, mock(MenuController.class), configurations, users);
        }
        static Player player(String name) {
            var player = mock(Player.class);
            when(player.getUniqueId()).thenReturn(UUID.randomUUID()); when(player.getName()).thenReturn(name);
            when(player.isOnline()).thenReturn(true); when(player.hasPermission(anyString())).thenReturn(true);
            return player;
        }
        void toggle(String... arguments) { commands.automatic(new CommandContext(target, "tpaauto", arguments, messages)); }
        void request(boolean here) {
            try (var bukkit = mockStatic(Bukkit.class)) {
                bukkit.when(() -> Bukkit.getPlayerExact("Target")).thenReturn(target);
                var context = new CommandContext(sender, here ? "tpahere" : "tpa", new String[]{"Target"}, messages);
                if (here) commands.requestHere(context); else commands.requestTo(context);
            }
        }
    }

    @Test void consentDefaultsOffSupportsExplicitModesAndResetsOnDisconnect() {
        var f = new Fixture(); assertFalse(f.users.automaticTpa(f.target.getUniqueId()));
        f.toggle("status"); assertFalse(f.users.automaticTpa(f.target.getUniqueId()));
        f.toggle("ON"); assertTrue(f.users.automaticTpa(f.target.getUniqueId()));
        f.toggle("status"); assertTrue(f.users.automaticTpa(f.target.getUniqueId()));
        f.toggle(); assertFalse(f.users.automaticTpa(f.target.getUniqueId()));
        f.toggle("on"); f.toggle("off"); assertFalse(f.users.automaticTpa(f.target.getUniqueId()));
        f.toggle("on"); f.users.removeEphemeral(f.target.getUniqueId()); assertFalse(f.users.automaticTpa(f.target.getUniqueId()));
    }

    @Test void bothPermissionsRequiredAndBadArgumentsDoNotChangeConsent() {
        for (String node : List.of("essentialsdx.command.tpa", "essentialsdx.command.tpaauto")) {
            var f = new Fixture(); when(f.target.hasPermission(node)).thenReturn(false);
            f.toggle("on"); assertFalse(f.users.automaticTpa(f.target.getUniqueId()));
            verify(f.messages).send(f.target, "error.no-permission");
        }
        var f = new Fixture(); f.toggle("yes"); f.toggle("on", "unexpected");
        assertFalse(f.users.automaticTpa(f.target.getUniqueId()));
    }

    @Test void automaticAcceptanceRunsOnRecipientAndUsesOnlyTheCapturedRequest() {
        var f = new Fixture(); f.toggle("on"); clearInvocations(f.target); f.request(false);
        verify(f.target, never()).hasPermission(anyString());
        verify(f.service, never()).acceptReviewed(any(), any());
        f.recipientTasks.remove().run();
        verify(f.service).acceptReviewed(f.target, f.reviewed);
        verify(f.service, never()).accept(any(), any());
    }

    @Test void hereDirectionAlwaysRemainsManual() {
        var f = new Fixture(); f.toggle("on"); f.request(true); f.recipientTasks.remove().run();
        verify(f.service, never()).acceptReviewed(any(), any());
        verify(f.messages).send(eq(f.target), eq("tpa.received"), anyMap());
    }

    @Test void recipientPermissionAndConsentChangesAreRecheckedAfterScheduling() {
        for (String change : List.of("permission", "base-permission", "consent", "command", "accept-command", "module")) {
            var f = new Fixture(); f.toggle("on"); f.request(false);
            switch (change) {
                case "permission" -> when(f.target.hasPermission("essentialsdx.command.tpaauto")).thenReturn(false);
                case "base-permission" -> when(f.target.hasPermission("essentialsdx.command.tpa")).thenReturn(false);
                case "consent" -> f.toggle("off");
                case "command" -> f.config.set("commands.tpaauto", false);
                case "accept-command" -> f.config.set("commands.tpaccept", false);
                case "module" -> f.config.set("enabled", false);
            }
            f.recipientTasks.remove().run(); verify(f.service, never()).acceptReviewed(any(), any());
        }
    }

    @Test void requestRateLimitCannotBeBypassedByAutomaticConsent() {
        var f = new Fixture(); f.toggle("on");
        when(f.service.request(any(), any(), any())).thenReturn(TpaService.RequestResult.RATE_LIMITED);
        f.request(false); assertTrue(f.recipientTasks.isEmpty());
        verify(f.messages).send(f.sender, "antiabuse.tpa-rate");
        verify(f.service, never()).acceptReviewed(any(), any());
    }

    @Test void defaultOffLeavesRequestForManualAcceptance() {
        var f = new Fixture(); f.request(false); f.recipientTasks.remove().run();
        verify(f.service, never()).acceptReviewed(any(), any());
        verify(f.messages).send(eq(f.target), eq("tpa.received"), anyMap());
    }
}
