package com.dravorax.essentialsdx.migration;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.storage.LocationRepository;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;

class EssentialsXMigrationServiceTest {
    @Test void rejectedWorkerCompletesFutureAndReleasesMigrationGate() {
        final PlatformScheduler scheduler = mock(PlatformScheduler.class);
        final JavaPlugin plugin = mock(JavaPlugin.class);
        final LocationRepository repository = mock(LocationRepository.class);
        doAnswer(call -> { call.<Runnable>getArgument(1).run(); return null; })
                .when(scheduler).runAsync(any(), any());
        final EssentialsXMigrationService migration = new EssentialsXMigrationService(
                plugin, scheduler, repository, "data/locations.yml");
        final var first = migration.run(true).toCompletableFuture();
        assertTrue(first.isDone());
        assertFalse(first.join().applied());
        assertTrue(first.join().error().contains("did not start"));
        final var second = migration.run(false).toCompletableFuture();
        assertTrue(second.isDone());
        assertFalse(second.join().busy());
        verifyNoInteractions(plugin, repository);
    }
}
