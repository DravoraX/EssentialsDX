package com.dravorax.essentialsdx.command;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

class CountdownServiceTest {
    @Test void emitsInitialThroughZeroAndCanRestartAfterCompletion() {
        try (var f = new Fixture()) {
            f.command("2"); f.tick(); f.tick(); f.tick();
            verify(f.player, times(3)).sendTitle(anyString(), anyString(), eq(0), eq(25), eq(5));
            for (int seconds = 0; seconds <= 2; seconds++) verify(f.messages).legacy("<lime><seconds></lime>", Map.of("seconds", seconds));
            f.tick(); f.command("0"); f.tick(); verify(f.player, times(4)).sendTitle(anyString(), anyString(), anyInt(), anyInt(), anyInt());
        }
    }
    @Test void cancelReloadDisconnectPermissionLossAndCloseInvalidateQueuedTitles() {
        for (int scenario = 0; scenario < 5; scenario++) try (var f = new Fixture()) {
            f.command("20"); f.service.tick();
            switch (scenario) {
                case 0 -> f.command("cancel");
                case 1 -> when(f.configurations.revision()).thenReturn(2L);
                case 2 -> when(f.player.isOnline()).thenReturn(false);
                case 3 -> when(f.player.hasPermission(anyString())).thenReturn(false);
                default -> f.service.close();
            }
            f.drain(); verify(f.player, never()).sendTitle(anyString(), anyString(), anyInt(), anyInt(), anyInt());
        }
    }
    @Test void lagSkipsStaleTitlesAndDoesNotExtendTheDeadline() {
        try (var f = new Fixture()) {
            f.command("20"); f.service.tick(); f.clock.set(19_000_000_000L); f.service.tick(); f.drain();
            verify(f.player, times(1)).sendTitle(anyString(), anyString(), anyInt(), anyInt(), anyInt());
            verify(f.messages).legacy("<lime><seconds></lime>", Map.of("seconds", 1));
            assertEquals(0, CountdownService.remaining(20, 0, 23_000_000_000L));
        }
    }
    @Test void invalidInputAndOverlappingRunsCannotCreateExtraCountdowns() {
        try (var f = new Fixture()) {
            for (String value : List.of("-1", "301", "NaN", "2147483648")) f.command(value);
            f.tick(); verify(f.player, never()).sendTitle(anyString(), anyString(), anyInt(), anyInt(), anyInt());
            f.command("10"); f.command("5"); f.tick();
            verify(f.messages).legacy("<lime><seconds></lime>", Map.of("seconds", 10));
            verify(f.scheduler, times(1)).runGlobalAtFixedRate(any(), eq(20L), eq(20L));
        }
    }
    private static class Fixture implements AutoCloseable {
        final ConfigurationManager configurations = mock(ConfigurationManager.class);
        final PlatformScheduler scheduler = mock(PlatformScheduler.class);
        final MessageService messages = mock(MessageService.class);
        final Player player = mock(Player.class);
        final YamlConfiguration config = new YamlConfiguration();
        final AtomicLong clock = new AtomicLong(); final List<Runnable> queued = new ArrayList<>();
        final org.mockito.MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
        final CountdownService service;
        Fixture() {
            when(configurations.fileSnapshot(anyString())).thenReturn(new ConfigurationManager.FileSnapshot(1L, config));
            when(configurations.revision()).thenReturn(1L);
            when(player.isOnline()).thenReturn(true); when(player.hasPermission(anyString())).thenReturn(true);
            when(messages.legacy(anyString(), anyMap())).thenAnswer(call -> call.getArgument(0));
            bukkit.when(Bukkit::getOnlinePlayers).thenReturn(List.of(player));
            when(scheduler.runGlobalAtFixedRate(any(), anyLong(), anyLong())).thenReturn(() -> { });
            doAnswer(call -> { queued.add(call.getArgument(1)); return null; }).when(scheduler).runEntity(eq(player), any(), any());
            service = new CountdownService(configurations, scheduler, messages, clock::get);
        }
        void command(String value) { service.command(new CommandContext(player, "countdown", new String[]{value}, messages)); }
        void tick() { service.tick(); drain(); clock.addAndGet(1_000_000_000L); }
        void drain() { while (!queued.isEmpty()) queued.removeFirst().run(); }
        public void close() { service.close(); bukkit.close(); }
    }
}
