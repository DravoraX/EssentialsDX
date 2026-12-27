package com.dravorax.essentialsdx.antiabuse;

import java.util.ArrayDeque;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Bounded rolling-window limiter; each key stores at most {@code maximum} timestamps. */
public final class WindowRateLimiter {
    private final ConcurrentHashMap<UUID, ArrayDeque<Long>> windows = new ConcurrentHashMap<>();

    public boolean allow(final UUID key, final long nowMillis, final long windowMillis, final int maximum) {
        if (maximum <= 0 || windowMillis <= 0) {
            return true;
        }
        final ArrayDeque<Long> samples = windows.computeIfAbsent(key, ignored -> new ArrayDeque<>(maximum));
        synchronized (samples) {
            final long cutoff = nowMillis - windowMillis;
            while (!samples.isEmpty() && samples.peekFirst() <= cutoff) {
                samples.removeFirst();
            }
            if (samples.size() >= maximum) {
                return false;
            }
            samples.addLast(nowMillis);
            return true;
        }
    }

    public void remove(final UUID key) {
        windows.remove(key);
    }

    public int trackedKeys() {
        return windows.size();
    }
}
