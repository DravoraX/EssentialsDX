package com.dravorax.essentialsdx.storage;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.dravorax.essentialsdx.api.model.StoredLocation;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.Logger;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DurableHomeTest {
    @TempDir Path directory;
    final UUID owner = UUID.randomUUID();
    final StoredLocation first = new StoredLocation("world", 10, 80, 20, 0, 0, null, null);
    final StoredLocation second = new StoredLocation("world", 30, 90, 40, 0, 0, null, null);
    final List<Runnable> tasks = new ArrayList<>();
    PlatformScheduler scheduler;

    LocationRepository repository() {
        var plugin = mock(JavaPlugin.class);
        when(plugin.getDataFolder()).thenReturn(directory.toFile());
        when(plugin.getLogger()).thenReturn(Logger.getLogger("DurableHomeTest"));
        scheduler = mock(PlatformScheduler.class);
        doAnswer(call -> { tasks.add(call.getArgument(0)); return null; }).when(scheduler).runAsync(any(), any());
        var repository = new LocationRepository(plugin, scheduler, "locations.yml");
        repository.load(); return repository;
    }

    @Test void createDoesNotPublishOrAcknowledgeUntilDiskWriteAndSurvivesReload() {
        var repository = repository();
        var save = repository.setHomeDurably(owner, "Base", first, 5, false);
        assertFalse(save.isDone()); assertTrue(repository.home(owner, "base").isEmpty());
        tasks.removeFirst().run();
        assertEquals(LocationRepository.HomeChange.CREATED, save.join());
        assertEquals(first, repository().home(owner, "base").orElseThrow());
    }

    @Test void updateRenameAndDeletePersistBeforeAcknowledgement() {
        var repository = repository();
        repository.setHomeDurably(owner, "base", first, 1, false); tasks.removeFirst().run();
        var update = repository.setHomeDurably(owner, "BASE", second, 1, false);
        assertEquals(first, repository.home(owner, "base").orElseThrow()); tasks.removeFirst().run();
        assertEquals(LocationRepository.HomeChange.UPDATED, update.join());
        var rename = repository.renameHomeDurably(owner, "base", "new", second);
        assertFalse(rename.isDone()); tasks.removeFirst().run();
        assertEquals(LocationRepository.HomeChange.RENAMED, rename.join());
        assertTrue(repository().home(owner, "base").isEmpty());
        assertEquals(second, repository().home(owner, "new").orElseThrow());
        var remove = repository.removeHomeDurably(owner, "new", second); tasks.removeFirst().run();
        assertEquals(LocationRepository.HomeChange.REMOVED, remove.join());
        assertTrue(repository().homes(owner).isEmpty());
    }

    @Test void busyAdmissionRejectsAllCompetingLocationMutationsWithoutAnUnboundedQueue() {
        var repository = repository(); repository.setHomeDurably(owner, "base", first, 5, true);
        for (int n = 0; n < 50; n++) assertThrows(StorageUnavailableException.class,
                () -> repository.setHomeDurably(owner, "other", second, 5, true));
        assertThrows(StorageUnavailableException.class, () -> repository.putHome(owner, "legacy", second));
        assertThrows(StorageUnavailableException.class, () -> repository.spawn(second));
        assertThrows(StorageUnavailableException.class, () -> repository.putWarp("warp", second));
        assertEquals(1, tasks.size()); tasks.removeFirst().run();
        assertEquals(1, repository.homes(owner).size());
    }

    @Test void staleReviewLimitDuplicateAndInvalidNameDoNotWrite() {
        var repository = repository(); repository.setHomeDurably(owner, "base", first, 1, true); tasks.removeFirst().run();
        assertEquals(LocationRepository.HomeChange.CONFLICT, repository.setHomeDurably(owner, "BASE", second, 1, true).join());
        assertEquals(LocationRepository.HomeChange.LIMIT_REACHED, repository.setHomeDurably(owner, "other", second, 1, true).join());
        assertEquals(LocationRepository.HomeChange.CONFLICT, repository.removeHomeDurably(owner, "base", second).join());
        assertEquals(LocationRepository.HomeChange.CONFLICT, repository.renameHomeDurably(owner, "base", "other", second).join());
        assertEquals(LocationRepository.HomeChange.CONFLICT, repository.renameHomeDurably(owner, "base", "BASE", first).join());
        assertEquals(LocationRepository.HomeChange.INVALID_NAME, repository.setHomeDurably(owner, "bad.name", second, 1, true).join());
        assertTrue(tasks.isEmpty()); assertEquals(first, repository().home(owner, "base").orElseThrow());
    }

    @Test void iconUsesTheSameDurableRecordAcrossMovesRenamesAndReopen() {
        var repository = repository();
        repository.setHomeDurably(owner, "base", first, 5, true);
        tasks.removeFirst().run();
        var before = repository.homeEntry(owner, "BASE").orElseThrow();
        assertNull(before.icon(), "Older homes use the default icon");
        var chosen = repository.setHomeIconDurably(owner, "base", before, "COMPASS");
        assertFalse(chosen.isDone());
        assertSame(before, repository.homeEntry(owner, "base").orElseThrow());
        tasks.removeFirst().run();
        assertEquals(LocationRepository.HomeChange.UPDATED, chosen.join());
        repository.setHomeDurably(owner, "base", second, 5, false);
        tasks.removeFirst().run();
        repository.renameHomeDurably(owner, "base", "new", second);
        tasks.removeFirst().run();
        var reopened = repository();
        var saved = reopened.homeEntry(owner, "new").orElseThrow();
        assertEquals("COMPASS", saved.icon());
        assertEquals(second, reopened.home(owner, "new").orElseThrow());
        var reset = reopened.setHomeIconDurably(owner, "new", saved, null);
        tasks.removeFirst().run();
        assertEquals(LocationRepository.HomeChange.UPDATED, reset.join());
        assertNull(repository().homeEntry(owner, "new").orElseThrow().icon());
    }

    @Test void staleIconSelectionCannotApplyToARecreatedHomeWithTheSameCoordinates() {
        var repository = repository();
        repository.setHomeDurably(owner, "base", first, 5, true);
        tasks.removeFirst().run();
        var reviewed = repository.homeEntry(owner, "base").orElseThrow();
        repository.removeHomeDurably(owner, "base", first);
        tasks.removeFirst().run();
        repository.setHomeDurably(owner, "base", first, 5, true);
        tasks.removeFirst().run();
        assertEquals(LocationRepository.HomeChange.CONFLICT,
                repository.setHomeIconDurably(owner, "base", reviewed, "COMPASS").join());
        assertTrue(tasks.isEmpty());
        assertNull(repository.homeEntry(owner, "base").orElseThrow().icon());
    }

    @Test void diskFailureKeepsOldCacheAndAllowsRetry() throws Exception {
        var repository = repository(); repository.setHomeDurably(owner, "base", first, 5, true); tasks.removeFirst().run();
        var save = repository.setHomeDurably(owner, "base", second, 5, false);
        try (var disk = mockStatic(AtomicYamlStore.class)) {
            disk.when(() -> AtomicYamlStore.write(any(), anyString(), anyString())).thenThrow(new java.io.IOException("disk full"));
            tasks.removeFirst().run();
        }
        assertThrows(CompletionException.class, save::join);
        assertEquals(first, repository.home(owner, "base").orElseThrow());
        assertEquals(first, repository().home(owner, "base").orElseThrow());
        var retry = repository.setHomeDurably(owner, "base", second, 5, false); tasks.removeFirst().run();
        assertEquals(LocationRepository.HomeChange.UPDATED, retry.join());
    }

    @Test void corruptOriginalIsPreservedWithoutPublishingProposedHome() throws Exception {
        var repository = repository();
        Files.writeString(directory.resolve("locations.yml"), "homes: [broken");
        var save = repository.setHomeDurably(owner, "base", first, 5, true); tasks.removeFirst().run();
        assertThrows(CompletionException.class, save::join); assertTrue(repository.homes(owner).isEmpty());
        assertEquals("homes: [broken", Files.readString(directory.resolve("locations.yml")));
    }

    @Test void readersRemainAvailableWhileDiskWriteRuns() {
        var repository = repository();
        var save = repository.setHomeDurably(owner, "base", first, 5, true);
        try (var disk = mockStatic(AtomicYamlStore.class, CALLS_REAL_METHODS)) {
            disk.when(() -> AtomicYamlStore.write(any(), anyString(), anyString())).thenAnswer(call -> {
                assertTimeoutPreemptively(java.time.Duration.ofSeconds(1), () -> {
                    assertTrue(repository.homes(owner).isEmpty());
                    assertThrows(StorageUnavailableException.class, () -> repository.putWarp("busy", first));
                });
                return call.callRealMethod();
            });
            tasks.removeFirst().run();
        }
        assertEquals(LocationRepository.HomeChange.CREATED, save.join());
    }

    @Test void rejectionClearsAdmissionWithoutWriting() {
        var repository = repository();
        doAnswer(call -> { call.<Runnable>getArgument(1).run(); throw new RejectedExecutionException(); })
                .when(scheduler).runAsync(any(), any());
        var save = repository.setHomeDurably(owner, "base", first, 5, true);
        assertThrows(CompletionException.class, save::join); assertTrue(repository.homes(owner).isEmpty());
        assertDoesNotThrow(() -> repository.removeHome(owner, "missing"));
        assertFalse(Files.exists(directory.resolve("locations.yml")));
    }

    @Test void shutdownBeforeWorkerStartsRejectsUnacknowledgedChange() {
        var repository = repository(); var save = repository.setHomeDurably(owner, "base", first, 5, true);
        repository.close(); tasks.removeFirst().run();
        assertThrows(CompletionException.class, save::join); assertTrue(repository().homes(owner).isEmpty());
    }

    @Test void workerOnlyLegacyWritesCommitBeforeLaterAsyncHomeAndCannotOverwriteIt() {
        var repository = repository(); repository.putWarp("market", first);
        UUID other = UUID.randomUUID(); repository.putHome(other, "untouched", first); repository.firstSpawn(first);
        var save = repository.setHomeDurably(owner, "base", second, 5, true);
        assertEquals(1, tasks.size(), "Legacy primitives must not leave write-behind jobs");
        tasks.removeFirst().run();
        assertEquals(LocationRepository.HomeChange.CREATED, save.join());
        var reader = repository(); assertEquals(second, reader.home(owner, "base").orElseThrow());
        assertEquals(first, reader.warp("market").orElseThrow());
        assertEquals(first, reader.home(other, "untouched").orElseThrow());
        assertEquals(first, reader.firstSpawn().orElseThrow());
    }
}
