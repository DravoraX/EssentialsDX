package com.dravorax.essentialsdx.listener;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import java.util.UUID;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.junit.jupiter.api.Test;

final class AntiAbuseListenerTest {
    @Test
    void retiredAsyncChatCannotPoisonAReconnectedPlayersRepeatHistory() throws Exception {
        ConfigurationManager configuration = mock(ConfigurationManager.class);
        MessageService messages = mock(MessageService.class);
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("chat-rate.enabled", false);
        yaml.set("advertising.enabled", false);
        yaml.set("repeat-message.maximum-repeats", 2);
        when(configuration.file(anyString())).thenReturn(yaml);
        UUID id = UUID.randomUUID();
        Player oldPlayer = mock(Player.class), newPlayer = mock(Player.class);
        when(oldPlayer.getUniqueId()).thenReturn(id);
        when(newPlayer.getUniqueId()).thenReturn(id);
        AntiAbuseListener listener = new AntiAbuseListener(configuration, messages);
        listener.onJoin(new org.bukkit.event.player.PlayerJoinEvent(oldPlayer, ""));
        var oldChat = mock(org.bukkit.event.player.AsyncPlayerChatEvent.class);
        when(oldChat.getPlayer()).thenReturn(oldPlayer);
        var entered = new java.util.concurrent.CountDownLatch(1);
        var resume = new java.util.concurrent.CountDownLatch(1);
        when(oldChat.getMessage()).thenAnswer(call -> {
            entered.countDown();
            assertTrue(resume.await(5, java.util.concurrent.TimeUnit.SECONDS));
            return "same message";
        });
        try (var worker = java.util.concurrent.Executors.newSingleThreadExecutor()) {
            var running = worker.submit(() -> listener.onChat(oldChat));
            assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS));
            try {
                listener.onQuit(new org.bukkit.event.player.PlayerQuitEvent(oldPlayer, ""));
                listener.onJoin(new org.bukkit.event.player.PlayerJoinEvent(newPlayer, ""));
            } finally { resume.countDown(); }
            running.get(5, java.util.concurrent.TimeUnit.SECONDS);
        }
        var freshChat = new org.bukkit.event.player.AsyncPlayerChatEvent(true, newPlayer, "same message", java.util.Set.of());
        listener.onChat(freshChat);
        assertFalse(freshChat.isCancelled(), "The first message of a new login must not inherit retired chat history");
    }

    @Test
    void retiredAsyncChatCannotConsumeTheNewLoginsRateWindow() throws Exception {
        ConfigurationManager configuration = mock(ConfigurationManager.class);
        MessageService messages = mock(MessageService.class);
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("chat-rate.maximum", 1);
        yaml.set("chat-rate.window-seconds", 60);
        yaml.set("advertising.enabled", false);
        yaml.set("repeat-message.enabled", false);
        when(configuration.file(anyString())).thenReturn(yaml);
        UUID id = UUID.randomUUID();
        Player oldPlayer = mock(Player.class), newPlayer = mock(Player.class);
        when(oldPlayer.getUniqueId()).thenReturn(id);
        when(newPlayer.getUniqueId()).thenReturn(id);
        AntiAbuseListener listener = new AntiAbuseListener(configuration, messages);
        listener.onJoin(new org.bukkit.event.player.PlayerJoinEvent(oldPlayer, ""));
        var entered = new java.util.concurrent.CountDownLatch(1);
        var resume = new java.util.concurrent.CountDownLatch(1);
        when(oldPlayer.hasPermission("essentialsdx.antiabuse.bypass")).thenAnswer(call -> {
            entered.countDown();
            assertTrue(resume.await(10, java.util.concurrent.TimeUnit.SECONDS));
            return false;
        });
        var oldChat = new org.bukkit.event.player.AsyncPlayerChatEvent(true, oldPlayer, "old message", java.util.Set.of());
        try (var worker = java.util.concurrent.Executors.newSingleThreadExecutor()) {
            var running = worker.submit(() -> listener.onChat(oldChat));
            assertTrue(entered.await(10, java.util.concurrent.TimeUnit.SECONDS));
            try {
                listener.onQuit(new org.bukkit.event.player.PlayerQuitEvent(oldPlayer, ""));
                listener.onJoin(new org.bukkit.event.player.PlayerJoinEvent(newPlayer, ""));
            } finally { resume.countDown(); }
            running.get(10, java.util.concurrent.TimeUnit.SECONDS);
        }
        var freshChat = new org.bukkit.event.player.AsyncPlayerChatEvent(true, newPlayer, "fresh message", java.util.Set.of());
        listener.onChat(freshChat);
        assertFalse(freshChat.isCancelled(), "Retired work cannot consume a reconnect's rate allowance");
        var nextChat = new org.bukkit.event.player.AsyncPlayerChatEvent(true, newPlayer, "next message", java.util.Set.of());
        listener.onChat(nextChat);
        assertTrue(nextChat.isCancelled(), "The new login must still enforce its own configured rate limit");
    }

    @Test
    void bootstrapProtectsOnlinePlayersAndStaleCallbacksCannotRetainOrRemoveTheirSession() throws Exception {
        ConfigurationManager configuration = mock(ConfigurationManager.class);
        MessageService messages = mock(MessageService.class);
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("chat-rate.enabled", false);
        when(configuration.file(anyString())).thenReturn(yaml);
        UUID id = UUID.randomUUID();
        Player oldPlayer = mock(Player.class), currentPlayer = mock(Player.class);
        when(oldPlayer.getUniqueId()).thenReturn(id);
        when(currentPlayer.getUniqueId()).thenReturn(id);
        AntiAbuseListener listener = new AntiAbuseListener(configuration, messages);
        listener.beginSession(currentPlayer);
        listener.onQuit(new org.bukkit.event.player.PlayerQuitEvent(oldPlayer, ""));
        var currentChat = new org.bukkit.event.player.AsyncPlayerChatEvent(true, currentPlayer, "https://example.com", java.util.Set.of());
        listener.onChat(currentChat);
        assertTrue(currentChat.isCancelled(), "An already-online player's new session must be protected");
        listener.onQuit(new org.bukkit.event.player.PlayerQuitEvent(currentPlayer, ""));
        var retiredChat = new org.bukkit.event.player.AsyncPlayerChatEvent(true, currentPlayer, "late message", java.util.Set.of());
        listener.onChat(retiredChat);
        var sessionsField = AntiAbuseListener.class.getDeclaredField("chatSessions");
        sessionsField.setAccessible(true);
        assertTrue(((java.util.Map<?, ?>) sessionsField.get(listener)).isEmpty(),
                "Quit and late chat must not retain any retired Player session");
    }

    @Test
    void namespacesWhitespaceAndCaseDoNotHideTheCommandRoot() {
        assertEquals("/msg player hello", AntiAbuseListener.normalizedCommand(" /EssentialsDX:MSG   Player  Hello "));
        assertEquals("/r hello", AntiAbuseListener.normalizedCommand("/essentialsdx:r hello"));
        assertEquals("/pay player 1", AntiAbuseListener.normalizedCommand("/pay player 1"));
    }

    @Test
    void replyAndNamespacedMessagesShareTheSameRateLimit() {
        ConfigurationManager configuration = mock(ConfigurationManager.class);
        MessageService messages = mock(MessageService.class);
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("command-rate.enabled", false);
        yaml.set("msg-rate.maximum", 2);
        yaml.set("msg-rate.window-seconds", 60);
        when(configuration.file(anyString())).thenReturn(yaml);
        Player player = mock(Player.class);
        var server = mock(org.bukkit.Server.class);
        when(player.getServer()).thenReturn(server);
        when(server.getOnlinePlayers()).thenAnswer(ignored -> java.util.List.of(player));
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        AntiAbuseListener listener = new AntiAbuseListener(configuration, messages);
        var first = new PlayerCommandPreprocessEvent(player, "/msg Target hello");
        var second = new PlayerCommandPreprocessEvent(player, "/essentialsdx:r hello");
        var third = new PlayerCommandPreprocessEvent(player, "/essentialsdx:reply hello");
        listener.onCommand(first);
        listener.onCommand(second);
        listener.onCommand(third);
        assertFalse(first.isCancelled());
        assertFalse(second.isCancelled());
        assertTrue(third.isCancelled());
        verify(messages).send(player, "antiabuse.msg-rate");
    }
}
