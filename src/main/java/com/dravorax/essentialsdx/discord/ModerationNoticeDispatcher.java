package com.dravorax.essentialsdx.discord;

import com.dravorax.essentialsdx.moderation.ModerationRepository;
import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.bukkit.configuration.file.FileConfiguration;

/** One serial HTTP worker; all SQL uses the repository worker. No entity/world access. */
public final class ModerationNoticeDispatcher implements AutoCloseable {
    private final ModerationRepository repository;
    private final Supplier<FileConfiguration> configuration;
    private final Consumer<String> warning;
    private final DiscordDeliveryQueue.Transport transport;
    private final ScheduledExecutorService worker;
    private final AtomicBoolean closed = new AtomicBoolean();
    private volatile String diagnostics = "Moderation Discord: starting";
    private long lastWarning;
    private long nextPoll;
    private long discarded;
    private FileConfiguration lastConfiguration;

    public ModerationNoticeDispatcher(ModerationRepository repository, Supplier<FileConfiguration> configuration,
                                     Consumer<String> warning) {
        this(repository, configuration, warning, new DiscordDeliveryQueue.HttpTransport(), true);
    }
    ModerationNoticeDispatcher(ModerationRepository repository, Supplier<FileConfiguration> configuration,
                              Consumer<String> warning, DiscordDeliveryQueue.Transport transport, boolean start) {
        this.repository = Objects.requireNonNull(repository);
        this.configuration = Objects.requireNonNull(configuration);
        this.warning = Objects.requireNonNull(warning);
        this.transport = Objects.requireNonNull(transport);
        worker = start ? Executors.newSingleThreadScheduledExecutor(
                Thread.ofPlatform().daemon(true).name("EssentialsDX-Moderation-Discord").factory()) : null;
        if (worker != null) worker.scheduleWithFixedDelay(this::tick, 1, 1, TimeUnit.SECONDS);
    }

    void tick() {
        if (closed.get()) return;
        try {
            FileConfiguration source = configuration.get();
            long now = System.nanoTime();
            if (source == lastConfiguration && now < nextPoll) return;
            lastConfiguration = source;
            DiscordSettings settings = DiscordSettings.read(source);
            ModerationNoticePolicy policy = ModerationNoticePolicy.read(source);
            // Claim also performs bounded-retention cleanup while the module is disabled.
            var claimed = repository.claimNotice(policy, System.currentTimeMillis(),
                    settings.requestTimeoutSeconds() * 1000L + 10000).get();
            if (claimed.isPresent() && !closed.get() && configuration.get() == source) {
                deliver(claimed.get(), settings);
            }
            if (!closed.get()) {
                var stats = repository.noticeStatistics().get();
                if (stats.discarded() > discarded) warn("Moderation Discord notices expired, exhausted retries, were rejected or exceeded capacity. The local moderation audit is preserved; inspect outbox counters and settings.");
                discarded = stats.discarded();
                diagnostics = "Moderation Discord: queued=" + stats.queued() + ", delivered=" + stats.delivered()
                        + ", discarded=" + stats.discarded() + ", retries=" + stats.retried() + ", blocked=" + stats.blocked();
                nextPoll = System.nanoTime() + TimeUnit.SECONDS.toNanos(!settings.enabled() ? 30 : claimed.isEmpty() ? 5 : 1);
            }
        } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        catch (Exception failure) {
            nextPoll = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
            diagnostics = "Moderation Discord: paused or unavailable; pending notices remain in local storage";
            warn("Moderation Discord worker could not confirm storage/delivery. Review local storage and configuration; pending records were not blindly acknowledged.");
        }
    }

    private void deliver(ModerationOutbox.Notice notice, DiscordSettings settings) throws Exception {
        int status = 0;
        long delay = settings.minimumIntervalMillis();
        try {
            var response = transport.post(settings.endpoint(), DiscordText.payload(notice.content()), settings.requestTimeoutSeconds());
            status = response.status();
            delay = Math.max(delay, response.exhaustedForMillis());
            if (status == 429) delay = Math.max(delay, Math.max(1000, response.retryAfterMillis()));
        } catch (IOException | RuntimeException ambiguous) {
            // Neither exception text nor payload is logged; either could contain private content or the token.
            warn("Moderation Discord request was not confirmed; bounded retry may duplicate a remotely accepted notice. Match its notice ID.");
        }
        if (status == 0 || status == 408 || status >= 500 && status < 600) {
            delay = Math.max(delay, Math.min(300000L, 5000L << Math.min(6, notice.attempts() - 1)));
        }
        if (status == 401 || status == 403 || status == 404)
            warn("Moderation Discord webhook is blocked after authorization/channel failure. Fix permissions and configure a new webhook URL; restart will not retry this rejected route.");
        // An interrupted shutdown leaves the pre-HTTP reservation durable for a later retry.
        if (!closed.get()) repository.completeNotice(notice, status,
                ModerationOutbox.safeDeadline(System.currentTimeMillis(), delay)).get();
    }

    private void warn(String text) {
        long now = System.nanoTime();
        if (!closed.get() && (lastWarning == 0 || now - lastWarning >= TimeUnit.MINUTES.toNanos(1))) {
            lastWarning = now; warning.accept(text);
        }
    }
    public String diagnostics() { return diagnostics; }
    @Override public void close() {
        if (!closed.compareAndSet(false, true)) return;
        if (worker != null) worker.shutdownNow();
        transport.close();
    }
}
