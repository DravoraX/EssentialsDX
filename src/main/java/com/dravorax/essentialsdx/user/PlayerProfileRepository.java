package com.dravorax.essentialsdx.user;

import com.dravorax.essentialsdx.leaderboard.LeaderboardMetric;
import com.dravorax.essentialsdx.leaderboard.RankedActivity;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

/** Cached player metadata with coalesced, atomic asynchronous snapshots. */
public final class PlayerProfileRepository implements AutoCloseable {
    private final JavaPlugin plugin;
    private final PlatformScheduler scheduler;
    private final Path file;
    private final ConcurrentHashMap<UUID, Profile> profiles = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Long> sessions = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Map<LeaderboardMetric, Long>> statistics = new ConcurrentHashMap<>();
    private final AtomicBoolean dirty = new AtomicBoolean();
    private final AtomicBoolean writeScheduled = new AtomicBoolean();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final java.util.concurrent.atomic.AtomicLong revision = new java.util.concurrent.atomic.AtomicLong();
    private record Barrier(long revision, java.util.concurrent.CompletableFuture<Void> future) { }
    private final java.util.List<Barrier> barriers = new java.util.ArrayList<>();
    private record Mutation(String kind, UUID id, String name, String nickname, long now,
                            java.util.concurrent.CompletableFuture<Profile> future) { }
    private final java.util.ArrayDeque<Mutation> mutations = new java.util.ArrayDeque<>();
    private boolean durableInFlight;
    private volatile boolean closing;
    private boolean loadedSuccessfully;
    private final java.util.function.LongSupplier clock;
    private Runnable cancelCheckpoints;
    private final java.util.concurrent.locks.ReentrantReadWriteLock admission = new java.util.concurrent.locks.ReentrantReadWriteLock();
    private final com.dravorax.essentialsdx.diagnostics.OperationMetrics metrics =
            com.dravorax.essentialsdx.diagnostics.OperationMetrics.named("profiles-save");

    public PlayerProfileRepository(final JavaPlugin plugin, final PlatformScheduler scheduler,
                                   final String configuredFile) {
        this(plugin, scheduler, configuredFile, System::currentTimeMillis);
    }

    PlayerProfileRepository(final JavaPlugin plugin, final PlatformScheduler scheduler,
                            final String configuredFile, final java.util.function.LongSupplier clock) {
        this.plugin = plugin;
        this.scheduler = scheduler;
        this.clock = clock;
        final Path root = plugin.getDataFolder().toPath().toAbsolutePath().normalize();
        this.file = root.resolve(configuredFile).normalize();
        if (!file.startsWith(root)) {
            throw new IllegalArgumentException("Profile storage path must remain inside the plugin data folder");
        }
    }

    /** One lightweight timer; the callback queues at most one snapshot writer, never performs I/O. */
    public synchronized void startCheckpoints(final int seconds) {
        if (!loadedSuccessfully || closed.get()) throw new IllegalStateException("Profile storage is not open");
        if (seconds < 10 || seconds > 300) throw new IllegalArgumentException("Checkpoint interval must be 10..300 seconds");
        if (cancelCheckpoints != null) throw new IllegalStateException("Profile checkpoints already started");
        cancelCheckpoints = scheduler.runGlobalAtFixedRate(() -> {
            if (!closed.get() && (dirty.get() || !sessions.isEmpty())) markDirty();
        }, seconds * 20L, seconds * 20L, () ->
                plugin.getLogger().severe("Profile checkpoint timer unavailable; periodic retry/playtime checkpointing is inactive"));
    }

    public void load() {
        loadedSuccessfully = false;
        final YamlConfiguration yaml = com.dravorax.essentialsdx.storage.AtomicYamlStore.load(file);
        final ConfigurationSection section = yaml.getConfigurationSection("players");
        if (section == null) {
            if (yaml.contains("players")) throw new IllegalStateException("Invalid players section in " + file);
            loadedSuccessfully = true;
            return;
        }
        final Map<UUID, Profile> loaded = new java.util.LinkedHashMap<>();
        final Map<UUID, Map<LeaderboardMetric, Long>> tracked = new java.util.HashMap<>();
        for (final String rawId : section.getKeys(false)) {
            try {
                final UUID id = UUID.fromString(rawId);
                if (!section.isConfigurationSection(rawId)) throw new IllegalArgumentException("Profile section is missing");
                for (String field : List.of("first-join", "last-seen", "playtime-millis")) {
                    final Object value = section.get(rawId + "." + field);
                    if (!(value instanceof Integer || value instanceof Long) || ((Number) value).longValue() < 0)
                        throw new IllegalArgumentException("Missing or invalid " + field);
                }
                for (String field : List.of("name", "nickname")) {
                    if (section.contains(rawId + "." + field) && !section.isString(rawId + "." + field))
                        throw new IllegalArgumentException("Invalid " + field);
                }
                final Profile profile = new Profile(id,
                        section.getString(rawId + ".name", "Unknown"),
                        section.getLong(rawId + ".first-join", 0L),
                        section.getLong(rawId + ".last-seen", 0L),
                        Math.max(0L, section.getLong(rawId + ".playtime-millis", 0L)),
                        blankToNull(section.getString(rawId + ".nickname")));
                final var metrics = new java.util.EnumMap<LeaderboardMetric, Long>(LeaderboardMetric.class);
                for (var metric : LeaderboardMetric.values()) {
                    if (!metric.tracked()) continue;
                    String path = rawId + ".leaderboards." + metric.key();
                    if (!section.contains(path)) continue;
                    Object amount = section.get(path);
                    if (!(amount instanceof Integer || amount instanceof Long) || ((Number) amount).longValue() < 0) {
                        throw new IllegalArgumentException("Invalid " + path);
                    }
                    if (((Number) amount).longValue() > 0) metrics.put(metric, ((Number) amount).longValue());
                }
                if (!metrics.isEmpty()) tracked.put(id, Map.copyOf(metrics));
                if (loaded.putIfAbsent(id, profile) != null) throw new IllegalArgumentException("Duplicate player UUID");
            } catch (final IllegalArgumentException exception) {
                throw new IllegalStateException("Malformed profile " + rawId + " in " + file + "; original data preserved", exception);
            }
        }
        profiles.clear();
        profiles.putAll(loaded);
        statistics.clear();
        statistics.putAll(tracked);
        loadedSuccessfully = true;
    }

    public Profile join(final UUID id, final String name, final long now) {
        admission.writeLock().lock();
        try {
            if (closed.get()) throw new IllegalStateException("Profile storage is closed");
            if (durableInFlight) throw new IllegalStateException("Use the async profile API while a commit is active");
        final Profile updated = profiles.compute(id, (ignored, current) -> current == null
                ? new Profile(id, name, now, now, 0L, null)
                : new Profile(id, name, current.firstJoin(), now, current.playtimeMillis(), current.nickname()));
        sessions.putIfAbsent(id, now);
        revision.incrementAndGet();
        markDirty();
        return updated;
        } finally { admission.writeLock().unlock(); }
    }

    public void quit(final UUID id, final String name, final long now) {
        admission.writeLock().lock();
        try {
            if (closed.get()) throw new IllegalStateException("Profile storage is closed");
            if (durableInFlight) throw new IllegalStateException("Use the async profile API while a commit is active");
        final long started = sessions.getOrDefault(id, now);
        sessions.remove(id);
        profiles.compute(id, (ignored, current) -> {
            final Profile base = current == null ? new Profile(id, name, now, now, 0L, null) : current;
            return new Profile(id, name, base.firstJoin(), now,
                    base.playtimeMillis() + Math.max(0L, now - started), base.nickname());
        });
        revision.incrementAndGet();
        markDirty();
        } finally { admission.writeLock().unlock(); }
    }

    public void nickname(final UUID id, final String name, final String nickname) {
        admission.writeLock().lock();
        try {
            if (closed.get()) throw new IllegalStateException("Profile storage is closed");
            if (durableInFlight) throw new IllegalStateException("Use the async profile API while a commit is active");
        final long now = clock.getAsLong();
        profiles.compute(id, (ignored, current) -> {
            final Profile base = current == null ? new Profile(id, name, now, now, 0L, null) : current;
            return new Profile(id, name, base.firstJoin(), base.lastSeen(), base.playtimeMillis(),
                    blankToNull(nickname));
        });
        revision.incrementAndGet();
        markDirty();
        } finally { admission.writeLock().unlock(); }
    }

    public void recordStatistic(UUID player, LeaderboardMetric metric, long delta) {
        if (!metric.tracked() || delta <= 0) return;
        admission.readLock().lock();
        try {
            if (closing || closed.get() || !loadedSuccessfully) return;
            statistics.compute(player, (ignored, current) -> {
                var amounts = new java.util.EnumMap<LeaderboardMetric, Long>(LeaderboardMetric.class);
                if (current != null) amounts.putAll(current);
                amounts.merge(metric, delta, (left, right) -> left + Math.min(Long.MAX_VALUE - left, right));
                return Map.copyOf(amounts);
            });
            revision.incrementAndGet();
            dirty.set(true);
        } finally { admission.readLock().unlock(); }
    }

    public List<RankedActivity> top(LeaderboardMetric metric, int limit) {
        long now = clock.getAsLong();
        return RankedActivity.top(limit, accept -> {
            if (metric == LeaderboardMetric.PLAYTIME) {
                profiles.forEach((id, profile) -> accept.accept(new RankedActivity(id, profile.name(), playtimeMillis(id, now))));
            } else if (metric.tracked()) {
                statistics.forEach((id, amounts) -> {
                    var profile = profiles.get(id);
                    long value = amounts.getOrDefault(metric, 0L);
                    if (profile != null && value > 0) accept.accept(new RankedActivity(id, profile.name(), value));
                });
            }
        });
    }

    public Optional<Profile> find(final UUID id) {
        return Optional.ofNullable(profiles.get(id));
    }

    /** A durable acknowledgement barrier for all changes admitted before this call. */
    public java.util.concurrent.CompletableFuture<Void> flushDurably() {
        final var future = new java.util.concurrent.CompletableFuture<Void>();
        admission.writeLock().lock();
        try {
            if (closed.get() || closing || !loadedSuccessfully) return java.util.concurrent.CompletableFuture.failedFuture(
                    new IllegalStateException("Profile storage is not open"));
            if (barriers.size() >= 128) return java.util.concurrent.CompletableFuture.failedFuture(
                    new IllegalStateException("Profile acknowledgement queue is full; retry later"));
            barriers.add(new Barrier(revision.get(), future));
            markDirty();
        } finally { admission.writeLock().unlock(); }
        return future;
    }

    public java.util.concurrent.CompletableFuture<Void> nicknameDurably(UUID id, String name, String nickname) {
        return stage("NICK", id, name, nickname, clock.getAsLong()).thenApply(ignored -> null);
    }

    public java.util.concurrent.CompletableFuture<Profile> joinDurably(UUID id, String name, long now) {
        return stage("JOIN", id, name, null, now);
    }

    public java.util.concurrent.CompletableFuture<Void> quitDurably(UUID id, String name, long now) {
        return stage("QUIT", id, name, null, now).thenApply(ignored -> null);
    }

    private java.util.concurrent.CompletableFuture<Profile> stage(String kind, UUID id, String name, String nickname, long now) {
        java.util.Objects.requireNonNull(id);
        var result = new java.util.concurrent.CompletableFuture<Profile>();
        admission.writeLock().lock();
        try {
            if (closed.get() || closing || !loadedSuccessfully) return java.util.concurrent.CompletableFuture.failedFuture(new IllegalStateException("Profile storage is not open"));
            if (mutations.size() >= 128) return java.util.concurrent.CompletableFuture.failedFuture(new IllegalStateException("Profile write queue is full; no change admitted"));
            mutations.add(new Mutation(kind, id, name, nickname, now, result));
            revision.incrementAndGet(); markDirty();
        } finally { admission.writeLock().unlock(); }
        return result;
    }

    private void rejectMutations(Throwable failure) {
        final List<Mutation> rejected;
        admission.writeLock().lock();
        try { rejected = List.copyOf(mutations); mutations.clear(); }
        finally { admission.writeLock().unlock(); }
        rejected.forEach(mutation -> mutation.future().completeExceptionally(failure));
    }

    private void settleBarriers(long savedRevision, Throwable failure) {
        final var completed = new ArrayList<Barrier>();
        admission.writeLock().lock();
        try {
            barriers.removeIf(barrier -> {
                if (failure != null || barrier.revision() <= savedRevision) { completed.add(barrier); return true; }
                return false;
            });
        } finally { admission.writeLock().unlock(); }
        for (Barrier barrier : completed) {
            if (failure == null) barrier.future().complete(null); else barrier.future().completeExceptionally(failure);
        }
    }

    public Optional<Profile> findByName(final String name) {
        return profiles.values().stream()
                .filter(profile -> profile.name().equalsIgnoreCase(name))
                .max(Comparator.comparingLong(Profile::lastSeen));
    }

    public long playtimeMillis(final UUID id, final long now) {
        final Profile profile = profiles.get(id);
        if (profile == null) {
            return 0L;
        }
        final Long started = sessions.get(id);
        return profile.playtimeMillis() + (started == null ? 0L : Math.max(0L, now - started));
    }

    private void markDirty() {
        if (closed.get()) {
            return;
        }
        dirty.set(true);
        if (closing) return;
        if (writeScheduled.compareAndSet(false, true)) {
            metrics.queue();
            try {
                scheduler.runAsync(this::persistOnce, () -> {
                    metrics.dequeue();
                    writeScheduled.set(false);
                    settleBarriers(-1, new IllegalStateException("Profile worker was not admitted; no durable acknowledgement"));
                    rejectMutations(new IllegalStateException("Profile worker was not admitted; no metadata published"));
                });
            } catch (java.util.concurrent.RejectedExecutionException rejected) {
                // PlatformScheduler already invoked rejection cleanup. Keep dirty state for the timer.
                plugin.getLogger().warning("Profile writer admission rejected; will retry at the next checkpoint");
            }
        }
    }

    private synchronized void persistOnce() {
        if (closed.get()) { metrics.dequeue(); writeScheduled.set(false); return; }
        boolean successful = false;
        List<Mutation> batch = List.of();
        try {
            if (!dirty.getAndSet(false)) {
                successful = true;
                return;
            }
            // The start revision is a lower bound: every preceding change appears in this snapshot,
            // even if later changes are included as the weak iterator progresses.
            final long savedRevision;
            final Map<UUID, Profile> proposed;
            final Map<UUID, Long> proposedSessions;
            admission.writeLock().lock();
            try {
                savedRevision = revision.get(); batch = List.copyOf(mutations); mutations.clear(); durableInFlight = true;
                proposed = new java.util.LinkedHashMap<>(profiles); proposedSessions = new java.util.HashMap<>(sessions);
            } finally { admission.writeLock().unlock(); }
            for (Mutation mutation : batch) {
                Profile current = proposed.get(mutation.id());
                Profile base = current == null ? new Profile(mutation.id(), mutation.name(), mutation.now(), mutation.now(), 0, null) : current;
                switch (mutation.kind()) {
                    case "JOIN" -> {
                        proposed.put(mutation.id(), new Profile(base.id(), mutation.name(), base.firstJoin(), mutation.now(), base.playtimeMillis(), base.nickname()));
                        proposedSessions.putIfAbsent(mutation.id(), mutation.now());
                    }
                    case "QUIT" -> {
                        Long started = proposedSessions.remove(mutation.id());
                        proposed.put(mutation.id(), new Profile(base.id(), mutation.name(), base.firstJoin(), mutation.now(),
                                base.playtimeMillis() + (started == null ? 0 : Math.max(0, mutation.now() - started)), base.nickname()));
                    }
                    case "NICK" -> proposed.put(mutation.id(), new Profile(base.id(), mutation.name(), base.firstJoin(), base.lastSeen(), base.playtimeMillis(), blankToNull(mutation.nickname())));
                    default -> throw new IllegalStateException("Unknown profile mutation");
                }
            }
            long now = clock.getAsLong();
            List<Profile> snapshot = proposed.values().stream().map(profile -> {
                Long started = proposedSessions.get(profile.id());
                return started == null ? profile : new Profile(profile.id(), profile.name(), profile.firstJoin(), Math.max(profile.lastSeen(), now),
                        profile.playtimeMillis() + Math.max(0, now - started), profile.nickname());
            }).toList();
            write(snapshot);
            admission.writeLock().lock();
            try {
                for (Mutation mutation : batch) {
                    profiles.put(mutation.id(), proposed.get(mutation.id()));
                    Long started = proposedSessions.get(mutation.id());
                    if (started == null) sessions.remove(mutation.id()); else sessions.put(mutation.id(), started);
                }
                durableInFlight = false;
            } finally { admission.writeLock().unlock(); }
            settleBarriers(savedRevision, null);
            for (Mutation mutation : batch) mutation.future().complete(proposed.get(mutation.id()));
            successful = true;
        } catch (final IOException | RuntimeException exception) {
            dirty.set(true);
            settleBarriers(-1, exception);
            for (Mutation mutation : batch) mutation.future().completeExceptionally(exception);
            plugin.getLogger().log(Level.SEVERE,
                    "Could not persist player profiles; committed cache retained, staged actions rejected. Check storage before retrying.", exception);
        } finally {
            admission.writeLock().lock(); try { durableInFlight = false; } finally { admission.writeLock().unlock(); }
            metrics.dequeue();
            writeScheduled.set(false);
            if (successful && dirty.get() && !closing && !closed.get()) {
                markDirty();
            }
        }
    }

    /** Snapshot session elapsed time without advancing the live baseline (avoids double-counting). */
    private List<Profile> checkpointSnapshot() {
        final long now = clock.getAsLong();
        final List<Profile> result = new ArrayList<>(profiles.size());
        // The cache iterator is weakly consistent. Lock only while capturing one
        // player's profile/session pair, so a large database does not pause joins.
        for (final UUID id : profiles.keySet()) {
            admission.readLock().lock();
            try {
                final Profile profile = profiles.get(id);
                if (profile == null) continue;
                final Long started = sessions.get(id);
                result.add(started == null ? profile : new Profile(id, profile.name(),
                        profile.firstJoin(), Math.max(profile.lastSeen(), now),
                        profile.playtimeMillis() + Math.max(0L, now - started), profile.nickname()));
            } finally { admission.readLock().unlock(); }
        }
        return result;
    }

    private synchronized void write(final List<Profile> snapshot) throws IOException {
        final YamlConfiguration yaml = new YamlConfiguration();
        snapshot.stream().sorted(Comparator.comparing(Profile::id)).forEach(profile -> {
            final String root = "players." + profile.id();
            yaml.set(root + ".name", profile.name());
            yaml.set(root + ".first-join", profile.firstJoin());
            yaml.set(root + ".last-seen", profile.lastSeen());
            yaml.set(root + ".playtime-millis", profile.playtimeMillis());
            yaml.set(root + ".nickname", profile.nickname());
            statistics.getOrDefault(profile.id(), Map.of()).forEach((metric, value) ->
                    yaml.set(root + ".leaderboards." + metric.key(), value));
        });
        com.dravorax.essentialsdx.storage.AtomicYamlStore.write(file, yaml.saveToString(), "profiles-save");
    }

    @Override
    public synchronized void close() {
        if (!loadedSuccessfully || closed.get()) return;
        admission.writeLock().lock(); try { closing = true; } finally { admission.writeLock().unlock(); }
        // Accepted changes either commit before shutdown flush or complete with a failure; never silently vanish.
        if (!mutations.isEmpty()) persistOnce();
        if (cancelCheckpoints != null) {
            try { cancelCheckpoints.run(); }
            catch (RuntimeException failure) {
                plugin.getLogger().log(Level.WARNING, "Could not cancel profile checkpoint timer; closing storage anyway", failure);
            } finally { cancelCheckpoints = null; }
        }
        admission.writeLock().lock();
        try {
        final long now = clock.getAsLong();
        for (final Map.Entry<UUID, Long> entry : List.copyOf(sessions.entrySet())) {
            final Profile profile = profiles.get(entry.getKey());
            quit(entry.getKey(), profile == null ? "Unknown" : profile.name(), now);
        }
        closed.set(true);
        } finally { admission.writeLock().unlock(); }
        try {
            dirty.set(false);
            write(new ArrayList<>(profiles.values()));
            settleBarriers(Long.MAX_VALUE, null);
        } catch (final IOException | RuntimeException exception) {
            settleBarriers(-1, exception);
            plugin.getLogger().log(Level.SEVERE, "Could not flush player profiles during shutdown", exception);
        }
        rejectMutations(new IllegalStateException("Profile storage closed before committing this change"));
    }

    private static String blankToNull(final String value) {
        return value == null || value.isBlank() ? null : value;
    }

    public record Profile(UUID id, String name, long firstJoin, long lastSeen,
                          long playtimeMillis, String nickname) {
        public Profile {
            if (id == null) {
                throw new IllegalArgumentException("id is required");
            }
            name = name == null || name.isBlank() ? "Unknown" : name;
            firstJoin = Math.max(0L, firstJoin);
            lastSeen = Math.max(0L, lastSeen);
            playtimeMillis = Math.max(0L, playtimeMillis);
        }
    }
}
