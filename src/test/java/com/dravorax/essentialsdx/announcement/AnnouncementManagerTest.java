package com.dravorax.essentialsdx.announcement;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

class AnnouncementManagerTest {
    @Test void independentIntervalsAndMultilineDeliveryUseOneClockWithoutCatchupBursts() {
        try (var f = new Fixture()) {
            f.group("fast", 15, List.of("first", "second")); f.group("slow", 30, List.of("slow"));
            f.manager.tick(); f.advance(14); assertTrue(f.queued.isEmpty());
            f.advance(1); verify(f.messages, never()).sendRaw(any(), anyString(), anyMap());
            f.drain(); verify(f.messages).sendRaw(f.player, "first", Map.of("player", "Alex"));
            verify(f.messages).sendRaw(f.player, "second", Map.of("player", "Alex"));
            f.advance(15); assertEquals(2, f.queued.size()); f.drain();
            clearInvocations(f.messages); f.advance(3000); assertEquals(2, f.queued.size()); f.drain();
            verify(f.messages, times(3)).sendRaw(eq(f.player), anyString(), anyMap());
            verify(f.scheduler, times(1)).runGlobalAtFixedRate(any(), eq(20L), eq(20L));
        }
    }
    @Test void reloadCloseDisconnectAndPermissionChangesDiscardQueuedContent() {
        for (int scenario = 0; scenario < 4; scenario++) try (var f = new Fixture()) {
            f.group("staff", 15, List.of("private")); f.content.set("groups.staff.permission", "staff.audience");
            f.manager.tick(); f.advance(15);
            verify(f.player, never()).hasPermission(anyString()); // no global-thread permission read
            switch (scenario) {
                case 0 -> when(f.configurations.revision()).thenReturn(2L);
                case 1 -> f.manager.close();
                case 2 -> when(f.player.isOnline()).thenReturn(false);
                default -> when(f.player.hasPermission("staff.audience")).thenReturn(false);
            }
            f.drain(); verifyNoInteractions(f.messages);
        }
    }
    @Test void changedIntervalsResetAtReloadWithoutRestartAndDisabledGroupsStayQuiet() {
        try (var f = new Fixture()) {
            f.group("one", 15, List.of("first")); f.manager.tick(); f.advance(10);
            f.content.set("groups.one.interval-seconds", 30); when(f.configurations.revision()).thenReturn(2L);
            f.manager.tick(); f.advance(29); assertTrue(f.queued.isEmpty()); f.advance(1); assertEquals(1, f.queued.size());
            f.drain(); f.content.set("groups.one.enabled", false); f.advance(60); assertTrue(f.queued.isEmpty());
        }
    }
    @Test void eachPresentationAndMutedSoundAreHonoured() {
        for (String mode : List.of("TITLE", "ACTION_BAR", "CHAT")) try (var f = new Fixture()) {
            f.group("a", 15, List.of()); String key = "groups.a.announcements.entry.";
            f.content.set(key + "mode", mode); f.content.set(key + "title", "title");
            f.content.set(key + "subtitle", "subtitle"); f.content.set(key + "text", "text"); f.content.set(key + "sound", "NONE");
            f.manager.tick(); f.advance(15); f.drain();
            if (mode.equals("TITLE")) verify(f.player).sendTitle(anyString(), anyString(), eq(10), eq(60), eq(10));
            if (mode.equals("ACTION_BAR")) verify(f.messages).actionBar(f.player, "text", Map.of("player", "Alex"));
            if (mode.equals("CHAT")) verify(f.messages).sendRaw(f.player, "text", Map.of("player", "Alex"));
            verify(f.messages, never()).playSound(any(), anyString(), anyFloat(), anyFloat());
        }
    }
    @Test void manualAnnouncementUsesPermissionAndLiteralBoundedText() {
        try (var f = new Fixture()) {
            when(f.player.hasPermission(anyString())).thenReturn(false);
            f.manager.command(new CommandContext(f.player, "announcement", new String[]{"Hello"}, f.messages));
            assertTrue(f.queued.isEmpty()); when(f.player.hasPermission(anyString())).thenReturn(true);
            f.manager.command(new CommandContext(f.player, "announcement", new String[]{"Event", "|", "Welcome"}, f.messages));
            assertEquals(1, f.queued.size()); f.drain();
            verify(f.player).sendTitle(anyString(), anyString(), eq(10), eq(60), eq(15));
            verify(f.messages, times(2)).legacy(anyString(), eq(Map.of("text", "Event", "subtext", "Welcome")));
        }
    }
    @Test void inputKeepsMultiwordTitlesUnambiguousAndRejectsOversizedOrControlText() {
        assertArrayEquals(new String[]{"Weekend Event", "Visit spawn"}, AnnouncementManager.splitInput("Weekend Event | Visit spawn"));
        assertArrayEquals(new String[]{"Weekend Event", ""}, AnnouncementManager.splitInput("Weekend Event"));
        for (String invalid : new String[]{"", " | no", "one|two|three", "x".repeat(257), "a\nb"}) assertNull(AnnouncementManager.splitInput(invalid));
    }

    private static class Fixture implements AutoCloseable {
        final ConfigurationManager configurations = mock(ConfigurationManager.class);
        final PlatformScheduler scheduler = mock(PlatformScheduler.class);
        final MessageService messages = mock(MessageService.class);
        final Player player = mock(Player.class);
        final YamlConfiguration config = new YamlConfiguration(), content = new YamlConfiguration(), manual = new YamlConfiguration();
        final AtomicLong clock = new AtomicLong(); final List<Runnable> queued = new ArrayList<>();
        final org.mockito.MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
        final AnnouncementManager manager;
        Fixture() {
            config.set("enabled", true);
            when(configurations.file("modules/announcements/config.yml")).thenReturn(config);
            when(configurations.file("modules/announcements/content.yml")).thenReturn(content);
            when(configurations.file("modules/announcements/broadcast.yml")).thenReturn(manual);
            when(configurations.revision()).thenReturn(1L); when(player.isOnline()).thenReturn(true);
            when(player.hasPermission(anyString())).thenReturn(true); when(player.getName()).thenReturn("Alex");
            when(messages.legacy(anyString(), anyMap())).thenAnswer(call -> call.getArgument(0));
            bukkit.when(Bukkit::getOnlinePlayers).thenReturn(List.of(player));
            when(scheduler.runGlobalAtFixedRate(any(), anyLong(), anyLong())).thenReturn(() -> { });
            doAnswer(call -> { queued.add(call.getArgument(1)); return null; }).when(scheduler).runEntity(eq(player), any(), any());
            manager = new AnnouncementManager(configurations, scheduler, messages, clock::get);
        }
        void group(String name, int seconds, List<String> lines) {
            content.set("groups." + name + ".interval-seconds", seconds);
            content.set("groups." + name + ".announcements.entry.lines", lines);
        }
        void advance(int seconds) { clock.addAndGet(seconds * 1_000_000_000L); manager.tick(); }
        void drain() { while (!queued.isEmpty()) queued.removeFirst().run(); }
        @Override public void close() { manager.close(); bukkit.close(); }
    }
}
