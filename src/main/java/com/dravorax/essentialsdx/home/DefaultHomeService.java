package com.dravorax.essentialsdx.home;

import com.dravorax.essentialsdx.api.model.StoredLocation;
import com.dravorax.essentialsdx.api.service.HomeService;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.region.RegionProviderRegistry;
import com.dravorax.essentialsdx.storage.LocationRepository;
import com.dravorax.essentialsdx.util.NamePolicy;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.bukkit.entity.Player;

public final class DefaultHomeService implements HomeService {
    private final LocationRepository repository;
    private final ConfigurationManager configurations;
    private final RegionProviderRegistry regions;

    public DefaultHomeService(final LocationRepository repository, final ConfigurationManager configurations,
                              final RegionProviderRegistry regions) {
        this.repository = repository;
        this.configurations = configurations;
        this.regions = regions;
    }

    @Override
    public Result set(final Player player, final String name) {
        throw new com.dravorax.essentialsdx.storage.StorageUnavailableException(
                "HomeService.set is unsafe on tick threads; use setAsync on the player owner and await its completion off-thread.");
    }

    @Override
    public boolean delete(final UUID owner, final String name) {
        return repository.removeHome(owner, name);
    }

    /** Capture Bukkit state on the entity thread; completion may run on a storage worker. */
    public java.util.concurrent.CompletableFuture<Result> setDurably(final Player player, final String name) {
        if (!NamePolicy.validDestinationName(name))
            return java.util.concurrent.CompletableFuture.completedFuture(Result.INVALID_NAME);
        if (configurations.file("modules/homes/config.yml").getStringList("disabled-worlds").stream()
                .anyMatch(world -> world.equalsIgnoreCase(player.getWorld().getName())))
            return java.util.concurrent.CompletableFuture.completedFuture(Result.DISABLED_WORLD);
        return repository.setHomeDurably(player.getUniqueId(), name,
                StoredLocation.from(player.getLocation(), regions.active().currentRegion(player), null), limit(player), false)
                .thenApply(change -> switch (change) {
                    case CREATED -> Result.CREATED;
                    case UPDATED -> Result.UPDATED;
                    case LIMIT_REACHED -> Result.LIMIT_REACHED;
                    case INVALID_NAME -> Result.INVALID_NAME;
                    default -> throw new IllegalStateException("Unexpected home save result: " + change);
                });
    }

    @Override public java.util.concurrent.CompletionStage<Result> setAsync(Player player, String name) {
        return setDurably(player, name);
    }

    @Override public java.util.concurrent.CompletionStage<Boolean> deleteAsync(UUID owner, String name) {
        var expected = repository.home(owner, name).orElse(null);
        if (expected == null) return java.util.concurrent.CompletableFuture.completedFuture(false);
        return repository.removeHomeDurably(owner, name, expected)
                .thenApply(result -> result == LocationRepository.HomeChange.REMOVED);
    }

    @Override
    public Optional<StoredLocation> find(final UUID owner, final String name) {
        return repository.home(owner, name);
    }

    @Override
    public Map<String, StoredLocation> list(final UUID owner) {
        return repository.homes(owner);
    }

    public int limit(final Player player) {
        if (player.hasPermission("essentialsdx.homes.unlimited")) {
            return Integer.MAX_VALUE;
        }
        final int maximum = Math.max(1, Math.min(100,
                configurations.file("config.yml").getInt("homes.maximum-configurable-limit", 100)));
        for (int candidate = maximum; candidate > 0; candidate--) {
            if (player.hasPermission("essentialsdx.homes.limit." + candidate)) {
                return candidate;
            }
        }
        return Math.max(0, Math.min(maximum,
                configurations.file("config.yml").getInt("homes.default-limit", 5)));
    }
}
