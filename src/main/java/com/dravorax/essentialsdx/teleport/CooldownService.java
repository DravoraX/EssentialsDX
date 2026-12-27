package com.dravorax.essentialsdx.teleport;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

public final class CooldownService {
    private final ConcurrentHashMap<Key, Long> expiresAtNanos = new ConcurrentHashMap<>();
    private final LongSupplier ticker;
    private final AtomicLong nextSweep;

    public CooldownService() {
        this(System::nanoTime);
    }

    CooldownService(final LongSupplier ticker) {
        this.ticker = ticker;
        this.nextSweep = new AtomicLong(ticker.getAsLong());
    }

    public Duration remaining(final UUID player, final String category) {
        final Key key = new Key(player, category);
        final Long expiry = expiresAtNanos.get(key);
        if (expiry == null) return Duration.ZERO;
        final long remaining = expiry - ticker.getAsLong();
        if (remaining <= 0L) {
            expiresAtNanos.remove(key, expiry);
            return Duration.ZERO;
        }
        return Duration.ofNanos(remaining);
    }

    public void start(final UUID player, final String category, final Duration duration) {
        // Amortized expiry cleanup: historical UUIDs cannot accumulate across new users,
        // while a busy server scans at most once per minute, not on every request.
        final long now = ticker.getAsLong();
        final long due = nextSweep.get();
        if (now - due >= 0L && nextSweep.compareAndSet(due, now + 60_000_000_000L)) purge(now);
        if (duration.isNegative() || duration.isZero()) {
            expiresAtNanos.remove(new Key(player, category));
            return;
        }
        expiresAtNanos.put(new Key(player, category), now + duration.toNanos());
    }

    public int size() {
        final long now = ticker.getAsLong();
        purge(now);
        return expiresAtNanos.size();
    }

    private void purge(final long now) {
        expiresAtNanos.entrySet().removeIf(entry -> entry.getValue() - now <= 0L);
    }

    private record Key(UUID player, String category) { }
}
