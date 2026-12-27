package com.dravorax.essentialsdx.antiabuse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class WindowRateLimiterTest {
    @Test
    void boundsEventsAndExpiresTheWindow() {
        final WindowRateLimiter limiter = new WindowRateLimiter();
        final UUID player = UUID.randomUUID();
        assertTrue(limiter.allow(player, 1_000L, 5_000L, 2));
        assertTrue(limiter.allow(player, 2_000L, 5_000L, 2));
        assertFalse(limiter.allow(player, 3_000L, 5_000L, 2));
        assertTrue(limiter.allow(player, 7_001L, 5_000L, 2));
        assertEquals(1, limiter.trackedKeys());
        limiter.remove(player);
        assertEquals(0, limiter.trackedKeys());
    }
}
