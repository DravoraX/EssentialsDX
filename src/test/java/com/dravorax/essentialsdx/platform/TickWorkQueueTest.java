package com.dravorax.essentialsdx.platform;

import static org.junit.jupiter.api.Assertions.*;
import java.util.ArrayDeque;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class TickWorkQueueTest {
    @Test void oneLoadPerTickAcrossCallersAndBoundedAdmission() {
        var ticks = new ArrayDeque<Runnable>(); var calls = new AtomicInteger();
        try (var queue = new TickWorkQueue(2, ticks::add)) {
            var first = queue.submit(() -> { calls.incrementAndGet(); return true; });
            var second = queue.submit(() -> { calls.incrementAndGet(); return true; });
            assertFalse(queue.submit(() -> { fail("overflow ran"); return true; }).join());
            assertEquals(1, ticks.size()); assertEquals(0, calls.get());
            ticks.remove().run(); assertTrue(first.join()); assertFalse(second.isDone());
            assertEquals(1, calls.get()); assertEquals(1, ticks.size());
            ticks.remove().run(); assertTrue(second.join()); assertTrue(ticks.isEmpty());
            assertEquals(2, calls.get());
        }
    }

    @Test void closeSettlesQueuedWorkAndLateTickDoesNothing() {
        var ticks = new ArrayDeque<Runnable>(); var queue = new TickWorkQueue(2, ticks::add);
        var result = queue.submit(() -> { fail("closed queue ran"); return true; });
        queue.close(); queue.close(); assertFalse(result.join());
        ticks.remove().run(); assertTrue(ticks.isEmpty());
        assertFalse(queue.submit(() -> true).join());
    }

    @Test void completionCanReenterWithoutSchedulingTwoLoadsInOneTick() {
        var ticks = new ArrayDeque<Runnable>(); var calls = new AtomicInteger();
        try (var queue = new TickWorkQueue(2, ticks::add)) {
            var result = queue.submit(() -> true);
            result.thenRun(() -> queue.submit(() -> { calls.incrementAndGet(); return true; }));
            ticks.remove().run(); assertEquals(0, calls.get()); assertEquals(1, ticks.size());
            ticks.remove().run(); assertEquals(1, calls.get());
        }
    }

    @Test void actionFailureDoesNotStrandFollowingWork() {
        var ticks = new ArrayDeque<Runnable>();
        try (var queue = new TickWorkQueue(2, ticks::add)) {
            var failed = queue.submit(() -> { throw new IllegalStateException("load"); });
            var next = queue.submit(() -> true);
            ticks.remove().run(); assertTrue(failed.isCompletedExceptionally());
            ticks.remove().run(); assertTrue(next.join());
        }
    }

    @Test void schedulingFailureSettlesWorkAndPermitsLaterRetry() {
        var attempts = new AtomicInteger(); var ticks = new ArrayDeque<Runnable>();
        try (var queue = new TickWorkQueue(2, task -> {
            if (attempts.getAndIncrement() == 0) throw new IllegalStateException("scheduler");
            ticks.add(task);
        })) {
            assertTrue(queue.submit(() -> true).isCompletedExceptionally());
            var retry = queue.submit(() -> true); ticks.remove().run(); assertTrue(retry.join());
        }
    }
}
