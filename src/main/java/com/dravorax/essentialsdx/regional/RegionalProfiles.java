package com.dravorax.essentialsdx.regional;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravorax.essentialsdx.kits.storage.KitLedger.Payload;
import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.command.CommandRegistry;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.leaderboard.LeaderboardMetric;
import com.dravorax.essentialsdx.leaderboard.RankedActivity;
import com.dravorax.essentialsdx.module.ModuleManager.Module;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

/** Tracks owned time across handoffs without polling player entities from a worker thread. */
final class RegionalProfiles {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm z")
            .withZone(ZoneId.systemDefault());
    private static final long INTERVAL = TimeUnit.SECONDS.toNanos(60);
    private static final UUID CONSOLE_QUEUE = new UUID(0, 2);

    private final RegionalProfileStore store;
    private final RegionalPreferences authority;
    private final PlayerWriteQueue writes;
    private final PlatformScheduler scheduler;
    private final MessageService messages;
    private final Logger logger;
    private final Map<UUID, Visit> visits = new ConcurrentHashMap<>();
    private final AtomicLong nextWarning = new AtomicLong();
    private Iterator<Visit> checkpointCursor = List.<Visit>of().iterator();
    private volatile boolean stopped;

    RegionalProfiles(RegionalLedger ledger, RegionalPreferences authority, PlayerWriteQueue writes,
                     PlatformScheduler scheduler, MessageService messages, Logger logger,
                     List<Payload> starterItems) {
        store = new RegionalProfileStore(ledger, starterItems);
        this.authority = authority;
        this.writes = writes;
        this.scheduler = scheduler;
        this.messages = messages;
        this.logger = logger;
    }

    void install(CommandRegistry commands) {
        for (String label : List.of("seen", "lastseen", "firstjoin", "playtime")) {
            String permission = "essentialsdx.command." + label;
            commands.register(label, permission, Module.PLAYER, context -> show(label, permission, commands, context));
        }
    }

    void begin(Player player, FencedPlayerWrite lease) {
        long now = System.currentTimeMillis();
        long firstPlayed = player.getFirstPlayed();
        UUID id = player.getUniqueId();
        String name = player.getName();
        visits.compute(id, (ignored, current) -> {
            if (stopped || !valid(id, lease) || current != null && current.end.get() == null && current.lease.equals(lease)) return current;
            var visit = new Visit(id, UUID.randomUUID(), lease, name,
                    firstPlayed > 0 ? Math.min(firstPlayed, now) : now, System.nanoTime());
            return visit;
        });
        var visit = visits.get(id);
        if (visit != null && visit.lease.equals(lease) && visit.lastAdmission.compareAndSet(0, System.nanoTime())) {
            submitActive(visit);
        }
    }

    /** Called inside the player's FIFO stripe before the transfer marker can leave. */
    void capture(UUID player) {
        var visit = visits.get(player);
        if (visit == null) return;
        save(visit, visit.finish());
        visits.remove(player, visit);
    }

    void quit(UUID player) {
        var visit = visits.get(player);
        if (visit == null) return;
        var end = visit.finish();
        writes.submit(player, () -> {
            save(visit, end);
            return null;
        }).whenComplete((ignored, failure) -> {
            visits.remove(player, visit);
            if (failure != null) warn();
        });
    }

    /** Bounded maintenance on the existing coordinator. Player counts can extend the checkpoint interval. */
    void poll() {
        if (stopped) return;
        if (!checkpointCursor.hasNext()) checkpointCursor = visits.values().iterator();
        long now = System.nanoTime();
        for (int count = 0; count < 12 && checkpointCursor.hasNext(); count++) {
            var visit = checkpointCursor.next();
            long last = visit.lastAdmission.get();
            if (visit.end.get() == null && (last == 0 || now - last >= INTERVAL) && visit.lastAdmission.compareAndSet(last, now)) {
                submitActive(visit);
            }
        }
    }

    private void submitActive(Visit visit) {
        writes.submit(visit.player, () -> {
            if (visits.get(visit.player) == visit && visit.end.get() == null && valid(visit.player, visit.lease)) {
                save(visit, visit.sample());
            }
            return null;
        }).whenComplete((ignored, failure) -> {
            if (failure != null) {
                if (failure instanceof RejectedExecutionException) visit.lastAdmission.set(0);
                warn();
            }
        });
    }

    void stop() {
        stopped = true;
    }

    /** Invoked after accepted writes drain and before the SQL pool closes. */
    void flush() {
        visits.forEach((player, visit) -> {
            try {
                if (valid(player, visit.lease)) save(visit, visit.finish());
            } catch (RuntimeException unavailable) {
                warn();
            }
        });
        visits.clear();
        checkpointCursor = List.<Visit>of().iterator();
    }

    void recordStatistic(UUID player, LeaderboardMetric metric, long delta) {
        var visit = visits.get(player);
        if (!stopped && visit != null && delta > 0) visit.recordStatistic(metric, delta);
    }

    List<RankedActivity> top(LeaderboardMetric metric, int limit) {
        return store.top(metric, limit);
    }

    private void save(Visit visit, Checkpoint checkpoint) {
        var changed = new java.util.EnumMap<LeaderboardMetric, Long>(LeaderboardMetric.class);
        checkpoint.statistics.forEach((metric, amount) -> {
            if (amount > visit.saved.getOrDefault(metric, 0L)) changed.put(metric, amount);
        });
        store.checkpoint(visit.player, visit.visit, visit.lease, visit.name, visit.firstPlayed,
                checkpoint.seen, checkpoint.elapsed, changed);
        visit.saved.putAll(changed);
    }

    private boolean valid(UUID player, FencedPlayerWrite lease) {
        return authority.authority(player).filter(lease::equals).isPresent();
    }

    private void warn() {
        long now = System.currentTimeMillis();
        long previous = nextWarning.get();
        if (now >= previous && nextWarning.compareAndSet(previous, now + 60_000)) {
            logger.warning("A regional activity checkpoint could not be saved. Player history may reflect an earlier checkpoint.");
        }
    }

    private boolean show(String label, String permission, CommandRegistry commands, CommandContext context) {
        var sender = context.sender();
        Player requester = sender instanceof Player player ? player : null;
        var ownVisit = requester == null ? null : visits.get(requester.getUniqueId());
        if (context.arguments().length > 1 || requester == null && context.arguments().length == 0) {
            messages.send(sender, "error.invalid-arguments", Map.of("usage", "/" + label + " [player]"));
            return true;
        }
        if (requester != null && (ownVisit == null || ownVisit.end.get() != null || !valid(ownVisit.player, ownVisit.lease))) {
            messages.send(sender, "general.feature-unavailable", Map.of("feature", "Player history"));
            return true;
        }
        boolean self = context.arguments().length == 0;
        String name = self ? requester.getName() : context.argument(0);
        Player local = self ? requester : Bukkit.getPlayerExact(name);
        var localVisit = local == null ? null : visits.get(local.getUniqueId());
        UUID queue = ownVisit == null ? CONSOLE_QUEUE : ownVisit.player;
        writes.submit(queue, () -> store.find(self ? queue : null, name, localVisit == null ? null : localVisit.visit))
                .whenComplete((profile, failure) -> {
                    Runnable display = () -> {
                        if (stopped || requester != null && (visits.get(queue) != ownVisit || ownVisit.end.get() != null || !valid(queue, ownVisit.lease))) return;
                        if (!sender.hasPermission(permission) || commands.access(label)
                                .filter(access -> access.moduleEnabled() && access.commandEnabled()).isEmpty()) return;
                        if (failure != null) messages.send(sender, "general.feature-unavailable", Map.of("feature", "Player history"));
                        else if (profile.isEmpty()) messages.send(sender, "error.player-never-seen", Map.of("player", name));
                        else display(label, context, requester, profile.orElseThrow(), local, localVisit);
                    };
                    if (requester == null) scheduler.runGlobal(display);
                    else scheduler.runEntity(requester, display, () -> { });
                });
        return true;
    }

    private void display(String label, CommandContext context, Player requester,
                         RegionalProfileStore.Profile profile, Player local, Visit visit) {
        var sender = context.sender();
        var name = profile.name();
        boolean present = visit != null && visit.end.get() == null && profile.player().equals(visit.player) && visits.get(visit.player) == visit
                && valid(visit.player, visit.lease) && (requester == null || requester.canSee(local));
        if (label.equals("playtime")) {
            long extra = present ? Math.max(0L, visit.elapsed() - profile.creditedMillis()) : 0L;
            messages.send(sender, "player.playtime", Map.of("player", name, "time", duration(profile.playMillis() + extra)));
        } else if (label.equals("firstjoin")) {
            messages.send(sender, "player.first-join", Map.of("player", name, "date", format(profile.firstJoin())));
        } else if (present) {
            messages.send(sender, "player.seen-online", Map.of("player", name));
        } else {
            messages.send(sender, "player.last-seen", Map.of("player", name, "date", format(profile.lastSeen())));
        }
    }

    private static String format(long millis) {
        return DATE.format(Instant.ofEpochMilli(millis));
    }

    private static String duration(long millis) {
        var elapsed = Duration.ofMillis(millis);
        long days = elapsed.toDays();
        long hours = elapsed.toHoursPart();
        long minutes = elapsed.toMinutesPart();
        return days > 0 ? days + "d " + hours + "h " + minutes + "m"
                : hours > 0 ? hours + "h " + minutes + "m" : minutes + "m";
    }

    private record Checkpoint(long elapsed, long seen, Map<LeaderboardMetric, Long> statistics) { }

    private static final class Visit {
        final UUID player;
        final UUID visit;
        final FencedPlayerWrite lease;
        final String name;
        final long firstPlayed;
        final long started;
        final AtomicLong lastAdmission = new AtomicLong();
        final AtomicReference<Checkpoint> end = new AtomicReference<>();
        final Map<LeaderboardMetric, Long> statistics = new java.util.EnumMap<>(LeaderboardMetric.class);
        // The per-player write stripe owns this map, including its final shutdown flush.
        final Map<LeaderboardMetric, Long> saved = new java.util.EnumMap<>(LeaderboardMetric.class);

        Visit(UUID player, UUID visit, FencedPlayerWrite lease, String name, long firstPlayed, long started) {
            this.player = player;
            this.visit = visit;
            this.lease = lease;
            this.name = name;
            this.firstPlayed = firstPlayed;
            this.started = started;
        }

        synchronized void recordStatistic(LeaderboardMetric metric, long delta) {
            if (end.get() == null) statistics.merge(metric, delta, (left, right) -> left + Math.min(Long.MAX_VALUE - left, right));
        }

        synchronized Checkpoint sample() {
            return new Checkpoint(elapsed(), System.currentTimeMillis(), Map.copyOf(statistics));
        }

        synchronized Checkpoint finish() {
            Checkpoint existing = end.get();
            if (existing != null) return existing;
            Checkpoint finished = sample();
            end.set(finished);
            return finished;
        }

        long elapsed() {
            return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
        }
    }
}

