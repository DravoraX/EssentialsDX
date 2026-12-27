package com.dravorax.essentialsdx.afk;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.user.UserStateService;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

final class AfkManagerTest {
    @Test
    void asyncChatActivityWaitsForTheOwnerAndRetirementCannotRecreateState() {
        UserStateService users = new UserStateService();
        ConfigurationManager configuration = mock(ConfigurationManager.class);
        PlatformScheduler scheduler = mock(PlatformScheduler.class);
        MessageService messages = mock(MessageService.class);
        when(configuration.file(anyString())).thenReturn(new YamlConfiguration());
        when(scheduler.runGlobalAtFixedRate(any(Runnable.class), anyLong(), anyLong())).thenReturn(() -> { });
        Player player = mock(Player.class);
        UUID id = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);
        users.activity(id, 1L);
        var queued = new java.util.ArrayList<Runnable>();
        var rejected = new java.util.ArrayList<Runnable>();
        doAnswer(call -> { queued.add(call.getArgument(1)); rejected.add(call.getArgument(2)); return null; })
                .when(scheduler).runEntity(eq(player), any(Runnable.class), any(Runnable.class));
        try (AfkManager manager = new AfkManager(users, configuration, scheduler, messages)) {
            var event = new org.bukkit.event.player.AsyncPlayerChatEvent(true, player, "hello", java.util.Set.of());
            manager.onChat(event);
            assertEquals(1L, users.lastActivity(id, -1L), "Async event must not mutate owner session state");
            assertEquals(1, queued.size());
            queued.removeFirst().run();
            assertTrue(users.lastActivity(id, -1L) > 1L);
            manager.onChat(event);
            users.removeEphemeral(id);
            rejected.getLast().run();
            assertEquals(-1L, users.lastActivity(id, -1L));
        }
    }

    @Test
    void staleSweepDoesNotOverrideRecentActivityOrDisconnectedPlayer() {
        UserStateService users = new UserStateService();
        UUID id = UUID.randomUUID();
        users.activity(id, 1_000L);
        users.activity(id, 31_500L);
        assertFalse(users.markAfkIfIdle(id, 32_000L, 30_000L));
        assertFalse(users.afk(id));
        assertTrue(users.markAfkIfIdle(id, 62_000L, 30_000L));
        assertTrue(users.activity(id, 63_000L));
        assertFalse(users.afk(id));
        users.removeEphemeral(id);
        assertFalse(users.markAfkIfIdle(id, 100_000L, 30_000L));
    }

    @Test
    void vanishedAfkAnnouncementDoesNotLeakWhileVisibilityUpdateIsPending() {
        try (var bukkit = mockStatic(Bukkit.class)) {
            UserStateService users = new UserStateService();
            ConfigurationManager configuration = mock(ConfigurationManager.class);
            PlatformScheduler scheduler = mock(PlatformScheduler.class);
            MessageService messages = mock(MessageService.class);
            when(configuration.file(anyString())).thenReturn(new YamlConfiguration());
            when(scheduler.runGlobalAtFixedRate(any(Runnable.class), anyLong(), anyLong())).thenReturn(() -> { });
            doAnswer(invocation -> { invocation.<Runnable>getArgument(1).run(); return null; })
                    .when(scheduler).runEntity(any(), any(Runnable.class), any(Runnable.class));
            Player staff = mock(Player.class);
            Player viewer = mock(Player.class);
            when(staff.getUniqueId()).thenReturn(UUID.randomUUID());
            when(viewer.getUniqueId()).thenReturn(UUID.randomUUID());
            when(staff.getName()).thenReturn("HiddenStaff");
            when(viewer.canSee(staff)).thenReturn(true);
            bukkit.when(Bukkit::getOnlinePlayers).thenReturn(List.of(staff, viewer));
            users.toggleVanish(staff.getUniqueId());
            try (AfkManager manager = new AfkManager(users, configuration, scheduler, messages)) {
                manager.command(new CommandContext(staff, "afk", new String[0], messages));
            }
            verify(messages).send(staff, "afk.enter", Map.of("player", "HiddenStaff"));
            verify(messages, never()).send(eq(viewer), anyString(), anyMap());
        }
    }
}
