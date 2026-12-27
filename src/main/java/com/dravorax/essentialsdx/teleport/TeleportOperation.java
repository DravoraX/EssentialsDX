package com.dravorax.essentialsdx.teleport;

import com.dravorax.essentialsdx.api.model.StoredLocation;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import org.bukkit.Location;

public final class TeleportOperation {
    private final UUID id = UUID.randomUUID();
    private final UUID playerId;
    private final StoredLocation origin;
    private final StoredLocation destination;
    private final String reason;
    private final AtomicReference<TeleportState> state = new AtomicReference<>(TeleportState.COUNTDOWN);
    private final CompletableFuture<Boolean> completion = new CompletableFuture<>();
    private final BooleanSupplier stillAllowed;

    public TeleportOperation(final UUID playerId, final StoredLocation origin,
                             final StoredLocation destination, final String reason) {
        this(playerId, origin, destination, reason, () -> true);
    }

    public TeleportOperation(final UUID playerId, final StoredLocation origin,
                             final StoredLocation destination, final String reason,
                             final BooleanSupplier stillAllowed) {
        this.playerId = playerId;
        this.origin = origin;
        this.destination = destination;
        this.reason = reason;
        this.stillAllowed = java.util.Objects.requireNonNull(stillAllowed, "stillAllowed");
    }

    public UUID id() { return id; }

    public UUID playerId() { return playerId; }

    public StoredLocation origin() { return origin; }

    public StoredLocation destination() { return destination; }

    public String reason() { return reason; }

    public TeleportState state() { return state.get(); }

    public CompletableFuture<Boolean> completion() { return completion; }

    public boolean transition(final TeleportState expected, final TeleportState next) {
        if (terminal(expected) || terminal(next)) return false;
        return state.compareAndSet(expected, next);
    }

    public boolean stillAllowed() { return stillAllowed.getAsBoolean(); }

    /**
     * Rotation never cancels a countdown. Position changes do once they exceed the configured
     * tolerances; this prevents packet-scale floating-point jitter but does not let a player
     * walk around inside the origin block. A missing/different world is always movement.
     */
    public boolean moved(final Location current, final double horizontalEpsilon, final double verticalEpsilon) {
        return movedFrom(origin, current, horizontalEpsilon, verticalEpsilon);
    }

    static boolean movedFrom(final StoredLocation origin, final Location current,
                             final double horizontalEpsilon, final double verticalEpsilon) {
        if (current == null || current.getWorld() == null || !current.getWorld().getName().equals(origin.world())) {
            return true;
        }
        if (!Double.isFinite(current.getX()) || !Double.isFinite(current.getY()) || !Double.isFinite(current.getZ())
                || !Double.isFinite(horizontalEpsilon) || !Double.isFinite(verticalEpsilon)) return true;
        final double horizontal = Math.max(0.0, horizontalEpsilon);
        final double vertical = Math.max(0.0, verticalEpsilon);
        final double dx = current.getX() - origin.x();
        final double dz = current.getZ() - origin.z();
        return dx * dx + dz * dz > horizontal * horizontal
                || Math.abs(current.getY() - origin.y()) > vertical;
    }

    public boolean cancel() {
        while (true) {
            final TeleportState current = state.get();
            // Once native teleport/handoff has started it cannot be undone safely.
            if (terminal(current) || current == TeleportState.TELEPORTING) {
                return false;
            }
            if (state.compareAndSet(current, TeleportState.CANCELLED)) {
                completion.complete(false);
                return true;
            }
        }
    }

    public boolean finish(final boolean success) {
        while (true) {
            final TeleportState current = state.get();
            if (terminal(current)) return false;
            if (state.compareAndSet(current, success ? TeleportState.COMPLETED : TeleportState.FAILED)) {
                completion.complete(success);
                return true;
            }
        }
    }

    /** Plugin shutdown abandons the callback; it does not claim to undo native movement. */
    public void shutdown() {
        finish(false);
    }

    private static boolean terminal(final TeleportState state) {
        return state == TeleportState.COMPLETED || state == TeleportState.CANCELLED || state == TeleportState.FAILED;
    }
}
