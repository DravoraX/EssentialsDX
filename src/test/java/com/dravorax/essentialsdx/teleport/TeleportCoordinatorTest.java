package com.dravorax.essentialsdx.teleport;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.dravorax.essentialsdx.api.model.StoredLocation;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.region.RegionProvider;
import com.dravorax.essentialsdx.region.RegionProviderRegistry;
import com.dravorax.essentialsdx.user.UserStateService;
import java.util.ArrayDeque;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.BoundingBox;
import org.junit.jupiter.api.Test;

class TeleportCoordinatorTest {
    public interface AsyncTeleportPlayer extends Player {
        CompletableFuture<Boolean> teleportAsync(Location destination);
    }

    @Test void disconnectRetiresANativeTeleportEvenWhenItsFutureNeverReplies() {
        var f = new Fixture(false, mock(AsyncTeleportPlayer.class));
        var nativeResult = new CompletableFuture<Boolean>();
        when(((AsyncTeleportPlayer) f.player).teleportAsync(any(Location.class))).thenReturn(nativeResult);
        var result = f.coordinator.request(f.player, f.destination, "home").toCompletableFuture();
        f.load.complete(true);
        f.runEntityTasks();
        assertFalse(result.isDone());
        assertEquals(1, f.coordinator.activeOperations());
        f.coordinator.removePlayer(f.player);
        assertEquals(0, f.coordinator.activeOperations());
        assertFalse(result.join());
        assertFalse(nativeResult.isDone());
        nativeResult.complete(true);
        verify(f.users, never()).previousLocation(any(), any(StoredLocation.class));
    }
    @Test void frozenTravelDoesNotReachNativeMovementOrAllocateTerrainWork() {
        var f=new Fixture();f.moderationRestriction.set("moderation.frozen");
        for(String reason:java.util.List.of("spawn","home","warp","tpa","tpahere","back","rtp","hub","test"))
            assertFalse(f.coordinator.request(f.player,f.destination,reason).toCompletableFuture().join(),reason);
        assertFalse(f.coordinator.requestImmediate(f.player,f.destination,"first-join-spawn").toCompletableFuture().join());
        assertFalse(f.coordinator.prepare(f.player,mock(Runnable.class)));
        verify(f.scheduler,never()).retainChunks(anyList());verify(f.player,never()).teleport(any(Location.class));
    }
    @Test void moderationAppliedWhileAwaitingFinalOwnerCallbackPreventsNativeHandoff() {
        var f=new Fixture();var result=f.coordinator.request(f.player,f.destination,"home").toCompletableFuture();
        f.load.complete(true);f.moderationRestriction.set("moderation.jailed");f.runEntityTasks();
        assertFalse(result.join());verify(f.player,never()).teleport(any(Location.class));
        assertEquals(0,f.coordinator.activeOperations());
    }
    @Test void localOnlyVisitNeverFallsBackToProviderTransfer() {
        var f = new Fixture();
        when(f.provider.isLocal(f.destination)).thenReturn(false);
        assertFalse(f.coordinator.requestImmediateLocal(f.player, f.destination, "case-visit", () -> true)
                .toCompletableFuture().join());
        verify(f.provider, never()).prepareTransfer(any(), any());
        verify(f.scheduler, never()).retainChunks(anyList());
        verify(f.player, never()).teleport(any(Location.class));
        assertEquals(0, f.coordinator.activeOperations());
    }
    @Test void movementDuringDestinationValidationCancelsAndSkipsLateChunkCompletion() {
        final Fixture f = new Fixture();
        final var result = f.coordinator.request(f.player, f.destination, "test").toCompletableFuture();
        f.coordinator.onMove(f.player, new Location(f.terrain.world, .11, 70, 0));
        assertFalse(result.join());
        f.load.complete(true); f.runEntityTasks();
        verify(f.player, never()).teleport(any(Location.class));
    }

    @Test void countdownIgnoresRotationAndNoiseButCancelsWalkingInsideOneBlock() {
        final Fixture f = new Fixture();
        f.config.set("delay-seconds", 3);
        final var result = f.coordinator.request(f.player, f.destination, "test").toCompletableFuture();
        f.coordinator.onMove(f.player, new Location(f.terrain.world, .03, 70.02, .03, 180, 90));
        assertFalse(result.isDone());
        f.coordinator.onMove(f.player, new Location(f.terrain.world, .2, 70, 0));
        assertFalse(result.join());
        verify(f.scheduler, never()).retainChunks(anyList());
    }

    @Test void movementCancelsPreparationAndStaleTokenCannotCancelItsReplacement() {
        final Fixture f = new Fixture();
        final Runnable older = mock(Runnable.class), current = mock(Runnable.class);
        assertTrue(f.coordinator.prepare(f.player, older));
        assertTrue(f.coordinator.prepare(f.player, current));
        f.coordinator.finishPreparation(f.player.getUniqueId(), older);
        f.coordinator.onMove(f.player, new Location(f.terrain.world, 0, 70.11, 0));
        verify(older).run(); verify(current).run();
        assertFalse(f.coordinator.cancel(f.player));
    }

    @Test void movementBypassAndDisabledMovementKeepTheCountdown() {
        for (boolean bypass : new boolean[] {false, true}) {
            final Fixture f = new Fixture();
            f.config.set("delay-seconds", 3);
            f.config.set("cancel-on-movement", bypass);
            when(f.player.hasPermission("essentialsdx.teleport.move.bypass")).thenReturn(bypass);
            final var result = f.coordinator.request(f.player, f.destination, "test").toCompletableFuture();
            f.coordinator.onMove(f.player, new Location(f.terrain.world, 3, 72, 0));
            assertFalse(result.isDone());
            f.coordinator.close();
            assertFalse(result.join());
        }
    }

    @Test void combatCancelsValidationAndRejectsNewRequestsAndPreparation() {
        final Fixture f = new Fixture();
        final var result = f.coordinator.request(f.player, f.destination, "home").toCompletableFuture();
        f.coordinator.onCombat(f.player);
        assertFalse(result.join());
        f.load.complete(true); f.runEntityTasks();
        assertFalse(f.coordinator.request(f.player, f.destination, "home").toCompletableFuture().join());
        assertFalse(f.coordinator.prepare(f.player, mock(Runnable.class)));
        verify(f.player, never()).teleport(any(Location.class));
        assertEquals(0, f.coordinator.activeOperations());
    }

    @Test void combatCancelsPreparationAndCountdownWhileQuitClearsTheTag() {
        final Fixture f = new Fixture();
        final Runnable cancel = mock(Runnable.class);
        assertTrue(f.coordinator.prepare(f.player, cancel));
        f.coordinator.onCombat(f.player);
        verify(cancel).run();
        f.coordinator.removePlayer(f.player);
        f.config.set("delay-seconds", 3);
        final var result = f.coordinator.request(f.player, f.destination, "home").toCompletableFuture();
        assertFalse(result.isDone());
        f.coordinator.onCombat(f.player);
        assertFalse(result.join());
    }

    @Test void combatBypassDisabledProtectionAndExcludedReasonsAllowTravel() {
        for (int mode = 0; mode < 3; mode++) {
            final Fixture f = new Fixture();
            if (mode == 0) when(f.player.hasPermission("essentialsdx.teleport.combat.bypass")).thenReturn(true);
            if (mode == 1) f.config.set("combat.enabled", false);
            if (mode == 2) f.config.set("combat.blocked-reasons", java.util.List.of("rtp"));
            f.coordinator.onCombat(f.player);
            final var result = f.coordinator.request(f.player, f.destination, "home").toCompletableFuture();
            f.load.complete(true); f.runEntityTasks();
            assertTrue(result.join());
        }
    }

    @Test void revokingCombatBypassBeforeEntityCommitPreventsTravel() {
        final Fixture f = new Fixture();
        when(f.player.hasPermission("essentialsdx.teleport.combat.bypass")).thenReturn(true);
        f.coordinator.onCombat(f.player);
        final var result = f.coordinator.request(f.player, f.destination, "home").toCompletableFuture();
        f.load.complete(true);
        when(f.player.hasPermission("essentialsdx.teleport.combat.bypass")).thenReturn(false);
        f.runEntityTasks();
        assertFalse(result.join());
        verify(f.player, never()).teleport(any(Location.class));
    }

    @Test void homeRecoveryUsesFractionalSurfaceWithoutChangingStoredDestination() {
        final Fixture f = new Fixture(true);
        f.terrain.put(100, 64, 200, Material.OAK_SLAB, new BoundingBox(0, 0, 0, 1, .5, 1));
        var destination = f.home();
        var result = f.coordinator.request(f.player, destination, "home").toCompletableFuture();
        f.load.complete(true); f.runEntityTasks();
        assertTrue(result.join());
        verify(f.player).teleport(argThat((Location l) -> l.getY() == 64.5 && l.getYaw() == 45));
        assertEquals(64, destination.y());
        verify(f.users).previousLocation(eq(f.player.getUniqueId()), any(StoredLocation.class));
        assertEquals(0, f.coordinator.activeOperations());
    }

    @Test void unsafeWarpDoesNotUseHomeRecovery() {
        final Fixture f = new Fixture(true);
        when(f.player.hasPermission("essentialsdx.command.warp")).thenReturn(true);
        f.terrain.put(100, 64, 200, Material.STONE, SafetyValidatorTest.Terrain.CUBE);
        var result = f.coordinator.request(f.player, f.home(), "warp").toCompletableFuture();
        f.load.complete(true); f.runEntityTasks();
        assertFalse(result.join());
        verify(f.player, never()).teleport(any(Location.class));
        verify(f.scheduler, times(1)).retainChunks(anyList());
    }

    @Test void disabledRecoveryRejectsBlockedHomeAndNearbyRecoveryUsesSeparateColumn() {
        for (boolean recovery : new boolean[] {false, true}) {
            final Fixture f = new Fixture(true);
            f.config.set("safe-recovery.enabled", recovery);
            f.config.set("safe-recovery.vertical-radius", 0);
            f.terrain.put(100, 64, 200, Material.STONE, SafetyValidatorTest.Terrain.CUBE);
            var result = f.coordinator.request(f.player, f.home(), "home").toCompletableFuture();
            f.load.complete(true); f.runEntityTasks();
            assertEquals(recovery, result.join());
            if (recovery) {
                verify(f.scheduler, times(2)).retainChunks(anyList());
                verify(f.player).teleport(argThat((Location l) -> l.getX() == 99.5 && l.getY() == 64 && l.getZ() == 200.5));
            } else verify(f.player, never()).teleport(any(Location.class));
        }
    }

    @Test void configuredRecoveryBudgetStopsSearchWithoutMoving() {
        final Fixture f = new Fixture(true);
        f.config.set("safe-recovery.maximum-checks", 1);
        f.terrain.put(100, 64, 200, Material.STONE, SafetyValidatorTest.Terrain.CUBE);
        var result = f.coordinator.request(f.player, f.home(), "home").toCompletableFuture();
        f.load.complete(true); f.runEntityTasks();
        assertFalse(result.join());
        verify(f.scheduler, times(1)).retainChunks(anyList());
        verify(f.player, never()).teleport(any(Location.class));
    }

    @Test void cancelledBetweenRecoveryColumnsCannotReadOrMoveAgain() {
        final Fixture f = new Fixture(true);
        f.config.set("safe-recovery.vertical-radius", 0);
        f.terrain.put(100, 64, 200, Material.STONE, SafetyValidatorTest.Terrain.CUBE);
        final CompletableFuture<Boolean> nextLoad = new CompletableFuture<>();
        var firstLease = mock(PlatformScheduler.ChunkLease.class); when(firstLease.ready()).thenReturn(f.load);
        var secondLease = mock(PlatformScheduler.ChunkLease.class); when(secondLease.ready()).thenReturn(nextLoad);
        when(f.scheduler.retainChunks(anyList())).thenReturn(firstLease).thenReturn(secondLease);
        var result = f.coordinator.request(f.player, f.home(), "home").toCompletableFuture();
        f.load.complete(true);
        verify(f.scheduler, times(2)).retainChunks(anyList());
        assertTrue(f.coordinator.cancel(f.player));
        clearInvocations(f.terrain.world);
        nextLoad.complete(true); f.runEntityTasks();
        assertFalse(result.join());
        verify(f.terrain.world, never()).getBlockAt(anyInt(), anyInt(), anyInt());
        verify(f.player, never()).teleport(any(Location.class));
    }

    @Test void foreignChunksNeverReadTerrainEvenDuringRecovery() {
        final Fixture f = new Fixture(true);
        f.config.set("safe-recovery.horizontal-radius", 1);
        when(f.scheduler.ownsChunk(any(World.class), anyInt(), anyInt())).thenReturn(false);
        var result = f.coordinator.request(f.player, f.home(), "home").toCompletableFuture();
        f.load.complete(true); f.runEntityTasks();
        assertFalse(result.join());
        verify(f.scheduler, times(9)).retainChunks(anyList());
        verify(f.terrain.world, never()).getBlockAt(anyInt(), anyInt(), anyInt());
        verify(f.player, never()).teleport(any(Location.class));
    }

    @Test void revokedHomePermissionAfterCollisionValidationPreventsMovement() {
        final Fixture f = new Fixture(true);
        var result = f.coordinator.request(f.player, f.home(), "home").toCompletableFuture();
        f.load.complete(true);
        when(f.player.hasPermission("essentialsdx.command.home")).thenReturn(false);
        f.runEntityTasks();
        assertFalse(result.join());
        verify(f.player, never()).teleport(any(Location.class));
    }

    @Test void growingPlayerAndInvalidDimensionsSettleInsteadOfLeavingBusyOperation() {
        for (double width : new double[] {1.2, 20}) {
            final Fixture f = new Fixture(true);
            var result = f.coordinator.request(f.player, f.home(), "home").toCompletableFuture();
            f.load.complete(true);
            when(f.player.getBoundingBox()).thenReturn(new BoundingBox(0, 0, 0, width, 1.8, width));
            f.runEntityTasks();
            assertTrue(result.isDone()); assertFalse(result.join());
            assertEquals(0, f.coordinator.activeOperations());
            verify(f.player, never()).teleport(any(Location.class));
        }
    }

    @Test void unloadedWorldBeforeEntityHandoffPreventsMovement() {
        final Fixture f = new Fixture(true);
        var result = f.coordinator.request(f.player, f.home(), "home").toCompletableFuture();
        f.load.complete(true);
        when(f.server.getWorld("world")).thenReturn(null);
        f.runEntityTasks();
        assertFalse(result.join());
        verify(f.player, never()).teleport(any(Location.class));
    }

    @Test void cancelledQueuedTeleportNeverMovesOrSavesBackLocation() {
        final Fixture f = new Fixture();
        final var result = f.coordinator.request(f.player, f.destination, "test").toCompletableFuture();
        f.load.complete(true);
        assertEquals(1, f.entityTasks.size());
        assertTrue(f.coordinator.cancel(f.player));
        f.runEntityTasks();
        assertFalse(result.join());
        verify(f.player, never()).teleport(any(Location.class));
        verifyNoInteractions(f.users);
        assertEquals(0, f.coordinator.activeOperations());
        assertEquals(0, f.coordinator.completedOperations());
    }

    @Test void replacementCannotBeOvertakenByOldQueuedTeleport() {
        final Fixture f = new Fixture();
        final var first = f.coordinator.request(f.player, f.destination, "test").toCompletableFuture();
        f.load.complete(true);
        final StoredLocation newer = new StoredLocation("world", 30, 70, 30, 0, 0, "local", null);
        final var second = f.coordinator.request(f.player, newer, "test").toCompletableFuture();
        f.runEntityTasks();
        assertFalse(first.join());
        assertTrue(second.join());
        verify(f.player).teleport(argThat((org.bukkit.Location location) -> location.getBlockX() == 30));
        verify(f.player, times(1)).teleport(any(Location.class));
        verify(f.users).previousLocation(eq(f.player.getUniqueId()), any(StoredLocation.class));
        assertEquals(0, f.coordinator.activeOperations());
    }

    @Test void revokedGuardBetweenRegionValidationAndEntityCallbackCancelsMovement() {
        final Fixture f = new Fixture();
        final AtomicBoolean allowed = new AtomicBoolean(true);
        final var result = f.coordinator.request(f.player, f.destination, "test", allowed::get).toCompletableFuture();
        f.load.complete(true);
        allowed.set(false);
        f.runEntityTasks();
        assertFalse(result.join());
        verify(f.player, never()).teleport(any(Location.class));
    }

    @Test void disconnectOrShutdownDuringChunkLoadSettlesAndSkipsRegionWork() {
        final Fixture f = new Fixture();
        final var result = f.coordinator.request(f.player, f.destination, "test").toCompletableFuture();
        f.coordinator.close();
        f.load.complete(true);
        assertFalse(result.join());
        verify(f.scheduler, never()).runRegion(any(Location.class), any(Runnable.class), any(Runnable.class));
        verify(f.player, never()).teleport(any(Location.class));
        assertEquals(0, f.coordinator.activeOperations());
    }

    private static final class Fixture {
        final PlatformScheduler scheduler = mock(PlatformScheduler.class);
        final Player player;
        final UserStateService users = mock(UserStateService.class);
        final CompletableFuture<Boolean> load = new CompletableFuture<>();
        final Queue<Runnable> entityTasks = new ArrayDeque<>();
        final SafetyValidatorTest.Terrain terrain = new SafetyValidatorTest.Terrain();
        final Server server = mock(Server.class);
        final YamlConfiguration config = new YamlConfiguration();
        final java.util.concurrent.atomic.AtomicReference<String> moderationRestriction = new java.util.concurrent.atomic.AtomicReference<>();
        final TeleportCoordinator coordinator;
        final RegionProvider provider = mock(RegionProvider.class);
        final StoredLocation destination = new StoredLocation("world", 20, 70, 20, 0, 0, "local", null);

        Fixture() { this(false); }
        Fixture(boolean safety) { this(safety, mock(Player.class)); }
        Fixture(boolean safety, Player player) {
            this.player = player;
            final JavaPlugin plugin = mock(JavaPlugin.class);
            final World world = terrain.world;
            when(world.getName()).thenReturn("world");
            when(plugin.getServer()).thenReturn(server);
            when(plugin.getLogger()).thenReturn(Logger.getLogger("TeleportCoordinatorTest"));
            when(server.getWorld("world")).thenReturn(world);
            when(player.getUniqueId()).thenReturn(UUID.randomUUID());
            when(player.isOnline()).thenReturn(true);
            when(player.hasPermission("essentialsdx.command.home")).thenReturn(true);
            when(player.getBoundingBox()).thenReturn(new BoundingBox(0, 0, 0, .6, 1.8, .6));
            when(player.getLocation()).thenReturn(new Location(world, 0, 70, 0));
            when(player.teleport(any(Location.class))).thenReturn(true);
            final ConfigurationManager configs = mock(ConfigurationManager.class);
            config.set("delay-seconds", 0);
            config.set("safety-checks", safety);
            when(configs.file(anyString())).thenReturn(config);
            final RegionProviderRegistry regions = mock(RegionProviderRegistry.class);
            when(regions.active()).thenReturn(provider);
            when(provider.currentRegion(player)).thenReturn("local");
            when(provider.isLocal(any(StoredLocation.class))).thenReturn(true);
            when(scheduler.retainChunks(anyList())).thenAnswer(call -> {
                var lease = mock(PlatformScheduler.ChunkLease.class);
                when(lease.ready()).thenReturn(load); return lease;
            });
            when(scheduler.ownsChunk(eq(world), anyInt(), anyInt())).thenReturn(true);
            doAnswer(call -> { call.<Runnable>getArgument(1).run(); return null; })
                    .when(scheduler).runRegion(any(Location.class), any(Runnable.class), any(Runnable.class));
            doAnswer(call -> { entityTasks.add(call.getArgument(1)); return null; })
                    .when(scheduler).runEntity(eq(player), any(Runnable.class), any(Runnable.class));
            coordinator = new TeleportCoordinator(plugin, configs, scheduler, regions, mock(MessageService.class), users,
                    id -> moderationRestriction.get());
        }

        StoredLocation home() { return new StoredLocation("world", 100.5, 64, 200.5, 45, 10, "local", null); }

        void runEntityTasks() {
            for (int guard = 0; !entityTasks.isEmpty() && guard < 20; guard++) entityTasks.remove().run();
            assertTrue(entityTasks.isEmpty());
        }
    }
}
