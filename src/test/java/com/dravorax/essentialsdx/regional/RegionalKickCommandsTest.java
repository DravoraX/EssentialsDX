package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.moderation.ModerationDeniedException;
import com.dravorax.essentialsdx.moderation.PunishmentPolicy;
import com.dravorax.essentialsdx.moderation.PunishmentType;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Supplier;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

class RegionalKickCommandsTest {
    @Test void commitsAuditBeforeKickingOnTheTargetOwner() {
        try (var fixture = new Fixture()) {
            fixture.prepare();
            verify(fixture.target, never()).kickPlayer(anyString());
            fixture.db();
            verify(fixture.target, never()).kickPlayer(anyString());
            fixture.actor();
            fixture.target();
            fixture.db();
            fixture.actor();
            var sequence = inOrder(fixture.store, fixture.target);
            sequence.verify(fixture.store).record(any(), same(fixture.lease));
            sequence.verify(fixture.target).kickPlayer("Disconnect");
            sequence.verify(fixture.store).finish(any(), same(fixture.lease), eq(RegionalPunishmentStore.Outcome.DISPATCHED));
        }
    }

    @Test void revokedActorPermissionAfterPersistenceLeavesAnAbortedAudit() {
        try (var fixture = new Fixture()) {
            fixture.prepare();
            fixture.db();
            doReturn(false).when(fixture.actor).hasPermission("essentialsdx.command.kick");
            fixture.actor();
            fixture.db();
            fixture.actor();
            verify(fixture.target, never()).kickPlayer(anyString());
            verify(fixture.store).finish(any(), same(fixture.lease), eq(RegionalPunishmentStore.Outcome.ABORTED));
        }
    }

    @Test void targetPromotedAfterPersistenceIsProtected() {
        try (var fixture = new Fixture()) {
            fixture.prepare();
            fixture.db();
            fixture.actor();
            fixture.targetOp = true;
            fixture.target();
            fixture.db();
            fixture.actor();
            verify(fixture.target, never()).kickPlayer(anyString());
            verify(fixture.store).finish(any(), same(fixture.lease), eq(RegionalPunishmentStore.Outcome.ABORTED));
        }
    }

    @Test void targetSessionChangeBeforePersistenceLeavesNoAuditOrKick() {
        try (var fixture = new Fixture()) {
            fixture.prepare();
            when(fixture.staff.authority(fixture.targetId)).thenReturn(new Object());
            fixture.db();
            fixture.actor();
            verifyNoInteractions(fixture.store);
            verify(fixture.target, never()).kickPlayer(anyString());
        }
    }

    @Test void warnDurablyStoresEvidenceAndSendsOnlyThePublicReasonWithoutKicking() {
        try (var fixture = new Fixture()) {
            fixture.commands.warn(new CommandContext(fixture.actor, "warn",
                    new String[]{"Target", "Please stop", "--evidence", "staff notes"}, fixture.messages));
            fixture.target();
            fixture.actor();
            verify(fixture.messages, never()).sendRaw(eq(fixture.target), anyString(), anyMap());
            fixture.db();
            fixture.actor();
            fixture.target();
            fixture.db();
            fixture.actor();

            var sequence = inOrder(fixture.store, fixture.messages);
            sequence.verify(fixture.store).record(argThat(record -> record.type() == PunishmentType.WARN
                    && record.reason().equals("Please stop") && record.evidence().equals("staff notes")), same(fixture.lease));
            sequence.verify(fixture.messages).sendRaw(eq(fixture.target), contains("Wᴀʀɴɪɴɢ"),
                    argThat(values -> values.get("reason").equals("Please stop") && !values.containsValue("staff notes")));
            sequence.verify(fixture.store).finish(any(), same(fixture.lease), eq(RegionalPunishmentStore.Outcome.DISPATCHED));
            verify(fixture.target, never()).kickPlayer(anyString());
        }
    }

    @Test void warnRequiresItsOwnActionPermission() {
        try (var fixture = new Fixture()) {
            doReturn(false).when(fixture.actor).hasPermission("essentialsdx.punish.action.warn");
            fixture.commands.warn(new CommandContext(fixture.actor, "warn",
                    new String[]{"Target", "reason"}, fixture.messages));
            verify(fixture.messages).send(fixture.actor, "moderation.denied",
                    Map.of("problem", "Missing essentialsdx.punish.action.warn"));
            verifyNoInteractions(fixture.scheduler, fixture.store, fixture.writes);
        }
    }

    @Test void presetWarningWaitsForOwnerDeliveryAndTheFinalAudit() {
        try (var fixture = new Fixture()) {
            var change = fixture.preset(RegionalPunishmentCommands.Action.WARN);
            var receipt = fixture.commands.applyPreset(fixture.target, change, () -> true, () -> {
                assertEquals("db", fixture.thread);
                return CompletableFuture.completedFuture(() -> {
                    assertEquals("target", fixture.thread);
                    return true;
                });
            });

            verifyNoInteractions(fixture.store);
            fixture.db();
            verify(fixture.messages, never()).sendRaw(eq(fixture.target), anyString(), anyMap());
            fixture.target();
            assertFalse(receipt.isDone());
            fixture.db();
            assertEquals(1, receipt.join());

            var sequence = inOrder(fixture.store, fixture.messages);
            sequence.verify(fixture.store).record(argThat(record -> record.id().equals(change.operation())
                            && record.type() == PunishmentType.WARN && record.offenceId().equals("chat-spam")
                            && record.evidence().equals("staff notes")), same(fixture.lease),
                    eq(change.actor()), eq(change.preset()), any());
            sequence.verify(fixture.messages).sendRaw(eq(fixture.target), anyString(),
                    argThat(values -> values.get("reason").equals("Please stop") && !values.containsValue("staff notes")));
            sequence.verify(fixture.store).finish(change.operation(), fixture.lease, RegionalPunishmentStore.Outcome.DISPATCHED);
        }
    }

    @Test void presetKickAbortsWhenTargetOwnerApprovalIsRevoked() {
        try (var fixture = new Fixture()) {
            var change = fixture.preset(RegionalPunishmentCommands.Action.KICK);
            var receipt = fixture.commands.applyPreset(fixture.target, change, () -> true,
                    () -> CompletableFuture.completedFuture(() -> false));

            fixture.db();
            fixture.target();
            fixture.db();

            assertInstanceOf(ModerationDeniedException.class, assertThrows(CompletionException.class, receipt::join).getCause());
            verify(fixture.target, never()).kickPlayer(anyString());
            verify(fixture.store).finish(change.operation(), fixture.lease, RegionalPunishmentStore.Outcome.ABORTED);
        }
    }

    @Test void presetKickReportsAnUncertainDeliveryWithItsAuditReference() {
        try (var fixture = new Fixture()) {
            var change = fixture.preset(RegionalPunishmentCommands.Action.KICK);
            doThrow(new IllegalStateException("session retired")).when(fixture.target).kickPlayer(anyString());
            var receipt = fixture.commands.applyPreset(fixture.target, change, () -> true,
                    () -> CompletableFuture.completedFuture(() -> true));

            fixture.db();
            fixture.target();
            fixture.db();

            var failure = assertInstanceOf(RegionalKickCommands.PresetUnconfirmed.class,
                    assertThrows(CompletionException.class, receipt::join).getCause());
            assertEquals("The punishment outcome could not be confirmed. Review audit " + change.operation()
                    + " before retrying.", failure.getMessage());
            verify(fixture.store).finish(change.operation(), fixture.lease, RegionalPunishmentStore.Outcome.UNCERTAIN);
        }
    }

    @Test void presetWithStaleAuthorityNeverWritesOrDispatches() {
        try (var fixture = new Fixture()) {
            var change = fixture.preset(RegionalPunishmentCommands.Action.KICK);
            var receipt = fixture.commands.applyPreset(fixture.target, change, () -> false,
                    () -> { throw new AssertionError("Stale action must never request delivery"); });

            fixture.db();

            assertInstanceOf(ModerationDeniedException.class, assertThrows(CompletionException.class, receipt::join).getCause());
            verifyNoInteractions(fixture.store);
            verify(fixture.target, never()).kickPlayer(anyString());
        }
    }

    @Test void presetKickReportsAnUnconfirmedReceiptIfTheFinalAuditWriteFails() {
        try (var fixture = new Fixture()) {
            var change = fixture.preset(RegionalPunishmentCommands.Action.KICK);
            var logger = mock(java.util.logging.Logger.class);
            fixture.bukkit.when(Bukkit::getLogger).thenReturn(logger);
            doThrow(new IllegalStateException("connection lost")).when(fixture.store)
                    .finish(change.operation(), fixture.lease, RegionalPunishmentStore.Outcome.DISPATCHED);
            var receipt = fixture.commands.applyPreset(fixture.target, change, () -> true,
                    () -> CompletableFuture.completedFuture(() -> true));

            fixture.db();
            fixture.target();
            fixture.db();

            verify(fixture.target).kickPlayer("Disconnect");
            assertInstanceOf(RegionalKickCommands.PresetUnconfirmed.class,
                    assertThrows(CompletionException.class, receipt::join).getCause());
            verify(logger).warning(contains(change.operation().toString()));
        }
    }

    @Test void parsesEvidenceSeparatelyAndRejectsUnsafeText() {
        assertEquals(new RegionalKickCommands.Text("bad movement", "case 42"), RegionalKickCommands.parse(
                new String[]{"Target", "bad", "movement", "--EVIDENCE", "case", "42"}, "Default"));
        assertEquals(new RegionalKickCommands.Text("Default", ""), RegionalKickCommands.parse(
                new String[]{"Target"}, "Default"));
        assertEquals(new RegionalKickCommands.Text("Default", "case 42"), RegionalKickCommands.parse(
                new String[]{"Target", "--evidence=case", "42"}, "Default"));
        assertNull(RegionalKickCommands.parse(new String[]{"Target", "bad\ninput"}, "Default"));
        assertNull(RegionalKickCommands.parse(new String[]{"Target", "a".repeat(1001)}, "Default"));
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
        final UUID targetId = UUID.randomUUID();
        final FencedPlayerWrite lease = new FencedPlayerWrite(UUID.randomUUID(), "eu-1", "eu", 1, 3);
        final MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
        final ArrayDeque<Runnable> targetTasks = new ArrayDeque<>();
        final ArrayDeque<Runnable> actorTasks = new ArrayDeque<>();
        final ArrayDeque<Runnable> dbTasks = new ArrayDeque<>();
        final RegionalKickCommands commands = new RegionalKickCommands(configs, scheduler, messages, ownership, store, writes, staff);
        String thread = "actor";
        boolean targetOp;

        Fixture() {
            UUID actorId = UUID.randomUUID();
            when(actor.getUniqueId()).thenReturn(actorId);
            when(actor.getName()).thenReturn("Actor");
            when(actor.canSee(target)).thenReturn(true);
            when(target.getUniqueId()).thenReturn(targetId);
            when(target.getName()).thenReturn("Target");
            when(staff.authority(actorId)).thenReturn(new Object());
            when(staff.authority(targetId)).thenReturn(new Object());
            when(ownership.authority(targetId)).thenReturn(Optional.of(lease));
            when(actor.isOp()).thenAnswer(ignored -> { assertEquals("actor", thread); return true; });
            when(target.isOp()).thenAnswer(ignored -> { assertEquals("target", thread); return targetOp; });
            when(actor.hasPermission(anyString())).thenAnswer(ignored -> { assertEquals("actor", thread); return true; });
            var moderation = new YamlConfiguration();
            moderation.set("notify-staff", false);
            when(configs.file("modules/moderation/config.yml")).thenReturn(moderation);
            when(configs.file(PunishmentPolicy.FILE)).thenReturn(new YamlConfiguration());
            when(messages.legacy(anyString(), anyMap())).thenReturn("Disconnect");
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
            doAnswer(call -> { assertEquals("target", thread); return null; }).when(target).kickPlayer(anyString());
            doAnswer(call -> { assertEquals("db", thread); return null; }).when(store).record(any(), any());
        }

        RegionalPunishmentCommands.Change preset(RegionalPunishmentCommands.Action action) {
            var actorLease = new FencedPlayerWrite(UUID.randomUUID(), "eu-1", "eu", 2, 3);
            return new RegionalPunishmentCommands.Change(UUID.randomUUID(),
                    new RegionalPunishmentCommands.Actor(actor.getUniqueId(), "Actor", actorLease),
                    new RegionalPunishmentCommands.Target(targetId, "Target", lease),
                    action, 0, "Please stop", "staff notes",
                    new RegionalPunishmentStore.PresetReview("chat-spam", 60_000L, 0));
        }

        void prepare() {
            commands.kick(new CommandContext(actor, "kick", new String[]{"Target", "reason"}, messages));
            target();
            actor();
        }

        void actor() { thread = "actor"; actorTasks.removeFirst().run(); }
        void target() { thread = "target"; targetTasks.removeFirst().run(); }
        void db() { thread = "db"; dbTasks.removeFirst().run(); }

        @Override public void close() { bukkit.close(); }
    }
}
