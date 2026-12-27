package com.dravorax.essentialsdx.api.service;

import com.dravorax.essentialsdx.api.model.StoredLocation;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import org.bukkit.entity.Player;

public interface TeleportService {
    CompletionStage<Boolean> request(Player player, StoredLocation destination, String reason);

    /** The built-in coordinator rechecks this guard on the entity thread before movement. */
    default CompletionStage<Boolean> request(final Player player, final StoredLocation destination,
                                            final String reason, final BooleanSupplier stillAllowed) {
        return stillAllowed.getAsBoolean() ? request(player, destination, reason)
                : CompletableFuture.completedFuture(false);
    }

    boolean cancel(Player player);

    int activeOperations();
}
