package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.moderation.PunishmentRecord;
import com.dravorax.essentialsdx.moderation.PunishmentType;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.lang.ref.Reference;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityMountEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.junit.jupiter.api.Test;

class RegionalFreezeSessionsTest {
    @Test void movementUsesCachedPolicyAndAllowsLookingAround() throws Exception {
        try (var f = new Fixture()) {
            f.beginFrozen();
            var world = mock(World.class);
            var otherWorld = mock(World.class);
            var start = new Location(world, 20, 65, 4);
            var glance = new Location(world, 20, 65, 4, 120, 10);
            var walk = new Location(world, 20.125, 65, 4);
            var changedWorld = new Location(otherWorld, 20, 65, 4);
            var turn = new PlayerMoveEvent(f.player, start, glance);
            var step = new PlayerMoveEvent(f.player, start, walk);
            var worldMove = new PlayerMoveEvent(f.player, start, changedWorld);
            var unknownDestination = new PlayerMoveEvent(f.player, start, null);

            f.sessions.onMove(turn);
            f.sessions.onMove(step);
            f.sessions.onMove(worldMove);
            f.sessions.onMove(unknownDestination);

            assertFalse(turn.isCancelled());
            assertTrue(step.isCancelled(), "Translation within a block is still movement");
            assertTrue(worldMove.isCancelled(), "Same coordinates in a different world still change location");
            assertFalse(unknownDestination.isCancelled());
            verify(f.jailStore).readMovement(f.id, true, true);
            verifyNoInteractions(f.messages);
            Reference.reachabilityFence(world);
            Reference.reachabilityFence(otherWorld);
        }
    }

    @Test void anOwnedFrozenSessionDeniesMountingPortalsAndSdkTravel() throws Exception {
        try (var f = new Fixture()) {
            f.beginFrozen();
            var world = mock(World.class);
            var before = new Location(world, 20, 65, 4);
            var after = new Location(world, 24, 65, 4);
            var mount = new EntityMountEvent(f.player, mock(Entity.class));
            var portal = new PlayerPortalEvent(f.player, before, after, PlayerTeleportEvent.TeleportCause.NETHER_PORTAL);
            var unresolvedPortal = new PlayerPortalEvent(f.player, before, null, PlayerTeleportEvent.TeleportCause.NETHER_PORTAL);
            var ordinary = new PlayerTeleportEvent(f.player, before, after, PlayerTeleportEvent.TeleportCause.COMMAND);

            f.sessions.onMount(mount);
            f.sessions.onMove(portal);
            assertFalse(portal.isCancelled(), "Portal travel is checked through its own listener");
            f.sessions.onPortal(portal);
            f.sessions.onPortal(unresolvedPortal);
            f.sessions.onTeleport(ordinary);

            assertTrue(mount.isCancelled());
            assertTrue(portal.isCancelled());
            assertTrue(unresolvedPortal.isCancelled());
            assertTrue(ordinary.isCancelled());
            assertFalse(f.sessions.teleportPolicy(f.id).allowed());
            assertEquals("ESSENTIALSDX_MOVEMENT_RESTRICTED", f.sessions.teleportPolicy(f.id).code());
            verify(f.jailStore).readMovement(f.id, true, true);
            Reference.reachabilityFence(world);
        }
    }

    @Test void aTransferCanRestoreWithoutALeaseThenReloadFreezeForTheReplacement() throws Exception {
        try (var f = new Fixture()) {
            f.beginFrozen();
            f.lease.set(null);
            assertTrue(f.sessions.teleportPolicy(f.id).allowed());
            var world = mock(World.class);
            var before = new Location(world, 5, 70, 2);
            var arrival = new Location(world, 50, 75, 22);
            var restoration = new PlayerTeleportEvent(f.player, before, arrival, PlayerTeleportEvent.TeleportCause.PLUGIN);
            f.sessions.onTeleport(restoration);
            assertFalse(restoration.isCancelled());

            f.sessions.retire(f.player);
            var replacement = f.player();
            assertTrue(f.sessions.teleportPolicy(f.id).allowed());
            assertTrue(f.sessions.blocksMovement(replacement), "Translation waits for the current owner's policy");
            var destination = new FencedPlayerWrite(UUID.randomUUID(), "sa-worker", "sa", 2, 0);
            f.lease.set(destination);
            f.sessions.begin(replacement, destination);
            f.sessions.retire(f.player);
            f.drain();

            assertTrue(f.sessions.blocksMovement(replacement));
            assertFalse(f.sessions.teleportPolicy(f.id).allowed());
            verify(f.jailStore, times(2)).readMovement(f.id, true, true);
            Reference.reachabilityFence(world);
        }
    }

    @Test void aWritableLeaseMustHydrateItsOwnPolicyBeforeSdkTravelIsAllowed() throws Exception {
        try (var f = new Fixture()) {
            var localLease = f.lease.getAndSet(null);
            assertTrue(f.sessions.teleportPolicy(f.id).allowed(), "The SDK can restore an incoming session");
            f.lease.set(localLease);
            assertFalse(f.sessions.teleportPolicy(f.id).allowed(), "A writable owner with no policy must wait");

            var loaded = new CompletableFuture<RegionalJailStore.Movement>();
            when(f.jailStore.readMovement(f.id, true, true)).thenAnswer(ignored -> loaded.get(3, TimeUnit.SECONDS));
            f.sessions.begin(f.player, localLease);
            try {
                assertFalse(f.sessions.teleportPolicy(f.id).allowed(), "A loading local policy must wait");
                var world = mock(World.class);
                var origin = new Location(world, 5, 70, 2);
                var portal = new PlayerPortalEvent(f.player, origin, null, PlayerTeleportEvent.TeleportCause.NETHER_PORTAL);
                f.sessions.onPortal(portal);
                assertTrue(portal.isCancelled(), "The local portal is restricted even before its destination is resolved");
                Reference.reachabilityFence(world);
            } finally {
                loaded.complete(new RegionalJailStore.Movement(RegionalFreezeStore.Snapshot.CLEAR, RegionalJailStore.Snapshot.CLEAR));
            }
            f.drain();
            assertTrue(f.sessions.teleportPolicy(f.id).allowed());
        }
    }

    @Test void sourceCaptureChecksCurrentDurableStateEvenAfterRetirement() throws Exception {
        try (var f = new Fixture()) {
            f.begin();
            assertFalse(f.sessions.blocksMovement(f.player));
            f.sessions.retire(f.player);
            assertFalse(f.sessions.teleportPolicy(f.id).allowed());
            f.lease.set(null);
            assertTrue(f.sessions.teleportPolicy(f.id).allowed());
            f.frozenState.set(f.frozen(-1));
            var ledger = mock(RegionalLedger.class);
            var storageFailed = mock(Runnable.class);
            var contributor = new RegionalContributor(f.writes, ledger, f.sessions::retire, storageFailed,
                    f.sessions::allowedToCapture);

            var blocked = contributor.capture(f.id, UUID.randomUUID()).toCompletableFuture();
            assertInstanceOf(IllegalStateException.class,
                    assertThrows(ExecutionException.class, () -> blocked.get(3, TimeUnit.SECONDS)).getCause());
            verifyNoInteractions(ledger, storageFailed);
            f.frozenState.set(RegionalFreezeStore.Snapshot.CLEAR);
            UUID transfer = UUID.randomUUID();
            var marker = contributor.capture(f.id, transfer).toCompletableFuture().get(3, TimeUnit.SECONDS);
            RegionalContributor.validate(f.id, transfer, contributor.schemaVersion(), marker);
            verify(ledger).barrier();
        }
    }

    @Test void sourceCaptureWaitsForAnEarlierFreezeWriteAndThenRejectsTheRoute() throws Exception {
        try (var f = new Fixture()) {
            f.begin();
            var writeStarted = new CompletableFuture<Void>();
            var finishWrite = new CompletableFuture<RegionalFreezeStore.Snapshot>();
            when(f.freezeStore.apply(any(), any(), any(), anyLong(), anyString(), anyString(), any())).thenAnswer(ignored -> {
                writeStarted.complete(null);
                var released = finishWrite.get(3, TimeUnit.SECONDS);
                f.frozenState.set(released);
                return released;
            });
            var ledger = mock(RegionalLedger.class);
            var storageFailed = mock(Runnable.class);
            var contributor = new RegionalContributor(f.writes, ledger, f.sessions::retire, storageFailed,
                    f.sessions::allowedToCapture);
            var saving = f.sessions.mutate(f.player, f.freeze(0), () -> true);
            writeStarted.get(3, TimeUnit.SECONDS);

            try {
                assertTrue(f.sessions.blocksMovement(f.player));
                var capture = contributor.capture(f.id, UUID.randomUUID()).toCompletableFuture();
                assertFalse(capture.isDone());
                finishWrite.complete(f.frozen(-1));
                assertEquals(1, saving.get(3, TimeUnit.SECONDS));
                assertInstanceOf(IllegalStateException.class,
                        assertThrows(ExecutionException.class, () -> capture.get(3, TimeUnit.SECONDS)).getCause());
                f.ownerTasks();
                verifyNoInteractions(ledger, storageFailed, f.messages);
                assertTrue(f.cancelledTravel.isEmpty(), "A retired session cannot receive a delayed freeze notification");
            } finally {
                finishWrite.complete(RegionalFreezeStore.Snapshot.CLEAR);
            }
        }
    }

    @Test void committedMovesAndMessagesRunOnTheEntityScheduler() throws Exception {
        try (var f = new Fixture()) {
            f.begin();
            when(f.player.isInsideVehicle()).thenReturn(true);
            when(f.freezeStore.apply(any(), any(), any(), anyLong(), anyString(), anyString(), any()))
                    .thenAnswer(ignored -> f.recordFreeze());
            when(f.freezeStore.revoke(any(), any(), any(), anyString(), any())).thenAnswer(ignored -> f.releaseFreeze());

            assertEquals(1, f.sessions.mutate(f.player, f.freeze(0), () -> true).get(3, TimeUnit.SECONDS));
            assertTrue(f.sessions.blocksMovement(f.player));
            verifyNoInteractions(f.messages);
            verify(f.player, never()).leaveVehicle();
            assertTrue(f.cancelledTravel.isEmpty());
            f.ownerTasks();
            verify(f.messages).send(f.player, "moderation.freeze-applied");
            verify(f.player).leaveVehicle();
            assertEquals(List.of(f.player), f.cancelledTravel);

            assertEquals(1, f.sessions.mutate(f.player, f.change(RegionalPunishmentCommands.Action.UNFREEZE, 0),
                    () -> true).get(3, TimeUnit.SECONDS));
            assertFalse(f.sessions.blocksMovement(f.player));
            verify(f.messages, never()).send(f.player, "moderation.freeze-released");
            f.ownerTasks();
            verify(f.messages).send(f.player, "moderation.freeze-released");
        }
    }

    @Test void timedFreezeExpiresAgainstTheMonotonicClockWithoutPollingStorage() throws Exception {
        try (var f = new Fixture()) {
            f.frozenState.set(f.frozen(5_000));
            f.begin();
            assertTrue(f.sessions.blocksMovement(f.player));
            f.clock.addAndGet(TimeUnit.SECONDS.toNanos(5));
            assertFalse(f.sessions.blocksMovement(f.player));
            assertTrue(f.sessions.teleportPolicy(f.id).allowed());
            verify(f.jailStore).readMovement(f.id, true, true);
        }
    }

    @Test void revokingEitherRestrictionPreservesTheOtherOne() throws Exception {
        try (var f = new Fixture()) {
            f.recordFreeze();
            f.recordJail();
            f.begin();
            when(f.freezeStore.revoke(any(), any(), any(), anyString(), any())).thenAnswer(ignored -> f.releaseFreeze());
            when(f.jailStore.apply(any(), any(), any(), anyLong(), anyString(), anyString(), any()))
                    .thenAnswer(ignored -> f.recordJail());
            when(f.jailStore.revoke(any(), any(), any(), anyString(), any())).thenAnswer(ignored -> f.releaseJail());

            assertEquals(1, f.mutate(RegionalPunishmentCommands.Action.UNJAIL));
            assertTrue(f.sessions.blocksMovement(f.player), "The freeze remains after releasing jail");
            assertTrue(f.sessions.blocksTravel(f.player));
            assertFalse(f.sessions.allowedToCapture(f.id));

            assertEquals(1, f.mutate(RegionalPunishmentCommands.Action.JAIL));
            assertEquals(1, f.mutate(RegionalPunishmentCommands.Action.UNFREEZE));
            assertTrue(f.sessions.blocksMovement(f.player), "Jail remains after removing freeze");
            assertTrue(f.sessions.blocksTravel(f.player));
            assertFalse(f.sessions.allowedToCapture(f.id));

            assertEquals(1, f.mutate(RegionalPunishmentCommands.Action.UNJAIL));
            assertFalse(f.sessions.blocksMovement(f.player));
            assertFalse(f.sessions.blocksTravel(f.player));
            assertTrue(f.sessions.allowedToCapture(f.id));
        }
    }

    @Test void walkingOnlyJailDoesNotDenyPortalsSdkTravelOrCapture() throws Exception {
        try (var f = new Fixture(false)) {
            f.begin();
            when(f.player.isInsideVehicle()).thenReturn(true);
            when(f.jailStore.apply(any(), any(), any(), anyLong(), anyString(), anyString(), any()))
                    .thenAnswer(ignored -> f.recordJail());
            assertEquals(1, f.mutate(RegionalPunishmentCommands.Action.JAIL));

            var world = mock(World.class);
            var before = new Location(world, 5, 70, 2);
            var after = new Location(world, 6, 70, 2);
            var step = new PlayerMoveEvent(f.player, before, after);
            var portal = new PlayerPortalEvent(f.player, before, null, PlayerTeleportEvent.TeleportCause.NETHER_PORTAL);
            var mount = new EntityMountEvent(f.player, mock(Entity.class));
            f.sessions.onMove(step);
            f.sessions.onPortal(portal);
            f.sessions.onMount(mount);

            assertTrue(step.isCancelled());
            assertTrue(mount.isCancelled());
            assertFalse(portal.isCancelled());
            assertFalse(f.sessions.blocksTravel(f.player));
            assertTrue(f.sessions.teleportPolicy(f.id).allowed());
            assertTrue(f.sessions.allowedToCapture(f.id));
            verify(f.jailStore).readMovement(f.id, true, false);
            f.ownerTasks();
            verify(f.player).leaveVehicle();
            assertTrue(f.cancelledTravel.isEmpty());
            Reference.reachabilityFence(world);
        }
    }

    @Test void jailEnforcementDoesNotDependOnTheFreezeSetting() throws Exception {
        try (var f = new Fixture(true, false)) {
            f.recordFreeze();
            f.recordJail();
            f.begin();
            when(f.jailStore.revoke(any(), any(), any(), anyString(), any())).thenAnswer(ignored -> f.releaseJail());

            assertTrue(f.sessions.blocksMovement(f.player));
            assertTrue(f.sessions.blocksTravel(f.player));
            verify(f.jailStore).readMovement(f.id, false, true);
            assertEquals(1, f.mutate(RegionalPunishmentCommands.Action.UNJAIL));
            assertFalse(f.sessions.blocksMovement(f.player));
            assertFalse(f.sessions.blocksTravel(f.player));
        }
    }

    @Test void firstJailEditLoadsAnExistingFreezeBeforePublishingItsResult() throws Exception {
        try (var f = new Fixture()) {
            f.recordFreeze();
            when(f.jailStore.apply(any(), any(), any(), anyLong(), anyString(), anyString(), any()))
                    .thenAnswer(ignored -> f.recordJail());
            when(f.jailStore.revoke(any(), any(), any(), anyString(), any())).thenAnswer(ignored -> f.releaseJail());

            assertEquals(1, f.mutate(RegionalPunishmentCommands.Action.JAIL));
            verify(f.jailStore).readMovement(f.id, true, true);
            assertEquals(1, f.mutate(RegionalPunishmentCommands.Action.UNJAIL));
            assertTrue(f.sessions.blocksMovement(f.player));
            assertTrue(f.sessions.blocksTravel(f.player));
        }
    }

    @Test void reviewedJailAndFreezeEnforceTheirSeparateSavedDurations() throws Exception {
        try (var f = new Fixture()) {
            f.begin();
            var review = new RegionalPunishmentStore.PresetReview("movement-abuse", 60_000L, 1);
            var frozen = f.freeze(5_000L);
            var jailed = f.change(RegionalPunishmentCommands.Action.JAIL, 9_000L);
            var actor = new RegionalPunishmentCommands.Actor(UUID.randomUUID(), "Moderator",
                    new FencedPlayerWrite(UUID.randomUUID(), "eu-worker", "eu", 2, 0));
            var freezePreset = new RegionalPunishmentCommands.Change(frozen.operation(), actor, frozen.target(),
                    frozen.action(), frozen.durationMillis(), frozen.reason(), frozen.evidence(), review);
            var jailPreset = new RegionalPunishmentCommands.Change(jailed.operation(), actor, jailed.target(),
                    jailed.action(), jailed.durationMillis(), jailed.reason(), jailed.evidence(), review);
            when(f.freezeStore.apply(eq(frozen.operation()), any(), any(), eq(5_000L), eq(frozen.reason()),
                    eq(frozen.evidence()), same(review), any())).thenReturn(f.frozen(5_000L));
            when(f.jailStore.apply(eq(jailed.operation()), any(), any(), eq(9_000L), eq(jailed.reason()),
                    eq(jailed.evidence()), same(review), any())).thenReturn(new RegionalJailStore.Snapshot(
                            f.record(PunishmentType.JAIL, 9_000L), 9_000L));

            assertEquals(1, f.sessions.mutate(f.player, freezePreset, () -> true).get(3, TimeUnit.SECONDS));
            assertTrue(f.sessions.blocksMovement(f.player));
            assertEquals(1, f.sessions.mutate(f.player, jailPreset, () -> true).get(3, TimeUnit.SECONDS));
            f.clock.addAndGet(TimeUnit.SECONDS.toNanos(5));
            assertTrue(f.sessions.blocksMovement(f.player));
            f.clock.addAndGet(TimeUnit.SECONDS.toNanos(4));
            assertFalse(f.sessions.blocksMovement(f.player));
            assertTrue(f.sessions.teleportPolicy(f.id).allowed());
            verify(f.freezeStore, never()).apply(any(), any(), any(), anyLong(), anyString(), anyString(), any());
            verify(f.jailStore, never()).apply(any(), any(), any(), anyLong(), anyString(), anyString(), any());
        }
    }

    private static final class Fixture implements AutoCloseable {
        final UUID id = UUID.randomUUID();
        final UUID console = new UUID(0, 0);
        final RegionalFreezeStore freezeStore = mock(RegionalFreezeStore.class);
        final RegionalJailStore jailStore = mock(RegionalJailStore.class);
        final AtomicReference<RegionalFreezeStore.Snapshot> frozenState = new AtomicReference<>(RegionalFreezeStore.Snapshot.CLEAR);
        final AtomicReference<RegionalJailStore.Snapshot> jailedState = new AtomicReference<>(RegionalJailStore.Snapshot.CLEAR);
        final PlatformScheduler scheduler = mock(PlatformScheduler.class);
        final MessageService messages = mock(MessageService.class);
        final AtomicReference<FencedPlayerWrite> lease = new AtomicReference<>(
                new FencedPlayerWrite(UUID.randomUUID(), "eu-worker", "eu", 1, 0));
        final AtomicLong clock = new AtomicLong(1);
        final PlayerWriteQueue writes = new PlayerWriteQueue();
        final Player player = player();
        final List<Player> cancelledTravel = new ArrayList<>();
        final ConcurrentLinkedQueue<Runnable> pendingOwnerTasks = new ConcurrentLinkedQueue<>();
        final RegionalMovementSessions sessions;

        Fixture() { this(true, true); }

        Fixture(boolean blockJailTeleports) { this(blockJailTeleports, true); }

        Fixture(boolean blockJailTeleports, boolean preventFrozenMovement) {
            var configs = mock(ConfigurationManager.class);
            var file = new YamlConfiguration();
            file.set("prevent-jailed-teleports", blockJailTeleports);
            file.set("prevent-frozen-movement", preventFrozenMovement);
            when(configs.file("modules/moderation/config.yml")).thenReturn(file);
            doAnswer(call -> {
                pendingOwnerTasks.add(call.getArgument(1));
                return null;
            }).when(scheduler).runEntity(any(), any(), any());
            when(jailStore.readMovement(eq(id), anyBoolean(), anyBoolean())).thenAnswer(call ->
                    new RegionalJailStore.Movement(call.<Boolean>getArgument(1) ? frozenState.get() : RegionalFreezeStore.Snapshot.CLEAR,
                            call.<Boolean>getArgument(2) ? jailedState.get() : RegionalJailStore.Snapshot.CLEAR));
            sessions = new RegionalMovementSessions(configs, scheduler, messages, freezeStore, jailStore, writes,
                    ignored -> Optional.ofNullable(lease.get()), cancelledTravel::add, clock::get, mock(Logger.class));
        }

        Player player() {
            var result = mock(Player.class);
            when(result.getUniqueId()).thenReturn(id);
            return result;
        }

        void begin() throws Exception {
            sessions.begin(player, lease.get());
            drain();
        }

        void beginFrozen() throws Exception {
            recordFreeze();
            begin();
        }

        RegionalFreezeStore.Snapshot frozen(long duration) {
            return new RegionalFreezeStore.Snapshot(record(PunishmentType.FREEZE, duration), duration);
        }

        RegionalFreezeStore.Snapshot recordFreeze() {
            var snapshot = frozen(-1);
            frozenState.set(snapshot);
            return snapshot;
        }

        RegionalFreezeStore.Revocation releaseFreeze() {
            frozenState.set(RegionalFreezeStore.Snapshot.CLEAR);
            return new RegionalFreezeStore.Revocation(1, RegionalFreezeStore.Snapshot.CLEAR);
        }

        RegionalJailStore.Snapshot recordJail() {
            var snapshot = new RegionalJailStore.Snapshot(record(PunishmentType.JAIL, -1), -1);
            jailedState.set(snapshot);
            return snapshot;
        }

        RegionalJailStore.Revocation releaseJail() {
            jailedState.set(RegionalJailStore.Snapshot.CLEAR);
            return new RegionalJailStore.Revocation(1, RegionalJailStore.Snapshot.CLEAR);
        }

        private PunishmentRecord record(PunishmentType type, long duration) {
            return new PunishmentRecord(UUID.randomUUID(), id, "Target", console, "Console",
                    type, "Fixture review", Math.max(0, duration), 1,
                    duration < 0 ? 0 : duration + 1, "", "", true, 0, "");
        }

        int mutate(RegionalPunishmentCommands.Action action) throws Exception {
            return sessions.mutate(player, change(action, 0), () -> true).get(3, TimeUnit.SECONDS);
        }

        RegionalPunishmentCommands.Change freeze(long duration) {
            return change(RegionalPunishmentCommands.Action.FREEZE, duration);
        }

        RegionalPunishmentCommands.Change change(RegionalPunishmentCommands.Action action, long duration) {
            return new RegionalPunishmentCommands.Change(UUID.randomUUID(),
                    new RegionalPunishmentCommands.Actor(console, "Console", null),
                    new RegionalPunishmentCommands.Target(id, "Target", lease.get()), action,
                    duration, "Fixture review", "");
        }

        void ownerTasks() {
            Runnable task;
            while ((task = pendingOwnerTasks.poll()) != null) task.run();
        }

        void drain() throws Exception {
            writes.submit(id, () -> true).get(3, TimeUnit.SECONDS);
        }

        @Override public void close() {
            sessions.close();
            writes.close();
        }
    }
}
