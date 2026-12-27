package com.dravorax.essentialsdx.access;

import java.nio.file.*;
import java.nio.channels.*;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;

/** Local durable login policy. SQL never runs in login or entity callbacks; hot reads are immutable snapshots. */
public final class AccessRepository implements AutoCloseable {
    public record Maintenance(boolean active, String reason, Set<UUID> allowed, Set<String> names) {
        public Maintenance { allowed = Set.copyOf(allowed); names = Set.copyOf(names); }
        public Maintenance(boolean active,String reason,Set<UUID> allowed) { this(active,reason,allowed,Set.of()); }
    }
    public record Ban(UUID id, UUID player, String digest, String reason, long created, long expires) {
        public boolean active(long now) { return expires == 0 || expires > now; }
    }
    private final Connection connection;
    private final FileChannel channel;
    private final FileLock lock;
    private final byte[] secret;
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(128), Thread.ofPlatform().daemon(true).name("EssentialsDX-login-policy").factory());
    private volatile Maintenance maintenance = new Maintenance(false, "Server maintenance", Set.of());
    private volatile Map<String, Ban> bans = Map.of();
    private volatile boolean closed;
    private boolean resourcesClosed;
    private boolean broken;

    public AccessRepository(Path file) {
        Connection opened = null; FileChannel openedChannel = null; FileLock acquired = null;
        try {
            Path path = file.toAbsolutePath().normalize(); Files.createDirectories(path.getParent());
            if (!Files.exists(path) && (Files.exists(Path.of(path + "-wal"))
                    || Files.exists(Path.of(path + "-shm")) || Files.exists(Path.of(path + "-journal"))))
                throw new IllegalStateException("Login policy database is missing but recovery sidecars remain; restore reviewed data first");
            openedChannel = FileChannel.open(path.resolveSibling(path.getFileName() + ".lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
            acquired = openedChannel.tryLock();
            if (acquired == null) throw new IllegalStateException("Login policy is already opened by another server");
            opened = DriverManager.getConnection("jdbc:sqlite:" + path);
            try (var sql = opened.createStatement()) {
                sql.execute("PRAGMA journal_mode=WAL"); sql.execute("PRAGMA synchronous=FULL"); sql.execute("PRAGMA busy_timeout=5000");
                try (var integrity = sql.executeQuery("PRAGMA quick_check")) {
                    if (!integrity.next() || !"ok".equals(integrity.getString(1)))
                        throw new SQLException("Login policy integrity check failed; restore reviewed data first");
                }
                sql.execute("CREATE TABLE IF NOT EXISTS access_metadata(key TEXT PRIMARY KEY,value TEXT NOT NULL)");
                sql.execute("INSERT OR IGNORE INTO access_metadata VALUES('schema','1')");
                try (var version = sql.executeQuery("SELECT value FROM access_metadata WHERE key='schema'")) {
                    if (!version.next() || !version.getString(1).equals("1")) throw new SQLException("Unsupported login policy schema");
                }
                sql.execute("CREATE TABLE IF NOT EXISTS access_maintenance(id INTEGER PRIMARY KEY CHECK(id=1),active INTEGER NOT NULL,reason TEXT NOT NULL)");
                sql.execute("INSERT OR IGNORE INTO access_maintenance VALUES(1,0,'Server maintenance')");
                sql.execute("CREATE TABLE IF NOT EXISTS access_allowed(player TEXT PRIMARY KEY)");
                sql.execute("CREATE TABLE IF NOT EXISTS access_allowed_names(name TEXT PRIMARY KEY)");
                sql.execute("CREATE TABLE IF NOT EXISTS access_bans(id TEXT PRIMARY KEY,player TEXT NOT NULL,digest TEXT NOT NULL,reason TEXT NOT NULL,created INTEGER NOT NULL,expires INTEGER NOT NULL,revoked INTEGER NOT NULL DEFAULT 0)");
                sql.execute("CREATE INDEX IF NOT EXISTS access_bans_digest ON access_bans(digest,revoked,expires)");
                sql.execute("CREATE TABLE IF NOT EXISTS access_audit(id TEXT PRIMARY KEY,operation TEXT NOT NULL,reference TEXT NOT NULL,actor TEXT NOT NULL,reason TEXT NOT NULL,created INTEGER NOT NULL)");
            }
            connection = opened; channel = openedChannel; lock = acquired;
            byte[] generated = new byte[32]; new java.security.SecureRandom().nextBytes(generated);
            update("INSERT OR IGNORE INTO access_metadata VALUES('ip_hmac_secret',?)", Base64.getEncoder().encodeToString(generated));
            try (var sql = connection.createStatement(); var rows = sql.executeQuery("SELECT value FROM access_metadata WHERE key='ip_hmac_secret'")) {
                if (!rows.next()) throw new SQLException("Missing IP hash secret");
                secret = Base64.getDecoder().decode(rows.getString(1));
                if (secret.length != 32) throw new SQLException("Invalid IP hash secret");
            }
            refresh();
        } catch (Exception failure) {
            worker.shutdownNow();
            if (opened != null) try { opened.close(); } catch (SQLException close) { failure.addSuppressed(close); }
            if (acquired != null) try { acquired.release(); } catch (Exception close) { failure.addSuppressed(close); }
            if (openedChannel != null) try { openedChannel.close(); } catch (Exception close) { failure.addSuppressed(close); }
            throw new IllegalStateException("Cannot safely open login policy; existing data preserved", failure);
        }
    }
    public Maintenance maintenance() { return maintenance; }
    public Optional<Ban> banned(byte[] address, long now) {
        var ban = bans.get(digest(address));
        return ban != null && ban.active(now) ? Optional.of(ban) : Optional.empty();
    }
    public String digest(byte[] address) { return new AddressFingerprint(secret).digest(address); }
    public CompletableFuture<Void> maintenance(boolean active, String reason, String actor) {
        validate(reason, 1000); validate(actor, 128);
        return submit(() -> transaction(() -> {
            update("UPDATE access_maintenance SET active=?,reason=? WHERE id=1", active ? 1 : 0, reason);
            audit(active ? "MAINTENANCE_ON" : "MAINTENANCE_OFF", "server", actor, reason);
            refresh(); return null;
        }));
    }
    public CompletableFuture<Void> allow(UUID player, boolean allowed, String actor) {
        Objects.requireNonNull(player); validate(actor, 128);
        return submit(() -> transaction(() -> {
            if (allowed) update("INSERT OR IGNORE INTO access_allowed VALUES(?)", player.toString());
            else update("DELETE FROM access_allowed WHERE player=?", player.toString());
            audit(allowed ? "ALLOW_JOIN" : "REMOVE_ALLOW_JOIN", player.toString(), actor, "Explicit UUID access change");
            refresh(); return null;
        }));
    }
    public static boolean validPlayerName(String name) { return name!=null && name.matches("[A-Za-z0-9_.-]{1,32}"); }
    /** Explicit name access supports players who have never joined; no network/name-to-UUID lookup. */
    public CompletableFuture<Void> allowName(String name, boolean allowed, String actor) {
        if(!validPlayerName(name))throw new IllegalArgumentException("Use an in-game name of 1..32 letters, digits, underscores, dots or hyphens");
        validate(actor,128);String key=name.toLowerCase(Locale.ROOT);
        return submit(()->transaction(()->{
            if(allowed)update("INSERT OR IGNORE INTO access_allowed_names VALUES(?)",key);
            else update("DELETE FROM access_allowed_names WHERE name=?",key);
            audit(allowed?"ALLOW_JOIN_NAME":"REMOVE_ALLOW_JOIN_NAME",key,actor,"Explicit in-game-name access change");
            refresh();return null;
        }));
    }
    public CompletableFuture<Ban> ban(UUID player, byte[] address, long durationMillis, String reason, String actor) {
        Objects.requireNonNull(player); validate(reason, 1000); validate(actor, 128);
        long now = System.currentTimeMillis();
        if (durationMillis < 0 || durationMillis > TimeUnit.DAYS.toMillis(3650)) throw new IllegalArgumentException("IP ban duration must be 0..3650 days");
        var proposed = new Ban(UUID.randomUUID(), player, digest(address), reason, now, durationMillis == 0 ? 0 : Math.addExact(now, durationMillis));
        return submit(() -> transaction(() -> {
            Ban existing = bans.get(proposed.digest());
            if (existing != null && existing.active(System.currentTimeMillis())) throw new IllegalArgumentException("This address already has an active ban; revoke it by case ID before replacing it");
            update("INSERT INTO access_bans(id,player,digest,reason,created,expires) VALUES(?,?,?,?,?,?)",
                    proposed.id().toString(), player.toString(), proposed.digest(), reason, now, proposed.expires());
            audit("IP_BAN", proposed.id().toString(), actor, reason); refresh(); return proposed;
        }));
    }
    public CompletableFuture<Void> revoke(UUID id, String reason, String actor) {
        Objects.requireNonNull(id); validate(reason, 1000); validate(actor, 128);
        return submit(() -> transaction(() -> {
            if (update("UPDATE access_bans SET revoked=1 WHERE id=? AND revoked=0", id.toString()) != 1)
                throw new IllegalArgumentException("Unknown or already revoked IP ban reference");
            audit("IP_REVOKE", id.toString(), actor, reason); refresh(); return null;
        }));
    }
    public CompletableFuture<Long> auditCount() { return submit(() -> {
        try (var sql = connection.createStatement(); var rows = sql.executeQuery("SELECT COUNT(*) FROM access_audit")) { return rows.next() ? rows.getLong(1) : 0; }
    }); }
    private void refresh() throws SQLException {
        Set<UUID> allowed = new HashSet<>();
        try (var sql = connection.createStatement(); var rows = sql.executeQuery("SELECT player FROM access_allowed")) {
            while (rows.next()) allowed.add(UUID.fromString(rows.getString(1)));
        }
        Set<String> names=new HashSet<>();
        try(var sql=connection.createStatement();var rows=sql.executeQuery("SELECT name FROM access_allowed_names")) {
            while(rows.next()) {
                String name=rows.getString(1);
                if(!validPlayerName(name)||!name.equals(name.toLowerCase(Locale.ROOT)))throw new SQLException("Invalid saved maintenance name");
                names.add(name);
            }
        }
        if (allowed.size()+names.size() > 10000) throw new SQLException("Maintenance allowlist exceeds 10000 entries");
        final Maintenance next;
        try (var sql = connection.createStatement(); var rows = sql.executeQuery("SELECT active,reason FROM access_maintenance WHERE id=1")) {
            if (!rows.next()) throw new SQLException("Missing maintenance state");
            next = new Maintenance(rows.getInt(1) == 1, rows.getString(2), allowed,names);
        }
        Map<String, Ban> loaded = new HashMap<>();
        try (var sql = connection.prepareStatement("SELECT id,player,digest,reason,created,expires FROM access_bans WHERE revoked=0 AND (expires=0 OR expires>?)")) {
            sql.setLong(1, System.currentTimeMillis());
            try (var rows = sql.executeQuery()) { while (rows.next()) {
                Ban ban = new Ban(UUID.fromString(rows.getString(1)), UUID.fromString(rows.getString(2)), rows.getString(3), rows.getString(4), rows.getLong(5), rows.getLong(6));
                if (!ban.digest().matches("[0-9a-f]{64}") || ban.created() < 0 || ban.expires() < 0) throw new SQLException("Invalid persisted IP ban");
                if (loaded.putIfAbsent(ban.digest(), ban) != null) throw new SQLException("Duplicate active IP policy");
                if (loaded.size() > 100000 || allowed.size() > 10000) throw new SQLException("Login policy cache exceeds documented limits");
            } }
        }
        // During a transaction retain this privately until the actual COMMIT succeeds.
        pendingMaintenance = next; pendingBans = Map.copyOf(loaded);
        if (connection.getAutoCommit()) publish();
    }
    private Maintenance pendingMaintenance;
    private Map<String, Ban> pendingBans;
    private void publish() { maintenance = pendingMaintenance; bans = pendingBans; }
    private void audit(String operation, String reference, String actor, String reason) throws SQLException {
        update("INSERT INTO access_audit VALUES(?,?,?,?,?,?)", UUID.randomUUID().toString(), operation, reference, actor, reason, System.currentTimeMillis());
    }
    private int update(String sql, Object... values) throws SQLException {
        try (var statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < values.length; i++) statement.setObject(i + 1, values[i]);
            return statement.executeUpdate();
        }
    }
    @FunctionalInterface private interface Work<T> { T run() throws Exception; }
    private <T> T transaction(Work<T> action) throws Exception {
        if (broken) throw new SQLException("Login storage is unavailable");
        connection.setAutoCommit(false);
        final T value;
        try { value = action.run(); connection.commit(); }
        catch (Exception failure) {
            try { connection.rollback(); } catch (SQLException rollback) { failure.addSuppressed(rollback); broken = true; connection.close(); }
            if (!broken) try { connection.setAutoCommit(true); } catch (SQLException reset) { failure.addSuppressed(reset); broken = true; connection.close(); }
            throw failure;
        }
        publish();
        try { connection.setAutoCommit(true); } catch (SQLException reset) { broken = true; connection.close(); throw reset; }
        return value;
    }
    private <T> CompletableFuture<T> submit(Work<T> action) {
        var result = new CompletableFuture<T>();
        if (closed) return CompletableFuture.failedFuture(new IllegalStateException("Login policy is closed"));
        try { worker.execute(() -> { try { result.complete(action.run()); } catch (Exception failure) { result.completeExceptionally(failure); } }); }
        catch (RejectedExecutionException full) { result.completeExceptionally(new IllegalStateException("Login policy write queue is full; retry later")); }
        return result;
    }
    private static void validate(String text, int maximum) {
        if (text == null || text.isBlank() || text.length() > maximum || text.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Text must be 1.." + maximum + " visible characters");
    }
    @Override public synchronized void close() {
        if (resourcesClosed) return;
        closed = true; worker.shutdown();
        try {
            if (!worker.awaitTermination(10, TimeUnit.SECONDS)) throw new IllegalStateException("Login writer still draining; its process lock is intentionally retained");
            connection.close(); lock.release(); channel.close(); Arrays.fill(secret, (byte) 0);
            resourcesClosed = true;
        } catch (Exception failure) {
            if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
            throw new IllegalStateException("Could not close login policy safely", failure);
        }
    }
}
