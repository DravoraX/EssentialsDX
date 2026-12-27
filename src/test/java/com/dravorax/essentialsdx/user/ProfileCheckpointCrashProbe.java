package com.dravorax.essentialsdx.user;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.bukkit.plugin.java.JavaPlugin;

/** Test-only abrupt exit; no crash hooks are added to production code. */
public final class ProfileCheckpointCrashProbe {
    public static void main(String[] args) {
        var plugin = mock(JavaPlugin.class);
        when(plugin.getDataFolder()).thenReturn(Path.of(args[0]).toFile());
        when(plugin.getLogger()).thenReturn(java.util.logging.Logger.getAnonymousLogger());
        var scheduler = mock(PlatformScheduler.class);
        var tick = new AtomicReference<Runnable>();
        doAnswer(call -> { call.<Runnable>getArgument(0).run(); return null; })
                .when(scheduler).runAsync(any(), any());
        when(scheduler.runGlobalAtFixedRate(any(), anyLong(), anyLong(), any()))
                .thenAnswer(call -> { tick.set(call.getArgument(0)); return (Runnable) () -> {}; });
        var clock = new AtomicLong(1000);
        var repo = new PlayerProfileRepository(plugin, scheduler, "profiles.yml", clock::get);
        repo.load(); repo.startCheckpoints(60);
        UUID id = UUID.fromString(args[1]); repo.join(id, "CrashPlayer", 1000);
        clock.set(5000); tick.get().run();
        if (args[2].equals("QUIT")) { clock.set(6000); repo.quit(id, "CrashPlayer", 6000); }
        Runtime.getRuntime().halt(0);
    }
}
