package com.dravorax.essentialsdx.settings;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import org.bukkit.configuration.ConfigurationSection;

/** Fast privacy reads with durable changes in the worker's selected settings store. */
public final class PlayerPreferences implements AutoCloseable {
    public static final String CONFIG = "modules/settings/config.yml";
    public static final String DATA = "modules/settings/data/preferences.sqlite";
    private final ConfigurationManager configs;
    private final PlatformScheduler scheduler;
    private final Connection db;
    private final SharedStore shared;
    private final Map<UUID, Map<Preference, Boolean>> cache = new ConcurrentHashMap<>();
    private final Map<UUID, SharedSession> sessions = new ConcurrentHashMap<>();
    private final Semaphore writes = new Semaphore(32);
    private volatile boolean closed;
    private final java.util.concurrent.atomic.AtomicIntegerArray optOuts =
            new java.util.concurrent.atomic.AtomicIntegerArray(Preference.values().length);

    /** Shared reads and writes use the backend owner's bounded queue. Changes must fence the player in the commit. */
    public interface SharedStore {
        CompletableFuture<Map<Preference, Boolean>> load(UUID player);
        CompletableFuture<SharedChange> change(UUID player, Preference option, boolean expected, boolean next, boolean fallback);
        default boolean supports(Preference option) { return true; }
    }

    public record SharedChange(boolean applied, Map<Preference, Boolean> values) {
        public SharedChange { values = Map.copyOf(values); }
    }

    private static final class SharedSession {
        final CompletableFuture<Boolean> loaded = new CompletableFuture<>();
        volatile Map<Preference, Boolean> values;
    }

    public PlayerPreferences(ConfigurationManager configs, PlatformScheduler scheduler, Path file) throws SQLException {
        this.configs = configs;
        this.scheduler = scheduler;
        this.shared = null;
        var absolute = file.toAbsolutePath().normalize();
        try {
            Files.createDirectories(absolute.getParent());
            if (Files.isSymbolicLink(absolute) || Files.isSymbolicLink(absolute.getParent())) {
                throw new IOException("Player preferences must use local, non-symbolic storage");
            }
            if (!Files.exists(absolute) && (Files.exists(Path.of(absolute + "-wal")) || Files.exists(Path.of(absolute + "-shm")))) {
                throw new IOException("Missing settings database with recovery sidecars");
            }
        } catch (IOException failure) {
            throw new SQLException("Cannot safely open player preferences", failure);
        }
        var connection = DriverManager.getConnection("jdbc:sqlite:" + absolute);
        try (var sql = connection.createStatement()) {
            sql.execute("PRAGMA busy_timeout=3000");
            sql.execute("PRAGMA journal_mode=WAL");
            sql.execute("PRAGMA synchronous=FULL");
            sql.execute("CREATE TABLE IF NOT EXISTS player_preferences (player TEXT NOT NULL, option TEXT NOT NULL, "
                    + "enabled INTEGER NOT NULL CHECK(enabled IN (0,1)), PRIMARY KEY(player,option))");
            try (var results = sql.executeQuery("SELECT player,option,enabled FROM player_preferences")) {
                var loaded = new java.util.HashMap<UUID, Map<Preference, Boolean>>();
                while (results.next()) {
                    var option = option(results.getString(2));
                    if (option != null) loaded.computeIfAbsent(UUID.fromString(results.getString(1)), ignored -> new EnumMap<>(Preference.class))
                            .put(option, results.getBoolean(3));
                }
                loaded.forEach((id, options) -> cache.put(id, Map.copyOf(options)));
                loaded.values().forEach(options -> options.forEach((option, enabled) -> {
                    if (!enabled) optOuts.incrementAndGet(option.ordinal());
                }));
            }
        } catch (SQLException | RuntimeException failure) {
            try { connection.close(); } catch (SQLException problem) { failure.addSuppressed(problem); }
            throw failure;
        }
        db = connection;
    }

    public PlayerPreferences(ConfigurationManager configs, PlatformScheduler scheduler, SharedStore shared) {
        this.configs = configs;
        this.scheduler = scheduler;
        this.shared = Objects.requireNonNull(shared);
        this.db = null;
    }

    static Preference option(String key) {
        for (Preference option : Preference.values()) if (option.key().equals(key)) return option;
        return null;
    }

    public boolean available(Preference option) {
        var config = configs.file(CONFIG);
        return !closed && (shared == null || shared.supports(option)) && config.getBoolean("enabled", true)
                && config.getBoolean("options." + option.key() + ".enabled", option != Preference.MOB_SPAWNS);
    }

    public boolean on(UUID player, Preference option) {
        var session = shared == null ? null : sessions.get(player);
        var saved = shared == null ? cache.get(player) : session == null ? null : session.values;
        if (shared != null && saved == null) return option == Preference.MOB_SPAWNS;
        var value = saved == null ? null : saved.get(option);
        return value != null ? value : fallback(option);
    }

    private boolean fallback(Preference option) {
        return configs.file(CONFIG).getBoolean("options." + option.key() + ".default", option.defaultOn);
    }

    public static boolean permits(com.dravorax.essentialsdx.messaging.MessageService messages, UUID player, Preference option) {
        PlayerPreferences settings = messages.preferences();
        return settings == null || settings.allows(player, option);
    }

    /** Disabled options apply the underlying feature's normal behavior. */
    public boolean allows(UUID player, Preference option) {
        return !available(option) || on(player, option);
    }

    boolean hasOptOut(Preference option) {
        return (shared != null && option == Preference.CHAT) || optOuts.get(option.ordinal()) > 0 || !fallback(option);
    }

    /** Shared snapshots are session-local. A replacement or transfer must hydrate before displaying settings. */
    public boolean ready(UUID player) {
        if (closed) return false;
        if (shared == null) return true;
        var session = sessions.get(player);
        return session != null && session.values != null;
    }

    public CompletableFuture<Boolean> refresh(UUID player) {
        if (shared == null) return CompletableFuture.completedFuture(!closed);
        final SharedSession created;
        synchronized (this) {
            if (closed) return CompletableFuture.completedFuture(false);
            var current = sessions.get(player);
            if (current != null) return current.loaded;
            created = new SharedSession();
            sessions.put(player, created);
        }
        try {
            shared.load(player).whenComplete((saved, failure) -> finishLoad(player, created, saved, failure));
        } catch (RuntimeException failure) {
            finishLoad(player, created, null, failure);
        }
        return created.loaded;
    }

    private void finishLoad(UUID player, SharedSession session, Map<Preference, Boolean> saved, Throwable failure) {
        synchronized (this) {
            if (closed || sessions.get(player) != session) return;
            if (failure != null || saved == null) {
                sessions.remove(player);
            } else {
                try {
                    replace(session, saved);
                } catch (RuntimeException invalid) {
                    failure = invalid;
                    sessions.remove(player);
                }
            }
        }
        if (failure != null) session.loaded.completeExceptionally(failure);
        else session.loaded.complete(saved != null);
    }

    public void retire(UUID player) {
        if (shared == null) return;
        final SharedSession removed;
        synchronized (this) {
            removed = sessions.remove(player);
            if (removed == null) return;
            replace(removed, null);
        }
        removed.loaded.complete(false);
    }

    private void replace(SharedSession session, Map<Preference, Boolean> next) {
        var previous = session.values;
        var immutable = next == null ? null : Map.copyOf(next);
        session.values = immutable;
        for (Preference option : Preference.values()) {
            boolean wasOff = previous != null && Boolean.FALSE.equals(previous.get(option));
            boolean nowOff = immutable != null && Boolean.FALSE.equals(immutable.get(option));
            if (wasOff != nowOff) optOuts.addAndGet(option.ordinal(), nowOff ? 1 : -1);
        }
    }

    public CompletableFuture<Boolean> change(UUID player, Preference option, boolean prior, boolean next) {
        if (!available(option)) {
            return CompletableFuture.failedFuture(new IllegalStateException("Settings unavailable"));
        }
        if (shared != null) return changeShared(player, option, prior, next);
        if (!writes.tryAcquire()) {
            return CompletableFuture.failedFuture(new IllegalStateException("Settings unavailable or busy"));
        }
        var result = new CompletableFuture<Boolean>();
        Runnable rejected = () -> {
            writes.release();
            result.completeExceptionally(new IllegalStateException("Settings save could not start"));
        };
        try {
            scheduler.runAsync(() -> {
                try {
                    result.complete(commit(player, option, prior, next));
                } catch (SQLException | RuntimeException failure) {
                    result.completeExceptionally(failure);
                } finally {
                    writes.release();
                }
            }, rejected);
        } catch (RejectedExecutionException ignored) {
            // The scheduler already ran the rejection callback.
        }
        return result;
    }

    private CompletableFuture<Boolean> changeShared(UUID player, Preference option, boolean prior, boolean next) {
        var session = sessions.get(player);
        if (session == null || session.values == null) return CompletableFuture.completedFuture(false);
        try {
            return shared.change(player, option, prior, next, fallback(option)).thenApply(result -> {
                synchronized (this) {
                    if (closed || sessions.get(player) != session) return false;
                    replace(session, result.values());
                    return result.applied();
                }
            });
        } catch (RuntimeException failure) {
            return CompletableFuture.failedFuture(failure);
        }
    }

    private synchronized boolean commit(UUID player, Preference option, boolean prior, boolean next) throws SQLException {
        if (closed || !available(option) || on(player, option) != prior) return false;
        try (var update = db.prepareStatement("INSERT INTO player_preferences(player,option,enabled) VALUES (?,?,?) "
                + "ON CONFLICT(player,option) DO UPDATE SET enabled=excluded.enabled")) {
            update.setString(1, player.toString());
            update.setString(2, option.key());
            update.setBoolean(3, next);
            update.executeUpdate();
        }
        var snapshot = new EnumMap<Preference, Boolean>(Preference.class);
        snapshot.putAll(cache.getOrDefault(player, Map.of()));
        Boolean previous = snapshot.put(option, next);
        cache.put(player, Map.copyOf(snapshot));
        boolean hadOptedOut = Boolean.FALSE.equals(previous);
        if (hadOptedOut != !next) optOuts.addAndGet(option.ordinal(), next ? -1 : 1);
        return true;
    }

    public static void validate(ConfigurationSection config, java.util.List<String> issues) {
        if (config == null) return;
        int radius = config.getInt("mob-spawn-radius", 64);
        if (config.contains("mob-spawn-radius") && !config.isInt("mob-spawn-radius") || radius < 24 || radius > 96)
            issues.add(CONFIG + " mob-spawn-radius must be an integer from 24 to 96.");
        for (Preference preference : Preference.values()) {
            for (String flag : java.util.List.of("enabled", "default")) {
                String path = "options." + preference.key() + "." + flag;
                if (config.contains(path) && !config.isBoolean(path)) issues.add(CONFIG + " " + path + " must be true or false.");
            }
        }
    }

    @Override public synchronized void close() {
        closed = true;
        cache.clear();
        var pending = java.util.List.copyOf(sessions.values());
        sessions.clear();
        pending.forEach(session -> session.loaded.complete(false));
        if (db != null) {
            try { db.close(); } catch (SQLException failure) { throw new IllegalStateException("Settings storage could not close", failure); }
        }
    }
}
