package com.dravorax.essentialsdx.regional;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravorax.essentialsdx.moderation.ModerationDeniedException;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import org.bukkit.entity.Player;

/** Serializes admitted changes ahead of a player's handoff on the same FIFO stripe. */
final class RegionalMaintenanceBackend implements RegionalMaintenanceCommands.Backend {
    private static final UUID CONSOLE = new UUID(0, 0);
    private final RegionalMaintenanceStore store;
    private final RegionalPreferences authority;
    private final PlayerWriteQueue writes;
    private final Function<UUID, Object> session;
    private final Consumer<Player> activate;

    RegionalMaintenanceBackend(RegionalLedger ledger, RegionalPreferences authority, PlayerWriteQueue writes,
                               Function<UUID, Object> session, Consumer<Player> activate) {
        store = new RegionalMaintenanceStore(ledger);
        this.authority = authority;
        this.writes = writes;
        this.session = session;
        this.activate = activate;
    }

    @Override public void activate(Player player) { activate.accept(player); }
    @Override public Object session(UUID id) { return session.apply(id); }
    @Override public boolean owns(UUID id) { return authority.authority(id).isPresent(); }

    @Override public CompletableFuture<RegionalMaintenanceStore.State> status(RegionalMaintenanceCommands.Actor actor,
                                                                             BooleanSupplier current) {
        return submit(actor, current, ignored -> store.status());
    }

    @Override public CompletableFuture<RegionalMaintenanceStore.Allowlist> list(RegionalMaintenanceCommands.Actor actor,
                                                                                BooleanSupplier current) {
        return submit(actor, current, ignored -> store.list());
    }

    @Override
    public CompletableFuture<RegionalMaintenanceStore.Change> setMode(RegionalMaintenanceCommands.Actor actor,
            UUID operationId, boolean active, String reason, boolean configuredSelfAllowed, BooleanSupplier current) {
        return submit(actor, current, bound -> store.setMode(operationId, bound, active, reason, configuredSelfAllowed, current));
    }

    @Override
    public CompletableFuture<RegionalMaintenanceStore.Change> editAllowlist(RegionalMaintenanceCommands.Actor actor,
            UUID operationId, String nameOrUuid, boolean allowed, BooleanSupplier current) {
        return submit(actor, current, bound -> store.editAllowlist(operationId, bound, nameOrUuid, allowed, current));
    }

    private <T> CompletableFuture<T> submit(RegionalMaintenanceCommands.Actor actor, BooleanSupplier current,
                                            Function<RegionalMaintenanceStore.Actor, T> work) {
        boolean console = actor.id().equals(CONSOLE);
        FencedPlayerWrite lease = console ? null : authority.authority(actor.id()).orElse(null);
        if (!current.getAsBoolean() || !console && lease == null) return CompletableFuture.failedFuture(stale());
        var bound = new RegionalMaintenanceStore.Actor(actor.id(), actor.name(), actor.ign(), lease);
        return writes.submit(actor.id(), () -> {
            if (!current.getAsBoolean() || !console && authority.authority(actor.id()).filter(lease::equals).isEmpty()) throw stale();
            return work.apply(bound);
        });
    }

    private static ModerationDeniedException stale() {
        return new ModerationDeniedException("Your worker session changed. Run the maintenance command again.");
    }
}

