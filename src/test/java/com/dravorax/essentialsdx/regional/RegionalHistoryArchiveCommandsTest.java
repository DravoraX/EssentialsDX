package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.moderation.PunishmentPolicy;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

class RegionalHistoryArchiveCommandsTest {
    @Test void confirmationIsOneUseAndSubmitsOnlyTheReviewedSelection() {
        try (var fixture = new Fixture()) {
            fixture.preview();
            fixture.command("confirm", fixture.token);
            fixture.target();
            fixture.actor();
            fixture.db();
            fixture.actor();
            fixture.command("confirm", fixture.token);
            assertTrue(fixture.targetTasks.isEmpty());
            verify(fixture.store).archive(eq(fixture.targetId), same(fixture.lease), eq(fixture.ids),
                    eq(UUID.fromString(fixture.token)), eq(fixture.actorId), eq("Actor"), eq("audit reason"), any());
        }
    }

    @Test void archiveRequiresActionPermissionBeforeStartingAReview() {
        try (var fixture = new Fixture()) {
            fixture.actionAllowed = false;
            fixture.command("audit reason");
            verifyNoInteractions(fixture.scheduler, fixture.store, fixture.writes);
        }
    }

    @Test void promotionAndPermissionRevocationAfterPreviewBothPreventArchiving() {
        try (var fixture = new Fixture()) {
            fixture.preview();
            fixture.targetOperator = true;
            fixture.command("confirm", fixture.token);
            fixture.target();
            fixture.actor();
            assertTrue(fixture.dbTasks.isEmpty());
            fixture.targetOperator = false;
            fixture.preview();
            fixture.command("confirm", fixture.token);
            fixture.target();
            fixture.actionAllowed = false;
            fixture.actor();
            assertTrue(fixture.dbTasks.isEmpty());
            verify(fixture.store, never()).archive(any(), any(), anyList(), any(), any(), anyString(), anyString(), any());
        }
    }

    @Test void replacementSessionAndExpiredReviewInvalidateTheToken() {
        try (var fixture = new Fixture()) {
            fixture.preview();
            when(fixture.staff.authority(fixture.targetId)).thenReturn(new Object());
            fixture.command("confirm", fixture.token);
            assertTrue(fixture.targetTasks.isEmpty());
            fixture.preview();
            fixture.clock.addAndGet(TimeUnit.SECONDS.toNanos(60));
            fixture.command("confirm", fixture.token);
            assertTrue(fixture.targetTasks.isEmpty());
            verify(fixture.store, never()).archive(any(), any(), anyList(), any(), any(), anyString(), anyString(), any());
        }
    }

    @Test void writeQueueCannotUseAnExpiredRankSnapshot() {
        try (var fixture = new Fixture()) {
            fixture.preview();
            fixture.command("confirm", fixture.token);
            fixture.target();
            fixture.actor();
            fixture.clock.addAndGet(TimeUnit.SECONDS.toNanos(1));
            fixture.db();
            fixture.actor();
            verify(fixture.store, never()).archive(any(), any(), anyList(), any(), any(), anyString(), anyString(), any());
        }
    }

    private static final class Fixture implements AutoCloseable {
        final ConfigurationManager configs = mock(ConfigurationManager.class);
        final PlatformScheduler scheduler = mock(PlatformScheduler.class);
        final MessageService messages = mock(MessageService.class);
        final RegionalPreferences ownership = mock(RegionalPreferences.class);
        final RegionalStaffServices staff = mock(RegionalStaffServices.class);
        final RegionalPunishmentStore store = mock(RegionalPunishmentStore.class);
        final PlayerWriteQueue writes = mock(PlayerWriteQueue.class);
        final Player actor = mock(Player.class);
        final Player target = mock(Player.class);
        final UUID actorId = UUID.randomUUID();
        final UUID targetId = UUID.randomUUID();
        final FencedPlayerWrite lease = new FencedPlayerWrite(UUID.randomUUID(), "eu-1", "eu", 1, 3);
        final MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
        final ArrayDeque<Runnable> targetTasks = new ArrayDeque<>();
        final ArrayDeque<Runnable> actorTasks = new ArrayDeque<>();
        final ArrayDeque<Runnable> dbTasks = new ArrayDeque<>();
        final List<UUID> ids = List.of(UUID.randomUUID(), UUID.randomUUID()).stream().sorted().toList();
        final AtomicLong clock = new AtomicLong();
        final RegionalHistoryArchiveCommands commands = new RegionalHistoryArchiveCommands(
                configs, scheduler, messages, ownership, store, writes, staff, clock::get);
        String thread = "actor";
        String token;
        boolean actionAllowed = true;
        boolean targetOperator;

        Fixture() {
            when(actor.getUniqueId()).thenReturn(actorId);
            when(actor.getName()).thenReturn("Actor");
            when(actor.canSee(target)).thenReturn(true);
            when(actor.isOp()).thenAnswer(ignored -> {
                assertEquals("actor", thread);
                return true;
            });
            when(actor.hasPermission(anyString())).thenAnswer(call -> {
                assertEquals("actor", thread);
                return !call.getArgument(0).equals("essentialsdx.punish.action.archive") || actionAllowed;
            });
            when(target.getUniqueId()).thenReturn(targetId);
            when(target.getName()).thenReturn("Target");
            when(target.isOp()).thenAnswer(ignored -> {
                assertEquals("target", thread);
                return targetOperator;
            });
            when(staff.authority(actorId)).thenReturn(new Object());
            when(staff.authority(targetId)).thenReturn(new Object());
            when(ownership.authority(targetId)).thenReturn(Optional.of(lease));
            when(configs.file("modules/moderation/config.yml")).thenReturn(new YamlConfiguration());
            when(configs.file(PunishmentPolicy.FILE)).thenReturn(new YamlConfiguration());
            bukkit.when(() -> Bukkit.getPlayerExact("Target")).thenReturn(target);
            var pluginManager = mock(PluginManager.class);
            bukkit.when(Bukkit::getPluginManager).thenReturn(pluginManager);
            doAnswer(call -> { actorTasks.add(call.getArgument(1)); return null; })
                    .when(scheduler).runEntity(eq(actor), any(), any());
            doAnswer(call -> { targetTasks.add(call.getArgument(1)); return null; })
                    .when(scheduler).runEntity(eq(target), any(), any());
            doAnswer(call -> {
                var operation = call.<Supplier<?>>getArgument(1);
                var result = new CompletableFuture<>();
                dbTasks.add(() -> {
                    try { result.complete(operation.get()); }
                    catch (RuntimeException failure) { result.completeExceptionally(failure); }
                });
                return result;
            }).when(writes).submit(eq(targetId), any());
            when(store.archiveCandidates(targetId)).thenAnswer(ignored -> {
                assertEquals("db", thread);
                return ids;
            });
            when(store.archive(any(), any(), anyList(), any(), any(), anyString(), anyString(), any())).thenAnswer(call -> {
                assertEquals("db", thread);
                assertTrue(call.<BooleanSupplier>getArgument(7).getAsBoolean());
                return ids.size();
            });
            doAnswer(call -> {
                token = String.valueOf(call.<java.util.Map<?, ?>>getArgument(2).get("token"));
                return null;
            }).when(messages).send(eq(actor), eq("moderation.archive-review"), anyMap());
        }

        void command(String... arguments) {
            var values = new String[arguments.length + 1];
            values[0] = "Target";
            System.arraycopy(arguments, 0, values, 1, arguments.length);
            commands.execute(new CommandContext(actor, "clearhistory", values, messages));
        }

        void preview() {
            token = null;
            command("audit", "reason");
            target();
            actor();
            db();
            actor();
            UUID.fromString(token);
        }

        void target() { run(targetTasks, "target"); }
        void actor() { run(actorTasks, "actor"); }
        void db() { run(dbTasks, "db"); }

        private void run(ArrayDeque<Runnable> tasks, String owner) {
            thread = owner;
            try { tasks.remove().run(); }
            finally { thread = "actor"; }
        }

        @Override public void close() {
            commands.close();
            bukkit.close();
        }
    }
}
