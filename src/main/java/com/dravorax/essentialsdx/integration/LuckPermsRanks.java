package com.dravorax.essentialsdx.integration;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.query.QueryOptions;

/** Loaded only when LuckPerms is present. Never blocks a region thread on a user lookup. */
public final class LuckPermsRanks {
    private LuckPermsRanks() { }

    public static CompletableFuture<Predicate<String>> load(final UUID playerId) {
        final var api = LuckPermsProvider.get();
        return api.getUserManager().loadUser(playerId).thenApply(user -> permission -> {
            // Non-contextual queries conservatively include protection from other worlds/servers.
            final var current = api.getUserManager().getUser(playerId);
            final var subject = current == null ? user : current;
            return subject.getCachedData().getPermissionData(QueryOptions.nonContextual())
                    .checkPermission(permission).asBoolean()
                    || subject.resolveInheritedNodes(QueryOptions.nonContextual()).stream()
                    .anyMatch(node -> node.getValue() && node.getKey().equals(permission) && !node.hasExpired());
        });
    }
}
