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
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

class RegionalMuteSessionsTest {
    @Test void hydrationAndReplacementCannotBorrowPermissionToChatFromAnOldSession() throws Exception {
        try (var f = new Fixture()) {
            assertTrue(f.mutes.deniedChat(f.player));
            f.mutes.begin(f.player, f.lease.get());
            f.drain();
            assertFalse(f.mutes.deniedChat(f.player));

            var moved = new FencedPlayerWrite(UUID.randomUUID(), "sa-worker", "sa", 2, 0);
            var replacement = f.player();
            f.lease.set(moved);
            assertTrue(f.mutes.deniedChat(f.player));
            assertTrue(f.mutes.deniedChat(replacement));
            when(f.store.read(f.id)).thenReturn(f.muted(-1));
            f.mutes.begin(replacement, moved);
            f.mutes.retire(f.player);
            f.drain();
            assertTrue(f.mutes.deniedChat(replacement));
            verify(f.store, times(2)).read(f.id);
        }
    }

    @Test void sameLeaseRespawnCanRebindAndHydrateTheReplacementPlayer() throws Exception {
        try (var f = new Fixture()) {
            f.mutes.begin(f.player, f.lease.get());
            f.drain();
            var respawn = f.player();
            assertTrue(f.mutes.deniedChat(respawn));
            f.mutes.begin(respawn, f.lease.get());
            f.mutes.retire(f.player);
            f.drain();
            assertFalse(f.mutes.deniedChat(respawn));
            assertTrue(f.mutes.deniedChat(f.player));
        }
    }

    @Test void editBlocksBeforeTheCommitAndPublishedExpiryNeedsNoDatabaseQuery() throws Exception {
        try (var f = new Fixture()) {
            f.mutes.begin(f.player, f.lease.get());
            f.drain();
            assertFalse(f.mutes.deniedChat(f.player));
            var started = new CompletableFuture<Void>();
            var pending = new CompletableFuture<RegionalMuteStore.Snapshot>();
            when(f.store.apply(any(), any(), any(), any(), anyLong(), anyString(), anyString(), any()))
                    .thenAnswer(call -> {
                        started.complete(null);
                        return pending.get(3, TimeUnit.SECONDS);
                    });
            var update = f.mutes.mutate(f.player, f.change(), () -> true);
            started.get(3, TimeUnit.SECONDS);
            assertTrue(f.mutes.deniedChat(f.player));
            pending.complete(f.muted(5_000));
            update.get(3, TimeUnit.SECONDS);
            assertTrue(f.mutes.deniedChat(f.player));
            f.clock.addAndGet(TimeUnit.SECONDS.toNanos(5));
            assertFalse(f.mutes.deniedChat(f.player));
            verify(f.store).read(f.id);
        }
    }

    @Test void ambiguousCommitKeepsChatPausedUntilTheDurableSnapshotIsRead() throws Exception {
        try (var f = new Fixture()) {
            f.mutes.begin(f.player, f.lease.get());
            f.drain();
            var retry = new CompletableFuture<RegionalMuteStore.Snapshot>();
            when(f.store.read(f.id)).thenAnswer(call -> retry.get(3, TimeUnit.SECONDS));
            when(f.store.apply(any(), any(), any(), any(), anyLong(), anyString(), anyString(), any()))
                    .thenThrow(new IllegalStateException("Lost commit response"));
            var failed = f.mutes.mutate(f.player, f.change(), () -> true);
            assertThrows(CompletionException.class, failed::join);
            assertTrue(f.mutes.deniedChat(f.player));
            retry.complete(f.muted(-1));
            f.drain();
            assertTrue(f.mutes.deniedChat(f.player));
            f.mutes.retire(f.player);
            assertTrue(f.mutes.deniedChat(f.player));
            verify(f.store, times(2)).read(f.id);
        }
    }

    @Test void reviewedMuteUsesTheFencedPresetWriteAndExpiresFromItsSavedSnapshot() throws Exception {
        try (var f = new Fixture()) {
            f.mutes.begin(f.player, f.lease.get());
            f.drain();
            var command = f.change();
            var review = new RegionalPunishmentStore.PresetReview("chat-spam", 60_000L, 1);
            var actor = new RegionalPunishmentCommands.Actor(UUID.randomUUID(), "Moderator",
                    new FencedPlayerWrite(UUID.randomUUID(), "eu-worker", "eu", 2, 0));
            var change = new RegionalPunishmentCommands.Change(command.operation(), actor, command.target(),
                    command.action(), command.durationMillis(), command.reason(), command.evidence(), review);
            when(f.store.apply(eq(change.operation()), any(), any(), eq(PunishmentType.TEMP_MUTE), eq(5_000L),
                    eq(change.reason()), eq(change.evidence()), same(review), any())).thenReturn(f.muted(5_000));

            assertEquals(1, f.mutes.mutate(f.player, change, () -> true).get(3, TimeUnit.SECONDS));
            assertTrue(f.mutes.deniedChat(f.player));
            f.clock.addAndGet(TimeUnit.SECONDS.toNanos(5));
            assertFalse(f.mutes.deniedChat(f.player));
            verify(f.store, never()).apply(any(), any(), any(), any(), anyLong(), anyString(), anyString(), any());
        }
    }

    private static final class Fixture implements AutoCloseable {
        final UUID id = UUID.randomUUID(), console = new UUID(0, 0);
        final ConfigurationManager configs = mock(ConfigurationManager.class);
        final PlatformScheduler scheduler = mock(PlatformScheduler.class);
        final MessageService messages = mock(MessageService.class);
        final RegionalMuteStore store = mock(RegionalMuteStore.class);
        final AtomicReference<FencedPlayerWrite> lease = new AtomicReference<>(
                new FencedPlayerWrite(UUID.randomUUID(), "eu-worker", "eu", 1, 0));
        final AtomicLong clock = new AtomicLong(1);
        final PlayerWriteQueue queue = new PlayerWriteQueue();
        final Player player = player();
        final RegionalMuteSessions mutes = new RegionalMuteSessions(configs, scheduler, messages, store, queue,
                ignored -> Optional.ofNullable(lease.get()), clock::get, mock(Logger.class));

        Fixture() {
            when(configs.file(anyString())).thenReturn(new YamlConfiguration());
            when(store.read(id)).thenReturn(RegionalMuteStore.Snapshot.CLEAR);
        }

        Player player() {
            var instance = mock(Player.class);
            when(instance.getUniqueId()).thenReturn(id);
            return instance;
        }

        RegionalPunishmentCommands.Change change() {
            return new RegionalPunishmentCommands.Change(UUID.randomUUID(), new RegionalPunishmentCommands.Actor(console, "CONSOLE", null),
                    new RegionalPunishmentCommands.Target(id, "Player", lease.get()), RegionalPunishmentCommands.Action.TEMPORARY, 5_000,
                    "Fixture moderation reason", "");
        }

        RegionalMuteStore.Snapshot muted(long duration) {
            return new RegionalMuteStore.Snapshot(new PunishmentRecord(UUID.randomUUID(), id, "Player", console,
                    "CONSOLE", duration < 0 ? PunishmentType.MUTE : PunishmentType.TEMP_MUTE, "Fixture reason",
                    Math.max(0, duration), 1, duration < 0 ? 0 : duration + 1, "", "", true, 0, ""), duration);
        }

        void drain() throws Exception { queue.submit(id, () -> true).get(3, TimeUnit.SECONDS); }

        @Override public void close() {
            mutes.close();
            queue.close();
        }
    }
}

