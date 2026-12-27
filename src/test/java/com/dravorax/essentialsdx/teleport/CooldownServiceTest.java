package com.dravorax.essentialsdx.teleport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class CooldownServiceTest {
    @Test
    void expiresAgainstMonotonicTicker() {
        final AtomicLong time = new AtomicLong(1_000L);
        final CooldownService cooldowns = new CooldownService(time::get);
        final UUID player = UUID.randomUUID();

        cooldowns.start(player, "rtp", Duration.ofNanos(500));
        assertEquals(Duration.ofNanos(500), cooldowns.remaining(player, "rtp"));
        time.addAndGet(499);
        assertEquals(Duration.ofNanos(1), cooldowns.remaining(player, "rtp"));
        time.incrementAndGet();
        assertTrue(cooldowns.remaining(player, "rtp").isZero());
        assertEquals(0, cooldowns.size());
    }

    @Test
    void categoriesDoNotInterfere() {
        final AtomicLong time = new AtomicLong();
        final CooldownService cooldowns = new CooldownService(time::get);
        final UUID player = UUID.randomUUID();
        cooldowns.start(player, "rtp", Duration.ofSeconds(2));
        assertTrue(cooldowns.remaining(player, "home").isZero());
        assertEquals(Duration.ofSeconds(2), cooldowns.remaining(player, "rtp"));
    }

    @Test
    void negativeTickerOriginAndSignedWrapRemainCorrect() {
        final AtomicLong time = new AtomicLong(-100L);
        final CooldownService cooldowns = new CooldownService(time::get);
        final UUID player = UUID.randomUUID();
        cooldowns.start(player, "rtp", Duration.ofNanos(50));
        assertEquals(Duration.ofNanos(50), cooldowns.remaining(player, "rtp"));
        time.set(-50L);
        assertTrue(cooldowns.remaining(player, "rtp").isZero());
        time.set(Long.MAX_VALUE - 10L);
        cooldowns.start(player, "rtp", Duration.ofNanos(20));
        time.addAndGet(15L);
        assertEquals(Duration.ofNanos(5), cooldowns.remaining(player, "rtp"));
        time.addAndGet(5L);
        assertEquals(0, cooldowns.size());
    }

    @Test
    void newRequestsAmortizeCleanupOfHistoricalPlayers() {
        final AtomicLong time = new AtomicLong(-1_000L);
        final CooldownService cooldowns = new CooldownService(time::get);
        for (int i = 0; i < 100; i++) cooldowns.start(UUID.randomUUID(), "rtp", Duration.ofSeconds(1));
        time.addAndGet(Duration.ofMinutes(1).toNanos());
        final UUID current = UUID.randomUUID();
        cooldowns.start(current, "rtp", Duration.ofSeconds(1));
        assertEquals(1, cooldowns.size());
        cooldowns.start(current, "rtp", Duration.ZERO);
        assertEquals(0, cooldowns.size());
    }
}
