package com.dravorax.essentialsdx.regional;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.entity.Player;

final class RegionalNetworkVanish {
    static final String ENABLED = "features.network-vanish";
    static final String PROXIES = "features.network-vanish-proxies";
    private static final int REVEAL_ATTEMPTS = 20;

    private final RegionalVanishStore store;
    private final RegionalPreferences ownership;
    private final PlayerWriteQueue writes;
    private final PlatformScheduler scheduler;
    private final MessageService messages;
    private final Set<String> proxies;
    private final Set<UUID> pending = ConcurrentHashMap.newKeySet();

    RegionalNetworkVanish(RegionalVanishStore store, RegionalPreferences ownership, PlayerWriteQueue writes,
                          PlatformScheduler scheduler, MessageService messages, List<String> proxies) {
        this.store = store;
        this.ownership = ownership;
        this.writes = writes;
        this.scheduler = scheduler;
        this.messages = messages;
        this.proxies = Set.copyOf(new HashSet<>(proxies));
        if (proxies.isEmpty() || proxies.size() > 32 || this.proxies.size() != proxies.size()
                || proxies.stream().anyMatch(id -> !id.matches("[a-z][a-z0-9._-]{0,63}"))) {
            throw new IllegalArgumentException("Network vanish requires 1–32 unique proxy IDs");
        }
    }

    /** Do not report success or reveal the player before the durable change has committed. */
    void change(Player player, boolean hidden, Runnable begin, Runnable complete) {
        UUID id = player.getUniqueId();
        var lease = ownership.authority(id);
        if (lease.isEmpty()) {
            messages.sendRaw(player, "<orange>Your worker session is still loading.</orange>");
            return;
        }
        if (!pending.add(id)) {
            messages.sendRaw(player, "<muted>A vanish change is already being saved.</muted>");
            return;
        }
        try {
            begin.run();
        } catch (RuntimeException failure) {
            pending.remove(id);
            throw failure;
        }
        var mutation = new Mutation(id, player, lease.orElseThrow(), complete);
        writes.submit(id, () -> store.set(id, hidden, mutation.lease(), () -> ownership.authority(id).equals(lease)))
                .whenComplete((revision, failure) -> scheduler.runEntity(player, () -> {
            if (failure != null || hidden || !current(mutation)) finish(mutation, failure == null);
            else awaitReveal(mutation, revision, REVEAL_ATTEMPTS);
        }, () -> pending.remove(id)));
    }

    private record Mutation(UUID id, Player player, FencedPlayerWrite lease, Runnable complete) { }

    private void awaitReveal(Mutation mutation, long revision, int remaining) {
        writes.submit(mutation.id(), () -> store.proxiesApplied(revision, proxies))
                .whenComplete((ready, failure) -> scheduler.runEntity(mutation.player(), () -> {
                    if (Boolean.TRUE.equals(ready)) finish(mutation, true);
                    else if (remaining == 1 || !current(mutation)) finish(mutation, false);
                    else scheduler.runLaterEntity(mutation.player(),
                            () -> awaitReveal(mutation, revision, remaining - 1),
                            () -> pending.remove(mutation.id()), 10L);
                }, () -> pending.remove(mutation.id())));
    }

    private boolean current(Mutation mutation) {
        return mutation.player().isOnline()
                && ownership.authority(mutation.id()).filter(mutation.lease()::equals).isPresent();
    }

    private void finish(Mutation mutation, boolean complete) {
        try {
            if (!current(mutation)) return;
            if (complete) mutation.complete().run();
            else messages.sendRaw(mutation.player(), "<orange>Could not verify your network vanish change.</orange> "
                    + "<muted>Use /vanish on or /vanish off to retry.</muted>");
        } finally {
            pending.remove(mutation.id());
        }
    }

    void requireReady(UUID player, boolean nativeHidden) {
        if (pending.contains(player) || !store.readyToTransfer(player, proxies, nativeHidden)) {
            throw new RegionalContributor.TransferRestricted("Network vanish is still syncing. Wait before switching workers.");
        }
    }
}
