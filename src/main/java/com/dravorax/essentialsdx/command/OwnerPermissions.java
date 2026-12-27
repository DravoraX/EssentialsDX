package com.dravorax.essentialsdx.command;

import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/** Permission providers may call Bukkit; never query a player's provider from a storage worker. */
final class OwnerPermissions {
    private OwnerPermissions() { }
    static CompletableFuture<Boolean> check(PlatformScheduler scheduler, CommandSender sender, String... permissions) {
        var result = new CompletableFuture<Boolean>();
        Runnable query = () -> {
            try {
                boolean online = !(sender instanceof Player player) || player.isOnline();
                result.complete(online && Arrays.stream(permissions).allMatch(sender::hasPermission));
            }
            catch (RuntimeException failure) { result.completeExceptionally(failure); }
        };
        if (sender instanceof Player player) scheduler.runEntity(player, query, () -> result.complete(false));
        else scheduler.runGlobal(query, () -> result.complete(false));
        return result;
    }
}
