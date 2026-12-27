package com.dravorax.essentialsdx.user;

import com.dravorax.essentialsdx.diagnostics.OperationMetrics;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/** Cached movement preferences, published only after a durable save. */
public final class PlayerSpeedRepository implements AutoCloseable {
    public static final String FILE = "modules/utility/data/speeds.sqlite";
    public enum Mode { WALK, FLY }
    public record Speeds(Integer walk, Integer fly) {
        public Speeds { validate(walk); validate(fly); }
        public Integer level(Mode mode) { return mode == Mode.WALK ? walk : fly; }
        Speeds with(Mode mode, Integer level) {
            return mode == Mode.WALK ? new Speeds(level, fly) : new Speeds(walk, level);
        }
    }
    private static final Speeds EMPTY = new Speeds(null, null);
    private final PlatformScheduler scheduler;
    private final Connection connection;
    private final FileChannel lockChannel;
    private final FileLock fileLock;
    private final SharedStore shared;
    private final Object ioLock = new Object();
    private final ConcurrentHashMap<UUID, Speeds> cache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, SharedSession> sessions = new ConcurrentHashMap<>();
    private final AtomicBoolean busy = new AtomicBoolean();
    private final AtomicBoolean closed = new AtomicBoolean();
    private volatile boolean uncertain;
    private final OperationMetrics metrics = OperationMetrics.named("speeds-save");

    /** Operations use the regional writer queue. A write must use the same transaction as its player fence. */
    public interface SharedStore {
        CompletableFuture<Speeds> load(UUID player);
        CompletableFuture<Speeds> change(UUID player, Mode mode, Integer level);
    }

    private static final class SharedSession {
        volatile Speeds current;
        CompletableFuture<Speeds> pendingLoad;
        long issued;
        long published;
    }

    public PlayerSpeedRepository(Path database, PlatformScheduler scheduler) throws SQLException {
        this.scheduler = Objects.requireNonNull(scheduler);
        this.shared = null;
        Connection opened = null;
        FileChannel channel = null;
        FileLock acquired = null;
        try {
            Path absolute = database.toAbsolutePath().normalize();
            Files.createDirectories(absolute.getParent());
            if (!Files.exists(absolute) && (Files.exists(Path.of(absolute + "-wal"))
                    || Files.exists(Path.of(absolute + "-shm")) || Files.exists(Path.of(absolute + "-journal"))))
                throw new IOException("Speed database missing but recovery sidecars remain; restore reviewed data first");
            channel = FileChannel.open(Path.of(absolute + ".lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
            acquired = channel.tryLock();
            if (acquired == null) throw new IOException("Speed database already owned by another process");
            opened = DriverManager.getConnection("jdbc:sqlite:" + absolute);
            try (var sql = opened.createStatement()) {
                sql.execute("PRAGMA busy_timeout=5000");
                sql.execute("PRAGMA journal_mode=WAL");
                sql.execute("PRAGMA synchronous=FULL");
                sql.execute("CREATE TABLE IF NOT EXISTS speed_metadata(key TEXT PRIMARY KEY, value TEXT NOT NULL)");
                sql.execute("INSERT OR IGNORE INTO speed_metadata VALUES('schema_version','1')");
                try (var version = sql.executeQuery("SELECT value FROM speed_metadata WHERE key='schema_version'")) {
                    if (!version.next() || !"1".equals(version.getString(1)))
                        throw new SQLException("Unsupported speed schema; use the matching plugin version");
                }
                sql.execute("CREATE TABLE IF NOT EXISTS player_speeds(player TEXT NOT NULL PRIMARY KEY,"
                        + " walk INTEGER CHECK(walk IS NULL OR (typeof(walk)='integer' AND walk BETWEEN 1 AND 10)),"
                        + " fly INTEGER CHECK(fly IS NULL OR (typeof(fly)='integer' AND fly BETWEEN 1 AND 10)))");
                try (var rows = sql.executeQuery("SELECT player,walk,fly FROM player_speeds")) {
                    while (rows.next()) {
                        String rawId = rows.getString(1);
                        UUID id = UUID.fromString(rawId);
                        if (!id.toString().equals(rawId)) throw new SQLException("Non-canonical speed UUID");
                        var speeds = new Speeds(readLevel(rows.getObject(2)), readLevel(rows.getObject(3)));
                        if (cache.putIfAbsent(id, speeds) != null) throw new SQLException("Duplicate speed UUID");
                    }
                }
            }
        } catch (IOException | SQLException | RuntimeException failure) {
            if (opened != null) try { opened.close(); } catch (SQLException suppressed) { failure.addSuppressed(suppressed); }
            if (acquired != null) try { acquired.release(); } catch (IOException suppressed) { failure.addSuppressed(suppressed); }
            if (channel != null) try { channel.close(); } catch (IOException suppressed) { failure.addSuppressed(suppressed); }
            throw new SQLException("Cannot safely open speed preferences; original data preserved", failure);
        }
        connection = opened;
        lockChannel = channel;
        fileLock = acquired;
    }

    public PlayerSpeedRepository(PlatformScheduler scheduler, SharedStore shared) {
        this.scheduler = Objects.requireNonNull(scheduler);
        this.shared = Objects.requireNonNull(shared);
        this.connection = null;
        this.lockChannel = null;
        this.fileLock = null;
    }

    public Optional<Speeds> find(UUID player) {
        if (!available()) return Optional.empty();
        if (shared == null) return Optional.ofNullable(cache.get(player));
        var session = sessions.get(player);
        return Optional.ofNullable(session == null ? null : session.current);
    }
    public boolean available() { return !closed.get() && !uncertain; }

    /** Hydrate the active regional session before applying speeds on arrival. */
    public CompletableFuture<Speeds> refresh(UUID player) {
        if (shared == null) return CompletableFuture.completedFuture(find(player).orElse(EMPTY));
        final SharedSession session;
        final CompletableFuture<Speeds> result;
        final long sequence;
        synchronized (ioLock) {
            if (closed.get()) return unavailable();
            session = sessions.computeIfAbsent(player, ignored -> new SharedSession());
            if (session.current != null) return CompletableFuture.completedFuture(session.current);
            if (session.pendingLoad != null) return session.pendingLoad;
            result = new CompletableFuture<>();
            session.pendingLoad = result;
            sequence = ++session.issued;
        }
        try {
            shared.load(player).whenComplete((saved, failure) -> finishLoad(player, session, sequence, result, saved, failure));
        } catch (RuntimeException failure) {
            finishLoad(player, session, sequence, result, null, failure);
        }
        return result;
    }

    private void finishLoad(UUID player, SharedSession session, long sequence, CompletableFuture<Speeds> result,
                            Speeds saved, Throwable failure) {
        Speeds published = null;
        synchronized (ioLock) {
            if (sessions.get(player) == session) {
                session.pendingLoad = null;
                if (failure == null && saved != null) published = publish(session, sequence, saved);
            }
        }
        if (published != null) result.complete(published);
        else result.completeExceptionally(failure == null ? new IllegalStateException("Speed session unavailable") : failure);
    }

    public void retire(UUID player) {
        if (shared == null) return;
        CompletableFuture<Speeds> pending;
        synchronized (ioLock) {
            var retired = sessions.remove(player);
            if (retired == null) return;
            pending = retired.pendingLoad;
        }
        if (pending != null) pending.completeExceptionally(new IllegalStateException("Speed session ended"));
    }

    /** Rejects saturation rather than growing a write queue. Null resets only the selected mode. */
    public CompletableFuture<Speeds> change(UUID player, Mode mode, Integer level) {
        Objects.requireNonNull(player); Objects.requireNonNull(mode); validate(level);
        if (shared != null) return changeShared(player, mode, level);
        if (closed.get() || uncertain || !busy.compareAndSet(false, true))
            return CompletableFuture.failedFuture(new IllegalStateException("Speed storage unavailable or saving; retry shortly"));
        var result = new CompletableFuture<Speeds>();
        metrics.queue();
        Runnable rejected = () -> {
            busy.set(false);
            metrics.dequeue();
            result.completeExceptionally(new IllegalStateException("Speed save could not start"));
        };
        try {
            scheduler.runAsync(() -> {
                Speeds saved = null;
                Exception failure = null;
                long started = System.nanoTime();
                try {
                    synchronized (ioLock) {
                        if (closed.get() || uncertain) throw new IllegalStateException("Speed storage unavailable");
                        saved = cache.getOrDefault(player, EMPTY).with(mode, level);
                        persist(player, saved);
                        if (saved.equals(EMPTY)) cache.remove(player);
                        else cache.put(player, saved);
                    }
                } catch (Exception problem) {
                    failure = problem;
                    java.util.logging.Logger.getLogger("EssentialsDX").log(java.util.logging.Level.WARNING,
                            "Speed preference save not confirmed; current session speed unchanged."
                                    + (uncertain ? " Commit acknowledgement uncertain; storage paused until restart/review." : ""), problem);
                }
                finally {
                    metrics.record(System.nanoTime() - started, failure == null);
                    metrics.dequeue();
                    busy.set(false);
                }
                if (failure == null) result.complete(saved);
                else result.completeExceptionally(failure);
            }, rejected);
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
            // PlatformScheduler invokes rejected exactly once before propagating saturation.
        }
        return result;
    }

    private CompletableFuture<Speeds> changeShared(UUID player, Mode mode, Integer level) {
        final SharedSession session;
        final long sequence;
        synchronized (ioLock) {
            if (closed.get()) return unavailable();
            session = sessions.computeIfAbsent(player, ignored -> new SharedSession());
            sequence = ++session.issued;
        }
        try {
            return shared.change(player, mode, level).thenApply(saved -> {
                synchronized (ioLock) {
                    if (sessions.get(player) != session) throw new IllegalStateException("Speed session ended");
                    publish(session, sequence, Objects.requireNonNull(saved));
                    return saved;
                }
            });
        } catch (RuntimeException failure) {
            return CompletableFuture.failedFuture(failure);
        }
    }

    private static CompletableFuture<Speeds> unavailable() {
        return CompletableFuture.failedFuture(new IllegalStateException("Speed storage unavailable"));
    }

    private static Speeds publish(SharedSession session, long sequence, Speeds saved) {
        if (sequence > session.published) {
            session.current = saved;
            session.published = sequence;
        }
        return session.current;
    }

    private void persist(UUID player, Speeds speeds) throws SQLException {
        boolean committing = false;
        connection.setAutoCommit(false);
        try {
            if (speeds.equals(EMPTY)) {
                try (var sql = connection.prepareStatement("DELETE FROM player_speeds WHERE player=?")) {
                    sql.setString(1, player.toString()); sql.executeUpdate();
                }
            } else {
                try (var sql = connection.prepareStatement("INSERT INTO player_speeds(player,walk,fly) VALUES(?,?,?)"
                        + " ON CONFLICT(player) DO UPDATE SET walk=excluded.walk,fly=excluded.fly")) {
                    sql.setString(1, player.toString()); sql.setObject(2, speeds.walk()); sql.setObject(3, speeds.fly());
                    sql.executeUpdate();
                }
            }
            committing = true;
            connection.commit();
        } catch (SQLException failure) {
            // A thrown COMMIT can have an uncertain acknowledgement. Never use stale cache or silently retry.
            if (committing) uncertain = true;
            try { connection.rollback(); } catch (SQLException rollback) { uncertain = true; failure.addSuppressed(rollback); }
            throw failure;
        } finally {
            try { connection.setAutoCommit(true); }
            catch (SQLException failure) { uncertain = true; throw failure; }
        }
    }

    private static Integer readLevel(Object value) throws SQLException {
        if (value == null) return null;
        if (!(value instanceof Integer || value instanceof Long) || ((Number) value).longValue() < 1
                || ((Number) value).longValue() > 10) throw new SQLException("Invalid saved speed level");
        return ((Number) value).intValue();
    }
    private static void validate(Integer level) {
        if (level != null && (level < 1 || level > 10)) throw new IllegalArgumentException("Speed level must be 1..10");
    }

    @Override public void close() {
        if (shared != null) {
            final java.util.List<SharedSession> active;
            synchronized (ioLock) {
                if (!closed.compareAndSet(false, true)) return;
                active = java.util.List.copyOf(sessions.values());
                sessions.clear();
            }
            for (var session : active)
                if (session.pendingLoad != null) session.pendingLoad.completeExceptionally(new IllegalStateException("Speed storage closed"));
            return;
        }
        synchronized (ioLock) {
            if (!closed.compareAndSet(false, true)) return;
            try { connection.close(); }
            catch (SQLException failure) { throw new IllegalStateException("Cannot close speed database", failure); }
            finally {
                cache.clear();
                try { fileLock.release(); }
                catch (IOException failure) { throw new IllegalStateException("Cannot release speed database lock", failure); }
                finally {
                    try { lockChannel.close(); }
                    catch (IOException failure) { throw new IllegalStateException("Cannot close speed database lock", failure); }
                }
            }
        }
    }
}
