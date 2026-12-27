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
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.junit.jupiter.api.Test;

class RegionalBanSessionsTest {
    @Test void returningExactLeaseRetriesAnInterruptedAdmissionOnlyOnce() throws Exception {
        try (var f = new Fixture()) {
            var release = new CompletableFuture<Void>();
            f.writes.submit(f.id, () -> { release.join(); return null; });
            try {
                assertFalse(f.sessions.admit(f.player, f.lease, f.ready::incrementAndGet));
                assertFalse(f.sessions.admit(f.player, f.lease, f.ready::incrementAndGet));
                f.authority(Optional.empty());
            } finally { release.complete(null); }
            f.runOwner();
            verifyNoInteractions(f.store);
            assertEquals(0, f.ready.get());

            f.authority(Optional.of(f.lease));
            assertFalse(f.sessions.admit(f.player, f.lease, f.ready::incrementAndGet));
            f.runOwner();
            assertTrue(f.sessions.admit(f.player, f.lease, f.ready::incrementAndGet));
            verify(f.store, times(1)).read(f.id);
            assertEquals(1, f.ready.get());
        }
    }

    @Test void durableRevocationInvalidatesAnAlreadyQueuedKick() throws Exception {
        try (var f = new Fixture()) {
            var record = new PunishmentRecord(UUID.randomUUID(), f.id, "Subject", new UUID(0, 0), "Console",
                    PunishmentType.BAN, "Fixture account restriction", 0, 1, 0, "", "", true, 0, "");
            when(f.store.read(f.id)).thenReturn(new RegionalBanStore.Snapshot(record, -1));
            assertFalse(f.sessions.admit(f.player, f.lease, f.ready::incrementAndGet));
            var earlierKick = f.takeOwner();
            var pending = mock(PlayerCommandPreprocessEvent.class);
            when(pending.getPlayer()).thenReturn(f.player);
            f.sessions.onCommand(pending);
            verify(pending).setCancelled(true);

            when(f.store.revoke(any(), any(), any(), anyString(), any()))
                    .thenReturn(new RegionalBanStore.Revocation(1, RegionalBanStore.Snapshot.CLEAR));
            var change = new RegionalPunishmentCommands.Change(UUID.randomUUID(),
                    new RegionalPunishmentCommands.Actor(new UUID(0, 0), "CONSOLE", null),
                    new RegionalPunishmentCommands.Target(f.id, "Subject", f.lease),
                    RegionalPunishmentCommands.Action.UNBAN, 0, "Fixture review verified", "");
            assertEquals(1, f.sessions.mutate(f.player, change, () -> true).get(3, TimeUnit.SECONDS));
            earlierKick.run();
            verify(f.player, never()).kickPlayer(anyString());
            var command = mock(PlayerCommandPreprocessEvent.class);
            when(command.getPlayer()).thenReturn(f.player);
            f.sessions.onCommand(command);
            verify(command, never()).setCancelled(true);
        }
    }

    @Test void admittedAddressCanBeBlockedBeforeTransferAndRecheckedOnTheNewOwner() throws Exception {
        try (var f = new Fixture(true)) {
            assertFalse(f.sessions.admit(f.player, f.lease, f.ready::incrementAndGet));
            f.runOwner();
            assertTrue(f.sessions.allowedToCapture(f.id));
            when(f.ipStore.active("verified-address")).thenReturn(UUID.randomUUID());
            assertFalse(f.sessions.allowedToCapture(f.id));

            f.sessions.retire(f.id);
            assertFalse(f.sessions.admit(f.player, f.lease, f.ready::incrementAndGet));
            f.runOwner();
            verify(f.player).kickPlayer("Blocked fixture connection");
            assertEquals(1, f.ready.get());
            verify(f.ip, times(2)).address(f.player);
        }
    }

    @Test void inGameIpBanCannotBlockTheStaffMembersOwnForwardedConnection() throws Exception {
        try (var f = new Fixture(true)) {
            var staff = mock(Player.class);
            var staffId = UUID.randomUUID();
            when(staff.getUniqueId()).thenReturn(staffId);
            when(f.ip.address(staff)).thenReturn("verified-address");
            when(f.ownership.authority(staffId)).thenReturn(Optional.of(f.lease));
            when(f.store.read(staffId)).thenReturn(RegionalBanStore.Snapshot.CLEAR);
            f.sessions.admit(f.player, f.lease, f.ready::incrementAndGet);
            f.sessions.admit(staff, f.lease, () -> { });
            var change = new RegionalPunishmentCommands.Change(UUID.randomUUID(),
                    new RegionalPunishmentCommands.Actor(staffId, "Staff", f.lease),
                    new RegionalPunishmentCommands.Target(f.id, "Subject", f.lease),
                    RegionalPunishmentCommands.Action.IP_BAN, 60_000L, "Fixture shared connection", "");
            var failed = assertThrows(java.util.concurrent.ExecutionException.class,
                    () -> f.sessions.mutate(f.player, change, () -> true).get(3, TimeUnit.SECONDS));
            assertEquals("This IP ban would also block your connection.", failed.getCause().getMessage());
            verify(f.ipStore, never()).apply(any(), any(), any(), anyString(), anyLong(), anyString(), anyString(), any());
        }
    }

    @Test void reviewedBlacklistPausesCommandsAndUsesTheOwnerDisconnect() throws Exception {
        try (var f = new Fixture()) {
            assertFalse(f.sessions.admit(f.player, f.lease, f.ready::incrementAndGet));
            f.runOwner();
            var operation = UUID.randomUUID();
            var review = new RegionalPunishmentStore.PresetReview("network-blacklist", 0, 0);
            var actor = new RegionalPunishmentCommands.Actor(UUID.randomUUID(), "Moderator",
                    new FencedPlayerWrite(UUID.randomUUID(), "eu-worker", "eu", 2, 0));
            var change = new RegionalPunishmentCommands.Change(operation, actor,
                    new RegionalPunishmentCommands.Target(f.id, "Subject", f.lease),
                    RegionalPunishmentCommands.Action.BLACKLIST, 0, "Fixture network restriction", "Case evidence", review);
            var record = new PunishmentRecord(operation, f.id, "Subject", actor.id(), actor.name(), PunishmentType.BLACKLIST,
                    change.reason(), 0, 1, 0, "", change.evidence(), true, 0, "", review.offenceId(), "", "");
            when(f.store.apply(eq(operation), any(), any(), eq(PunishmentType.BLACKLIST), eq(0L), eq(change.reason()),
                    eq(change.evidence()), same(review), any())).thenReturn(new RegionalBanStore.Snapshot(record, -1));

            assertEquals(1, f.sessions.mutate(f.player, change, () -> true).get(3, TimeUnit.SECONDS));
            var command = mock(PlayerCommandPreprocessEvent.class);
            when(command.getPlayer()).thenReturn(f.player);
            f.sessions.onCommand(command);
            verify(command).setCancelled(true);
            verify(f.player, never()).kickPlayer(anyString());
            f.runOwner();
            verify(f.player).kickPlayer("Blocked fixture connection");
            verify(f.store, never()).apply(any(), any(), any(), any(), anyLong(), anyString(), anyString(), any());
        }
    }

    private static final class Fixture implements AutoCloseable {
        final UUID id = UUID.randomUUID();
        final FencedPlayerWrite lease = new FencedPlayerWrite(UUID.randomUUID(), "eu-worker", "eu", 1, 0);
        final RegionalPreferences ownership = mock(RegionalPreferences.class);
        final RegionalBanStore store = mock(RegionalBanStore.class);
        final RegionalIpBanStore ipStore = mock(RegionalIpBanStore.class);
        final RegionalIpBanAccess ip = mock(RegionalIpBanAccess.class);
        final Player player = mock(Player.class);
        final AtomicInteger ready = new AtomicInteger();
        final PlayerWriteQueue writes = new PlayerWriteQueue();
        final LinkedBlockingQueue<Runnable> owner = new LinkedBlockingQueue<>();
        final RegionalBanSessions sessions;

        Fixture() { this(false); }

        Fixture(boolean ipEnabled) {
            var configs = mock(ConfigurationManager.class);
            var scheduler = mock(PlatformScheduler.class);
            var messages = mock(MessageService.class);
            when(messages.legacy(anyString(), anyMap())).thenReturn("Blocked fixture connection");
            when(ip.store()).thenReturn(ipStore);
            when(ip.address(player)).thenReturn("verified-address");
            when(configs.file(anyString())).thenReturn(new YamlConfiguration());
            when(player.getUniqueId()).thenReturn(id);
            when(store.read(id)).thenReturn(RegionalBanStore.Snapshot.CLEAR);
            authority(Optional.of(lease));
            doAnswer(call -> { owner.add(call.getArgument(1)); return null; })
                    .when(scheduler).runEntity(eq(player), any(), any());
            sessions = new RegionalBanSessions(configs, scheduler, messages, store,
                    mock(RegionalProfileStore.class), ownership, writes, mock(Logger.class), ipEnabled ? ip : null);
        }

        void authority(Optional<FencedPlayerWrite> current) { when(ownership.authority(id)).thenReturn(current); }
        Runnable takeOwner() throws Exception {
            var task = owner.poll(3, TimeUnit.SECONDS);
            assertNotNull(task);
            return task;
        }
        void runOwner() throws Exception { takeOwner().run(); }

        @Override public void close() { sessions.close(); writes.close(); }
    }
}

