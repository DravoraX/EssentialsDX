package com.dravorax.essentialsdx.rtp;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.dravorax.essentialsdx.api.model.StoredLocation;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.region.RegionProvider;
import com.dravorax.essentialsdx.region.RegionProviderRegistry;
import com.dravorax.essentialsdx.teleport.CooldownService;
import com.dravorax.essentialsdx.teleport.TeleportCoordinator;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

/** Explicit queues exercise asynchronous interleavings without sleeps or a running server. */
class DefaultRtpServiceTest {
    @Test void spigotMissingGeneratedNeighborhoodNeverStartsChunkGenerationOrBlockReads() {
        try(Fixture f=new Fixture()) {
            when(f.scheduler.supportsAsyncChunkLoading(any())).thenReturn(false);
            when(f.world.isChunkGenerated(anyInt(),anyInt())).thenReturn(false);
            var result=f.start(); f.runRegionTasks(); f.runEntityTasks();
            assertFalse(result.join()); assertTrue(f.loads.isEmpty());
            verify(f.scheduler,never()).retainChunks(anyList(),anyBoolean());
            verify(f.world,never()).getHighestBlockYAt(anyInt(),anyInt());
        }
    }
    @Test void spigotGeneratedNeighborhoodLoadsWithoutGenerationAndKeepsSafeHandoff() {
        try(Fixture f=new Fixture()) {
            when(f.scheduler.supportsAsyncChunkLoading(any())).thenReturn(false);
            when(f.world.isChunkGenerated(anyInt(),anyInt())).thenReturn(true);
            var result=f.start(); f.runRegionTasks(); assertEquals(1,f.loads.size());
            verify(f.scheduler).retainChunks(anyList(),eq(false));
            f.loadAndValidate(0); f.runEntityTasks(); f.transfer.complete(true); assertTrue(result.join());
        }
    }
    @Test void timeoutSettlesPlayerButRetainsBudgetUntilNativeLoadCompletes() {
        try (Fixture f = new Fixture()) {
            f.config.set("search.maximum-concurrent", 1);
            var result = f.start();
            f.deadline.get().run(); f.runEntityTasks();
            assertFalse(result.join()); assertEquals(0, f.service.activeSearches());
            assertEquals(1, f.service.occupiedSearchSlots());
            assertFalse(f.start().join()); assertEquals(1, f.loads.size());
            verify(f.messages).send(f.player, "rtp.timeout");
            verify(f.messages).send(f.player, "rtp.busy");
            f.loads.getFirst().complete(true);
            assertEquals(0, f.service.occupiedSearchSlots());
            assertTrue(f.regionTasks.isEmpty());
            assertFalse(f.start().isDone()); assertEquals(2, f.loads.size());
        }
    }

    @Test void timeoutBeforeQueuedHandoffCannotTeleportOrChargeCooldown() {
        try (Fixture f = new Fixture()) {
            var result = f.start(); f.loadAndValidate(0);
            f.deadline.get().run(); f.runEntityTasks();
            assertFalse(result.join()); assertEquals(0, f.service.occupiedSearchSlots());
            verify(f.teleports, never()).request(any(), any(), anyString(), any(BooleanSupplier.class));
            verify(f.cooldowns, never()).start(any(), anyString(), any());
        }
    }

    @Test void handoffCancelsSearchDeadlineWithoutInterruptingCountdown() {
        try (Fixture f = new Fixture()) {
            var result = f.start(); f.loadAndValidate(0); f.runEntityTasks();
            f.deadline.get().run(); // Deliberately race an already-dispatched timer callback.
            assertFalse(result.isDone()); assertEquals(0, f.service.occupiedSearchSlots());
            f.transfer.complete(true); assertTrue(result.join());
            verify(f.scheduledDeadline, atLeastOnce()).cancel(false);
        }
    }

    @Test void fractionalSupportIsUsedWithoutRoundingIntoTheBlockOrAir() {
        try (Fixture f = new Fixture()) {
            var slab = mock(Block.class); var shape = mock(org.bukkit.util.VoxelShape.class);
            when(slab.getType()).thenReturn(Material.STONE_SLAB);
            when(slab.getCollisionShape()).thenReturn(shape);
            when(shape.getBoundingBoxes()).thenReturn(List.of(new org.bukkit.util.BoundingBox(0, 0, 0, 1, .5, 1)));
            when(f.world.getBlockAt(anyInt(), eq(64), anyInt())).thenReturn(slab);
            f.worlds.set("destinations.overworld.minimum-y", 64);
            var result = f.start(); f.loadAndValidate(0); f.runEntityTasks(); f.transfer.complete(true);
            assertTrue(result.join());
            verify(f.teleports).request(eq(f.player), argThat((StoredLocation l) -> l.y() == 64.5), eq("rtp"), any(BooleanSupplier.class));
        }
    }

    @Test void impossibleBorderRejectsBeforePreparingOrLoadingChunks() {
        try (Fixture f = new Fixture()) {
            f.worlds.set("destinations.overworld.minimum-radius", 500);
            f.worlds.set("destinations.overworld.maximum-radius", 5000);
            when(f.world.getWorldBorder().getSize()).thenReturn(100.0);
            assertFalse(f.start().join());
            assertTrue(f.loads.isEmpty());
            verify(f.teleports, never()).prepare(any(Player.class), any(Runnable.class));
            verify(f.messages).send(eq(f.player), eq("rtp.invalid-area"), anyMap());
        }
    }

    @Test void tallColumnsYieldBetweenSlicesAndCancellationSkipsRemainingWork() {
        try (Fixture f = new Fixture()) {
            f.worlds.set("destinations.overworld.maximum-y", 100);
            when(f.world.getHighestBlockYAt(anyInt(), anyInt())).thenReturn(99);
            final var result = f.start();
            f.loads.getFirst().complete(true);
            f.regionTasks.remove().action().run(); // 100..85: no supporting terrain.
            assertFalse(result.isDone()); assertEquals(1, f.regionTasks.size());
            assertTrue(f.entityTasks.isEmpty()); assertEquals(1, f.loads.size());
            f.cancelPreparation(); clearInvocations(f.world);
            f.runRegionTasks(); f.runEntityTasks();
            assertFalse(result.join());
            verify(f.world, never()).getBlockAt(anyInt(), anyInt(), anyInt());
            verify(f.teleports, never()).request(eq(f.player), any(StoredLocation.class), anyString(), any(BooleanSupplier.class));
        }
    }

    @Test void slicedSearchFindsLowerGroundWithoutLoadingSameColumnAgain() {
        try (Fixture f = new Fixture()) {
            f.worlds.set("destinations.overworld.maximum-y", 100);
            when(f.world.getHighestBlockYAt(anyInt(), anyInt())).thenReturn(99);
            final var result = f.start();
            f.loadAndValidate(0); f.runEntityTasks(); f.transfer.complete(true);
            assertTrue(result.join()); assertEquals(1, f.loads.size());
            verify(f.teleports).request(eq(f.player), argThat((StoredLocation l) -> l.y() == 65), eq("rtp"), any(BooleanSupplier.class));
        }
    }

    @Test void foreignOrUnloadedChunksPreventEvenHeightMapReads() {
        for (boolean foreign : List.of(false, true)) {
            try (Fixture f = new Fixture()) {
                when(f.scheduler.ownsChunk(eq(f.world), anyInt(), anyInt())).thenReturn(!foreign);
                when(f.world.isChunkLoaded(anyInt(), anyInt())).thenReturn(foreign);
                final var result = f.start();
                f.loadAndValidate(0); f.loadAndValidate(1); f.runEntityTasks();
                assertTrue(result.isDone()); assertFalse(result.join());
                verify(f.world, never()).getHighestBlockYAt(anyInt(), anyInt());
                verify(f.world, never()).getBlockAt(anyInt(), anyInt(), anyInt());
                verify(f.teleports, never()).request(eq(f.player), any(StoredLocation.class), anyString(), any(BooleanSupplier.class));
                verify(f.cooldowns, never()).start(any(UUID.class), anyString(), any(Duration.class));
            }
        }
    }

    @Test void rapidDuplicateRequestsShareOneSearchAndOneChunkLoad() {
        try (Fixture f = new Fixture()) {
            final var first = f.start();
            for (int i = 0; i < 100; i++) assertSame(first, f.start());
            assertEquals(1, f.loads.size());
            verify(f.teleports).prepare(eq(f.player), any(Runnable.class));
            verify(f.messages).send(eq(f.player), eq("rtp.searching"), anyMap());
            assertFalse(first.isDone());

            f.loadAndValidate(0);
            f.runEntityTasks();
            f.transfer.complete(true);
            assertTrue(first.join());
            verify(f.teleports).request(eq(f.player), any(StoredLocation.class), eq("rtp"),
                    any(BooleanSupplier.class));
        }
    }

    @Test void blocksAreNotReadUntilChunkLoadAndOwningRegionCallbackComplete() {
        try (Fixture f = new Fixture()) {
            f.start();
            verify(f.world, never()).getHighestBlockYAt(anyInt(), anyInt());
            verify(f.world, never()).getBlockAt(any(Location.class));
            verify(f.world, never()).getBlockAt(anyInt(), anyInt(), anyInt());
            f.loads.getFirst().complete(true);
            assertEquals(1, f.regionTasks.size());
            verify(f.world, never()).getHighestBlockYAt(anyInt(), anyInt());
            verify(f.world, never()).getBlockAt(any(Location.class));
            verify(f.world, never()).getBlockAt(anyInt(), anyInt(), anyInt());

            f.runRegionTasks();
            verify(f.world).getHighestBlockYAt(anyInt(), anyInt());
            verify(f.world, atLeastOnce()).getBlockAt(anyInt(), eq(65), anyInt());
            verify(f.teleports, never()).request(eq(f.player), any(StoredLocation.class), anyString(),
                    any(BooleanSupplier.class));
        }
    }

    @Test void cancelledChunkLoadDoesNotValidateAndAllowsAnotherSearch() {
        try (Fixture f = new Fixture()) {
            final var first = f.start();
            f.cancelPreparation();
            assertFalse(first.join());
            assertNull(f.preparation.get());

            final var second = f.start();
            assertNotSame(first, second);
            final Runnable currentPreparation = f.preparation.get();
            f.loads.getFirst().complete(true);
            assertTrue(f.regionTasks.isEmpty());
            assertFalse(second.isDone());
            assertSame(currentPreparation, f.preparation.get());

            f.loadAndValidate(1);
            f.runEntityTasks();
            f.transfer.complete(true);
            assertTrue(second.join());
            verify(f.teleports, times(1)).request(eq(f.player), any(StoredLocation.class), eq("rtp"),
                    any(BooleanSupplier.class));
        }
    }

    @Test void cancelledQueuedEntityCallbackCannotReplaceANewerSearch() {
        try (Fixture f = new Fixture()) {
            final var first = f.start();
            f.loadAndValidate(0);
            assertEquals(1, f.entityTasks.size());
            f.cancelPreparation();

            final var second = f.start();
            final Runnable currentPreparation = f.preparation.get();
            f.runEntityTasks();
            assertFalse(first.join());
            assertFalse(second.isDone());
            assertSame(currentPreparation, f.preparation.get());
            verify(f.teleports, never()).request(eq(f.player), any(StoredLocation.class), anyString(),
                    any(BooleanSupplier.class));

            f.loadAndValidate(1);
            f.runEntityTasks();
            f.transfer.complete(true);
            assertTrue(second.join());
            verify(f.teleports, times(1)).request(eq(f.player), any(StoredLocation.class), eq("rtp"),
                    any(BooleanSupplier.class));
        }
    }

    @Test void revokedCommandPermissionBeforeEntityHandoffPreventsTeleport() {
        try (Fixture f = new Fixture()) {
            final var result = f.start();
            f.loadAndValidate(0);
            when(f.player.hasPermission("essentialsdx.command.rtp")).thenReturn(false);
            f.runEntityTasks();
            assertFalse(result.join());
            assertNull(f.preparation.get());
            verify(f.teleports, never()).request(eq(f.player), any(StoredLocation.class), anyString(),
                    any(BooleanSupplier.class));
            verify(f.cooldowns, never()).start(any(UUID.class), anyString(), any(Duration.class));
        }
    }

    @Test void revokedDestinationPermissionDuringChunkLoadPreventsTeleport() {
        try (Fixture f = new Fixture()) {
            final var result = f.start();
            when(f.player.hasPermission("essentialsdx.rtp.world.overworld")).thenReturn(false);
            f.loadAndValidate(0);
            f.runEntityTasks();
            assertFalse(result.join());
            verify(f.teleports, never()).request(eq(f.player), any(StoredLocation.class), anyString(),
                    any(BooleanSupplier.class));
        }
    }

    @Test void disabledModuleDuringChunkLoadPreventsTeleport() {
        try (Fixture f = new Fixture()) {
            final var result = f.start();
            f.config.set("enabled", false);
            f.loadAndValidate(0);
            f.runEntityTasks();
            assertFalse(result.join());
            verify(f.teleports, never()).request(eq(f.player), any(StoredLocation.class), anyString(),
                    any(BooleanSupplier.class));
        }
    }

    @Test void changedDestinationProfileInvalidatesAnAlreadySelectedCandidate() {
        try (Fixture f = new Fixture()) {
            final var result = f.start();
            f.loadAndValidate(0);
            f.worlds.set("destinations.overworld.maximum-radius", 25);
            f.runEntityTasks();
            assertFalse(result.join());
            verify(f.teleports, never()).request(eq(f.player), any(StoredLocation.class), anyString(),
                    any(BooleanSupplier.class));
        }
    }

    @Test void teleportReceivesALiveGuardForPermissionChangesAfterHandoff() {
        try (Fixture f = new Fixture()) {
            final var result = f.start();
            f.loadAndValidate(0);
            f.runEntityTasks();
            assertNotNull(f.transferGuard.get());
            assertTrue(f.transferGuard.get().getAsBoolean());
            when(f.player.hasPermission("essentialsdx.command.rtp")).thenReturn(false);
            assertFalse(f.transferGuard.get().getAsBoolean());
            f.transfer.complete(false);
            assertFalse(result.join());
            verify(f.cooldowns, never()).start(any(UUID.class), anyString(), any(Duration.class));
        }
    }

    @Test void shutdownSettlesPendingSearchAndIgnoresLateChunkCompletion() {
        try (Fixture f = new Fixture()) {
            final var result = f.start();
            f.service.close();
            assertFalse(result.join());
            assertNull(f.preparation.get());
            f.loads.getFirst().complete(true);
            assertTrue(f.regionTasks.isEmpty());
            assertFalse(f.start().join());
            assertEquals(1, f.loads.size());
            verify(f.teleports, never()).request(eq(f.player), any(StoredLocation.class), anyString(),
                    any(BooleanSupplier.class));
        }
    }

    @Test void entityRetirementSettlesSearchWithoutTeleporting() {
        try (Fixture f = new Fixture()) {
            final var result = f.start();
            f.loadAndValidate(0);
            when(f.player.isOnline()).thenReturn(false);
            f.entityTasks.remove().rejected().run();
            assertFalse(result.join());
            assertNull(f.preparation.get());
            verify(f.teleports, never()).request(eq(f.player), any(StoredLocation.class), anyString(),
                    any(BooleanSupplier.class));
        }
    }

    @Test void unavailableChunksStopAtConfiguredAttemptLimitWithoutCooldown() {
        try (Fixture f = new Fixture()) {
            final var result = f.start();
            f.loads.getFirst().complete(false);
            assertEquals(2, f.loads.size());
            f.loads.get(1).complete(false);
            assertEquals(2, f.loads.size());
            f.runEntityTasks();
            assertFalse(result.join());
            verify(f.messages).send(f.player, "rtp.exhausted");
            verify(f.cooldowns, never()).start(any(UUID.class), anyString(), any(Duration.class));
        }
    }

    @Test void cooldownStartsOnlyWhenTeleportSucceedsAndIsStartedExactlyOnce() {
        try (Fixture f = new Fixture()) {
            final var result = f.start();
            f.loadAndValidate(0);
            f.runEntityTasks();
            assertFalse(result.isDone());
            verify(f.cooldowns, never()).start(any(UUID.class), anyString(), any(Duration.class));
            f.transfer.complete(true);
            assertTrue(result.join());
            assertFalse(f.transfer.complete(true));
            verify(f.cooldowns).start(f.playerId, "rtp", Duration.ofSeconds(60));
            assertNull(f.preparation.get());
        }
    }

    private record Task(Runnable action, Runnable rejected) { }

    private static final class Fixture implements AutoCloseable {
        final MockedStatic<Bukkit> bukkit;
        final UUID playerId = UUID.randomUUID();
        final PlatformScheduler scheduler = mock(PlatformScheduler.class);
        final Player player = mock(Player.class);
        final World world = mock(World.class);
        final TeleportCoordinator teleports = mock(TeleportCoordinator.class);
        final CooldownService cooldowns = mock(CooldownService.class);
        final MessageService messages = mock(MessageService.class);
        final YamlConfiguration config = new YamlConfiguration();
        final YamlConfiguration worlds = new YamlConfiguration();
        final List<CompletableFuture<Boolean>> loads = new ArrayList<>();
        final List<PlatformScheduler.ChunkLease> leases = new ArrayList<>();
        final Queue<Task> regionTasks = new ArrayDeque<>();
        final Queue<Task> entityTasks = new ArrayDeque<>();
        final AtomicReference<Runnable> preparation = new AtomicReference<>();
        final AtomicReference<BooleanSupplier> transferGuard = new AtomicReference<>();
        final CompletableFuture<Boolean> transfer = new CompletableFuture<>();
        final java.util.concurrent.ScheduledExecutorService deadlines = mock(java.util.concurrent.ScheduledExecutorService.class);
        final java.util.concurrent.ScheduledFuture<?> scheduledDeadline = mock(java.util.concurrent.ScheduledFuture.class);
        final AtomicReference<Runnable> deadline = new AtomicReference<>();
        final DefaultRtpService service;

        Fixture() {
            bukkit = mockStatic(Bukkit.class);
            try { service = initialize(); }
            catch (final RuntimeException | Error failure) {
                // Constructor failures do not enter try-with-resources cleanup.
                // Release the static scope so one fixture error cannot poison others.
                bukkit.close();
                throw failure;
            }
        }

        private DefaultRtpService initialize() {
            bukkit.when(() -> Bukkit.getWorld("world")).thenReturn(world);
            bukkit.when(Bukkit::getLogger).thenReturn(Logger.getLogger("DefaultRtpServiceTest"));
            when(player.getUniqueId()).thenReturn(playerId);
            when(player.isOnline()).thenReturn(true);
            when(player.hasPermission("essentialsdx.command.rtp")).thenReturn(true);
            when(player.hasPermission("essentialsdx.rtp.world.overworld")).thenReturn(true);
            when(player.getWorld()).thenReturn(world);
            when(player.getLocation()).thenReturn(new Location(world, 0, 65, 0, 15, 20));
            when(world.getName()).thenReturn("world");
            when(world.getMinHeight()).thenReturn(-64);
            when(world.getMaxHeight()).thenReturn(320);
            when(world.getHighestBlockYAt(anyInt(), anyInt())).thenReturn(64);
            final WorldBorder border = mock(WorldBorder.class);
            when(world.getWorldBorder()).thenReturn(border);
            when(border.getCenter()).thenReturn(new Location(world, 0, 65, 0));
            when(border.getSize()).thenReturn(1000.0);
            when(border.isInside(any(Location.class))).thenReturn(true);
            when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
            when(scheduler.ownsChunk(eq(world), anyInt(), anyInt())).thenReturn(true);
            final Block air = mock(Block.class), floor = mock(Block.class);
            var emptyShape = mock(org.bukkit.util.VoxelShape.class);
            var floorShape = mock(org.bukkit.util.VoxelShape.class);
            when(emptyShape.getBoundingBoxes()).thenReturn(List.of());
            when(floorShape.getBoundingBoxes()).thenReturn(List.of(new org.bukkit.util.BoundingBox(0, 0, 0, 1, 1, 1)));
            when(air.getType()).thenReturn(Material.AIR); when(floor.getType()).thenReturn(Material.STONE);
            when(air.getCollisionShape()).thenReturn(emptyShape); when(floor.getCollisionShape()).thenReturn(floorShape);
            when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenAnswer(call -> call.<Integer>getArgument(1) <= 64 ? floor : air);

            config.set("enabled", true);
            config.set("commands.rtp", true);
            config.set("default-destination", "overworld");
            config.set("maximum-attempts", 2);
            worlds.set("destinations.overworld.enabled", true);
            worlds.set("destinations.overworld.world", "world");
            worlds.set("destinations.overworld.permission", "essentialsdx.rtp.world.overworld");
            worlds.set("destinations.overworld.minimum-radius", 0);
            worlds.set("destinations.overworld.maximum-radius", 10);
            worlds.set("destinations.overworld.minimum-y", 65);
            worlds.set("destinations.overworld.maximum-y", 65);
            final ConfigurationManager configurations = mock(ConfigurationManager.class);
            when(configurations.file("modules/rtp/config.yml")).thenReturn(config);
            when(configurations.file("modules/rtp/worlds.yml")).thenReturn(worlds);
            final RegionProviderRegistry regions = mock(RegionProviderRegistry.class);
            final RegionProvider provider = mock(RegionProvider.class);
            when(regions.active()).thenReturn(provider);
            when(provider.currentRegion(player)).thenReturn("local");
            when(cooldowns.remaining(playerId, "rtp")).thenReturn(Duration.ZERO);

            when(scheduler.supportsAsyncChunkLoading(any())).thenReturn(true);
            when(scheduler.retainChunks(anyList(), anyBoolean())).thenAnswer(call -> {
                final CompletableFuture<Boolean> load = new CompletableFuture<>();
                loads.add(load);
                var lease = mock(PlatformScheduler.ChunkLease.class);
                leases.add(lease); when(lease.ready()).thenReturn(load);
                return lease;
            });
            doAnswer(call -> {
                regionTasks.add(new Task(call.getArgument(1), call.getArgument(2)));
                return null;
            }).when(scheduler).runRegion(any(Location.class), any(Runnable.class), any(Runnable.class));
            doAnswer(call -> {
                entityTasks.add(new Task(call.getArgument(1), call.getArgument(2)));
                return null;
            }).when(scheduler).runEntity(eq(player), any(Runnable.class), any(Runnable.class));
            // Mirror the coordinator's token ownership: completing an older search
            // must not release the preparation installed by a later search.
            when(teleports.prepare(eq(player), any(Runnable.class))).thenAnswer(call -> {
                final Runnable previous = preparation.getAndSet(call.getArgument(1));
                if (previous != null) previous.run();
                return true;
            });
            doAnswer(call -> {
                preparation.compareAndSet(call.getArgument(1), null);
                return null;
            }).when(teleports).finishPreparation(eq(playerId), any(Runnable.class));
            when(teleports.request(eq(player), any(StoredLocation.class), eq("rtp"),
                    any(BooleanSupplier.class))).thenAnswer(call -> {
                transferGuard.set(call.getArgument(3));
                return transfer;
            });
            doAnswer(call -> { deadline.set(call.getArgument(0)); return scheduledDeadline; }).when(deadlines)
                    .schedule(any(Runnable.class), anyLong(), eq(java.util.concurrent.TimeUnit.SECONDS));
            return new DefaultRtpService(configurations, scheduler, regions, teleports, cooldowns, messages, deadlines);
        }

        CompletableFuture<Boolean> start() {
            return service.randomTeleport(player).toCompletableFuture();
        }

        void cancelPreparation() {
            final Runnable cancel = preparation.getAndSet(null);
            assertNotNull(cancel);
            cancel.run();
        }

        void loadAndValidate(final int index) {
            assertTrue(loads.get(index).complete(true));
            runRegionTasks();
        }

        void runRegionTasks() { drain(regionTasks); }

        void runEntityTasks() { drain(entityTasks); }

        private static void drain(final Queue<Task> tasks) {
            for (int guard = 0; !tasks.isEmpty() && guard < 20; guard++) tasks.remove().action().run();
            assertTrue(tasks.isEmpty(), "Unexpected unbounded callback scheduling");
        }

        @Override public void close() {
            try { service.close(); }
            finally { bukkit.close(); }
        }
    }
}
