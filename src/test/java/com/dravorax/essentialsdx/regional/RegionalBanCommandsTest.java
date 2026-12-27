package com.dravorax.essentialsdx.regional;

import static com.dravorax.essentialsdx.regional.RegionalPunishmentCommands.Action.BAN;
import static com.dravorax.essentialsdx.regional.RegionalPunishmentCommands.Action.IP_BAN;
import static com.dravorax.essentialsdx.regional.RegionalPunishmentCommands.Action.UNBAN_IP;
import static com.dravorax.essentialsdx.regional.RegionalPunishmentCommands.Action.TEMP_BAN;
import static com.dravorax.essentialsdx.regional.RegionalPunishmentCommands.Action.UNBAN;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.dravorax.essentialsdx.moderation.PunishmentType;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class RegionalBanCommandsTest {
    @Test void temporaryBanRequiresActionRankAndEvidenceAndAcknowledgesOnlyDurableSuccess() {
        try (var f = new RegionalMuteCommandsTest.Fixture()) {
            when(f.actor.hasPermission("essentialsdx.punish.action.temp_ban")).thenReturn(false);
            f.execute(TEMP_BAN, "Target", "30m", "Repeated cheating");
            verify(f.messages).send(f.actor, "error.no-permission");
            when(f.actor.hasPermission("essentialsdx.punish.action.temp_ban")).thenReturn(true);
            f.policy.set("evidence.required-types", List.of("TEMP_BAN"));
            f.execute(TEMP_BAN, "Target", "30m", "Repeated cheating");
            verify(f.messages).send(f.actor, "moderation.denied",
                    Map.of("problem", "Evidence is required. Use --evidence followed by a case link or concrete notes."));
            verifyNoInteractions(f.backend, f.bans, f.offline);

            f.targetOp = true;
            f.execute(TEMP_BAN, "Target", "30m", "Repeated cheating", "--evidence", "private case reference");
            f.target();
            f.actor();
            verify(f.messages).send(f.actor, "moderation.denied",
                    Map.of("problem", "Target is equally or more highly ranked than you."));
            verifyNoInteractions(f.backend, f.bans, f.offline);

            f.targetOp = false;
            f.execute(TEMP_BAN, "Target", "30m", "Repeated cheating", "--evidence", "private case reference");
            f.target();
            assertEquals(PunishmentType.TEMP_BAN, f.change.type());
            assertSame(f.targetLease, f.change.target().authority());
            assertSame(f.actorLease, f.change.actor().authority());
            assertEquals("private case reference", f.change.evidence());
            assertEquals(TimeUnit.MINUTES.toMillis(30), f.change.durationMillis());
            verify(f.messages, never()).send(eq(f.actor), eq("moderation.applied"), anyMap());
            f.result.complete(1);
            f.actor();
            verify(f.messages).send(f.actor, "moderation.applied",
                    Map.of("player", "Target", "type", "Temporary ban", "duration", "30m"));
            verifyNoInteractions(f.backend, f.offline);
        }
    }

    @Test void offlineRevocationUsesCanonicalAccountIdAndNeverInventsALease() {
        try (var f = new RegionalMuteCommandsTest.Fixture()) {
            var console = console();
            String account = f.targetId.toString();
            var lookup = new CompletableFuture<Optional<RegionalPunishmentCommands.OfflineTarget>>();
            when(f.offline.find(account)).thenReturn(lookup);
            when(f.bans.mutate(isNull(), any(), any())).thenAnswer(call -> {
                assertEquals("global", f.owner);
                f.change = call.getArgument(1);
                f.guard = call.getArgument(2);
                return f.result;
            });

            f.execute(console, UNBAN, account.toUpperCase(Locale.ROOT), "Appeal accepted");
            verify(f.offline).find(account);
            verifyNoInteractions(f.backend, f.bans);
            lookup.complete(Optional.of(new RegionalPunishmentCommands.OfflineTarget(f.targetId, "Target")));
            f.global();
            assertEquals(f.targetId, f.change.target().id());
            assertNull(f.change.target().authority());
            assertEquals(new UUID(0, 0), f.change.actor().id());
            assertNull(f.change.actor().authority());
            assertEquals("Appeal accepted", f.change.reason());
            assertTrue(f.change.revoking());
            assertTrue(f.guard.getAsBoolean());
            f.result.complete(2);
            f.global();
            verify(f.messages).send(console, "moderation.revoked", Map.of("player", "Target", "amount", 2));
            assertFalse(f.guard.getAsBoolean());
        }
    }

    @Test void onlyTrustedConsoleMayResolveAnOfflineRevocationAndItRechecksAccessAfterLookup() {
        try (var f = new RegionalMuteCommandsTest.Fixture()) {
            f.execute(UNBAN, "Offline", "Appeal accepted");
            verify(f.messages).send(f.actor, "error.player-not-found", Map.of("player", "Offline"));
            verifyNoInteractions(f.offline, f.bans);

            var console = console();
            f.execute(console, BAN, "Offline", "Repeated cheating");
            verify(f.messages).send(console, "error.player-not-found", Map.of("player", "Offline"));
            verifyNoInteractions(f.offline, f.bans);

            var lookup = new CompletableFuture<Optional<RegionalPunishmentCommands.OfflineTarget>>();
            when(f.offline.find("Offline")).thenReturn(lookup);
            f.execute(console, UNBAN, "Offline", "Appeal accepted");
            when(console.hasPermission("essentialsdx.punish.action.revoke")).thenReturn(false);
            lookup.complete(Optional.of(new RegionalPunishmentCommands.OfflineTarget(f.targetId, "Offline")));
            f.global();
            verifyNoInteractions(f.bans);
        }
    }

    @Test void offlineRevocationRejectsUnresolvedOrMismatchedAccounts() {
        try (var f = new RegionalMuteCommandsTest.Fixture()) {
            var console = console();
            when(f.offline.find("Unknown")).thenReturn(CompletableFuture.completedFuture(Optional.empty()));
            f.execute(console, UNBAN, "Unknown", "Appeal accepted");
            f.global();
            verify(f.messages).send(console, "error.player-not-found", Map.of("player", "Unknown"));

            when(f.offline.find(f.targetId.toString())).thenReturn(CompletableFuture.completedFuture(Optional.of(
                    new RegionalPunishmentCommands.OfflineTarget(UUID.randomUUID(), "SomeoneElse"))));
            f.execute(console, UNBAN, f.targetId.toString(), "Appeal accepted");
            f.global();
            verifyNoInteractions(f.bans);
        }
    }

    @Test void ipBanRequiresOptInReasonAndActionBeforeAnyTargetWork() {
        try (var f = new RegionalMuteCommandsTest.Fixture()) {
            f.execute(IP_BAN, "Target", "1h", "Repeat serious abuse");
            verify(f.messages).send(f.actor, "moderation.denied", Map.of("problem", "Shared Regional IP bans are disabled."));
            enableIpBans(f);
            f.execute(IP_BAN, "Target", "later", "Repeat serious abuse");
            verify(f.messages).send(f.actor, "moderation.invalid-duration");
            f.execute(IP_BAN, "Target", "1h", "short");
            verify(f.messages).send(f.actor, "moderation.denied",
                    Map.of("problem", "Use a reason of at least eight characters for an IP ban."));
            when(f.actor.hasPermission("essentialsdx.punish.action.ip_ban")).thenReturn(false);
            f.execute(IP_BAN, "Target", "1h", "Repeat serious abuse");
            verify(f.messages).send(f.actor, "error.no-permission");
            verifyNoInteractions(f.bans, f.backend, f.scheduler);
        }
    }

    @Test void ipBanAppliesRoleDurationEvidenceAndExactTargetOwnership() {
        try (var f = new RegionalMuteCommandsTest.Fixture()) {
            enableIpBans(f);
            f.actorOp = false;
            f.role("helper", 30, "1h", false);
            f.execute(IP_BAN, "Target", "permanent", "Repeat serious abuse");
            verify(f.messages).send(f.actor, "moderation.denied", Map.of("problem", "Your role cannot issue permanent punishments."));
            f.execute(IP_BAN, "Target", "2h", "Repeat serious abuse");
            verify(f.messages).send(f.actor, "moderation.denied", Map.of("problem", "Your role's maximum is 1h."));
            f.policy.set("evidence.required-types", List.of("IP_BAN"));
            f.execute(IP_BAN, "Target", "1h", "Repeat serious abuse");
            verify(f.messages).send(f.actor, "moderation.denied",
                    Map.of("problem", "Evidence is required. Use --evidence followed by a case link or concrete notes."));
            f.execute(IP_BAN, "Target", "1h", "Repeat serious abuse", "--evidence", "Case review notes");
            f.target();
            assertEquals(IP_BAN, f.change.action());
            assertEquals("Case review notes", f.change.evidence());
            assertSame(f.targetLease, f.change.target().authority());
            f.result.complete(1);
            f.actor();
            verify(f.messages).send(f.actor, "moderation.applied", Map.of("player", "Target", "type", "IP ban", "duration", "1h"));
        }
    }

    @Test void revokeIpBanRequiresConsoleActionPermissionAndCanonicalReference() {
        try (var f = new RegionalMuteCommandsTest.Fixture()) {
            enableIpBans(f);
            String reference = f.targetId.toString();
            f.execute(UNBAN_IP, reference, "Appeal accepted");
            verify(f.messages).send(f.actor, "moderation.denied", Map.of("problem", "Use a worker console to revoke an IP ban."));
            var console = console();
            f.execute(console, UNBAN_IP, "1-1-1-1-1", "Appeal accepted");
            verify(f.messages).send(eq(console), eq("error.invalid-arguments"), anyMap());
            when(console.hasPermission("essentialsdx.punish.action.revoke")).thenReturn(false);
            f.execute(console, UNBAN_IP, reference, "Appeal accepted");
            verify(f.messages).send(console, "error.no-permission");
            verifyNoInteractions(f.bans, f.offline);
            when(console.hasPermission("essentialsdx.punish.action.revoke")).thenReturn(true);
            when(f.bans.mutate(isNull(), any(), any())).thenAnswer(call -> {
                assertEquals("global", f.owner);
                f.change = call.getArgument(1);
                f.guard = call.getArgument(2);
                return f.result;
            });
            f.execute(console, UNBAN_IP, reference.toUpperCase(Locale.ROOT), "Appeal accepted");
            f.global();
            assertEquals(f.targetId, f.change.target().id());
            assertTrue(f.change.revoking());
            assertEquals("Appeal accepted", f.change.reason());
            assertNull(f.change.target().authority());
            assertTrue(f.guard.getAsBoolean());
            f.result.complete(1);
            f.global();
            verify(f.messages).sendRaw(eq(console), contains("IP ban revoked"), eq(Map.of()));
            verifyNoInteractions(f.offline);
        }
    }

    private static void enableIpBans(RegionalMuteCommandsTest.Fixture f) {
        var regional = new YamlConfiguration();
        regional.set("features.shared-ip-bans", true);
        when(f.configs.file(RegionalSettings.FILE)).thenReturn(regional);
        when(f.configs.file(RegionalIpBanAccess.FILE)).thenReturn(new YamlConfiguration());
    }

    private static ConsoleCommandSender console() {
        var console = mock(ConsoleCommandSender.class);
        when(console.getName()).thenReturn("CONSOLE");
        when(console.hasPermission(anyString())).thenReturn(true);
        return console;
    }
}

