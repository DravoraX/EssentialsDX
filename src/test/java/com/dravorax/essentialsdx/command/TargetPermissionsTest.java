package com.dravorax.essentialsdx.command;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.util.UUID;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

class TargetPermissionsTest {
    @Test void eachTargetedCommandRequiresSeparateOthersGrant() {
        var sender = mock(Player.class);
        var other = mock(Player.class);
        when(sender.getUniqueId()).thenReturn(UUID.randomUUID());
        when(other.getUniqueId()).thenReturn(UUID.randomUUID());
        for (String command : java.util.List.of("heal", "feed", "fly", "god", "speed", "walkspeed", "flyspeed", "clearinventory",
                "gmc", "gms", "gma", "gmsp", "ping")) {
            String node = "essentialsdx.command." + command;
            when(sender.hasPermission(node)).thenReturn(true);
            assertTrue(TargetPermissions.allowed(sender, sender, command));
            assertFalse(TargetPermissions.allowed(sender, other, command));
            when(sender.hasPermission(node + ".others")).thenReturn(true);
            assertTrue(TargetPermissions.allowed(sender, other, command));
            when(sender.hasPermission(node)).thenReturn(false);
            assertFalse(TargetPermissions.allowed(sender, other, command), "others must not replace the base node");
        }
    }

    @Test void revocationIsCheckedAgainForDeferredActions() {
        var sender = mock(Player.class);
        var target = mock(Player.class);
        when(sender.getUniqueId()).thenReturn(UUID.randomUUID());
        when(target.getUniqueId()).thenReturn(UUID.randomUUID());
        when(sender.hasPermission("essentialsdx.command.fly")).thenReturn(true);
        when(sender.hasPermission("essentialsdx.command.fly.others")).thenReturn(true, false);
        assertTrue(TargetPermissions.allowed(sender, target, "fly"));
        assertFalse(TargetPermissions.allowed(sender, target, "fly"));
    }
}
