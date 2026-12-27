package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.dravora.multiregion.api.*;
import com.dravora.multiregion.api.model.*;
import com.dravora.multiregion.api.region.RegionService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.*;
import java.util.concurrent.*;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.util.*;
import org.junit.jupiter.api.Test;

class RegionalTerrainWorkerTest {
    private static final class Fixture implements AutoCloseable {
        final RegionalLedger ledger = mock(RegionalLedger.class); final PlatformScheduler scheduler = mock(PlatformScheduler.class);
        final DravoraMultiRegionApi api = mock(DravoraMultiRegionApi.class); final RegionService regions = mock(RegionService.class);
        final World world = mock(World.class); final PlayerWriteQueue writes = new PlayerWriteQueue();
        final RegionalLedger.Job job = new RegionalLedger.Job(UUID.randomUUID(), UUID.randomUUID(), "eu", "eu-overworld", "SEARCHING", null, null);
        final PlatformScheduler.ChunkLease lease = mock(PlatformScheduler.ChunkLease.class);
        final CompletableFuture<Boolean> loaded = new CompletableFuture<>(); final RegionalTerrainWorker worker;
        Fixture() throws Exception { this(1); }
        Fixture(int attempts) throws Exception {
            var yaml = RegionalSettingsTest.defaults(); yaml.set("enabled", true); yaml.set("destinations.eu-overworld.enabled", true); yaml.set("rtp.maximum-attempts", attempts);
            yaml.set("destinations.eu-overworld.rtp.min-y", 64); yaml.set("destinations.eu-overworld.rtp.max-y", 65);
            when(api.regions()).thenReturn(regions); when(ledger.claim(anyString(), any())).thenReturn(Optional.of(job));
            when(regions.regionFor(any())).thenReturn(CompletableFuture.completedFuture(Optional.of(new Region("eu", "Europe", "survival", RegionStatus.ONLINE, 1, 1))));
            when(regions.serverFor(any())).thenReturn(CompletableFuture.completedFuture(Optional.of(new RegionalServer("eu-survival", "eu", "proxy", "Proxy", RegionalServer.Status.ONLINE, 1, 50))));
            doAnswer(call -> { ((Runnable) call.getArgument(0)).run(); return null; }).when(scheduler).runGlobal(any(), any());
            doAnswer(call -> { ((Runnable) call.getArgument(1)).run(); return null; }).when(scheduler).runRegion(any(), any(), any());
            when(scheduler.retainChunks(anyList(), anyBoolean())).thenReturn(lease); when(lease.ready()).thenReturn(loaded);
            when(world.getMinHeight()).thenReturn(-64); when(world.getMaxHeight()).thenReturn(320); when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
            when(scheduler.ownsChunk(eq(world), anyInt(), anyInt())).thenReturn(true);
            var border = mock(WorldBorder.class); when(world.getWorldBorder()).thenReturn(border); when(border.getSize()).thenReturn(60_000_000.0); when(border.getCenter()).thenReturn(new Location(world, 0, 0, 0));
            worker = new RegionalTerrainWorker(RegionalSettings.parse(yaml), api, ledger, writes, scheduler, ignored -> world);
        }
        @Override public void close() { worker.close(); loaded.complete(false); writes.close(); }
    }
    @Test void foreignWorkerAndUnavailableRegionNeverLoadOrReadTerrain() throws Exception {
        for (boolean foreign : List.of(true, false)) try (var f = new Fixture()) {
            if (foreign) when(f.regions.serverFor(any())).thenReturn(CompletableFuture.completedFuture(Optional.of(new RegionalServer("sa-worker", "eu", "proxy", "Proxy", RegionalServer.Status.ONLINE, 1, 50))));
            else when(f.regions.regionFor(any())).thenReturn(CompletableFuture.completedFuture(Optional.of(new Region("eu", "Europe", "survival", RegionStatus.DRAINING, 1, 1))));
            f.worker.poll(); verify(f.ledger, timeout(3000)).answer(eq(f.job), any(), isNull());
            verify(f.scheduler, never()).retainChunks(anyList(), anyBoolean()); verify(f.world, never()).getBlockAt(anyInt(), anyInt(), anyInt());
        }
    }
    @Test void outstandingNativeLoadRetainsAdmissionAcrossPollingAndShutdownReleasesLease() throws Exception {
        try (var f = new Fixture()) {
            f.worker.poll(); verify(f.scheduler, timeout(3000)).retainChunks(anyList(), eq(false));
            for (int i = 0; i < 100; i++) f.worker.poll(); verify(f.ledger, times(1)).claim(anyString(), any());
            f.worker.close(); verify(f.lease, atLeastOnce()).close();
            f.loaded.complete(false); verify(f.ledger, timeout(3000)).answer(eq(f.job), any(), isNull());
        }
    }
    @Test void fractionalCandidateIsRefusedBeforeTheStricterRuntimeCouldStartAHandoff() throws Exception {
        try (var f = new Fixture()) {
            var air = mock(Block.class); var empty = mock(VoxelShape.class); when(air.getType()).thenReturn(Material.AIR); when(air.getCollisionShape()).thenReturn(empty); when(empty.getBoundingBoxes()).thenReturn(List.of());
            var slab = mock(Block.class); var shape = mock(VoxelShape.class); when(slab.getType()).thenReturn(Material.OAK_SLAB); when(slab.getCollisionShape()).thenReturn(shape); when(shape.getBoundingBoxes()).thenReturn(List.of(new BoundingBox(0,0,0,1,.5,1)));
            when(f.world.getBlockAt(anyInt(), anyInt(), anyInt())).thenAnswer(call -> call.<Integer>getArgument(1) == 64 ? slab : air);
            f.loaded.complete(true); f.worker.poll();
            verify(f.ledger, timeout(3000)).answer(eq(f.job), any(), isNull());
            verify(f.scheduler, atLeastOnce()).runRegion(any(), any(), any()); verify(f.lease, atLeastOnce()).close();
        }
    }
    @Test void wholeHeightSupportReturnsManagedLogicalCoordinates() throws Exception {
        try (var f = new Fixture()) {
            var air=mock(Block.class);var empty=mock(VoxelShape.class);when(air.getType()).thenReturn(Material.AIR);when(air.getCollisionShape()).thenReturn(empty);when(empty.getBoundingBoxes()).thenReturn(List.of());
            var ground=mock(Block.class);var cube=mock(VoxelShape.class);when(ground.getType()).thenReturn(Material.STONE);when(ground.getCollisionShape()).thenReturn(cube);when(cube.getBoundingBoxes()).thenReturn(List.of(new BoundingBox(0,0,0,1,1,1)));
            when(f.world.getBlockAt(anyInt(),anyInt(),anyInt())).thenAnswer(call->call.<Integer>getArgument(1)==64?ground:air);
            f.loaded.complete(true);f.worker.poll();
            verify(f.ledger,timeout(3000)).answer(eq(f.job),any(),argThat(point->point!=null&&point.y()==65&&point.worldId().equals("survival")));
        }
    }
    @Test void unreadableOwnerChunkFailsBeforeAnyBlockInspection() throws Exception {
        try (var f = new Fixture()) {
            when(f.scheduler.ownsChunk(eq(f.world), anyInt(), anyInt())).thenReturn(false);
            f.loaded.complete(true); f.worker.poll(); verify(f.ledger, timeout(3000)).answer(eq(f.job), any(), isNull());
            verify(f.world, never()).getBlockAt(anyInt(), anyInt(), anyInt());
        }
    }
    @Test void synchronousFailureReleasesEachLeaseBeforeAcquiringTheNext() throws Exception {
        try (var f = new Fixture(2)) {
            var acquired = new java.util.concurrent.atomic.AtomicInteger(); var released = new java.util.concurrent.atomic.AtomicInteger();
            var air = mock(Block.class); var shape = mock(VoxelShape.class); when(air.getType()).thenReturn(Material.AIR); when(air.getCollisionShape()).thenReturn(shape); when(shape.getBoundingBoxes()).thenReturn(List.of());
            when(f.world.getBlockAt(anyInt(), anyInt(), anyInt())).thenReturn(air);
            when(f.scheduler.retainChunks(anyList(), anyBoolean())).thenAnswer(call -> {
                assertEquals(acquired.get(), released.get(), "Previous candidate still owns a lease"); acquired.incrementAndGet();
                var lease = mock(PlatformScheduler.ChunkLease.class); var once = new java.util.concurrent.atomic.AtomicBoolean();
                when(lease.ready()).thenReturn(CompletableFuture.completedFuture(true)); doAnswer(close -> { if (once.compareAndSet(false,true)) released.incrementAndGet(); return null; }).when(lease).close(); return lease;
            });
            f.worker.poll(); verify(f.ledger, timeout(3000)).answer(eq(f.job), any(), isNull()); assertEquals(2, acquired.get()); assertEquals(2, released.get());
        }
    }
}
