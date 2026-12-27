package com.dravorax.essentialsdx.discord;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.user.UserStateService;
import java.util.HashSet;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.logging.Logger;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

@SuppressWarnings("deprecation")
class DiscordBridgeTest {
    private static final class Fixture {
        final Plugin plugin = mock(Plugin.class);
        final ConfigurationManager configurations = mock(ConfigurationManager.class);
        final PlatformScheduler scheduler = mock(PlatformScheduler.class);
        final UserStateService users = new UserStateService();
        final DiscordDeliveryQueue queue = mock(DiscordDeliveryQueue.class);
        final DiscordBridge.QueueFactory factory = mock(DiscordBridge.QueueFactory.class);
        final YamlConfiguration config = new YamlConfiguration();
        final Player player = mock(Player.class);
        final AtomicReference<Runnable> capture = new AtomicReference<>();
        final AtomicReference<Runnable> retired = new AtomicReference<>();
        final DiscordBridge bridge;
        Fixture() {
            when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
            config.set("enabled", true);
            config.set("webhook-url", DiscordSettingsTest.WEBHOOK);
            config.set("events.chat", true);
            config.set("events.join", true);
            config.set("events.quit", true);
            when(configurations.file(DiscordSettings.FILE)).thenReturn(config);
            when(configurations.file("modules/joinquit/config.yml")).thenReturn(new YamlConfiguration());
            when(player.getUniqueId()).thenReturn(UUID.randomUUID());
            when(player.getName()).thenReturn("Alex");
            when(factory.create(any(), any(), any())).thenReturn(queue);
            doAnswer(invocation -> {
                capture.set(invocation.getArgument(1));
                retired.set(invocation.getArgument(2));
                return null;
            }).when(scheduler).runEntity(eq(player), any(), any());
            bridge = new DiscordBridge(plugin, configurations, scheduler, users, factory);
        }
        AsyncPlayerChatEvent chat() { return new AsyncPlayerChatEvent(true, player, "hello", new HashSet<>()); }
    }

    @Test void disabledModuleStartsNoWorkerAndSchedulesNoPlayerWork() {
        final Fixture fixture = new Fixture();
        fixture.config.set("enabled", false);
        fixture.bridge.onChat(fixture.chat());
        fixture.bridge.onJoin(new PlayerJoinEvent(fixture.player, "joined"));
        verifyNoInteractions(fixture.factory, fixture.scheduler, fixture.queue);
    }

    @Test void chatCapturesNameAndPermissionOnlyOnPlayerSchedulerAndCoalesces() {
        final Fixture fixture = new Fixture();
        fixture.bridge.onChat(fixture.chat());
        fixture.bridge.onChat(fixture.chat());
        verify(fixture.scheduler, times(1)).runEntity(eq(fixture.player), any(), any());
        verify(fixture.player, never()).getName();
        verify(fixture.player, never()).hasPermission(anyString());
        verifyNoInteractions(fixture.queue);
        when(fixture.player.hasPermission(DiscordSettings.RELAY_PERMISSION)).thenReturn(true);
        fixture.capture.get().run();
        verify(fixture.queue).offer(contains("Alex"));
        fixture.bridge.onChat(fixture.chat());
        verify(fixture.scheduler, times(2)).runEntity(eq(fixture.player), any(), any());
    }

    @Test void permissionRevocationBeforeSnapshotPreventsRelay() {
        final Fixture fixture = new Fixture();
        when(fixture.player.hasPermission(DiscordSettings.RELAY_PERMISSION)).thenReturn(true);
        fixture.bridge.onChat(fixture.chat());
        when(fixture.player.hasPermission(DiscordSettings.RELAY_PERMISSION)).thenReturn(false);
        fixture.capture.get().run();
        verify(fixture.queue, never()).offer(anyString());
    }

    @Test void cancelledStaffVanishAndSilentChatAreNeverRelayed() {
        final Fixture fixture = new Fixture();
        final AsyncPlayerChatEvent cancelled = fixture.chat();
        cancelled.setCancelled(true);
        fixture.bridge.onChat(cancelled);
        verifyNoInteractions(fixture.factory, fixture.scheduler);
        when(fixture.player.hasPermission(DiscordSettings.RELAY_PERMISSION)).thenReturn(true);
        fixture.users.staffChat(fixture.player.getUniqueId(), true);
        fixture.bridge.onChat(fixture.chat());
        fixture.capture.get().run();
        fixture.users.staffChat(fixture.player.getUniqueId(), false);
        fixture.users.toggleVanish(fixture.player.getUniqueId());
        fixture.bridge.onChat(fixture.chat());
        fixture.capture.get().run();
        fixture.users.toggleVanish(fixture.player.getUniqueId());
        when(fixture.player.hasPermission("essentialsdx.joinquit.silent")).thenReturn(true);
        fixture.bridge.onChat(fixture.chat());
        fixture.capture.get().run();
        verify(fixture.queue, never()).offer(anyString());
    }

    @Test void suppressedPresenceEventsAreNotRelayed() {
        final Fixture fixture = new Fixture();
        fixture.bridge.onJoin(new PlayerJoinEvent(fixture.player, null));
        fixture.bridge.onQuit(new PlayerQuitEvent(fixture.player, null));
        verifyNoInteractions(fixture.factory, fixture.queue);
        fixture.bridge.onJoin(new PlayerJoinEvent(fixture.player, "joined"));
        fixture.bridge.onQuit(new PlayerQuitEvent(fixture.player, "left"));
        verify(fixture.queue, times(2)).offer(contains("Alex"));
    }

    @Test void reloadRetiresOldQueueBeforeCapturingAnotherMessage() {
        final Fixture fixture = new Fixture();
        fixture.bridge.onChat(fixture.chat());
        final var active = org.mockito.ArgumentCaptor.forClass(BooleanSupplier.class);
        verify(fixture.factory).create(any(), active.capture(), any());
        assertTrue(active.getValue().getAsBoolean());
        final YamlConfiguration replacement = new YamlConfiguration();
        replacement.set("enabled", false);
        when(fixture.configurations.file(DiscordSettings.FILE)).thenReturn(replacement);
        assertFalse(active.getValue().getAsBoolean());
        fixture.capture.get().run();
        verify(fixture.queue).close();
        verify(fixture.queue, never()).offer(anyString());
    }

    @Test void retirementReleasesSnapshotAndCloseStopsFurtherActivity() {
        final Fixture fixture = new Fixture();
        fixture.bridge.onChat(fixture.chat());
        fixture.retired.get().run();
        fixture.bridge.onChat(fixture.chat());
        verify(fixture.scheduler, times(2)).runEntity(eq(fixture.player), any(), any());
        fixture.bridge.close();
        fixture.bridge.close();
        fixture.bridge.onChat(fixture.chat());
        verify(fixture.queue, times(1)).close();
        verify(fixture.scheduler, times(2)).runEntity(eq(fixture.player), any(), any());
    }
}
