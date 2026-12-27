package com.dravorax.essentialsdx.user;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.logging.Logger;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PlayerProfileRepositoryTest {
    @TempDir Path root;
    @Test void missingPrimaryWithBackupCannotInitializeEmptyProfiles() throws Exception {
        final Path backup = root.resolve("profiles.yml.bak");
        Files.writeString(backup, "players: {}\n");
        final PlayerProfileRepository repository = repository();
        assertThrows(IllegalStateException.class, repository::load);
        repository.close();
        assertFalse(Files.exists(root.resolve("profiles.yml")));
        assertEquals("players: {}\n", Files.readString(backup));
    }

    @Test void invalidMetadataIsNotDiscardedOrOverwrittenOnClose() throws Exception {
        final String original = "players:\n  " + UUID.randomUUID()
                + ":\n    name: Player\n    first-join: 10\n    last-seen: 20\n    playtime-millis: invalid\n";
        Files.writeString(root.resolve("profiles.yml"), original);
        final PlayerProfileRepository repository = repository();
        assertThrows(IllegalStateException.class, repository::load);
        repository.close();
        assertEquals(original, Files.readString(root.resolve("profiles.yml")));
    }

    @Test void rejectedWriterStillFlushesOnCloseAndRejectsLateMutations() {
        final PlayerProfileRepository repository = repository();
        repository.load();
        final UUID id = UUID.randomUUID();
        repository.join(id, "Player", 10);
        repository.nickname(id, "Player", "Alias");
        repository.quit(id, "Player", 20);
        repository.close();
        assertThrows(IllegalStateException.class, () -> repository.join(id, "Player", 30));
        assertThrows(IllegalStateException.class, () -> repository.nickname(id, "Player", "Late"));
        final PlayerProfileRepository reopened = repository();
        reopened.load();
        final var profile = reopened.find(id).orElseThrow();
        assertEquals("Alias", profile.nickname());
        assertEquals(10, profile.playtimeMillis());
        assertEquals(10, profile.firstJoin());
        assertEquals(20, profile.lastSeen());
        reopened.close();
    }

    @Test void closingCommitsQueuedDurableChangesBeforeSchedulerRetiresWriter() {
        final PlatformScheduler scheduler = mock(PlatformScheduler.class);
        final var queued = new java.util.ArrayDeque<Runnable>();
        doAnswer(call -> { queued.add(call.getArgument(1)); return null; })
                .when(scheduler).runAsync(any(), any());
        final JavaPlugin plugin = mock(JavaPlugin.class);
        when(plugin.getDataFolder()).thenReturn(root.toFile());
        when(plugin.getLogger()).thenReturn(Logger.getLogger("profiles-test"));
        final var repository = new PlayerProfileRepository(plugin, scheduler, "profiles.yml");
        repository.load();
        final UUID id = UUID.randomUUID();
        final var join = repository.joinDurably(id, "Player", 10);
        final var quit = repository.quitDurably(id, "Player", 20);
        assertFalse(quit.isDone());
        repository.close();
        queued.remove().run();
        assertTrue(queued.isEmpty());
        join.join();
        quit.join();
        final PlayerProfileRepository reopened = repository();
        reopened.load();
        assertEquals(20, reopened.find(id).orElseThrow().lastSeen());
        assertEquals(10, reopened.find(id).orElseThrow().playtimeMillis());
        reopened.close();
    }

    @Test void leaderboardCountersSurviveReopenAndIgnoreInvalidDeltas() {
        var repository = repository();
        repository.load();
        var metric = com.dravorax.essentialsdx.leaderboard.LeaderboardMetric.FISH_CAUGHT;
        var angler = UUID.randomUUID();
        var rival = UUID.randomUUID();
        repository.join(angler, "Angler", 10);
        repository.join(rival, "Rival", 10);
        repository.recordStatistic(angler, metric, 2);
        repository.recordStatistic(angler, metric, 3);
        repository.recordStatistic(angler, metric, -4);
        repository.recordStatistic(rival, metric, 4);
        repository.close();
        var reopened = repository();
        reopened.load();
        var ranks = reopened.top(metric, 1);
        assertEquals(1, ranks.size());
        assertEquals(angler, ranks.getFirst().id());
        assertEquals(5L, ranks.getFirst().value());
        reopened.close();
    }

    private PlayerProfileRepository repository() {
        final JavaPlugin plugin = mock(JavaPlugin.class);
        when(plugin.getDataFolder()).thenReturn(root.toFile());
        when(plugin.getLogger()).thenReturn(Logger.getLogger("profiles-test"));
        final PlatformScheduler scheduler = mock(PlatformScheduler.class);
        doAnswer(call -> { call.<Runnable>getArgument(1).run(); return null; })
                .when(scheduler).runAsync(any(), any());
        return new PlayerProfileRepository(plugin, scheduler, "profiles.yml");
    }
}
