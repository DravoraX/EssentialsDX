package com.dravorax.essentialsdx.command;

import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.dravorax.essentialsdx.api.service.*;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.home.DefaultHomeService;
import com.dravorax.essentialsdx.menu.MenuController;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.region.RegionProviderRegistry;
import com.dravorax.essentialsdx.storage.LocationRepository;
import com.dravorax.essentialsdx.teleport.TeleportCoordinator;
import com.dravorax.essentialsdx.user.UserStateService;
import java.util.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

class HomeSubcommandsTest {
    @Test void successWaitsForCommitAndEntityScheduler() {
        var h = new Harness(); when(h.player.hasPermission(anyString())).thenReturn(true);
        var commit = new java.util.concurrent.CompletableFuture<HomeService.Result>();
        when(h.durable.setDurably(h.player, "base")).thenReturn(commit);
        h.run("set", "base"); verifyNoInteractions(h.messages); org.junit.jupiter.api.Assertions.assertTrue(h.replies.isEmpty());
        commit.complete(HomeService.Result.CREATED); verifyNoInteractions(h.messages);
        h.replies.removeFirst().run(); verify(h.messages).send(h.player, "homes.set", Map.of("home", "base"));
    }
    @Test void failureNeverAnnouncesSuccess() {
        var h = new Harness(); when(h.player.hasPermission(anyString())).thenReturn(true);
        when(h.durable.setDurably(h.player, "base")).thenReturn(java.util.concurrent.CompletableFuture.failedFuture(new IllegalStateException("disk full")));
        h.run("set", "base"); h.replies.removeFirst().run();
        verify(h.messages).send(h.player, "homes.save-failed"); verify(h.messages, never()).send(eq(h.player), eq("homes.set"), anyMap());
        verify(h.messages, never()).sound(any(), anyString(), anyFloat(), anyFloat());
    }
    @Test void deleteConfirmationWaitsForCommitAndReportsConflict() {
        var h = new Harness(); when(h.player.hasPermission(anyString())).thenReturn(true);
        var expected = new com.dravorax.essentialsdx.api.model.StoredLocation("world", 0, 80, 0, 0, 0, null, null);
        when(h.homes.find(h.id, "base")).thenReturn(Optional.of(expected));
        var commit = new java.util.concurrent.CompletableFuture<LocationRepository.HomeChange>();
        when(h.repository.removeHomeDurably(h.id, "base", expected)).thenReturn(commit);
        h.run("remove", "base"); verifyNoInteractions(h.messages);
        commit.complete(LocationRepository.HomeChange.CONFLICT); h.replies.removeFirst().run();
        verify(h.messages).send(h.player, "homes.changed", Map.of("home", "base"));
        verify(h.messages, never()).send(eq(h.player), eq("homes.deleted"), anyMap());
    }
    @Test void homePermissionAloneCannotSetDeleteOrRename() {
        var h = new Harness();
        for (String action : List.of("set", "delete", "remove", "rename")) h.run(action, "base");
        verifyNoInteractions(h.homes); verify(h.messages, times(4)).send(h.player, "error.no-permission");
    }
    @Test void authorizedSubcommandsKeepNativeHandlers() {
        var h = new Harness(); when(h.player.hasPermission(anyString())).thenReturn(true);
        when(h.durable.setDurably(h.player, "base")).thenReturn(java.util.concurrent.CompletableFuture.completedFuture(HomeService.Result.CREATED));
        h.run("set", "base"); verify(h.durable).setDurably(h.player, "base");
        var expected = new com.dravorax.essentialsdx.api.model.StoredLocation("world", 0, 80, 0, 0, 0, null, null);
        when(h.homes.find(h.id, "base")).thenReturn(Optional.of(expected));
        when(h.repository.removeHomeDurably(h.id, "base", expected)).thenReturn(java.util.concurrent.CompletableFuture.completedFuture(LocationRepository.HomeChange.REMOVED));
        h.run("remove", "base"); verify(h.repository).removeHomeDurably(h.id, "base", expected);
        h.run("rename", "base", "new"); verify(h.menus).renameHomeReview(h.player, "base", "new");
    }
    @Test void editorAndIconSearchRouteTheNamedHomeWithoutTakingSingleWordDestinations() {
        var h = new Harness();
        h.run("edit", "base");
        verify(h.menus).openHomeEditor(h.player, "base");
        h.run("icon", "base", "cherry", "sapling");
        verify(h.menus).openHomeIconPicker(h.player, "base", "cherry sapling");
        h.run("icon", "base");
        verify(h.menus).openHomeIconPicker(h.player, "base", "");
        h.run("icon");
        verify(h.homes).list(h.id);
        verifyNoMoreInteractions(h.menus);
    }
    @Test void bothEmptyHomeCommandsOpenDashboard() {
        var h = new Harness(); when(h.homes.list(h.id)).thenReturn(Map.of());
        h.run(); h.commands.listHomes(new CommandContext(h.player, "homes", new String[0], h.messages));
        verify(h.menus, times(2)).openHomes(h.player, Map.of());
    }
    @Test void disablingSubcommandCannotBeBypassedThroughHome() {
        var h = new Harness(); when(h.player.hasPermission(anyString())).thenReturn(true);
        h.config.set("commands.sethome", false); h.run("set", "base");
        verify(h.durable, never()).setDurably(any(), any());
    }
    private static class Harness {
        final Player player = mock(Player.class); final UUID id = UUID.randomUUID();
        final HomeService homes = mock(HomeService.class); final MenuController menus = mock(MenuController.class);
        final DefaultHomeService durable = mock(DefaultHomeService.class);
        final LocationRepository repository = mock(LocationRepository.class);
        final com.dravorax.essentialsdx.platform.PlatformScheduler scheduler = mock(com.dravorax.essentialsdx.platform.PlatformScheduler.class);
        final List<Runnable> replies = new ArrayList<>();
        final MessageService messages = mock(MessageService.class); final YamlConfiguration config = new YamlConfiguration();
        final DestinationCommands commands;
        Harness() {
            when(player.getUniqueId()).thenReturn(id);
            var configs = mock(ConfigurationManager.class); when(configs.file(anyString())).thenReturn(config);
            doAnswer(call -> { replies.add(call.getArgument(1)); return null; }).when(scheduler).runEntity(eq(player), any(), any());
            commands = new DestinationCommands(homes, durable, mock(WarpService.class), repository,
                    mock(TeleportCoordinator.class), mock(RtpService.class), mock(UserStateService.class), mock(RegionProviderRegistry.class), menus, messages, configs,
                    scheduler);
        }
        void run(String... arguments) { commands.home(new CommandContext(player, "home", arguments, messages)); }
    }
}
