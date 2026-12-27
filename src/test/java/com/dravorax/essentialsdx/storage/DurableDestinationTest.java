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

class DurableDestinationTest {
    @TempDir Path directory;
    final StoredLocation first = new StoredLocation("world", 10, 80, 20, 0, 0, null, null);
    final StoredLocation second = new StoredLocation("world_nether", 30, 90, 40, 0, 0, null, null);
    final List<Runnable> tasks = new ArrayList<>();
    PlatformScheduler scheduler;

    LocationRepository repository() {
        var plugin = mock(JavaPlugin.class);
        when(plugin.getDataFolder()).thenReturn(directory.toFile());
        when(plugin.getLogger()).thenReturn(Logger.getLogger("DurableDestinationTest"));
        scheduler = mock(PlatformScheduler.class);
        doAnswer(call -> { tasks.add(call.getArgument(0)); return null; }).when(scheduler).runAsync(any(), any());
        var repository = new LocationRepository(plugin, scheduler, "locations.yml");
        repository.load(); return repository;
    }

    @Test void warpCreateUpdateDeletePublishOnlyAfterSaveAndSurviveReload() {
        var r = repository();
        var create = r.setWarpDurably("Market", first);
        assertFalse(create.isDone()); assertTrue(r.warp("market").isEmpty()); tasks.removeFirst().run();
        assertEquals(LocationRepository.DestinationChange.CREATED, create.join());
        assertEquals(first, repository().warp("market").orElseThrow());
        var update = r.setWarpDurably("MARKET", second);
        assertFalse(update.isDone()); assertEquals(first, r.warp("market").orElseThrow()); tasks.removeFirst().run();
        assertEquals(LocationRepository.DestinationChange.UPDATED, update.join());
        assertEquals(second, repository().warp("market").orElseThrow());
        var remove = r.removeWarpDurably("Market", second);
        assertFalse(remove.isDone()); assertEquals(second, r.warp("market").orElseThrow()); tasks.removeFirst().run();
        assertEquals(LocationRepository.DestinationChange.REMOVED, remove.join());
        assertTrue(repository().warp("market").isEmpty());
    }
    @Test void warpObserversOnlySeeCommittedDataAndCanUnsubscribe() {
        var r=repository();var seen=new ArrayList<Map<String,StoredLocation>>();
        Runnable cancel=r.onWarpsChanged(()->seen.add(r.warps()));
        var save=r.setWarpDurably("market",first);assertTrue(seen.isEmpty());tasks.removeFirst().run();save.join();
        assertEquals(List.of(Map.of("market",first)),seen);
        cancel.run();r.removeWarpDurably("market",first);tasks.removeFirst().run();assertEquals(1,seen.size());
    }

    @Test void bulkImportPublishesOneNotificationAfterItsEntireDurableCommit() {
        var r=repository();var seen=new ArrayList<Map<String,StoredLocation>>();
        r.onWarpsChanged(()->{
            assertTimeoutPreemptively(java.time.Duration.ofSeconds(1),r::warps,
                    "A refresh callback must not hold the write lock against region readers");
            assertEquals(r.warps(),repository().warps(),"Observer must see the committed file, not a staged import");
            seen.add(r.warps());
        });
        var incoming=new LinkedHashMap<String,StoredLocation>();incoming.put("market",first);incoming.put("nether",second);
        var result=r.importMissing(Map.of(UUID.randomUUID(),Map.of("base",first)),incoming,first);
        assertEquals(new LocationRepository.ImportResult(1,2,true),result);
        assertEquals(List.of(incoming),seen);
    }

    @Test void failedBulkImportDoesNotNotifyAndSuccessfulRetryNotifiesOnce() {
        var r=repository();r.putWarp("existing",first);var seen=new ArrayList<Map<String,StoredLocation>>();
        r.onWarpsChanged(()->seen.add(r.warps()));
        try(var disk=mockStatic(AtomicYamlStore.class,CALLS_REAL_METHODS)) {
            disk.when(()->AtomicYamlStore.write(any(),anyString(),anyString())).thenThrow(new java.io.IOException("disk full"));
            assertThrows(StorageUnavailableException.class,()->r.importMissing(Map.of(),Map.of("new",second),null));
        }
        assertTrue(seen.isEmpty());assertEquals(Map.of("existing",first),r.warps());
        r.importMissing(Map.of(),Map.of("new",second),null);
        assertEquals(List.of(Map.of("existing",first,"new",second)),seen);
    }

    @Test void homeOnlyDuplicateAndRejectedImportsDoNotInventWarpChanges() {
        var r=repository();r.putWarp("existing",first);var seen=new ArrayList<Map<String,StoredLocation>>();
        r.onWarpsChanged(()->seen.add(r.warps()));
        assertEquals(0,r.importMissing(Map.of(UUID.randomUUID(),Map.of("base",first)),Map.of(),null).warps());
        assertEquals(0,r.importMissing(Map.of(),Map.of("EXISTING",second),null).warps());
        assertThrows(IllegalArgumentException.class,()->r.importMissing(Map.of(),Map.of("bad.name",second),null));
        assertEquals(first,r.warp("existing").orElseThrow());assertTrue(seen.isEmpty());
    }

    @Test void observerFailureDoesNotUndoImportOrPreventOtherObservers() {
        var r=repository();var seen=new ArrayList<Map<String,StoredLocation>>();
        r.onWarpsChanged(()->{throw new IllegalStateException("retired view");});
        r.onWarpsChanged(()->seen.add(r.warps()));
        assertEquals(1,r.importMissing(Map.of(),Map.of("market",first),null).warps());
        assertEquals(List.of(Map.of("market",first)),seen);assertEquals(first,repository().warp("market").orElseThrow());
    }

    @Test void successfulLoadNotifiesChangedWarpViewsButUnchangedAndFailedLoadsDoNot() throws Exception {
        var r=repository();r.putWarp("market",first);var seen=new ArrayList<Map<String,StoredLocation>>();
        r.onWarpsChanged(()->seen.add(r.warps()));
        repository().putWarp("market",second);r.load();assertEquals(List.of(Map.of("market",second)),seen);
        r.load();assertEquals(1,seen.size());
        Files.writeString(directory.resolve("locations.yml"),"warps: [broken");
        assertThrows(RuntimeException.class,r::load);assertEquals(1,seen.size());assertEquals(second,r.warp("market").orElseThrow());
    }

    @Test void loadNotifiesWhenOnlyLibraryOrderingChanged() {
        var r=repository();r.putWarp("market",first);r.putWarp("nether",second);
        var writer=repository();writer.removeWarp("market");writer.putWarp("market",first);
        var seen=new ArrayList<List<String>>();r.onWarpsChanged(()->seen.add(List.copyOf(r.warps().keySet())));
        r.load();assertEquals(List.of(List.of("nether","market")),seen);
    }

    @Test void spawnKindsRemainIndependentAndInvisibleUntilCommit() {
        var r = repository();
        var regular = r.setSpawnDurably(first, false);
        assertFalse(regular.isDone()); assertTrue(r.spawn().isEmpty()); tasks.removeFirst().run();
        assertEquals(LocationRepository.DestinationChange.CREATED, regular.join());
        var welcome = r.setSpawnDurably(second, true);
        assertFalse(welcome.isDone()); assertTrue(r.firstSpawn().isEmpty()); tasks.removeFirst().run();
        assertEquals(LocationRepository.DestinationChange.CREATED, welcome.join());
        var reader = repository(); assertEquals(first, reader.spawn().orElseThrow()); assertEquals(second, reader.firstSpawn().orElseThrow());
        var update = r.setSpawnDurably(second, false); tasks.removeFirst().run();
        assertEquals(LocationRepository.DestinationChange.UPDATED, update.join());
        assertEquals(second, repository().spawn().orElseThrow());
    }

    @Test void staleDeletionAndInvalidNamesDoNotWrite() {
        var r = repository(); r.setWarpDurably("market", first); tasks.removeFirst().run();
        assertEquals(LocationRepository.DestinationChange.CONFLICT, r.removeWarpDurably("market", second).join());
        assertEquals(LocationRepository.DestinationChange.CONFLICT, r.removeWarpDurably("missing", null).join());
        assertEquals(LocationRepository.DestinationChange.INVALID_NAME, r.setWarpDurably("bad.name", first).join());
        assertEquals(LocationRepository.DestinationChange.INVALID_NAME, r.removeWarpDurably("bad.name", first).join());
        assertThrows(NullPointerException.class, () -> r.setSpawnDurably(null, false));
        assertTrue(tasks.isEmpty()); assertEquals(first, repository().warp("market").orElseThrow());
    }

    @Test void destinationSaveBlocksHomeAndSetupEditsWithoutBlockingReaders() {
        var r = repository(); var save = r.setSpawnDurably(first, false);
        assertThrows(StorageUnavailableException.class, () -> r.setHomeDurably(UUID.randomUUID(), "base", first, 5, false));
        assertThrows(StorageUnavailableException.class, () -> r.setWarpDurably("market", first));
        assertThrows(StorageUnavailableException.class, () -> r.setSpawnDurably(second, true));
        assertThrows(StorageUnavailableException.class, () -> r.saveSetupSpawns(first, first));
        try (var disk = mockStatic(AtomicYamlStore.class, CALLS_REAL_METHODS)) {
            disk.when(() -> AtomicYamlStore.write(any(), anyString(), anyString())).thenAnswer(call -> {
                assertTimeoutPreemptively(java.time.Duration.ofSeconds(1), () -> {
                    assertTrue(r.spawn().isEmpty()); assertTrue(r.warps().isEmpty());
                });
                return call.callRealMethod();
            });
            tasks.removeFirst().run();
        }
        assertEquals(LocationRepository.DestinationChange.CREATED, save.join());
    }

    @Test void diskFailureNeverPublishesAndRetrySucceeds() {
        var r = repository(); r.setSpawnDurably(first, true); tasks.removeFirst().run();
        var save = r.setSpawnDurably(second, true);
        try (var disk = mockStatic(AtomicYamlStore.class)) {
            disk.when(() -> AtomicYamlStore.write(any(), anyString(), anyString())).thenThrow(new java.io.IOException("disk full"));
            tasks.removeFirst().run();
        }
        assertThrows(CompletionException.class, save::join);
        assertEquals(first, r.firstSpawn().orElseThrow()); assertEquals(first, repository().firstSpawn().orElseThrow());
        var retry = r.setSpawnDurably(second, true); tasks.removeFirst().run();
        assertEquals(LocationRepository.DestinationChange.UPDATED, retry.join());
    }

    @Test void warpDeletionFailurePreservesDestination() {
        var r = repository(); r.setWarpDurably("market", first); tasks.removeFirst().run();
        var save = r.removeWarpDurably("market", first);
        try (var disk = mockStatic(AtomicYamlStore.class)) {
            disk.when(() -> AtomicYamlStore.write(any(), anyString(), anyString())).thenThrow(new java.io.IOException("disk full"));
            tasks.removeFirst().run();
        }
        assertThrows(CompletionException.class, save::join);
        assertEquals(first, r.warp("market").orElseThrow()); assertEquals(first, repository().warp("market").orElseThrow());
    }

    @Test void rejectedWorkersAndShutdownDoNotAcknowledgeOrPublish() {
        var r = repository();
        doAnswer(call -> { call.<Runnable>getArgument(1).run(); throw new RejectedExecutionException(); })
                .when(scheduler).runAsync(any(), any());
        var rejected = r.setWarpDurably("market", first);
        assertThrows(CompletionException.class, rejected::join); assertTrue(r.warps().isEmpty());
        doAnswer(call -> { tasks.add(call.getArgument(0)); return null; }).when(scheduler).runAsync(any(), any());
        var pending = r.setSpawnDurably(first, false); r.close(); tasks.removeFirst().run();
        assertThrows(CompletionException.class, pending::join); assertTrue(repository().spawn().isEmpty());
    }

    @Test void corruptOriginalIsPreservedWithoutPublish() throws Exception {
        var r = repository(); Files.writeString(directory.resolve("locations.yml"), "warps: [broken");
        var save = r.setWarpDurably("market", first); tasks.removeFirst().run();
        assertThrows(CompletionException.class, save::join); assertTrue(r.warps().isEmpty());
        assertEquals("warps: [broken", Files.readString(directory.resolve("locations.yml")));
    }

    @Test void olderQueuedSavePreservesAllCommittedDestinationsAndOtherOwners() {
        var r = repository(); var owner = UUID.randomUUID(); r.putHome(owner, "base", first);
        var warp = r.setWarpDurably("market", second); assertEquals(1, tasks.size()); tasks.removeFirst().run(); warp.join();
        r.setSpawnDurably(first, false); tasks.removeFirst().run();
        r.setSpawnDurably(second, true); tasks.removeFirst().run();
        var reader = repository(); assertEquals(first, reader.home(owner, "base").orElseThrow());
        assertEquals(second, reader.warp("market").orElseThrow());
        assertEquals(first, reader.spawn().orElseThrow()); assertEquals(second, reader.firstSpawn().orElseThrow());
    }
}
