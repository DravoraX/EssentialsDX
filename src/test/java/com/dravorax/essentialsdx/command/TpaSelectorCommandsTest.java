package com.dravorax.essentialsdx.command;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.dravorax.essentialsdx.api.service.TpaService;
import com.dravorax.essentialsdx.api.service.TpaService.Direction;
import com.dravorax.essentialsdx.api.service.TpaService.PendingRequest;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.menu.MenuController;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.region.RegionProviderRegistry;
import com.dravorax.essentialsdx.teleport.TeleportCoordinator;
import java.util.*;
import java.util.function.Consumer;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class TpaSelectorCommandsTest {
    @Test void bothRequestCommandsPassTheirRealDirectionToTheSelectorAndService() {
        for (var direction : Direction.values()) try (var bukkit = mockStatic(Bukkit.class)) {
            var f = new Fixture(); bukkit.when(Bukkit::getOnlinePlayers).thenReturn(List.of(f.actor, f.other));
            var context = f.context(direction == Direction.TO_TARGET ? "tpa" : "tpahere");
            if (direction == Direction.TO_TARGET) f.commands.requestTo(context); else f.commands.requestHere(context);
            var selected = playerSelection();
            verify(f.menus).openTpaPlayers(eq(f.actor), eq(List.of(f.other)), eq(direction), selected.capture());
            selected.getValue().accept(f.other); verify(f.service).request(f.actor, f.other, direction);
        }
    }

    @Test void requestCallbackRechecksBaseAuthoritySpecificSwitchAndVisibility() {
        for (String change : List.of("permission", "module", "command", "hidden", "offline")) try (var bukkit = mockStatic(Bukkit.class)) {
            var f = new Fixture(); bukkit.when(Bukkit::getOnlinePlayers).thenReturn(List.of(f.actor, f.other));
            f.commands.requestHere(f.context("tpahere")); var selected = playerSelection();
            verify(f.menus).openTpaPlayers(eq(f.actor), anyList(), eq(Direction.TARGET_TO_SENDER), selected.capture());
            switch (change) {
                case "permission" -> when(f.actor.hasPermission("essentialsdx.command.tpa")).thenReturn(false);
                case "module" -> f.config.set("enabled", false);
                case "command" -> f.config.set("commands.tpahere", false);
                case "hidden" -> when(f.actor.canSee(f.other)).thenReturn(false);
                case "offline" -> when(f.other.isOnline()).thenReturn(false);
            }
            selected.getValue().accept(f.other); verify(f.service, never()).request(any(), any(), any());
        }
    }

    @Test void pendingCallbacksOnlyResolveTheExactReviewedRequestNotASenderName() {
        var f = new Fixture(); var reviewed = f.pending(); when(f.service.pendingFor(f.actor.getUniqueId())).thenReturn(List.of(reviewed));
        f.commands.accept(f.context("tpaccept")); var accept = reviewedSelection(); var deny = reviewedSelection();
        verify(f.menus).openPendingTpa(eq(f.actor), eq(List.of(reviewed)), accept.capture(), deny.capture());
        accept.getValue().accept(reviewed); deny.getValue().accept(reviewed);
        verify(f.service).acceptReviewed(f.actor, reviewed); verify(f.service).denyReviewed(f.actor, reviewed);
        verify(f.service, never()).accept(any(), any()); verify(f.service, never()).deny(any(), any());
    }

    @Test void pendingCallbacksRecheckSpecificAcceptAndDenySwitches() {
        for (String command : List.of("tpaccept", "tpdeny")) {
            var f = new Fixture(); var reviewed = f.pending(); when(f.service.pendingFor(f.actor.getUniqueId())).thenReturn(List.of(reviewed));
            f.commands.accept(f.context("tpaccept")); var accept = reviewedSelection(); var deny = reviewedSelection();
            verify(f.menus).openPendingTpa(eq(f.actor), anyList(), accept.capture(), deny.capture());
            f.config.set("commands." + command, false);
            if (command.equals("tpaccept")) accept.getValue().accept(reviewed); else deny.getValue().accept(reviewed);
            verify(f.service, never()).acceptReviewed(any(), any()); verify(f.service, never()).denyReviewed(any(), any());
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"}) static ArgumentCaptor<Consumer<Player>> playerSelection() {
        return ArgumentCaptor.forClass((Class) Consumer.class);
    }
    @SuppressWarnings({"unchecked", "rawtypes"}) static ArgumentCaptor<Consumer<PendingRequest>> reviewedSelection() {
        return ArgumentCaptor.forClass((Class) Consumer.class);
    }
    static final class Fixture {
        final TpaService service = mock(TpaService.class);
        final MenuController menus = mock(MenuController.class);
        final MessageService messages = mock(MessageService.class);
        final YamlConfiguration config = new YamlConfiguration();
        final Player actor = player("Actor"), other = player("Other");
        final TpaCommands commands;
        Fixture() {
            var configs = mock(ConfigurationManager.class); when(configs.file(anyString())).thenReturn(config);
            when(actor.canSee(other)).thenReturn(true); when(service.request(any(), any(), any())).thenReturn(TpaService.RequestResult.CREATED);
            commands = new TpaCommands(service, mock(TeleportCoordinator.class), mock(RegionProviderRegistry.class),
                    mock(PlatformScheduler.class), messages, menus, configs);
        }
        static Player player(String name) { var p = mock(Player.class); when(p.getUniqueId()).thenReturn(UUID.randomUUID());
            when(p.getName()).thenReturn(name); when(p.isOnline()).thenReturn(true); when(p.hasPermission(anyString())).thenReturn(true); return p; }
        CommandContext context(String label) { return new CommandContext(actor, label, new String[0], messages); }
        PendingRequest pending() { return new PendingRequest(UUID.randomUUID(), other.getUniqueId(), "Other",
                actor.getUniqueId(), "Actor", Direction.TO_TARGET, Long.MAX_VALUE); }
    }
}
