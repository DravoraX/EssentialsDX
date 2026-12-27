package com.dravorax.essentialsdx.region;

import com.dravorax.essentialsdx.api.model.StoredLocation;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import org.bukkit.entity.Player;

public final class StandaloneRegionProvider implements RegionProvider {
    @Override
    public String id() {
        return "standalone";
    }

    @Override
    public boolean available() {
        return true;
    }

    @Override
    public String currentRegion(final Player player) {
        return "local";
    }

    @Override
    public Set<String> availableRegions() {
        return Set.of("local");
    }

    @Override
    public boolean isLocal(final StoredLocation destination) {
        return destination.region() == null || destination.region().equalsIgnoreCase("local");
    }

    @Override
    public CompletionStage<Boolean> prepareTransfer(final Player player, final StoredLocation destination) {
        return CompletableFuture.completedFuture(isLocal(destination));
    }
}

