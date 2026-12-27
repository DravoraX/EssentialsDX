package com.dravorax.essentialsdx.region;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.dravorax.essentialsdx.api.model.StoredLocation;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

class RegionProviderRegistryTest {
    @Test
    void standaloneModeRejectsExternalProviders() {
        final RegionProviderRegistry registry = new RegionProviderRegistry(false);
        final RegionProvider provider = provider("network", true);

        assertFalse(registry.register(provider));
        assertEquals("standalone", registry.active().id());
    }

    @Test
    void usesStandaloneUntilOneAvailableProviderRegisters() {
        final RegionProviderRegistry registry = new RegionProviderRegistry();
        assertEquals("standalone", registry.active().id());
        final RegionProvider provider = provider("network", true);
        assertTrue(registry.register(provider));
        assertEquals("network", registry.active().id());
        assertFalse(registry.register(provider("second", true)));
        assertTrue(registry.unregister(provider));
        assertEquals("standalone", registry.active().id());
    }

    @Test
    void rejectsUnavailableProvider() {
        final RegionProviderRegistry registry = new RegionProviderRegistry();
        assertFalse(registry.register(provider("offline", false)));
    }

    private static RegionProvider provider(final String id, final boolean available) {
        return new RegionProvider() {
            @Override public String id() { return id; }
            @Override public boolean available() { return available; }
            @Override public String currentRegion(final Player player) { return "eu"; }
            @Override public Set<String> availableRegions() { return Set.of("eu"); }
            @Override public boolean isLocal(final StoredLocation destination) { return true; }
            @Override public CompletionStage<Boolean> prepareTransfer(final Player player,
                                                                        final StoredLocation destination) {
                return CompletableFuture.completedFuture(true);
            }
        };
    }
}
