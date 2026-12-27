package com.dravorax.essentialsdx.setup;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.node.Node;

/** Optional LuckPerms bridge. Creates groups only, never assigns a player or edits an existing group. */
public final class PermissionTemplates {
    private PermissionTemplates() { }
    public static void validate(final String group, final List<String> nodes) {
        if (!group.matches("edx-[a-z0-9_-]{1,24}") || nodes.isEmpty() || nodes.size() > 100
                || nodes.stream().anyMatch(node -> !node.matches("essentialsdx\\.[a-z0-9_.-]+")))
            throw new IllegalArgumentException("Template needs an edx- group and 1-100 exact EssentialsDX nodes.");
    }
    public static CompletableFuture<Void> create(final String group, final List<String> nodes,
                                                  final java.util.function.Supplier<CompletableFuture<Boolean>> authorized) {
        validate(group, nodes);
        final var api = LuckPermsProvider.get();
        return api.getGroupManager().loadGroup(group).thenCompose(existing -> authorized.get().thenCompose(allowed -> {
            if (!allowed) return CompletableFuture.failedFuture(new IllegalStateException("Setup permission changed."));
            if (existing.isPresent()) return CompletableFuture.failedFuture(
                    new IllegalStateException("Group already exists; nothing changed: " + group));
            return api.getGroupManager().createAndLoadGroup(group).thenCompose(created -> authorized.get().thenCompose(stillAllowed -> {
                synchronized (created) {
                    if (!stillAllowed) return CompletableFuture.failedFuture(new IllegalStateException("Setup permission changed."));
                    if (!created.getNodes().isEmpty()) return CompletableFuture.failedFuture(
                            new IllegalStateException("Group changed concurrently; nothing overwritten."));
                    nodes.forEach(permission -> created.data().add(Node.builder(permission).build()));
                }
                return api.getGroupManager().saveGroup(created);
            }));
        }));
    }
}
