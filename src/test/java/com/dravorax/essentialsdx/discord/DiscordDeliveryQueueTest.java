package com.dravorax.essentialsdx.discord;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.net.URI;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class DiscordDeliveryQueueTest {
    private static final class ManualTimer implements DiscordDeliveryQueue.Timer {
        record Pending(Runnable action, long delay) { }
        final ArrayDeque<Pending> pending = new ArrayDeque<>();
        long now;
        boolean closed;
        @Override public void schedule(final Runnable action, final long delayMillis) { pending.add(new Pending(action, delayMillis)); }
        @Override public void close() { closed = true; pending.clear(); }
        long nextDelay() { return pending.getFirst().delay(); }
        void next() {
            final Pending work = pending.removeFirst();
            now += TimeUnit.MILLISECONDS.toNanos(work.delay());
            work.action().run();
        }
    }
    private static final class FakeTransport implements DiscordDeliveryQueue.Transport {
        final ArrayDeque<DiscordDeliveryQueue.Response> responses = new ArrayDeque<>();
        final List<String> payloads = new ArrayList<>();
        boolean fail;
        boolean closed;
        @Override public DiscordDeliveryQueue.Response post(final URI endpoint, final String payload, final int timeout)
                throws IOException {
            payloads.add(payload);
            if (fail) throw new IOException("secret=" + endpoint);
            return responses.isEmpty() ? new DiscordDeliveryQueue.Response(204, 0, 0) : responses.removeFirst();
        }
        @Override public void close() { closed = true; }
    }
    private static final class Fixture {
        final ManualTimer timer = new ManualTimer();
        final FakeTransport transport = new FakeTransport();
        final AtomicBoolean active = new AtomicBoolean(true);
        final List<String> warnings = new ArrayList<>();
        final DiscordDeliveryQueue queue;
        Fixture(final int capacity, final int retries) {
            final YamlConfiguration file = new YamlConfiguration();
            file.set("enabled", true);
            file.set("webhook-url", DiscordSettingsTest.WEBHOOK);
            file.set("delivery.queue-capacity", capacity);
            file.set("delivery.max-rate-limit-retries", retries);
            queue = new DiscordDeliveryQueue(DiscordSettings.read(file), active::get, warnings::add,
                    transport, timer, () -> timer.now);
        }
    }

    @Test void queueIsBoundedAndHasOneScheduledWorker() {
        final Fixture fixture = new Fixture(2, 1);
        assertTrue(fixture.queue.offer("one"));
        assertTrue(fixture.queue.offer("two"));
        assertFalse(fixture.queue.offer("three"));
        assertEquals(1, fixture.timer.pending.size());
        assertEquals(2, fixture.queue.statistics().queued());
        fixture.timer.next();
        assertEquals(1000, fixture.timer.nextDelay());
        fixture.timer.next();
        assertEquals(2, fixture.queue.statistics().delivered());
        assertEquals(1, fixture.queue.statistics().dropped());
        assertTrue(fixture.timer.pending.isEmpty());
    }

    @Test void follows429BackoffAndRetriesOnlyToTheConfiguredLimit() {
        final Fixture fixture = new Fixture(5, 1);
        fixture.transport.responses.add(new DiscordDeliveryQueue.Response(429, 2500, 0));
        fixture.transport.responses.add(new DiscordDeliveryQueue.Response(429, 4000, 0));
        fixture.queue.offer("one");
        fixture.queue.offer("two");
        fixture.timer.next();
        assertEquals(2500, fixture.timer.nextDelay());
        fixture.timer.next();
        assertEquals(4000, fixture.timer.nextDelay());
        fixture.timer.next();
        assertEquals(1, fixture.queue.statistics().delivered());
        assertEquals(1, fixture.queue.statistics().dropped());
        assertEquals(2, fixture.queue.statistics().rateLimited());
        assertEquals(3, fixture.transport.payloads.size());
    }

    @Test void respectsExhaustedHeadersEvenOnSuccess() {
        final Fixture fixture = new Fixture(5, 1);
        fixture.transport.responses.add(new DiscordDeliveryQueue.Response(200, 0, 7500));
        fixture.queue.offer("one");
        fixture.queue.offer("two");
        fixture.timer.next();
        assertEquals(7500, fixture.timer.nextDelay());
    }

    @Test void invalidWebhookDisablesFurtherRequestsUntilReconfiguration() {
        for (final int status : List.of(401, 403, 404)) {
            final Fixture fixture = new Fixture(5, 1);
            fixture.transport.responses.add(new DiscordDeliveryQueue.Response(status, 0, 0));
            fixture.queue.offer("one");
            fixture.queue.offer("two");
            fixture.timer.next();
            assertFalse(fixture.queue.offer("three"));
            assertEquals(1, fixture.transport.payloads.size());
            assertTrue(fixture.timer.pending.isEmpty());
            assertEquals(3, fixture.queue.statistics().dropped());
        }
    }

    @Test void ambiguousNetworkFailuresNeverRetryOrExposeSecrets() {
        final Fixture fixture = new Fixture(5, 1);
        fixture.transport.fail = true;
        fixture.queue.offer("private chat");
        fixture.timer.next();
        assertEquals(1, fixture.transport.payloads.size());
        assertTrue(fixture.timer.pending.isEmpty());
        assertEquals(1, fixture.queue.statistics().dropped());
        assertTrue(fixture.warnings.stream().noneMatch(value -> value.contains("secret") || value.contains("private chat")
                || value.contains("abcdefghijklmnopqrstuvwxyz")));
    }

    @Test void staleMessagesAndRetiredConfigurationsAreNotSent() {
        final Fixture fixture = new Fixture(5, 1);
        fixture.queue.offer("old");
        fixture.timer.now = TimeUnit.SECONDS.toNanos(121);
        fixture.timer.next();
        assertTrue(fixture.transport.payloads.isEmpty());
        fixture.queue.offer("retired");
        fixture.active.set(false);
        fixture.timer.next();
        assertTrue(fixture.transport.payloads.isEmpty());
        assertEquals(2, fixture.queue.statistics().dropped());
    }

    @Test void shutdownCancelsPendingDeliveryClosesResourcesAndRejectsNewMessages() {
        final Fixture fixture = new Fixture(5, 1);
        fixture.queue.offer("one");
        fixture.queue.close();
        fixture.queue.close();
        assertTrue(fixture.timer.closed);
        assertTrue(fixture.transport.closed);
        assertTrue(fixture.timer.pending.isEmpty());
        assertFalse(fixture.queue.offer("two"));
        assertEquals(0, fixture.transport.payloads.size());
    }

    @Test void malformedRateLimitHeadersAreSafeAndFractionalSecondsRoundUp() {
        assertEquals(1251, DiscordDeliveryQueue.secondsToMillis("1.2501", 5000));
        for (final String invalid : List.of("NaN", "Infinity", "-1", "not a number", "1".repeat(100)))
            assertEquals(5000, DiscordDeliveryQueue.secondsToMillis(invalid, 5000));
        assertEquals(Long.MAX_VALUE, DiscordDeliveryQueue.secondsToMillis("1e100", 5000));
    }
}
