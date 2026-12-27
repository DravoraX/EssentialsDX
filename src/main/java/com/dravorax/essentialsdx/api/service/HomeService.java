package com.dravorax.essentialsdx.api.service;

import com.dravorax.essentialsdx.api.model.StoredLocation;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.bukkit.entity.Player;

public interface HomeService {
    /** Deprecated: the built-in provider rejects this Player setter. Use setAsync on the owner thread. */
    @Deprecated
    Result set(Player player, String name);

    /** Deprecated worker-only primitive; use deleteAsync on server tick threads. */
    @Deprecated
    boolean delete(UUID owner, String name);

    /** Capture Player state on its owner; completion signifies durable commit, never block/join on a tick. */
    default java.util.concurrent.CompletionStage<Result> setAsync(Player player, String name) {
        return java.util.concurrent.CompletableFuture.failedFuture(new UnsupportedOperationException("Async home API unavailable"));
    }

    default java.util.concurrent.CompletionStage<Boolean> deleteAsync(UUID owner, String name) {
        return java.util.concurrent.CompletableFuture.failedFuture(new UnsupportedOperationException("Async home API unavailable"));
    }

    Optional<StoredLocation> find(UUID owner, String name);

    Map<String, StoredLocation> list(UUID owner);

    enum Result {
        CREATED,
        UPDATED,
        INVALID_NAME,
        DISABLED_WORLD,
        LIMIT_REACHED
    }
}

