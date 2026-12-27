package com.dravorax.essentialsdx.discord;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Optional;
import java.util.UUID;

/** Internal SQL primitives, invoked only by the serialized moderation storage worker.
 * Enqueue belongs to the caller's punishment/case transaction. No network or Bukkit calls. */
public final class ModerationOutbox {
    private ModerationOutbox() { }
    public record Notice(String id, String route, String content, int attempts, int maxAttempts) { }
    public record Statistics(long queued, long delivered, long discarded, long retried, long blocked) { }

    public static void initialize(Connection db) throws SQLException {
        try (var sql = db.createStatement()) {
            sql.execute("CREATE TABLE IF NOT EXISTS edx_discord_outbox (id TEXT PRIMARY KEY, route TEXT NOT NULL,"
                    + " case_event INTEGER NOT NULL, content TEXT NOT NULL, created_at INTEGER NOT NULL, expires_at INTEGER NOT NULL,"
                    + " attempts INTEGER NOT NULL DEFAULT 0, max_attempts INTEGER NOT NULL, next_at INTEGER NOT NULL)");
            sql.execute("CREATE INDEX IF NOT EXISTS edx_discord_pending ON edx_discord_outbox(route,next_at,created_at)");
            sql.execute("CREATE INDEX IF NOT EXISTS edx_discord_expiry ON edx_discord_outbox(expires_at)");
            sql.execute("CREATE TABLE IF NOT EXISTS edx_discord_stats (id INTEGER PRIMARY KEY CHECK(id=1),"
                    + " delivered INTEGER NOT NULL DEFAULT 0, discarded INTEGER NOT NULL DEFAULT 0, retried INTEGER NOT NULL DEFAULT 0,"
                    + " next_at INTEGER NOT NULL DEFAULT 0)");
            sql.execute("INSERT INTO edx_discord_stats(id) VALUES(1) ON CONFLICT(id) DO NOTHING");
            sql.execute("CREATE TABLE IF NOT EXISTS edx_discord_blocked (route TEXT PRIMARY KEY)");
        }
    }

    public static void enqueue(Connection db, ModerationNoticePolicy policy, UUID reference, String action,
                               boolean caseEvent, long now) throws SQLException {
        if (!policy.accepts(caseEvent)) return;
        if (db.getAutoCommit()) throw new SQLException("Notification must share the moderation transaction");
        expire(db, now);
        try (var count = db.createStatement(); var rows = count.executeQuery("SELECT COUNT(*) FROM edx_discord_outbox")) {
            if (!rows.next()) throw new SQLException("Missing outbox count");
            if (rows.getLong(1) >= policy.capacity()) { increment(db, "discarded", 1); return; }
        }
        String id = UUID.randomUUID().toString();
        String content = DiscordText.format("**{server}** · {message}", policy.serverName(), "",
                (caseEvent ? "Case " : "Punishment ") + reference + " · " + action + " · notice " + id);
        try (var sql = db.prepareStatement("INSERT INTO edx_discord_outbox"
                + "(id,route,case_event,content,created_at,expires_at,max_attempts,next_at) VALUES(?,?,?,?,?,?,?,?)")) {
            sql.setString(1, id); sql.setString(2, policy.route()); sql.setInt(3, caseEvent ? 1 : 0);
            sql.setString(4, DiscordText.truncate(content, 2000)); sql.setLong(5, now);
            sql.setLong(6, now + policy.retentionSeconds() * 1000L); sql.setInt(7, policy.maxAttempts()); sql.setLong(8, now);
            sql.executeUpdate();
        }
    }

    /** Reserve before HTTP; a crash consumes an attempt and preserves a retry deadline. */
    public static Optional<Notice> claim(Connection db, ModerationNoticePolicy policy, long now,
                                         long reservationMillis) throws SQLException {
        return transaction(db, () -> {
            expire(db, now);
            try (var sql = db.createStatement(); var rows = sql.executeQuery("SELECT next_at FROM edx_discord_stats WHERE id=1")) {
                if (!rows.next() || rows.getLong(1) > now) return Optional.empty();
            }
            Notice notice;
            try (var sql = db.prepareStatement("SELECT id,route,content,attempts,max_attempts FROM edx_discord_outbox"
                    + " WHERE route=? AND next_at<=? AND ((case_event=1 AND ?=1) OR (case_event=0 AND ?=1))"
                    + " AND route NOT IN (SELECT route FROM edx_discord_blocked) ORDER BY created_at,id LIMIT 1")) {
                sql.setString(1, policy.route()); sql.setLong(2, now); sql.setInt(3, policy.cases() ? 1 : 0);
                sql.setInt(4, policy.punishments() ? 1 : 0);
                try (var rows = sql.executeQuery()) {
                    if (!rows.next()) return Optional.empty();
                    notice = new Notice(rows.getString(1), rows.getString(2), rows.getString(3), rows.getInt(4) + 1, rows.getInt(5));
                }
            }
            try (var sql = db.prepareStatement("UPDATE edx_discord_outbox SET attempts=attempts+1,next_at=? WHERE id=?")) {
                sql.setLong(1, safeDeadline(now, Math.max(1000, reservationMillis))); sql.setString(2, notice.id()); sql.executeUpdate();
            }
            return Optional.of(notice);
        });
    }

    /** status 0 = ambiguous transport failure; retries may duplicate a remotely accepted message. */
    public static void complete(Connection db, Notice notice, int status, long nextAt) throws SQLException {
        transaction(db, () -> {
            // A stale callback cannot acknowledge a newer reservation.
            try (var sql = db.prepareStatement("SELECT attempts FROM edx_discord_outbox WHERE id=? AND route=?")) {
                sql.setString(1, notice.id()); sql.setString(2, notice.route());
                try (var rows = sql.executeQuery()) { if (!rows.next() || rows.getInt(1) != notice.attempts()) return null; }
            }
            try (var sql = db.prepareStatement("UPDATE edx_discord_stats SET next_at=MAX(next_at,?) WHERE id=1")) {
                sql.setLong(1, nextAt); sql.executeUpdate();
            }
            if (status == 401 || status == 403 || status == 404) {
                try (var sql = db.prepareStatement("INSERT INTO edx_discord_blocked(route) VALUES(?) ON CONFLICT(route) DO NOTHING")) {
                    sql.setString(1, notice.route()); sql.executeUpdate();
                }
                // Preserve this and other pending rows until retention expires. Never auto-unblock on restart.
                return null;
            }
            boolean success = status >= 200 && status < 300;
            boolean transientFailure = status == 0 || status == 408 || status == 429 || status >= 500 && status < 600;
            if (success || !transientFailure || notice.attempts() >= notice.maxAttempts()) {
                try (var sql = db.prepareStatement("DELETE FROM edx_discord_outbox WHERE id=?")) {
                    sql.setString(1, notice.id()); sql.executeUpdate();
                }
                increment(db, success ? "delivered" : "discarded", 1);
            } else {
                try (var sql = db.prepareStatement("UPDATE edx_discord_outbox SET next_at=? WHERE id=?")) {
                    sql.setLong(1, nextAt); sql.setString(2, notice.id()); sql.executeUpdate();
                }
                increment(db, "retried", 1);
            }
            return null;
        });
    }

    public static Statistics statistics(Connection db) throws SQLException {
        try (var sql = db.createStatement(); var rows = sql.executeQuery("SELECT delivered,discarded,retried,"
                + "(SELECT COUNT(*) FROM edx_discord_outbox),"
                + "(SELECT COUNT(*) FROM edx_discord_outbox WHERE route IN (SELECT route FROM edx_discord_blocked))"
                + " FROM edx_discord_stats WHERE id=1")) {
            if (!rows.next()) throw new SQLException("Missing outbox statistics");
            return new Statistics(rows.getLong(4), rows.getLong(1), rows.getLong(2), rows.getLong(3), rows.getLong(5));
        }
    }

    private static void expire(Connection db, long now) throws SQLException {
        try (var sql = db.prepareStatement("DELETE FROM edx_discord_outbox WHERE expires_at<=? OR (attempts>=max_attempts AND next_at<=?)")) {
            sql.setLong(1, now); sql.setLong(2, now); increment(db, "discarded", sql.executeUpdate());
        }
    }
    private static void increment(Connection db, String column, long count) throws SQLException {
        if (count == 0) return;
        if (!java.util.Set.of("delivered", "discarded", "retried").contains(column)) throw new IllegalArgumentException("Unknown statistic");
        try (var sql = db.prepareStatement("UPDATE edx_discord_stats SET " + column + "=" + column + "+? WHERE id=1")) {
            sql.setLong(1, count); sql.executeUpdate();
        }
    }
    public static long safeDeadline(long now, long delay) {
        delay = Math.max(0, delay);
        return now > Long.MAX_VALUE - delay ? Long.MAX_VALUE : now + delay;
    }
    @FunctionalInterface private interface Work<T> { T run() throws SQLException; }
    private static <T> T transaction(Connection db, Work<T> work) throws SQLException {
        db.setAutoCommit(false);
        try { T value = work.run(); db.commit(); return value; }
        catch (SQLException | RuntimeException failure) {
            try { db.rollback(); }
            catch (SQLException rollback) { failure.addSuppressed(rollback); try { db.close(); } catch (SQLException close) { failure.addSuppressed(close); } }
            throw failure;
        } finally { if (!db.isClosed()) db.setAutoCommit(true); }
    }
}
