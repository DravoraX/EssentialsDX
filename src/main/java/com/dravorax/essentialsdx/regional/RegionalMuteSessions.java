package com.dravorax.essentialsdx.regional;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.moderation.DurationParser;
import com.dravorax.essentialsdx.moderation.ModerationDeniedException;
import com.dravorax.essentialsdx.moderation.PunishmentRecord;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerEvent;
import org.bukkit.plugin.Plugin;

/** In-memory decisions for owned sessions. Durable mutations and hydration share the target handoff FIFO. */
@SuppressWarnings("deprecation") // Keep the legacy event guard ahead of the shared staff-chat listener.
final class RegionalMuteSessions implements Listener, RegionalPunishmentCommands.Backend, AutoCloseable {
    private static final String CONFIG = "modules/moderation/config.yml";
    private static final long RETRY_INTERVAL = TimeUnit.SECONDS.toNanos(2);
    private static final long NOTICE_INTERVAL = TimeUnit.SECONDS.toNanos(2);
    private final ConfigurationManager configs;
    private final PlatformScheduler scheduler;
    private final MessageService messages;
    private final RegionalMuteStore store;
    private final PlayerWriteQueue writes;
    private final Function<UUID, Optional<FencedPlayerWrite>> authority;
    private final LongSupplier clock;
    private final Logger logger;
    private final ConcurrentHashMap<UUID, Session> sessions = new ConcurrentHashMap<>();
    private final AtomicLong lastFailure = new AtomicLong();
    private volatile boolean closed;

    RegionalMuteSessions(ConfigurationManager configs, PlatformScheduler scheduler, MessageService messages,
                         RegionalMuteStore store, PlayerWriteQueue writes,
                         Function<UUID, Optional<FencedPlayerWrite>> authority, LongSupplier clock, Logger logger) {
        this.configs = configs;
        this.scheduler = scheduler;
        this.messages = messages;
        this.store = store;
        this.writes = writes;
        this.authority = authority;
        this.clock = clock;
        this.logger = logger;
    }

    void install(Plugin plugin) {
        Bukkit.getPluginManager().registerEvents(this, plugin);
        registerPaperEvent(plugin, this, "io.papermc.paper.event.player.AsyncChatEvent",
                EventPriority.HIGH, event -> {
                    if (event instanceof Cancellable chat && deniedChat(event.getPlayer())) chat.setCancelled(true);
                });
    }

    static void registerPaperEvent(Plugin plugin, Listener listener, String name, EventPriority priority,
                                   Consumer<PlayerEvent> callback) {
        final Class<? extends PlayerEvent> type;
        try {
            type = Class.forName(name, false, plugin.getClass().getClassLoader()).asSubclass(PlayerEvent.class);
        } catch (ClassNotFoundException absent) {
            return; // Preserve Bukkit linkage; the legacy chat listener still covers this platform.
        }
        Bukkit.getPluginManager().registerEvent(type, listener, priority,
                (ignored, event) -> callback.accept(type.cast(event)), plugin, true);
    }

    void begin(Player player, FencedPlayerWrite lease) {
        if (closed || !configs.file(CONFIG).getBoolean("enabled", true)) return;
        UUID id = player.getUniqueId();
        if (!hasLease(id, lease)) return;
        var session = sessions.compute(id, (key, current) ->
                current != null && current.player == player && current.lease.equals(lease)
                        ? current : new Session(player, lease));
        if (closed) { sessions.remove(id, session); return; }
        hydrate(id, session);
    }

    void retire(UUID player) { sessions.remove(player); }

    void retire(Player player) {
        sessions.computeIfPresent(player.getUniqueId(), (id, current) -> current.player == player ? null : current);
    }

    private void hydrate(UUID id, Session session) {
        if (!(session.state.get() instanceof Loading expected) || !owns(id, session)
                || !session.reader.compareAndSet(false, true)) return;
        long now = clock.getAsLong();
        if (session.retrying && now - session.retryAt < 0) {
            session.reader.set(false);
            return;
        }
        writes.submit(id, () -> {
            if (session.state.get() != expected || !owns(id, session)) return null;
            return store.read(id);
        }).whenComplete((snapshot, failure) -> {
            try {
                if (failure != null && sessions.get(id) == session && !closed) {
                    session.retryAt = clock.getAsLong() + RETRY_INTERVAL;
                    session.retrying = true;
                    warn(failure);
                } else if (snapshot != null && sessions.get(id) == session && !closed) {
                    session.state.compareAndSet(expected, ready(snapshot));
                }
            } finally { session.reader.set(false); }
        });
    }

    @Override
    public CompletableFuture<Integer> mutate(Player player, RegionalPunishmentCommands.Change change,
                                             BooleanSupplier current) {
        UUID id = change.target().id();
        begin(player, change.target().authority());
        Session session = sessions.get(id);
        if (session == null || session.player != player || !session.lease.equals(change.target().authority()) || !owns(id, session))
            return CompletableFuture.failedFuture(denied("The target session changed. Try again."));

        State previous = session.state.get();
        var edit = new Editing(previous);
        if (previous instanceof Editing || !session.state.compareAndSet(previous, edit))
            return CompletableFuture.failedFuture(denied("A mute update is already in progress. Try again."));

        BooleanSupplier authorized = () -> current.getAsBoolean() && !closed
                && sessions.get(id) == session && session.state.get() == edit;
        var result = writes.submit(id, () -> {
            if (!authorized.getAsBoolean() || !owns(id, session)) throw denied("The target session changed. Try again.");
            var actor = new RegionalMuteStore.Actor(change.actor().id(), change.actor().name(), change.actor().authority());
            var target = new RegionalMuteStore.Target(id, change.target().name(), change.target().authority());
            var saved = change.revoking()
                    ? store.revoke(change.operation(), actor, target, change.reason(), authorized)
                    : new RegionalMuteStore.Revocation(1, change.preset() == null
                        ? store.apply(change.operation(), actor, target,
                                change.type(), change.durationMillis(), change.reason(), change.evidence(), authorized)
                        : store.apply(change.operation(), actor, target,
                                change.type(), change.durationMillis(), change.reason(), change.evidence(), change.preset(), authorized));
            session.state.compareAndSet(edit, ready(saved.snapshot()));
            return saved.count();
        });
        return result.whenComplete((value, failure) -> {
            if (failure == null || sessions.get(id) != session || closed) return;
            Throwable cause = underlying(failure);
            boolean rolledBack = cause instanceof ModerationDeniedException || cause instanceof RejectedExecutionException;
            if (session.state.compareAndSet(edit, rolledBack ? edit.previous() : new Loading())) hydrate(id, session);
        });
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onLegacyChat(AsyncPlayerChatEvent event) {
        if (deniedChat(event.getPlayer())) event.setCancelled(true);
    }

    boolean deniedChat(Player player) {
        if (closed || !enabled()) return false;
        UUID id = player.getUniqueId();
        Session session = sessions.get(id);
        if (session == null || session.player != player || !owns(id, session)) return true;
        State state = session.state.get();
        long now = clock.getAsLong();
        if (state instanceof Ready ready && !ready.muted(now)) return false;
        if (state instanceof Loading) hydrate(id, session);
        if (noticeDue(session, now)) {
            scheduler.runEntity(player, () -> {
                if (!enabled() || !owns(id, session)) return;
                State latest = session.state.get();
                long sampled = clock.getAsLong();
                if (latest instanceof Ready ready) {
                    if (ready.muted(sampled)) {
                        messages.send(player, "moderation.muted", Map.of("reason", ready.record().reason(),
                                "duration", ready.remaining(sampled)));
                    }
                } else messages.sendRaw(player, "<muted>Chat is paused while the server checks your moderation status. Try again shortly.</muted>");
            }, () -> { });
        }
        return true;
    }

    private boolean enabled() {
        var config = configs.file(CONFIG);
        return config.getBoolean("enabled", true) && config.getBoolean("prevent-muted-chat", true);
    }

    private boolean owns(UUID id, Session session) {
        return !closed && sessions.get(id) == session && hasLease(id, session.lease);
    }

    private boolean hasLease(UUID id, FencedPlayerWrite lease) {
        try { return authority.apply(id).filter(lease::equals).isPresent(); }
        catch (RuntimeException | LinkageError unavailable) { warn(unavailable); return false; }
    }

    private Ready ready(RegionalMuteStore.Snapshot snapshot) {
        long remaining = snapshot.remainingMillis();
        return new Ready(snapshot.active(), remaining < 0, clock.getAsLong() + TimeUnit.MILLISECONDS.toNanos(Math.max(0, remaining)));
    }

    private static boolean noticeDue(Session session, long now) {
        long previous = session.lastNotice.get();
        return (previous == 0 || now - previous >= NOTICE_INTERVAL) && session.lastNotice.compareAndSet(previous, now);
    }

    private void warn(Throwable failure) {
        long previous = lastFailure.get();
        long now = clock.getAsLong();
        if ((previous == 0 || now - previous >= TimeUnit.MINUTES.toNanos(1)) && lastFailure.compareAndSet(previous, now))
            logger.warning("Regional mute state could not be loaded (" + underlying(failure).getClass().getSimpleName() + ").");
    }

    private static Throwable underlying(Throwable failure) {
        while (failure instanceof CompletionException wrapped && wrapped.getCause() != null) failure = wrapped.getCause();
        return failure;
    }

    private static ModerationDeniedException denied(String reason) { return new ModerationDeniedException(reason); }

    @Override public void close() {
        closed = true;
        sessions.clear();
    }

    private sealed interface State permits Loading, Editing, Ready { }
    private record Loading() implements State { }
    private record Editing(State previous) implements State { }
    private record Ready(PunishmentRecord record, boolean permanent, long releaseAt) implements State {
        boolean muted(long now) { return record != null && (permanent || now - releaseAt < 0); }
        String remaining(long now) {
            return DurationParser.describe(permanent ? 0 : Math.max(1, TimeUnit.NANOSECONDS.toMillis(releaseAt - now)));
        }
    }
    private static final class Session {
        final Player player;
        final FencedPlayerWrite lease;
        final AtomicReference<State> state = new AtomicReference<>(new Loading());
        final AtomicBoolean reader = new AtomicBoolean();
        final AtomicLong lastNotice = new AtomicLong();
        volatile long retryAt;
        volatile boolean retrying;

        Session(Player player, FencedPlayerWrite lease) {
            this.player = player;
            this.lease = lease;
        }
    }
}

