package com.dravorax.essentialsdx.warp;

import com.dravorax.essentialsdx.api.model.StoredLocation;
import com.dravorax.essentialsdx.api.service.WarpService;
import com.dravorax.essentialsdx.region.RegionProviderRegistry;
import com.dravorax.essentialsdx.storage.LocationRepository;
import com.dravorax.essentialsdx.util.NamePolicy;
import java.util.Map;
import java.util.Optional;
import org.bukkit.entity.Player;

public final class DefaultWarpService implements WarpService {
    private final LocationRepository repository;
    private final RegionProviderRegistry regions;

    public DefaultWarpService(final LocationRepository repository, final RegionProviderRegistry regions) {
        this.repository = repository;
        this.regions = regions;
    }

    @Override
    public boolean set(final Player player, final String name) {
        throw new com.dravorax.essentialsdx.storage.StorageUnavailableException(
                "WarpService.set is unsafe on tick threads; use setAsync on the player owner and await its completion off-thread.");
    }

    @Override
    public boolean delete(final String name) {
        return repository.removeWarp(name);
    }

    @Override public java.util.concurrent.CompletionStage<Boolean> setAsync(Player player, String name) {
        if (!NamePolicy.validDestinationName(name)) return java.util.concurrent.CompletableFuture.completedFuture(false);
        return repository.setWarpDurably(name, StoredLocation.from(player.getLocation(), regions.active().currentRegion(player), null))
                .thenApply(change -> change == LocationRepository.DestinationChange.CREATED || change == LocationRepository.DestinationChange.UPDATED);
    }

    @Override public java.util.concurrent.CompletionStage<Boolean> deleteAsync(String name) {
        var expected = repository.warp(name).orElse(null);
        if (expected == null) return java.util.concurrent.CompletableFuture.completedFuture(false);
        return repository.removeWarpDurably(name, expected).thenApply(change -> change == LocationRepository.DestinationChange.REMOVED);
    }

    @Override
    public Optional<StoredLocation> find(final String name) {
        return repository.warp(name);
    }

    @Override
    public Map<String, StoredLocation> list() {
        return repository.warps();
    }
}

