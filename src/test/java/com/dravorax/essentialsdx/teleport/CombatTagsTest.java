package com.dravorax.essentialsdx.teleport;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CombatTagsTest {
    @Test void tagsRefreshExpireAndRoundRemainingTimeUp() {
        var now = new AtomicLong();
        var tags = new CombatTags(now::get);
        var player = UUID.randomUUID();
        assertEquals(0, tags.remainingSeconds(player));
        tags.tag(player, 15);
        now.set(14_500_000_000L);
        assertEquals(1, tags.remainingSeconds(player));
        tags.tag(player, 15);
        assertEquals(15, tags.remainingSeconds(player));
        now.set(29_500_000_000L);
        assertEquals(0, tags.remainingSeconds(player));
    }

    @Test void deadlinesWorkAcrossSignedNanoTimeWrapAndCleanup() {
        var now = new AtomicLong(Long.MAX_VALUE - 100);
        var tags = new CombatTags(now::get);
        var player = UUID.randomUUID();
        tags.tag(player, 1);
        now.addAndGet(500_000_000L);
        assertEquals(1, tags.remainingSeconds(player));
        tags.remove(player);
        assertEquals(0, tags.remainingSeconds(player));
        tags.tag(player, 1);
        now.addAndGet(1_000_000_000L);
        assertEquals(0, tags.remainingSeconds(player));
        tags.tag(player, 15);
        tags.clear();
        assertEquals(0, tags.remainingSeconds(player));
    }
}
