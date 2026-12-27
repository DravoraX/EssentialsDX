package com.dravorax.essentialsdx.regional;

import static com.dravorax.essentialsdx.regional.RegionalPunishmentCommands.Action.FREEZE;
import static com.dravorax.essentialsdx.regional.RegionalPunishmentCommands.Action.UNFREEZE;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.dravorax.essentialsdx.moderation.PunishmentType;
import java.util.List;
import java.util.Map;
import org.bukkit.command.ConsoleCommandSender;
import org.junit.jupiter.api.Test;

class RegionalFreezeCommandsTest {
    @Test void freezeRequiresBaseActionRankAndOptionalEvidence() {
        try (var f = new RegionalMuteCommandsTest.Fixture()) {
            prepareBackend(f);
            String base = "essentialsdx.command.freeze";
            String action = "essentialsdx.punish.action.freeze";
            when(f.actor.hasPermission(base)).thenReturn(false);
            f.execute(FREEZE, "Target", "Review pending");
            when(f.actor.hasPermission(base)).thenReturn(true);
            when(f.actor.hasPermission(action)).thenReturn(false);
            f.execute(FREEZE, "Target", "Review pending");
            verify(f.messages, times(2)).send(f.actor, "error.no-permission");
            verifyNoInteractions(f.movement);

            when(f.actor.hasPermission(action)).thenReturn(true);
            f.policy.set("evidence.required-types", List.of("FREEZE"));
            f.execute(FREEZE, "Target", "Review pending");
            verify(f.messages).send(f.actor, "moderation.denied",
                    Map.of("problem", "Evidence is required. Use --evidence followed by a case link or concrete notes."));

            f.targetOp = true;
            f.execute(FREEZE, "Target", "Review pending", "--evidence", "Fixture case notes");
            f.target();
            f.actor();
            verify(f.messages).send(f.actor, "moderation.denied",
                    Map.of("problem", "Target is equally or more highly ranked than you."));
            verifyNoInteractions(f.movement);

            f.targetOp = false;
            f.execute(FREEZE, "Target", "Review pending", "--evidence", "Fixture case notes");
            f.target();
            assertEquals(PunishmentType.FREEZE, f.change.type());
            assertEquals(0, f.change.durationMillis());
            assertEquals("Fixture case notes", f.change.evidence());
            assertSame(f.targetLease, f.change.target().authority());
            verify(f.messages, never()).send(eq(f.actor), eq("moderation.applied"), anyMap());
            f.result.complete(1);
            f.actor();
            verify(f.messages).send(f.actor, "moderation.applied", Map.of("player", "Target", "type", "Freeze", "duration", "Permanent"));
            verifyNoInteractions(f.backend, f.bans, f.offline);
        }
    }

    @Test void unfreezeUsesTheOriginalBaseAndIndependentRevocationPermission() {
        try (var f = new RegionalMuteCommandsTest.Fixture()) {
            prepareBackend(f);
            when(f.actor.hasPermission("essentialsdx.command.unfreeze")).thenReturn(false);
            when(f.actor.hasPermission("essentialsdx.punish.action.revoke")).thenReturn(false);
            f.execute(UNFREEZE, "Target", "Review completed");
            verify(f.messages).send(f.actor, "error.no-permission");
            when(f.actor.hasPermission("essentialsdx.punish.action.revoke")).thenReturn(true);
            f.execute(UNFREEZE, "Target");
            verify(f.messages).send(f.actor, "moderation.denied", Map.of("problem", "Supply an audit reason after the player name."));
            verifyNoInteractions(f.movement);

            f.execute(UNFREEZE, "Target", "Review completed");
            f.target();
            assertTrue(f.change.revoking());
            assertEquals("Review completed", f.change.reason());
            assertSame(f.targetLease, f.change.target().authority());
            f.result.complete(1);
            f.actor();
            verify(f.messages).send(f.actor, "moderation.revoked", Map.of("player", "Target", "amount", 1));
        }
    }

    @Test void neitherConsoleCommandCanModifyAnOfflinePlayer() {
        try (var f = new RegionalMuteCommandsTest.Fixture()) {
            var console = mock(ConsoleCommandSender.class);
            when(console.getName()).thenReturn("CONSOLE");
            when(console.hasPermission(anyString())).thenReturn(true);
            for (var action : List.of(FREEZE, UNFREEZE))
                f.execute(console, action, "Offline", "Review pending");
            verify(f.messages, times(2)).send(console, "error.player-not-found", Map.of("player", "Offline"));
            verifyNoInteractions(f.backend, f.bans, f.movement, f.offline);
        }
    }

    private static void prepareBackend(RegionalMuteCommandsTest.Fixture f) {
        when(f.movement.mutate(eq(f.target), any(), any())).thenAnswer(call -> {
            assertEquals("target", f.owner);
            f.change = call.getArgument(1);
            f.guard = call.getArgument(2);
            assertTrue(f.guard.getAsBoolean());
            return f.result;
        });
    }
}
