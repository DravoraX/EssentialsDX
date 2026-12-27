package com.dravorax.essentialsdx.command;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/** Canonical labels, never user-supplied aliases, determine capability checks. */
public final class TargetPermissions {
    private TargetPermissions() { }

    public static boolean allowed(final CommandSender sender, final Player target, final String command) {
        final String permission = "essentialsdx.command." + command;
        return sender.hasPermission(permission)
                && (sender instanceof Player player && player.getUniqueId().equals(target.getUniqueId())
                    || sender.hasPermission(permission + ".others"));
    }
}
