package com.dravorax.essentialsdx.command;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

class AuthorizedTargetActionTest {
    @Test void providerIsReadOnlyOnActorAndMutationOnlyOnTarget() {
        var f = new Fixture(); var action = mock(Runnable.class); var denied = mock(Runnable.class);
        AuthorizedTargetAction.dispatch(f.scheduler, f.actor, f.target, "heal", () -> true, action, denied);
        verify(f.actor, never()).hasPermission(anyString()); verifyNoInteractions(action);
        f.actorTasks.remove().run(); verify(f.actor).hasPermission("essentialsdx.command.heal.others");
        clearInvocations(f.actor); verifyNoInteractions(action);
        f.targetTasks.remove().run(); verify(action).run(); verifyNoInteractions(f.actor, denied);
    }

    @Test void revocationBeforeAuthorizationPreventsTargetCallback() {
        var f = new Fixture(); var action = mock(Runnable.class); var denied = mock(Runnable.class);
        AuthorizedTargetAction.dispatch(f.scheduler, f.actor, f.target, "heal", () -> true, action, denied);
        when(f.actor.hasPermission("essentialsdx.command.heal.others")).thenReturn(false);
        f.actorTasks.remove().run(); assertTrue(f.targetTasks.isEmpty()); verify(denied).run(); verifyNoInteractions(action);
    }

    @Test void stalledTargetCannotUseAnOldAuthorization() {
        var f = new Fixture(); var clock = new java.util.concurrent.atomic.AtomicLong();
        var action = mock(Runnable.class); var denied = mock(Runnable.class);
        AuthorizedTargetAction.dispatch(f.scheduler, f.actor, f.target, "heal", () -> true, action, denied, clock::get);
        f.actorTasks.remove().run(); clock.set(1_000_000_000L); f.targetTasks.remove().run();
        verifyNoInteractions(action, denied); f.actorTasks.remove().run(); verify(denied).run();
    }

    private static final class Fixture {
        final PlatformScheduler scheduler = mock(PlatformScheduler.class);
        final Player actor = mock(Player.class), target = mock(Player.class);
        final java.util.Queue<Runnable> actorTasks = new java.util.ArrayDeque<>(), targetTasks = new java.util.ArrayDeque<>();
        Fixture() {
            when(actor.getUniqueId()).thenReturn(java.util.UUID.randomUUID());
            when(target.getUniqueId()).thenReturn(java.util.UUID.randomUUID());
            when(actor.hasPermission(anyString())).thenReturn(true);
            doAnswer(call -> { actorTasks.add(call.getArgument(1)); return null; }).when(scheduler).runEntity(eq(actor), any(), any());
            doAnswer(call -> { targetTasks.add(call.getArgument(1)); return null; }).when(scheduler).runEntity(eq(target), any(), any());
        }
    }
}
