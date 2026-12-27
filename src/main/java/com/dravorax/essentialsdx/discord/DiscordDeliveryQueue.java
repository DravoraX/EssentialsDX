package com.dravorax.essentialsdx.discord;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/** One bounded worker per active bridge. It never reads a Player or other Bukkit-owned state. */
final class DiscordDeliveryQueue implements AutoCloseable {
    interface Transport extends AutoCloseable {
        Response post(URI endpoint, String payload, int timeoutSeconds) throws IOException, InterruptedException;
        @Override void close();
    }
    interface Timer extends AutoCloseable {
        void schedule(Runnable action, long delayMillis);
        @Override void close();
    }
    record Response(int status, long retryAfterMillis, long exhaustedForMillis) { }
    record Statistics(int queued, long accepted, long delivered, long dropped, long rateLimited) { }
    private record Entry(String content, long createdNanos, int retries) { }

    private final DiscordSettings settings;
    private final BooleanSupplier active;
    private final Consumer<String> warning;
    private final Transport transport;
    private final Timer timer;
    private final LongSupplier clock;
    private final ArrayDeque<Entry> queue = new ArrayDeque<>();
    private final AtomicLong accepted = new AtomicLong();
    private final AtomicLong delivered = new AtomicLong();
    private final AtomicLong dropped = new AtomicLong();
    private final AtomicLong rateLimited = new AtomicLong();
    private boolean scheduled;
    private boolean running;
    private boolean closed;
    private boolean invalidEndpoint;
    private long nextAllowedNanos;
    private long lastWarningNanos;
    private boolean warned;

    DiscordDeliveryQueue(final DiscordSettings settings, final BooleanSupplier active, final Consumer<String> warning) {
        this(settings, active, warning, new HttpTransport(), new WorkerTimer(), System::nanoTime);
    }

    DiscordDeliveryQueue(final DiscordSettings settings, final BooleanSupplier active, final Consumer<String> warning,
                         final Transport transport, final Timer timer, final LongSupplier clock) {
        this.settings = Objects.requireNonNull(settings);
        this.active = Objects.requireNonNull(active);
        this.warning = Objects.requireNonNull(warning);
        this.transport = Objects.requireNonNull(transport);
        this.timer = Objects.requireNonNull(timer);
        this.clock = Objects.requireNonNull(clock);
        this.nextAllowedNanos = clock.getAsLong();
    }

    synchronized boolean offer(final String content) {
        if (closed || invalidEndpoint || !active.getAsBoolean() || content == null || content.isBlank()) {
            dropped.incrementAndGet();
            return false;
        }
        if (queue.size() >= settings.queueCapacity()) {
            dropped.incrementAndGet();
            warn("Discord queue is full; a notification was discarded. See delivery settings and Discord diagnostics.");
            return false;
        }
        queue.addLast(new Entry(DiscordText.truncate(content, 2000), clock.getAsLong(), 0));
        accepted.incrementAndGet();
        schedule();
        return true;
    }

    synchronized Statistics statistics() {
        return new Statistics(queue.size(), accepted.get(), delivered.get(), dropped.get(), rateLimited.get());
    }

    private synchronized void schedule() {
        if (closed || invalidEndpoint || running || scheduled || queue.isEmpty()) return;
        final long delayNanos = Math.max(0L, nextAllowedNanos - clock.getAsLong());
        final long delayMillis = TimeUnit.NANOSECONDS.toMillis(delayNanos) + (delayNanos % 1_000_000L == 0 ? 0 : 1);
        scheduled = true;
        try { timer.schedule(this::deliverNext, delayMillis); }
        catch (final RuntimeException rejected) {
            scheduled = false;
            dropped.addAndGet(queue.size());
            queue.clear();
            warn("Discord worker is unavailable; queued notifications were discarded.");
        }
    }

    private void deliverNext() {
        final Entry entry;
        synchronized (this) {
            scheduled = false;
            if (closed || invalidEndpoint) return;
            if (!active.getAsBoolean()) { dropped.addAndGet(queue.size()); queue.clear(); return; }
            entry = queue.pollFirst();
            if (entry == null) return;
            running = true;
        }
        long delay = settings.minimumIntervalMillis();
        Entry retry = null;
        try {
            if (clock.getAsLong() - entry.createdNanos() > TimeUnit.SECONDS.toNanos(settings.maxAgeSeconds()))
                dropped.incrementAndGet();
            else {
                final Response response = transport.post(settings.endpoint(), DiscordText.payload(entry.content()),
                        settings.requestTimeoutSeconds());
                delay = Math.max(delay, response.exhaustedForMillis());
                if (response.status() >= 200 && response.status() < 300) delivered.incrementAndGet();
                else if (response.status() == 429) {
                    rateLimited.incrementAndGet();
                    delay = Math.max(delay, Math.max(1000L, response.retryAfterMillis()));
                    if (entry.retries() < settings.maxRateLimitRetries())
                        retry = new Entry(entry.content(), entry.createdNanos(), entry.retries() + 1);
                    else dropped.incrementAndGet();
                    warn("Discord requested rate-limit backoff; notifications will wait and may expire.");
                } else {
                    dropped.incrementAndGet();
                    delay = Math.max(delay, 5000L);
                    if (response.status() == 401 || response.status() == 403 || response.status() == 404) {
                        synchronized (this) { invalidEndpoint = true; }
                        warn("Discord webhook authorization or channel is unavailable (HTTP " + response.status()
                                + "); delivery is suspended until configuration is reloaded.");
                    } else warn("Discord rejected a notification (HTTP " + response.status() + "); it was not retried.");
                }
            }
        } catch (final InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            dropped.incrementAndGet();
        } catch (final IOException | RuntimeException failure) {
            dropped.incrementAndGet();
            delay = Math.max(delay, 5000L);
            // Connection errors can contain the request URI/token. Never log their text or stack trace.
            warn("Discord delivery failed or timed out; the notification was not retried to avoid duplicate delivery.");
        } finally {
            synchronized (this) {
                running = false;
                if (closed || invalidEndpoint || !active.getAsBoolean()) {
                    dropped.addAndGet(queue.size() + (retry == null ? 0 : 1));
                    queue.clear();
                } else if (retry != null) {
                    if (queue.size() < settings.queueCapacity()) queue.addFirst(retry);
                    else dropped.incrementAndGet();
                }
                // Server-provided very long waits suspend delivery, never shorten Discord's limit.
                final long nanos = TimeUnit.MILLISECONDS.toNanos(Math.min(delay, 365L * 24 * 60 * 60 * 1000));
                if (delay > 365L * 24 * 60 * 60 * 1000) {
                    invalidEndpoint = true;
                    dropped.addAndGet(queue.size());
                    queue.clear();
                    warn("Discord returned an excessive backoff; delivery is suspended until configuration is reloaded.");
                }
                nextAllowedNanos = clock.getAsLong() + nanos;
                schedule();
            }
        }
    }

    private synchronized void warn(final String text) {
        if (closed) return;
        final long now = clock.getAsLong();
        if (!warned || now - lastWarningNanos >= TimeUnit.SECONDS.toNanos(60)) {
            warned = true;
            lastWarningNanos = now;
            warning.accept(text);
        }
    }

    @Override public void close() {
        synchronized (this) {
            if (closed) return;
            closed = true;
            dropped.addAndGet(queue.size());
            queue.clear();
        }
        timer.close();
        transport.close();
    }

    static long secondsToMillis(final String value, final long fallback) {
        if (value == null || value.length() > 32) return fallback;
        try {
            final double seconds = Double.parseDouble(value);
            if (!Double.isFinite(seconds) || seconds < 0) return fallback;
            return seconds >= Long.MAX_VALUE / 1000.0 ? Long.MAX_VALUE : (long) Math.ceil(seconds * 1000.0);
        } catch (final NumberFormatException invalid) { return fallback; }
    }

    private static final class WorkerTimer implements Timer {
        private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(
                Thread.ofPlatform().daemon(true).name("EssentialsDX-Discord").factory());
        @Override public void schedule(final Runnable action, final long delayMillis) {
            executor.schedule(action, delayMillis, TimeUnit.MILLISECONDS);
        }
        @Override public void close() { executor.shutdownNow(); }
    }

    static final class HttpTransport implements Transport {
        private HttpClient client;
        private boolean closed;
        @Override public Response post(final URI endpoint, final String payload, final int timeoutSeconds)
                throws IOException, InterruptedException {
            final HttpClient current;
            synchronized (this) {
                if (closed) throw new IOException("Discord transport closed");
                if (client == null) client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(timeoutSeconds))
                        .followRedirects(HttpClient.Redirect.NEVER).build();
                current = client;
            }
            final HttpRequest request = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(timeoutSeconds))
                    .header("Content-Type", "application/json; charset=utf-8")
                    .header("User-Agent", "EssentialsDX-OutboundBridge/1.0")
                    .POST(HttpRequest.BodyPublishers.ofString(payload)).build();
            // Discard response bodies: neither user content nor arbitrary error bodies are retained.
            final HttpResponse<Void> response = current.send(request, HttpResponse.BodyHandlers.discarding());
            final long retry = secondsToMillis(response.headers().firstValue("Retry-After").orElse(null), 5000L);
            final long reset = "0".equals(response.headers().firstValue("X-RateLimit-Remaining").orElse(""))
                    ? secondsToMillis(response.headers().firstValue("X-RateLimit-Reset-After").orElse(null), 5000L) : 0L;
            return new Response(response.statusCode(), retry, reset);
        }
        @Override public synchronized void close() {
            closed = true;
            if (client != null) client.shutdownNow();
        }
    }
}
