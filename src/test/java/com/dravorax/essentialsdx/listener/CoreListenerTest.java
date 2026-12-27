package com.dravorax.essentialsdx.listener;

import com.dravorax.essentialsdx.api.service.TpaService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.region.RegionProviderRegistry;
import com.dravorax.essentialsdx.teleport.TeleportCoordinator;
import com.dravorax.essentialsdx.user.UserStateService;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.damage.DamageSource;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class CoreListenerTest {
    final TeleportCoordinator teleports = mock(TeleportCoordinator.class);
    final PlatformScheduler scheduler = mock(PlatformScheduler.class);
    final CoreListener listener = new CoreListener(mock(JavaPlugin.class), teleports, mock(TpaService.class),
            mock(UserStateService.class), mock(RegionProviderRegistry.class), scheduler);

    @Test void smallSameBlockMovementIsForwardedToTheCentralPolicy() {
        var player = mock(Player.class);
        var world = mock(World.class);
        var to = new Location(world, .3, 70, .2);
        listener.onMove(new PlayerMoveEvent(player, new Location(world, .2, 70, .2), to));
        verify(teleports).onMove(player, to);
    }

    @Test void damageAttributionSchedulesTheAttackerWithoutReadingForeignPlayerState() {
        var victim = mock(Player.class);
        var attacker = mock(Player.class);
        var event = damage(victim, attacker);
        listener.onCombatDamage(event);
        verify(teleports).onCombat(victim);
        verify(teleports, never()).onCombat(attacker);
        verifyNoInteractions(attacker);
        ArgumentCaptor<Runnable> task = ArgumentCaptor.captor();
        verify(scheduler).runEntity(eq(attacker), task.capture(), any(Runnable.class));
        task.getValue().run();
        verify(teleports).onCombat(attacker);
    }

    @Test void cancelledZeroEnvironmentalAndSelfDamageDoNotTag() {
        var victim = mock(Player.class);
        var cancelled = damage(victim, mock(Player.class));
        when(cancelled.isCancelled()).thenReturn(true);
        var zero = damage(victim, mock(Player.class));
        when(zero.getFinalDamage()).thenReturn(0.0);
        listener.onCombatDamage(cancelled);
        listener.onCombatDamage(zero);
        listener.onCombatDamage(damage(victim, null));
        listener.onCombatDamage(damage(victim, victim));
        verifyNoInteractions(teleports, scheduler);
    }

    private EntityDamageEvent damage(Player victim, Player attacker) {
        var event = mock(EntityDamageEvent.class);
        var source = mock(DamageSource.class);
        when(event.getEntity()).thenReturn(victim);
        when(event.getFinalDamage()).thenReturn(2.0);
        when(event.getDamageSource()).thenReturn(source);
        when(source.getCausingEntity()).thenReturn(attacker);
        return event;
    }
}
