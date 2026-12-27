package com.dravorax.essentialsdx.command;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;

/** No waiting queue: one storage-admin worker per actor and a fixed server-wide budget. */
final class StorageActionAdmission {
    static final int LIMIT = 16;
    private final Semaphore capacity = new Semaphore(LIMIT);
    private final ConcurrentHashMap<UUID, Lease> actors = new ConcurrentHashMap<>();

    Lease tryAcquire(UUID actor) {
        java.util.Objects.requireNonNull(actor);
        if (!capacity.tryAcquire()) return null;
        var lease = new Lease(actor);
        if (actors.putIfAbsent(actor, lease) != null) { capacity.release(); return null; }
        return lease;
    }

    int active() { return actors.size(); }

    final class Lease implements AutoCloseable {
        private final UUID actor;
        private final AtomicBoolean closed = new AtomicBoolean();
        private Lease(UUID actor) { this.actor = actor; }
        @Override public void close() {
            if (closed.compareAndSet(false, true) && actors.remove(actor, this)) capacity.release();
        }
    }
}
