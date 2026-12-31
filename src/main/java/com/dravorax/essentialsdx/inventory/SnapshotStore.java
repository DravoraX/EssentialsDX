package com.dravorax.essentialsdx.inventory;

import java.nio.file.*;
import java.sql.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/** One bounded worker per backend. No Bukkit objects or mutable inventories enter the SQL queue. */
public final class SnapshotStore implements AutoCloseable {
    @FunctionalInterface public interface Sql<T> { T run(Connection connection) throws SQLException; }
    public interface Database { <T> T transaction(Sql<T> work); }

    public static Database sqlite(Path file) {
        return new Database() {
            @Override public <T> T transaction(Sql<T> work) {
                try {
                    Files.createDirectories(file.getParent());
                    try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + file.toAbsolutePath())) {
                        try (var s = c.createStatement()) {
                            s.execute("PRAGMA busy_timeout=3000");
                            s.execute("PRAGMA synchronous=FULL");
                        }
                        c.setAutoCommit(false);
                        try {
                            T value = work.run(c);
                            c.commit();
                            return value;
                        } catch (SQLException | RuntimeException error) {
                            c.rollback();
                            throw error;
                        }
                    }
                } catch (SQLException | java.io.IOException error) {
                    throw new IllegalStateException("Snapshot storage unavailable", error);
                }
            }
        };
    }

    enum Reason { DEATH, JOIN, QUIT, ENDER_CHEST, PERIODIC, MANUAL, BEFORE_RESTORE }
    record Entry(UUID id, UUID owner, String name, long time, Reason reason, String server, String world,
                 int inventory, int chest, String actor) {}
    record History(UUID owner, List<Entry> entries, boolean ambiguous) {}
    private static final String COLUMNS = "id,owner_id,player_name,saved_at,reason,server_id,world_name,inventory_count,chest_count,actor";
    private final Database db;
    private final ThreadPoolExecutor io = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(256), Thread.ofPlatform().daemon().name("EssentialsDX-snapshots").factory());
    private final AtomicLong queuedBytes = new AtomicLong();
    private boolean initialized;
    private long lastCleanup;

    SnapshotStore(Database db) { this.db = db; }

    private static void schema(Connection c) throws SQLException {
        try (var s = c.createStatement()) {
            // Serialize simultaneous first joins on different workers using the regional bootstrap lock.
            if ("PostgreSQL".equals(c.getMetaData().getDatabaseProductName()))
                s.execute("SELECT pg_advisory_xact_lock(1942218501)");
            s.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS edx_inventory_snapshots (
                        id TEXT PRIMARY KEY, owner_id TEXT NOT NULL, player_name TEXT NOT NULL,
                        saved_at BIGINT NOT NULL, reason TEXT NOT NULL, server_id TEXT NOT NULL,
                        world_name TEXT NOT NULL, inventory_count INTEGER NOT NULL, chest_count INTEGER NOT NULL,
                        actor TEXT NOT NULL, payload BYTEA NOT NULL)
                    """);
            s.executeUpdate("CREATE INDEX IF NOT EXISTS edx_inventory_owner ON edx_inventory_snapshots(owner_id,saved_at DESC,id DESC)");
            s.executeUpdate("CREATE INDEX IF NOT EXISTS edx_inventory_name ON edx_inventory_snapshots(lower(player_name))");
            s.executeUpdate("CREATE INDEX IF NOT EXISTS edx_inventory_age ON edx_inventory_snapshots(saved_at)");
        }
    }

    private <T> CompletableFuture<T> submit(int size, Sql<T> action) {
        var result = new CompletableFuture<T>();
        if (queuedBytes.addAndGet(size) > 32L * 1024 * 1024) {
            queuedBytes.addAndGet(-size);
            return CompletableFuture.failedFuture(new RejectedExecutionException("Snapshot queue byte limit"));
        }
        try {
            io.execute(() -> {
                try {
                    if (!initialized) {
                        db.transaction(c -> { schema(c); return null; });
                        initialized = true;
                    }
                    result.complete(db.transaction(action));
                } catch (RuntimeException error) {
                    result.completeExceptionally(error);
                } finally {
                    queuedBytes.addAndGet(-size);
                }
            });
        } catch (RejectedExecutionException full) {
            queuedBytes.addAndGet(-size);
            result.completeExceptionally(full);
        }
        return result;
    }

    CompletableFuture<Boolean> save(Entry row, byte[] payload, int keep, int days) {
        if (keep < 2 || days < 1 || payload.length == 0 || payload.length > SnapshotCodec.MAX_BYTES)
            throw new IllegalArgumentException("Invalid snapshot limits");
        return submit(payload.length, c -> {
            long now = System.currentTimeMillis();
            if (now - lastCleanup >= Duration.ofHours(1).toMillis()) {
                try (var s = c.prepareStatement("DELETE FROM edx_inventory_snapshots WHERE saved_at < ?")) {
                    s.setLong(1, now - Duration.ofDays(days).toMillis());
                    s.executeUpdate();
                }
                lastCleanup = now;
            }
            if (row.reason == Reason.PERIODIC || row.reason == Reason.ENDER_CHEST) {
                try (var s = c.prepareStatement("SELECT payload FROM edx_inventory_snapshots WHERE owner_id=? ORDER BY saved_at DESC,id DESC LIMIT 1")) {
                    s.setString(1, row.owner.toString());
                    try (var r = s.executeQuery()) { if (r.next() && Arrays.equals(payload,r.getBytes(1))) return false; }
                }
            }
            try (var s = c.prepareStatement("INSERT INTO edx_inventory_snapshots (" + COLUMNS + ",payload) VALUES (?,?,?,?,?,?,?,?,?,?,?)")) {
                s.setString(1,row.id.toString()); s.setString(2,row.owner.toString()); s.setString(3,row.name);
                s.setLong(4,row.time); s.setString(5,row.reason.name()); s.setString(6,row.server);
                s.setString(7,row.world); s.setInt(8,row.inventory); s.setInt(9,row.chest);
                s.setString(10,row.actor); s.setBytes(11,payload);
                s.executeUpdate();
            }
            try (var s = c.prepareStatement("""
                    DELETE FROM edx_inventory_snapshots WHERE id IN
                    (SELECT id FROM edx_inventory_snapshots WHERE owner_id=? ORDER BY saved_at DESC,id DESC LIMIT 2147483647 OFFSET ?)
                    """)) {
                s.setString(1,row.owner.toString()); s.setInt(2,keep); s.executeUpdate();
            }
            if (!exists(c,row.owner,row.id)) throw new SQLException("Snapshot expired during insertion");
            return true;
        });
    }

    private static boolean exists(Connection c, UUID owner, UUID id) throws SQLException {
        try (var s = c.prepareStatement("SELECT 1 FROM edx_inventory_snapshots WHERE owner_id=? AND id=?")) {
            s.setString(1,owner.toString()); s.setString(2,id.toString());
            try (var r = s.executeQuery()) { return r.next(); }
        }
    }

    CompletableFuture<History> history(UUID known, String name) {
        return submit(0, c -> {
            UUID owner = known;
            if (owner == null) {
                try (var s = c.prepareStatement("SELECT DISTINCT owner_id FROM edx_inventory_snapshots WHERE lower(player_name)=? LIMIT 2")) {
                    s.setString(1,name.toLowerCase(Locale.ROOT));
                    try (var r = s.executeQuery()) {
                        if (!r.next()) return new History(null,List.of(),false);
                        owner = UUID.fromString(r.getString(1));
                        if (r.next()) return new History(null,List.of(),true);
                    }
                }
            }
            var entries = new ArrayList<Entry>();
            try (var s = c.prepareStatement("SELECT " + COLUMNS + " FROM edx_inventory_snapshots WHERE owner_id=? ORDER BY saved_at DESC,id DESC LIMIT 500")) {
                s.setString(1,owner.toString());
                try (var r = s.executeQuery()) {
                    while (r.next()) entries.add(new Entry(UUID.fromString(r.getString(1)),owner,r.getString(3),
                            r.getLong(4),Reason.valueOf(r.getString(5)),r.getString(6),r.getString(7),
                            r.getInt(8),r.getInt(9),r.getString(10)));
                }
            }
            return new History(owner,List.copyOf(entries),false);
        });
    }

    CompletableFuture<byte[]> load(Entry row) {
        return submit(0, c -> {
            try (var s = c.prepareStatement("SELECT payload FROM edx_inventory_snapshots WHERE owner_id=? AND id=? AND length(payload)<=?")) {
                s.setString(1,row.owner.toString()); s.setString(2,row.id.toString()); s.setInt(3,SnapshotCodec.MAX_BYTES);
                try (var r = s.executeQuery()) { return r.next() ? r.getBytes(1) : null; }
            }
        });
    }

    @Override public void close() {
        io.shutdown();
        try {
            if (!io.awaitTermination(12, TimeUnit.SECONDS)) {
                io.shutdownNow();
                throw new IllegalStateException("Timed out draining inventory snapshots");
            }
        } catch (InterruptedException error) {
            io.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
