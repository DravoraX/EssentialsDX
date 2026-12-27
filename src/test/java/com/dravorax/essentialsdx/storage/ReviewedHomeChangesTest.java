package com.dravorax.essentialsdx.storage;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.dravorax.essentialsdx.api.model.StoredLocation;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.nio.file.Path;
import java.util.UUID;
import java.util.logging.Logger;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ReviewedHomeChangesTest {
    @TempDir Path temporary;
    private LocationRepository repository() {
        var plugin = mock(JavaPlugin.class);
        when(plugin.getDataFolder()).thenReturn(temporary.toFile());
        when(plugin.getLogger()).thenReturn(Logger.getLogger("ReviewedHomeChangesTest"));
        var repository = new LocationRepository(plugin, mock(PlatformScheduler.class), "locations.yml");
        repository.load(); return repository;
    }
    private StoredLocation point(double x) { return new StoredLocation("world", x, 64.5, 10.5, 90, 0, "local", null); }
    @Test void renamePreservesLocationAndPersistsWithoutTouchingOtherOwners() {
        UUID owner = UUID.randomUUID(), other = UUID.randomUUID();
        try (var data = repository()) {
            data.putHome(owner, "old", point(1)); data.putHome(other, "old", point(2));
            assertTrue(data.renameHome(owner, "OLD", "New", point(1)));
            assertTrue(data.home(owner, "old").isEmpty());
            assertEquals(point(1), data.home(owner, "new").orElseThrow());
            assertEquals(point(2), data.home(other, "old").orElseThrow());
        }
        try (var reopened = repository()) { assertEquals(point(1), reopened.home(owner, "new").orElseThrow()); }
    }
    @Test void duplicateNamesAndStaleConfirmationCannotDestroyData() {
        UUID owner = UUID.randomUUID();
        try (var data = repository()) {
            data.putHome(owner, "a", point(1)); data.putHome(owner, "b", point(2));
            assertFalse(data.renameHome(owner, "a", "B", point(1)));
            assertFalse(data.renameHome(owner, "a", "../invalid", point(1)));
            data.putHome(owner, "a", point(3));
            assertFalse(data.renameHome(owner, "a", "c", point(1)));
            assertFalse(data.removeReviewedHome(owner, "a", point(1)));
            assertEquals(2, data.homes(owner).size());
            assertEquals(point(3), data.home(owner, "a").orElseThrow());
        }
    }
    @Test void creationAndDeletionAreSingleUseAndRespectLimit() {
        UUID owner = UUID.randomUUID();
        try (var data = repository()) {
            assertTrue(data.createReviewedHome(owner, "a", point(1), 1));
            assertFalse(data.createReviewedHome(owner, "a", point(2), 2));
            assertFalse(data.createReviewedHome(owner, "b", point(2), 1));
            assertTrue(data.removeReviewedHome(owner, "a", point(1)));
            assertFalse(data.removeReviewedHome(owner, "a", point(1)));
            assertTrue(data.homes(owner).isEmpty());
        }
    }
}
