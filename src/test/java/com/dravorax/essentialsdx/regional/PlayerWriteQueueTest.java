package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;

class PlayerWriteQueueTest {
    @Test void captureWaitsForEarlierWriteAndLaterWriteCannotOvertakeCapture() throws Exception {
        var player = UUID.randomUUID(); var entered = new CountDownLatch(1); var release = new CountDownLatch(1); var order = new CopyOnWriteArrayList<String>();
        try (var queue = new PlayerWriteQueue()) {
            var first = queue.submit(player, () -> { entered.countDown(); try { assertTrue(release.await(5, TimeUnit.SECONDS)); } catch (InterruptedException e) { throw new RuntimeException(e); } order.add("write"); return 1; });
            assertTrue(entered.await(5, TimeUnit.SECONDS)); var capture = queue.submit(player, () -> { order.add("capture"); return 2; });
            var later = queue.submit(player, () -> { order.add("later"); return 3; });
            assertFalse(capture.isDone()); assertFalse(later.isDone()); release.countDown();
            assertEquals(1, first.get(5, TimeUnit.SECONDS)); assertEquals(2, capture.get(5, TimeUnit.SECONDS)); assertEquals(3, later.get(5, TimeUnit.SECONDS));
            assertEquals(List.of("write", "capture", "later"), order);
        }
    }
    @Test void shutdownRejectsNewWorkAndSettlesQueuedFailures() throws Exception {
        var queue = new PlayerWriteQueue(); var id = UUID.randomUUID();
        assertThrows(ExecutionException.class, () -> queue.submit(id, () -> { throw new IllegalStateException(); }).get(5, TimeUnit.SECONDS));
        queue.close(); assertThrows(ExecutionException.class, () -> queue.submit(id, () -> 1).get(5, TimeUnit.SECONDS));
    }
    @Test void saturatedPlayerStripeRejectsInsteadOfBuildingAnUnboundedQueue() throws Exception {
        var entered = new CountDownLatch(1); var release = new CountDownLatch(1); var id = UUID.randomUUID();
        try (var queue = new PlayerWriteQueue()) {
            var held = queue.submit(id, () -> { entered.countDown(); try { release.await(5,TimeUnit.SECONDS); } catch (InterruptedException error) { throw new IllegalStateException(error); } return 0; });
            assertTrue(entered.await(5,TimeUnit.SECONDS)); var admitted = new ArrayList<CompletableFuture<Integer>>();
            for (int i=0;i<64;i++) admitted.add(queue.submit(id, () -> 1));
            assertThrows(ExecutionException.class, () -> queue.submit(id, () -> 2).get(1,TimeUnit.SECONDS));
            release.countDown(); held.get(5,TimeUnit.SECONDS); for(var job:admitted) assertEquals(1,job.get(5,TimeUnit.SECONDS));
        } finally { release.countDown(); }
    }
}
