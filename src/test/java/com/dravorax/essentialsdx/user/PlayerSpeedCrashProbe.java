package com.dravorax.essentialsdx.user;

import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.nio.file.Path;
import java.util.UUID;

/** Test-only abrupt exit, after commit acknowledgement and without normal close. */
public final class PlayerSpeedCrashProbe {
    public static void main(String[] args) throws Exception {
        var scheduler = mock(PlatformScheduler.class);
        doAnswer(call -> { call.<Runnable>getArgument(0).run(); return null; }).when(scheduler).runAsync(any(), any());
        var store = new PlayerSpeedRepository(Path.of(args[0]), scheduler);
        UUID id = UUID.fromString(args[1]);
        store.change(id, PlayerSpeedRepository.Mode.WALK, 4).join();
        store.change(id, PlayerSpeedRepository.Mode.FLY, 3).join();
        if (args[2].equals("RESET")) store.change(id, PlayerSpeedRepository.Mode.WALK, null).join();
        Runtime.getRuntime().halt(0);
    }
}
