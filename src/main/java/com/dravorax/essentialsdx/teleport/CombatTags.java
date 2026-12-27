package com.dravorax.essentialsdx.teleport;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/** Session-only PvP state: monotonic deadlines, lazy expiry, explicit quit/shutdown cleanup. */
final class CombatTags {
    private final ConcurrentHashMap<UUID, Long> deadlines = new ConcurrentHashMap<>();
    private final LongSupplier clock;

    CombatTags() { this(System::nanoTime); }
    CombatTags(LongSupplier clock) { this.clock = clock; }

    void tag(UUID player, int seconds) {
        deadlines.put(player, clock.getAsLong() + Duration.ofSeconds(Math.max(1, Math.min(3600, seconds))).toNanos());
    }

    long remainingSeconds(UUID player) {
        Long deadline = deadlines.get(player);
        if (deadline == null) return 0;
        long remaining = deadline - clock.getAsLong();
        if (remaining <= 0) {
            deadlines.remove(player, deadline);
            return 0;
        }
        return 1 + (remaining - 1) / 1_000_000_000L;
    }

    void remove(UUID player) { deadlines.remove(player); }
    void clear() { deadlines.clear(); }
}
