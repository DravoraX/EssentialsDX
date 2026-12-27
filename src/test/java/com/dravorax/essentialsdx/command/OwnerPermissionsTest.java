package com.dravorax.essentialsdx.command;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import org.bukkit.entity.Player;
import org.bukkit.command.ConsoleCommandSender;
import org.junit.jupiter.api.Test;

class OwnerPermissionsTest {
    @Test void permissionProviderOnlyRunsInsideOwningCallbackAndObservesRevocation() {
        var scheduler = mock(PlatformScheduler.class); var player = mock(Player.class);
        var query = new java.util.concurrent.atomic.AtomicReference<Runnable>();
        doAnswer(call -> { query.set(call.getArgument(1)); return null; }).when(scheduler).runEntity(eq(player), any(), any());
        when(player.isOnline()).thenReturn(true); when(player.hasPermission("admin")).thenReturn(true);
        var result = OwnerPermissions.check(scheduler, player, "admin");
        verify(player, never()).hasPermission(anyString()); assertFalse(result.isDone());
        when(player.hasPermission("admin")).thenReturn(false); query.get().run(); assertFalse(result.join());
    }
    @Test void retiredPlayerFailsClosedWithoutPermissionProviderCalls() {
        var scheduler = mock(PlatformScheduler.class); var player = mock(Player.class);
        doAnswer(call -> { call.<Runnable>getArgument(2).run(); return null; }).when(scheduler).runEntity(eq(player), any(), any());
        assertFalse(OwnerPermissions.check(scheduler, player, "admin").join()); verifyNoInteractions(player);
    }
    @Test void consoleUsesGlobalScheduler() {
        var scheduler = mock(PlatformScheduler.class); var console = mock(ConsoleCommandSender.class);
        when(console.hasPermission("admin")).thenReturn(true);
        doAnswer(call -> { call.<Runnable>getArgument(0).run(); return null; }).when(scheduler).runGlobal(any(), any());
        assertTrue(OwnerPermissions.check(scheduler, console, "admin").join()); verify(scheduler).runGlobal(any(), any());
    }
}
