package com.dravorax.essentialsdx.regional;

import static com.dravorax.essentialsdx.regional.RegionalPunishmentCommands.Action.MUTE;
import static com.dravorax.essentialsdx.regional.RegionalPunishmentCommands.Action.REVOKE;
import static com.dravorax.essentialsdx.regional.RegionalPunishmentCommands.Action.TEMPORARY;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.moderation.PunishmentPolicy;
import com.dravorax.essentialsdx.moderation.PunishmentType;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import org.bukkit.Bukkit;
import org.bukkit.command.BlockCommandSender;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

class RegionalMuteCommandsTest {
    @Test void temporaryMuteWaitsForDurablePublicationAndKeepsEvidenceOutOfTheReceipt() {
        try (var f = new Fixture()) {
            f.execute(TEMPORARY, "Target", "30m", "Repeated spam", "--evidence=case", "private notes");
            verifyNoInteractions(f.backend, f.messages);
            f.target();
            assertEquals(PunishmentType.TEMP_MUTE, f.change.type());
            assertEquals(1_800_000L, f.change.durationMillis());
            assertEquals("Repeated spam", f.change.reason());
            assertEquals("case private notes", f.change.evidence());
            assertSame(f.actorLease, f.change.actor().authority());
            assertSame(f.targetLease, f.change.target().authority());
            assertTrue(f.guard.getAsBoolean());
            verifyNoInteractions(f.messages);

            f.result.complete(1);
            verifyNoInteractions(f.messages);
            f.actor();
            verify(f.messages).send(f.actor, "moderation.applied",
                    Map.of("player", "Target", "type", "Temporary mute", "duration", "30m"));
            verify(f.messages).sendRaw(eq(f.actor), anyString(), eq(Map.of("reference", f.change.operation())));
            verifyNoMoreInteractions(f.messages);
        }
    }

    @Test void commandAndActionPermissionsAreSeparateAndBlocksAreNotTrustedConsole() {
        try (var f = new Fixture()) {
            when(f.actor.hasPermission("essentialsdx.command.mute")).thenReturn(false);
            f.execute(MUTE, "Target");
            when(f.actor.hasPermission("essentialsdx.command.mute")).thenReturn(true);
            when(f.actor.hasPermission("essentialsdx.punish.action.mute")).thenReturn(false);
            f.execute(MUTE, "Target");
            var block = mock(BlockCommandSender.class);
            f.execute(block, MUTE, "Target");
            verify(f.messages, times(2)).send(f.actor, "error.no-permission");
            verify(f.messages).send(block, "error.no-permission");
            verifyNoInteractions(f.backend, f.scheduler);
        }
    }

    @Test void rankDurationAndEvidenceRulesAreCheckedOnTheCorrectOwners() {
        try (var f = new Fixture()) {
            f.role("moderator", 30, "1h", false);
            f.actorOp = false;
            f.policy.set("evidence.required-types", java.util.List.of("TEMP_MUTE"));
            f.execute(MUTE, "Target");
            f.execute(TEMPORARY, "Target", "2h");
            f.execute(TEMPORARY, "Target", "5m", "Needs evidence");
            f.execute(TEMPORARY, "Target", "permanent");
            verify(f.messages).send(f.actor, "moderation.denied",
                    Map.of("problem", "Your role cannot issue permanent punishments."));
            verify(f.messages).send(f.actor, "moderation.denied", Map.of("problem", "Your role's maximum is 1h."));
            verify(f.messages).send(f.actor, "moderation.denied",
                    Map.of("problem", "Evidence is required. Use --evidence followed by a case link or concrete notes."));
            verify(f.messages).send(f.actor, "moderation.invalid-duration");
            verifyNoInteractions(f.scheduler, f.backend);

            f.targetPermitted = true;
            f.execute(TEMPORARY, "Target", "5m", "Repeated spam", "--evidence", "evidence");
            f.target();
            f.actor();
            verify(f.messages).send(f.actor, "moderation.denied",
                    Map.of("problem", "Target is equally or more highly ranked than you."));
            verifyNoInteractions(f.backend);
        }
    }

    @Test void revocationChecksItsOwnPermissionAndAuditReasonAndUsesCommittedCount() {
        try (var f = new Fixture()) {
            when(f.actor.hasPermission("essentialsdx.punish.action.revoke")).thenReturn(false);
            f.execute(REVOKE, "Target", "Staff reviewed");
            when(f.actor.hasPermission("essentialsdx.punish.action.revoke")).thenReturn(true);
            f.execute(REVOKE, "Target");
            verify(f.messages).send(f.actor, "error.no-permission");
            verify(f.messages).send(f.actor, "moderation.denied",
                    Map.of("problem", "Supply an audit reason after the player name."));
            verifyNoInteractions(f.backend, f.scheduler);

            f.execute(REVOKE, "Target", "Staff reviewed");
            f.target();
            assertTrue(f.change.revoking());
            assertEquals("Staff reviewed", f.change.reason());
            assertEquals(0, f.change.durationMillis());
            f.result.complete(2);
            f.actor();
            verify(f.messages).send(f.actor, "moderation.revoked", Map.of("player", "Target", "amount", 2));
        }
    }

    @Test void staleRanksOrChangedTargetGenerationNeverReachStorage() {
        try (var f = new Fixture()) {
            f.execute(MUTE, "Target");
            f.clock.addAndGet(TimeUnit.SECONDS.toNanos(1));
            f.target();
            f.actor();
            verifyNoInteractions(f.backend);

            f.execute(MUTE, "Target");
            when(f.staff.authority(f.targetId)).thenReturn(new Object());
            f.target();
            f.actor();
            verifyNoInteractions(f.backend);
        }
    }

    @Test void sampledGuardFencesTargetTransferAndActorRetirementWithoutPlatformReads() {
        try (var f = new Fixture()) {
            f.execute(MUTE, "Target");
            f.target();
            f.owner = "storage";
            assertTrue(f.guard.getAsBoolean());
            when(f.ownership.authority(f.targetId)).thenReturn(Optional.empty());
            assertFalse(f.guard.getAsBoolean());
            when(f.ownership.authority(f.targetId)).thenReturn(Optional.of(f.targetLease));
            assertTrue(f.guard.getAsBoolean());
            f.commands.retire(f.actorId);
            assertFalse(f.guard.getAsBoolean());
            f.result.complete(1);
            f.actor();
            verifyNoInteractions(f.messages);
        }
    }

    @Test void consoleCanRevokeOnTheTargetOwnerWithoutAnInventedLease() {
        try (var f = new Fixture()) {
            var console = mock(ConsoleCommandSender.class);
            when(console.getName()).thenReturn("CONSOLE");
            when(console.hasPermission(anyString())).thenReturn(true);
            f.policy.set("revocation-reason-required", false);
            f.execute(console, REVOKE, "Target");
            f.targetOp = true;
            f.target();
            assertEquals(new UUID(0, 0), f.change.actor().id());
            assertNull(f.change.actor().authority());
            assertEquals("No revocation reason supplied", f.change.reason());
            f.result.complete(0);
            f.global();
            verify(f.messages).send(console, "moderation.none-active", Map.of("player", "Target", "amount", 0));
        }
    }

    static final class Fixture implements AutoCloseable {
        final ConfigurationManager configs = mock(ConfigurationManager.class);
        final PlatformScheduler scheduler = mock(PlatformScheduler.class);
        final MessageService messages = mock(MessageService.class);
        final RegionalPreferences ownership = mock(RegionalPreferences.class);
        final RegionalStaffServices staff = mock(RegionalStaffServices.class);
        final RegionalPunishmentCommands.Backend backend = mock(RegionalPunishmentCommands.Backend.class);
        final RegionalPunishmentCommands.Backend bans = mock(RegionalPunishmentCommands.Backend.class);
        final RegionalPunishmentCommands.Backend movement = mock(RegionalPunishmentCommands.Backend.class);
        final RegionalPunishmentCommands.OfflineTargetLookup offline = mock(RegionalPunishmentCommands.OfflineTargetLookup.class);
        final Player actor = mock(Player.class);
        final Player target = mock(Player.class);
        final UUID actorId = UUID.randomUUID();
        final UUID targetId = UUID.randomUUID();
        final FencedPlayerWrite actorLease = new FencedPlayerWrite(UUID.randomUUID(), "eu-1", "eu", 2, 3);
        final FencedPlayerWrite targetLease = new FencedPlayerWrite(UUID.randomUUID(), "eu-1", "eu", 1, 3);
        final YamlConfiguration policy = new YamlConfiguration();
        final YamlConfiguration moderation = new YamlConfiguration();
        final MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
        final ArrayDeque<Runnable> actorTasks = new ArrayDeque<>();
        final ArrayDeque<Runnable> targetTasks = new ArrayDeque<>();
        final ArrayDeque<Runnable> globalTasks = new ArrayDeque<>();
        final AtomicLong clock = new AtomicLong();
        final CompletableFuture<Integer> result = new CompletableFuture<>();
        final RegionalPunishmentCommands commands = new RegionalPunishmentCommands(configs, scheduler, messages, backend,
                bans, movement, offline, ownership, staff, this::activate, clock::get);
        String owner = "actor";
        boolean actorOp = true, targetOp, targetPermitted;
        RegionalPunishmentCommands.Change change;
        BooleanSupplier guard;

        Fixture() {
            when(configs.file("modules/moderation/config.yml")).thenReturn(moderation);
            when(configs.file(PunishmentPolicy.FILE)).thenReturn(policy);
            when(actor.getUniqueId()).thenReturn(actorId);
            when(target.getUniqueId()).thenReturn(targetId);
            when(actor.getName()).thenReturn("Actor");
            when(target.getName()).thenReturn("Target");
            when(actor.isOnline()).thenAnswer(call -> { assertEquals("actor", owner); return true; });
            when(target.isOnline()).thenAnswer(call -> { assertEquals("target", owner); return true; });
            when(actor.canSee(target)).thenAnswer(call -> { assertEquals("actor", owner); return true; });
            when(actor.isOp()).thenAnswer(call -> { assertEquals("actor", owner); return actorOp; });
            when(target.isOp()).thenAnswer(call -> { assertEquals("target", owner); return targetOp; });
            when(actor.hasPermission(anyString())).thenAnswer(call -> { assertEquals("actor", owner); return true; });
            when(target.hasPermission(anyString())).thenAnswer(call -> { assertEquals("target", owner); return targetPermitted; });
            when(staff.authority(actorId)).thenReturn(new Object());
            when(staff.authority(targetId)).thenReturn(new Object());
            when(ownership.authority(actorId)).thenReturn(Optional.of(actorLease));
            when(ownership.authority(targetId)).thenReturn(Optional.of(targetLease));
            bukkit.when(() -> Bukkit.getPlayerExact("Target")).thenReturn(target);
            var manager = mock(PluginManager.class);
            bukkit.when(Bukkit::getPluginManager).thenReturn(manager);

            doAnswer(call -> { actorTasks.add(call.getArgument(1)); return null; })
                    .when(scheduler).runEntity(eq(actor), any(), any());
            doAnswer(call -> { targetTasks.add(call.getArgument(1)); return null; })
                    .when(scheduler).runEntity(eq(target), any(), any());
            doAnswer(call -> { globalTasks.add(call.getArgument(0)); return null; })
                    .when(scheduler).runGlobal(any(), any());
            when(backend.mutate(eq(target), any(), any())).thenAnswer(call -> {
                assertEquals("target", owner);
                change = call.getArgument(1);
                guard = call.getArgument(2);
                assertTrue(guard.getAsBoolean());
                return result;
            });
            when(bans.mutate(eq(target), any(), any())).thenAnswer(call -> {
                assertEquals("target", owner);
                change = call.getArgument(1);
                guard = call.getArgument(2);
                assertTrue(guard.getAsBoolean());
                return result;
            });
        }

        void role(String name, int power, String maximum, boolean permanent) {
            policy.set("roles." + name + ".power", power);
            policy.set("roles." + name + ".maximum-duration", maximum);
            policy.set("roles." + name + ".allow-permanent", permanent);
        }

        void execute(RegionalPunishmentCommands.Action action, String... args) { execute(actor, action, args); }

        void execute(CommandSender sender, RegionalPunishmentCommands.Action action, String... args) {
            owner = sender instanceof Player ? "actor" : "global";
            assertTrue(commands.execute(new CommandContext(sender, "mute", args, messages), action));
        }

        void activate(Player player) { assertSame(actor, player); assertEquals("actor", owner); }
        void actor() { owner = "actor"; actorTasks.removeFirst().run(); }
        void target() { owner = "target"; targetTasks.removeFirst().run(); }
        void global() { owner = "global"; globalTasks.removeFirst().run(); }

        @Override public void close() { commands.close(); bukkit.close(); }
    }
}

