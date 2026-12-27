package com.dravorax.essentialsdx.regional;

import com.dravora.multiregion.api.DravoraMultiRegionApi;
import com.dravora.multiregion.api.model.LogicalLocation;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.teleport.SafetyValidator;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.bukkit.Bukkit;
import org.bukkit.Location;

/** Read-only terrain work is delivered through OUR database, not MRDX internals.
 * One native load/search at a time. Timed-out native I/O retains that admission. */
final class RegionalTerrainWorker implements AutoCloseable {
    private final RegionalSettings settings;
    private final DravoraMultiRegionApi api;
    private final RegionalLedger ledger;
    private final PlayerWriteQueue writes;
    private final PlatformScheduler scheduler;
    private final UUID worker = UUID.randomUUID();
    private final AtomicBoolean busy = new AtomicBoolean(), closed = new AtomicBoolean();
    private final AtomicReference<PlatformScheduler.ChunkLease> retained = new AtomicReference<>();
    private final SafetyValidator safety = new SafetyValidator();
    private final java.util.function.Function<String, org.bukkit.World> worldLookup;
    private volatile long activeDeadline;
    RegionalTerrainWorker(RegionalSettings settings, DravoraMultiRegionApi api, RegionalLedger ledger,
                          PlayerWriteQueue writes, PlatformScheduler scheduler) {
        this(settings, api, ledger, writes, scheduler, Bukkit::getWorld);
    }
    RegionalTerrainWorker(RegionalSettings settings, DravoraMultiRegionApi api, RegionalLedger ledger,
                          PlayerWriteQueue writes, PlatformScheduler scheduler, java.util.function.Function<String, org.bukkit.World> worldLookup) {
        this.settings = settings; this.api = api; this.ledger = ledger; this.writes = writes; this.scheduler = scheduler;
        this.worldLookup = worldLookup;
    }
    void poll() {
        if (closed.get() || !busy.compareAndSet(false, true)) return;
        activeDeadline = 0;
        writes.submit(worker, () -> {
            for (String region : settings.servedRegions()) { var job = ledger.claim(region, worker); if (job.isPresent()) return job; }
            return Optional.<RegionalLedger.Job>empty();
        }).whenComplete((found, failure) -> {
            if (failure != null || closed.get() || found.isEmpty()) { busy.set(false); return; }
            var job = found.get(); var choice = settings.destinations().get(job.profile());
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(settings.timeoutSeconds());
            activeDeadline = deadline;
            CompletionStage<RegionalSettings.Point> result = choice == null || !choice.rtp() || !choice.region().equals(job.region())
                    ? CompletableFuture.completedFuture(null) : attempt(choice, deadline, 0);
            result.whenComplete((point, error) -> {
                release();
                writes.submit(worker, () -> { ledger.answer(job, worker, error == null ? point : null); return null; })
                        .whenComplete((ignored, answerFailure) -> busy.set(false));
            });
        });
    }
    private CompletionStage<RegionalSettings.Point> attempt(RegionalSettings.Destination choice, long deadline, int count) {
        if (closed.get() || count >= settings.attempts() || System.nanoTime() - deadline >= 0) return CompletableFuture.completedFuture(null);
        var random = ThreadLocalRandom.current();
        // Keep the complete support/neighbour footprint inside one owned chunk.
        int minChunkX = (int) Math.ceil((choice.minX() - 8.0) / 16), maxChunkX = Math.floorDiv(choice.maxX() - 8, 16);
        int minChunkZ = (int) Math.ceil((choice.minZ() - 8.0) / 16), maxChunkZ = Math.floorDiv(choice.maxZ() - 8, 16);
        if (minChunkX > maxChunkX || minChunkZ > maxChunkZ) return CompletableFuture.completedFuture(null);
        double x = random.nextInt(minChunkX, maxChunkX + 1) * 16.0 + 8.5;
        double z = random.nextInt(minChunkZ, maxChunkZ + 1) * 16.0 + 8.5;
        var logical = new LogicalLocation(choice.world(), x, choice.minY(), z, 0, 0);
        return RegionalStages.read(() -> api.regions().regionFor(logical)).thenCombine(RegionalStages.read(() -> api.regions().serverFor(logical.chunk())), (region, server) ->
                region.isPresent() && region.get().id().equals(choice.region()) && region.get().worldId().equals(choice.world()) && region.get().status().acceptsNewPlayers()
                        && server.isPresent() && server.get().regionId().equals(choice.region()) && server.get().acceptsNewPlayers() && server.get().id().equals(settings.serverId()))
                .thenCompose(owned -> owned ? probe(choice, x, z, deadline) : CompletableFuture.completedFuture(null))
                .thenCompose(point -> point == null ? attempt(choice, deadline, count + 1) : CompletableFuture.completedFuture(point));
    }
    private CompletionStage<RegionalSettings.Point> probe(RegionalSettings.Destination choice, double x, double z, long deadline) {
        var result = new CompletableFuture<RegionalSettings.Point>();
        var localLease = new AtomicReference<PlatformScheduler.ChunkLease>();
        scheduler.runGlobal(() -> {
            try {
            if (closed.get() || System.nanoTime() - deadline >= 0) { result.complete(null); return; }
            var world = worldLookup.apply(settings.worlds().getOrDefault(choice.world(), ""));
            if (world == null) { result.complete(null); return; }
            var column = new Location(world, x, choice.maxY(), z);
            int top = Math.min(choice.maxY(), world.getMaxHeight() - 1);
            var lease = scheduler.retainChunks(List.of(column), settings.generate());
            localLease.set(lease);
            retained.set(lease); if (closed.get()) lease.close();
            lease.ready().whenComplete((ready, error) -> {
                if (error != null || !Boolean.TRUE.equals(ready) || closed.get()) { result.complete(null); return; }
                scan(choice, column, top, deadline, result);
            });
            } catch (RuntimeException failure) { result.completeExceptionally(failure); }
        }, () -> result.complete(null));
        // Return the cleanup-dependent stage. A retry cannot acquire the next
        // lease before THIS lease closes, even with already-completed futures.
        return result.whenComplete((point, error) -> {
            var lease = localLease.getAndSet(null);
            if (lease != null) { retained.compareAndSet(lease, null); lease.close(); }
        });
    }
    private void scan(RegionalSettings.Destination choice, Location column, int from, long deadline, CompletableFuture<RegionalSettings.Point> result) {
        scheduler.runRegion(column, () -> {
            try {
                var world = column.getWorld();
                if (closed.get() || System.nanoTime() - deadline >= 0 || result.isDone()
                        || !safety.readable(column, SafetyValidator.Dimensions.STANDING, (cx, cz) -> scheduler.ownsChunk(world, cx, cz))) { result.complete(null); return; }
                int minimum = Math.max(world.getMinHeight(), choice.minY() - 2), y = from;
                for (int budget = 0; y >= minimum && budget < 16; y--, budget++) {
                    for (var point : safety.supportSurfaces(column, y, SafetyValidator.Dimensions.STANDING, (cx, cz) -> scheduler.ownsChunk(world, cx, cz))) {
                        if (point.getY() < choice.minY() || point.getY() > choice.maxY()) continue;
                        // The supplied API-1.2 runtime's final block-based check
                        // cannot accept fractional feet heights. Refuse these
                        // BEFORE a remote transfer can freeze the source player.
                        if (point.getY() != Math.rint(point.getY())) continue;
                        if (safety.safe(point, SafetyValidator.Dimensions.STANDING, (cx, cz) -> scheduler.ownsChunk(world, cx, cz))) {
                            result.complete(new RegionalSettings.Point(choice.world(), point.getX(), point.getY(), point.getZ(), 0, 0)); return;
                        }
                    }
                }
                if (y < minimum) result.complete(null); else scan(choice, column, y, deadline, result);
            } catch (RuntimeException failure) { result.completeExceptionally(failure); }
        }, () -> result.complete(null));
    }
    private void release() { var lease = retained.getAndSet(null); if (lease != null) lease.close(); }
    boolean stalled() { return busy.get() && activeDeadline != 0 && System.nanoTime() - activeDeadline >= 0; }
    @Override public void close() { closed.set(true); release(); }
}
