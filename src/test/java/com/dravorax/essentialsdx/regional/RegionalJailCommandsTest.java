package com.dravorax.essentialsdx.regional;

import static com.dravorax.essentialsdx.regional.RegionalPunishmentCommands.Action.JAIL;
import static com.dravorax.essentialsdx.regional.RegionalPunishmentCommands.Action.UNJAIL;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.dravorax.essentialsdx.moderation.PunishmentType;
import java.util.List;
import java.util.Map;
import org.bukkit.command.ConsoleCommandSender;
import org.junit.jupiter.api.Test;

class RegionalJailCommandsTest {
    @Test void jailChecksBaseActionRankAndEvidenceBeforeRoutingToTheOwningTarget() {
        try (var f = new RegionalMuteCommandsTest.Fixture()) {
            installBackend(f);
            String base = "essentialsdx.command.jail";
            String action = "essentialsdx.punish.action.jail";
            when(f.actor.hasPermission(base)).thenReturn(false);
            f.execute(JAIL, "Target", "Await review");
            when(f.actor.hasPermission(base)).thenReturn(true);
            when(f.actor.hasPermission(action)).thenReturn(false);
            f.execute(JAIL, "Target", "Await review");
            verify(f.messages, times(2)).send(f.actor, "error.no-permission");
            verifyNoInteractions(f.movement);

            when(f.actor.hasPermission(action)).thenReturn(true);
            f.policy.set("evidence.required-types", List.of("JAIL"));
            f.execute(JAIL, "Target", "Await review");
            verify(f.messages).send(f.actor, "moderation.denied",
                    Map.of("problem", "Evidence is required. Use --evidence followed by a case link or concrete notes."));

            f.targetOp = true;
            f.execute(JAIL, "Target", "Await review", "--evidence", "Case reviewed");
            f.target();
            f.actor();
            verify(f.messages).send(f.actor, "moderation.denied",
                    Map.of("problem", "Target is equally or more highly ranked than you."));
            verifyNoInteractions(f.movement);

            f.targetOp = false;
            f.execute(JAIL, "Target", "Await review", "--evidence", "Case reviewed");
            f.target();
            assertEquals(PunishmentType.JAIL, f.change.type());
            assertSame(f.targetLease, f.change.target().authority());
            assertEquals("Case reviewed", f.change.evidence());
            verify(f.messages, never()).send(eq(f.actor), eq("moderation.applied"), anyMap());
            f.result.complete(1);
            f.actor();
            verify(f.messages).send(f.actor, "moderation.applied",
                    Map.of("player", "Target", "type", "Jail", "duration", "Permanent"));
            verifyNoInteractions(f.backend, f.bans, f.offline);
        }
    }

    @Test void unjailUsesTheSharedBaseAndIndependentRevokeAction() {
        try (var f = new RegionalMuteCommandsTest.Fixture()) {
            installBackend(f);
            when(f.actor.hasPermission("essentialsdx.command.unjail")).thenReturn(false);
            when(f.actor.hasPermission("essentialsdx.punish.action.revoke")).thenReturn(false);
            f.execute(UNJAIL, "Target", "Review completed");
            verify(f.messages).send(f.actor, "error.no-permission");

            when(f.actor.hasPermission("essentialsdx.punish.action.revoke")).thenReturn(true);
            f.execute(UNJAIL, "Target");
            verify(f.messages).send(f.actor, "moderation.denied",
                    Map.of("problem", "Supply an audit reason after the player name."));
            verifyNoInteractions(f.movement);

            f.execute(UNJAIL, "Target", "Review completed");
            f.target();
            assertEquals(UNJAIL, f.change.action());
            assertTrue(f.change.revoking());
            assertEquals("Review completed", f.change.reason());
            assertSame(f.targetLease, f.change.target().authority());
            f.result.complete(1);
            f.actor();
            verify(f.messages).send(f.actor, "moderation.revoked", Map.of("player", "Target", "amount", 1));
        }
    }

    @Test void consoleCannotIssueOrRevokeWithoutTheCurrentTargetWorker() {
        try (var f = new RegionalMuteCommandsTest.Fixture()) {
            var console = mock(ConsoleCommandSender.class);
            when(console.getName()).thenReturn("CONSOLE");
            when(console.hasPermission(anyString())).thenReturn(true);
            for (var action : List.of(JAIL, UNJAIL))
                f.execute(console, action, "Elsewhere", "Review pending");
            verify(f.messages, times(2)).send(console, "error.player-not-found", Map.of("player", "Elsewhere"));
            verifyNoInteractions(f.movement, f.offline);
        }
    }

    private static void installBackend(RegionalMuteCommandsTest.Fixture f) {
        when(f.movement.mutate(eq(f.target), any(), any())).thenAnswer(call -> {
            assertEquals("target", f.owner);
            f.change = call.getArgument(1);
            f.guard = call.getArgument(2);
            assertTrue(f.guard.getAsBoolean());
            return f.result;
        });
    }
}
