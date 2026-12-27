package com.dravorax.essentialsdx.storage;

import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.dravorax.essentialsdx.api.model.StoredLocation;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.nio.file.Path;
import java.util.UUID;
import org.bukkit.plugin.java.JavaPlugin;

/** Disposable child JVM: deliberately bypasses close(), shutdown hooks and pending saves. */
public final class HomeCrashProbe {
    public static void main(String[] args) {
        var plugin = mock(JavaPlugin.class); var scheduler = mock(PlatformScheduler.class);
        when(plugin.getDataFolder()).thenReturn(Path.of(args[0]).toFile());
        when(plugin.getLogger()).thenReturn(java.util.logging.Logger.getLogger("HomeCrashProbe"));
        doAnswer(call -> { call.<Runnable>getArgument(0).run(); return null; }).when(scheduler).runAsync(any(), any());
        var repository = new LocationRepository(plugin, scheduler, "locations.yml"); repository.load();
        var owner = UUID.fromString(args[1]);
        var first = new StoredLocation("world", 10, 80, 20, 0, 0, null, null);
        if (repository.setHomeDurably(owner, "base", first, 5, true).join() != LocationRepository.HomeChange.CREATED)
            throw new AssertionError("No acknowledged write");
        if (repository.setWarpDurably("market", first).join() != LocationRepository.DestinationChange.CREATED
                || repository.setSpawnDurably(first, false).join() != LocationRepository.DestinationChange.CREATED
                || repository.setSpawnDurably(first, true).join() != LocationRepository.DestinationChange.CREATED)
            throw new AssertionError("No acknowledged destination writes");
        if (args[2].equals("pending")) {
            doNothing().when(scheduler).runAsync(any(), any());
            var pending = repository.removeHomeDurably(owner, "base", first);
            if (pending.isDone()) throw new AssertionError("Pending deletion unexpectedly acknowledged");
        }
        if (args[2].equals("pending-warp") || args[2].equals("pending-spawn")) {
            doNothing().when(scheduler).runAsync(any(), any());
            var pending = args[2].equals("pending-warp") ? repository.removeWarpDurably("market", first)
                    : repository.setSpawnDurably(new StoredLocation("world", 99, 80, 20, 0, 0, null, null), false);
            if (pending.isDone()) throw new AssertionError("Pending destination unexpectedly acknowledged");
        }
        Runtime.getRuntime().halt(0);
    }
}
