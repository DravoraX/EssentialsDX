package com.dravorax.essentialsdx.api.service;

import com.dravorax.essentialsdx.api.model.StoredLocation;
import java.util.Map;
import java.util.Optional;
import org.bukkit.entity.Player;

public interface WarpService {
    /** Deprecated: the built-in provider rejects this Player setter. Use setAsync on the owner thread. */
    @Deprecated
    boolean set(Player player, String name);

    /** Deprecated worker-only primitive; use deleteAsync on server tick threads. */
    @Deprecated
    boolean delete(String name);

    default java.util.concurrent.CompletionStage<Boolean> setAsync(Player player, String name) {
        return java.util.concurrent.CompletableFuture.failedFuture(new UnsupportedOperationException("Async warp API unavailable"));
    }

    default java.util.concurrent.CompletionStage<Boolean> deleteAsync(String name) {
        return java.util.concurrent.CompletableFuture.failedFuture(new UnsupportedOperationException("Async warp API unavailable"));
    }

    Optional<StoredLocation> find(String name);

    Map<String, StoredLocation> list();
}

