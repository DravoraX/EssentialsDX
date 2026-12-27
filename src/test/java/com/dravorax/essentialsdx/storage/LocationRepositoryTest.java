package com.dravorax.essentialsdx.storage;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.dravorax.essentialsdx.api.model.StoredLocation;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.nio.file.Path;
import java.nio.file.Files;
import java.util.UUID;
import java.util.logging.Logger;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LocationRepositoryTest {
    @TempDir
    Path temporary;
    @Test void missingPrimaryWithBackupCannotInitializeEmptyLocations() throws Exception {
        final Path backup = temporary.resolve("locations.yml.bak");
        Files.writeString(backup, "schema-version: 1\n");
        final LocationRepository repository = repository();
        assertThrows(IllegalStateException.class, repository::load);
        repository.close();
        assertFalse(Files.exists(temporary.resolve("locations.yml")));
        assertEquals("schema-version: 1\n", Files.readString(backup));
    }

    @Test
    void firstSpawnSurvivesAtomicPersistenceAndReload() {
        final JavaPlugin plugin = mock(JavaPlugin.class);
        final PlatformScheduler scheduler = mock(PlatformScheduler.class);
        when(plugin.getDataFolder()).thenReturn(temporary.toFile());
        when(plugin.getLogger()).thenReturn(Logger.getLogger("LocationRepositoryTest"));
        doAnswer(invocation -> {
            invocation.<Runnable>getArgument(0).run();
            return null;
        }).when(scheduler).runAsync(any(Runnable.class), any(Runnable.class));
        final StoredLocation expected = new StoredLocation(
                "world", 12.5, 80.0, -30.5, 90.0f, 0.0f, "local", null);

        final LocationRepository writer = new LocationRepository(plugin, scheduler, "data/locations.yml");
        writer.load();
        writer.firstSpawn(expected);
        writer.flushBlocking();

        final LocationRepository reader = new LocationRepository(plugin, scheduler, "data/locations.yml");
        reader.load();
        assertTrue(reader.firstSpawn().isPresent());
        assertEquals(expected, reader.firstSpawn().orElseThrow());
    }

    @Test
    void setupCannotOverwriteSpawnChangedSinceReview() {
        final LocationRepository repository = repository();
        repository.load();
        final StoredLocation reviewed = location(10), concurrent = location(20), proposed = location(30);
        repository.spawn(reviewed);
        repository.spawn(concurrent);
        assertThrows(IllegalStateException.class,
                () -> repository.saveSetupSpawns(proposed, proposed, reviewed, null));
        assertEquals(concurrent, repository.spawn().orElseThrow());
        assertTrue(repository.firstSpawn().isEmpty());
    }

    @Test
    void reviewedSpawnPairIsWrittenTogetherAndReloads() {
        final LocationRepository repository = repository();
        repository.load();
        repository.saveSetupSpawns(location(10), location(20), null, null);
        final LocationRepository reader = repository();
        reader.load();
        assertEquals(location(10), reader.spawn().orElseThrow());
        assertEquals(location(20), reader.firstSpawn().orElseThrow());
    }

    @Test
    void migrationInsertDoesNotReplaceConcurrentDestination() {
        final LocationRepository repository = repository();
        repository.load();
        final UUID owner = UUID.randomUUID();
        repository.putHome(owner, "Base", location(10));
        repository.putWarp("Market", location(10));
        repository.spawn(location(10));
        assertFalse(repository.putHomeIfAbsent(owner, "base", location(20)));
        assertFalse(repository.putWarpIfAbsent("market", location(20)));
        assertFalse(repository.spawnIfAbsent(location(20)));
        assertEquals(location(10), repository.home(owner, "base").orElseThrow());
        assertEquals(location(10), repository.warp("market").orElseThrow());
        assertEquals(location(10), repository.spawn().orElseThrow());
    }

    @Test
    void semanticallyCorruptLocationIsNotSilentlyRewrittenOnClose() throws Exception {
        final String corrupt = "schema-version: 1\nspawn:\n  world: world\n  x: invalid\n  y: 80\n  z: 0\n";
        Files.writeString(temporary.resolve("locations.yml"), corrupt);
        final LocationRepository repository = repository();
        assertThrows(IllegalStateException.class, repository::load);
        repository.close();
        assertEquals(corrupt, Files.readString(temporary.resolve("locations.yml")));
    }

    @Test
    void closedRepositoryRejectsLateMutations() {
        final LocationRepository repository = repository();
        repository.load();
        repository.close();
        assertThrows(IllegalStateException.class, () -> repository.spawn(location(10)));
        assertThrows(IllegalStateException.class, () -> repository.putWarpIfAbsent("late", location(10)));
        assertThrows(IllegalStateException.class, () -> repository.saveSetupSpawns(location(10), null, null, null));
    }

    private LocationRepository repository() {
        final JavaPlugin plugin = mock(JavaPlugin.class);
        when(plugin.getDataFolder()).thenReturn(temporary.toFile());
        when(plugin.getLogger()).thenReturn(Logger.getLogger("LocationRepositoryTest"));
        return new LocationRepository(plugin, mock(PlatformScheduler.class), "locations.yml");
    }

    @Test void setupIoDoesNotBlockRegionReadersAndRejectsCompetingMutations() throws Exception {
        var repository = repository(); repository.load();
        var started = new java.util.concurrent.CountDownLatch(1);
        var finish = new java.util.concurrent.CountDownLatch(1);
        try (var worker = java.util.concurrent.Executors.newSingleThreadExecutor()) {
            var save = worker.submit(() -> repository.saveSetupTransaction(location(20), null, null, null, change -> {
                started.countDown();
                try { if (!finish.await(5, java.util.concurrent.TimeUnit.SECONDS)) throw new IllegalStateException("Timeout"); }
                catch (InterruptedException failure) { throw new IllegalStateException(failure); }
            }));
            assertTrue(started.await(2, java.util.concurrent.TimeUnit.SECONDS));
            try {
                assertTimeoutPreemptively(java.time.Duration.ofSeconds(1), () -> assertTrue(repository.spawn().isEmpty()));
                assertThrows(IllegalStateException.class, () -> repository.spawn(location(30)));
            } finally { finish.countDown(); }
            save.get(2, java.util.concurrent.TimeUnit.SECONDS);
            assertEquals(location(20), repository.spawn().orElseThrow());
        }
    }
    @Test void uncertainSetupPreservesJournalOnShutdownAndRejectsLaterWrites() throws Exception {
        var repository = repository(); repository.load();
        var journal = new FileTransactionJournal(temporary, (phase, index) -> {
            if (phase.equals("REPLACED_FILE")) throw new java.io.IOException("disk failure");
        }); journal.recover();
        assertThrows(IllegalStateException.class, () -> repository.saveSetupTransaction(location(20), null, null, null, change -> {
            try { journal.commit(java.util.List.of(change)); }
            catch (java.io.IOException failure) { throw new IllegalStateException(failure); }
        }));
        assertTrue(repository.spawn().isEmpty());
        assertThrows(IllegalStateException.class, () -> repository.putWarp("late", location(30)));
        assertThrows(IllegalStateException.class, repository::flushOrThrow);
        String uncertain = Files.readString(temporary.resolve("locations.yml"));
        repository.close(); assertEquals(uncertain, Files.readString(temporary.resolve("locations.yml")));
        assertEquals("ROLLED_BACK", new FileTransactionJournal(temporary).recover().outcome());
        assertFalse(Files.exists(temporary.resolve("locations.yml")));
    }

    private static StoredLocation location(final double x) {
        return new StoredLocation("world", x, 80, 0, 0, 0, null, null);
    }
}
