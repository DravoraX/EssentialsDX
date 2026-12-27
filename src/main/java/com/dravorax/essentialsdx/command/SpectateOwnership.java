package com.dravorax.essentialsdx.command;

import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.lang.reflect.Method;
import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;

/** The Paper entity ownership API has no equivalent in the compile-time Spigot API. */
final class SpectateOwnership {
    private volatile Method check;

    boolean owns(PlatformScheduler scheduler, Entity viewer, Entity target) {
        if (!scheduler.isFolia()) return Bukkit.isPrimaryThread();
        var server = Bukkit.getServer();
        if (server == null) return false;
        try {
            Method ownership = check;
            if (ownership == null) {
                ownership = server.getClass().getMethod("isOwnedByCurrentRegion", Entity.class);
                check = ownership;
            }
            return Boolean.TRUE.equals(ownership.invoke(server, viewer))
                    && Boolean.TRUE.equals(ownership.invoke(server, target));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return false;
        }
    }
}
