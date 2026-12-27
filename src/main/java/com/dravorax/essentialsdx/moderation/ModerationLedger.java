package com.dravorax.essentialsdx.moderation;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.configuration.file.YamlConfiguration;

/** Current state and append-only audit are committed together. Only used by a serialized worker. */
final class ModerationLedger implements AutoCloseable {
    private final Connection connection;
    private java.util.function.Supplier<com.dravorax.essentialsdx.discord.ModerationNoticePolicy> notificationPolicy =
            () -> com.dravorax.essentialsdx.discord.ModerationNoticePolicy.DISABLED;
    void notificationPolicy(java.util.function.Supplier<com.dravorax.essentialsdx.discord.ModerationNoticePolicy> policy) {
        notificationPolicy = java.util.Objects.requireNonNull(policy);
    }
    ModerationLedger(Path file) throws Exception {
        Files.createDirectories(file.getParent());
        connection = DriverManager.getConnection("jdbc:sqlite:" + file);
        try (var sql = connection.createStatement()) {
            sql.execute("PRAGMA busy_timeout=5000");
            sql.execute("PRAGMA journal_mode=WAL");
            sql.execute("PRAGMA synchronous=FULL");
            sql.execute("CREATE TABLE IF NOT EXISTS edx_moderation_meta (version INTEGER NOT NULL)");
            sql.execute("CREATE TABLE IF NOT EXISTS edx_moderation_bootstrap (id INTEGER PRIMARY KEY CHECK(id=1))");
            sql.execute("INSERT INTO edx_moderation_meta SELECT 1 WHERE NOT EXISTS (SELECT 1 FROM edx_moderation_meta)");
            try (var rows = sql.executeQuery("SELECT version FROM edx_moderation_meta")) {
                if (!rows.next() || rows.getInt(1) != 1 || rows.next()) throw new SQLException("Unsupported moderation schema");
            }
            sql.execute("CREATE TABLE IF NOT EXISTS edx_punishments (id TEXT PRIMARY KEY, payload TEXT NOT NULL)");
            sql.execute("CREATE TABLE IF NOT EXISTS edx_punishment_audit (sequence INTEGER PRIMARY KEY AUTOINCREMENT,"
                    + " id TEXT NOT NULL, action TEXT NOT NULL, payload TEXT NOT NULL, recorded_at INTEGER NOT NULL)");
            sql.execute("CREATE INDEX IF NOT EXISTS edx_punishment_audit_id ON edx_punishment_audit(id, sequence)");
            sql.execute("CREATE TABLE IF NOT EXISTS edx_history_archive (punishment_id TEXT PRIMARY KEY, operation_id TEXT NOT NULL,"
                    + " player_id TEXT NOT NULL, actor_id TEXT NOT NULL, actor_name TEXT NOT NULL, reason TEXT NOT NULL, archived_at INTEGER NOT NULL)");
            sql.execute("CREATE TRIGGER IF NOT EXISTS edx_history_no_update BEFORE UPDATE ON edx_history_archive"
                    + " BEGIN SELECT RAISE(ABORT, 'History archive is append-only'); END");
            sql.execute("CREATE TRIGGER IF NOT EXISTS edx_history_no_delete BEFORE DELETE ON edx_history_archive"
                    + " BEGIN SELECT RAISE(ABORT, 'History archive is append-only'); END");
            sql.execute("CREATE TRIGGER IF NOT EXISTS edx_audit_no_update BEFORE UPDATE ON edx_punishment_audit"
                    + " BEGIN SELECT RAISE(ABORT, 'Punishment audit is append-only'); END");
            sql.execute("CREATE TRIGGER IF NOT EXISTS edx_audit_no_delete BEFORE DELETE ON edx_punishment_audit"
                    + " BEGIN SELECT RAISE(ABORT, 'Punishment audit is append-only'); END");
            sql.execute("CREATE TABLE IF NOT EXISTS edx_cases (id TEXT PRIMARY KEY, reporter_id TEXT NOT NULL, created_at INTEGER NOT NULL,"
                    + " status TEXT NOT NULL, updated_at INTEGER NOT NULL, payload TEXT NOT NULL)");
            sql.execute("CREATE INDEX IF NOT EXISTS edx_case_status ON edx_cases(status,updated_at,id)");
            // ALL-status pages cannot use a status-prefixed index for their global order.
            sql.execute("CREATE INDEX IF NOT EXISTS edx_case_updated_page ON edx_cases(updated_at DESC,id)");
            sql.execute("CREATE INDEX IF NOT EXISTS edx_case_reporter ON edx_cases(reporter_id,created_at)");
            sql.execute("CREATE TABLE IF NOT EXISTS edx_case_events (sequence INTEGER PRIMARY KEY AUTOINCREMENT, id TEXT NOT NULL,"
                    + " action TEXT NOT NULL, actor_id TEXT NOT NULL, actor_name TEXT NOT NULL, detail TEXT NOT NULL, payload TEXT NOT NULL, created_at INTEGER NOT NULL)");
            sql.execute("CREATE INDEX IF NOT EXISTS edx_case_event_id ON edx_case_events(id,sequence)");
            sql.execute("CREATE TRIGGER IF NOT EXISTS edx_case_no_update BEFORE UPDATE ON edx_case_events BEGIN SELECT RAISE(ABORT, 'Case audit is append-only'); END");
            sql.execute("CREATE TRIGGER IF NOT EXISTS edx_case_no_delete BEFORE DELETE ON edx_case_events BEGIN SELECT RAISE(ABORT, 'Case audit is append-only'); END");
            com.dravorax.essentialsdx.discord.ModerationOutbox.initialize(connection);
        } catch (Exception failure) { connection.close(); throw failure; }
    }
    List<PunishmentRecord> load() throws Exception {
        var result = new ArrayList<PunishmentRecord>();
        try (var sql = connection.createStatement(); var rows = sql.executeQuery("SELECT id, payload FROM edx_punishments ORDER BY id")) {
            while (rows.next()) {
                var yaml = new YamlConfiguration(); yaml.loadFromString(rows.getString(2));
                var decoded = PunishmentCodec.decode(yaml);
                if (decoded.size() != 1 || !decoded.getFirst().id().toString().equals(rows.getString(1)))
                    throw new SQLException("Invalid stored punishment; original database preserved");
                result.add(decoded.getFirst());
            }
        }
        return List.copyOf(result);
    }
    void commit(List<PunishmentRecord> changes, String action) throws SQLException {
        if (changes.isEmpty()) return;
        var policy = notificationPolicy.get();
        connection.setAutoCommit(false);
        try (var current = connection.prepareStatement("INSERT INTO edx_punishments(id,payload) VALUES(?,?)"
                    + " ON CONFLICT(id) DO UPDATE SET payload=excluded.payload");
             var audit = connection.prepareStatement("INSERT INTO edx_punishment_audit(id,action,payload,recorded_at) VALUES(?,?,?,?)")) {
            for (var record : changes) {
                String payload = PunishmentCodec.encode(List.of(record));
                current.setString(1, record.id().toString()); current.setString(2, payload); current.executeUpdate();
                audit.setString(1, record.id().toString()); audit.setString(2, action);
                audit.setString(3, payload); audit.setLong(4, System.currentTimeMillis()); audit.executeUpdate();
                if (!action.equals("IMPORT")) com.dravorax.essentialsdx.discord.ModerationOutbox.enqueue(connection,
                        policy, record.id(), action + " " + record.type().name(), false, System.currentTimeMillis());
            }
            connection.commit();
        } catch (SQLException | RuntimeException failure) {
            rollback(failure);
            throw failure;
        } finally { if (!connection.isClosed()) connection.setAutoCommit(true); }
    }
    List<HistoryArchive> loadArchives() throws SQLException {
        var result = new ArrayList<HistoryArchive>();
        try (var sql = connection.createStatement(); var rows = sql.executeQuery("SELECT * FROM edx_history_archive")) {
            while (rows.next()) result.add(new HistoryArchive(java.util.UUID.fromString(rows.getString("punishment_id")),
                    java.util.UUID.fromString(rows.getString("operation_id")), java.util.UUID.fromString(rows.getString("player_id")),
                    java.util.UUID.fromString(rows.getString("actor_id")), rows.getString("actor_name"), rows.getString("reason"), rows.getLong("archived_at")));
        }
        return List.copyOf(result);
    }

    void archive(List<HistoryArchive> changes) throws SQLException {
        connection.setAutoCommit(false);
        try (var sql = connection.prepareStatement("INSERT INTO edx_history_archive"
                + "(punishment_id,operation_id,player_id,actor_id,actor_name,reason,archived_at) VALUES(?,?,?,?,?,?,?)")) {
            for (var change : changes) {
                sql.setString(1, change.punishmentId().toString()); sql.setString(2, change.operationId().toString());
                sql.setString(3, change.playerId().toString()); sql.setString(4, change.actorId().toString());
                sql.setString(5, change.actorName()); sql.setString(6, change.reason()); sql.setLong(7, change.archivedAt());
                sql.executeUpdate();
            }
            connection.commit();
        } catch (SQLException | RuntimeException failure) { rollback(failure); throw failure; }
        finally { if (!connection.isClosed()) connection.setAutoCommit(true); }
    }

    long auditCount() throws SQLException {
        try (var sql = connection.createStatement(); var rows = sql.executeQuery("SELECT COUNT(*) FROM edx_punishment_audit")) {
            return rows.next() ? rows.getLong(1) : 0;
        }
    }
    boolean initialized() throws SQLException {
        try (var sql = connection.createStatement(); var rows = sql.executeQuery("SELECT id FROM edx_moderation_bootstrap WHERE id=1")) { return rows.next(); }
    }
    void initializedSuccessfully() throws SQLException {
        try (var sql = connection.createStatement()) { sql.executeUpdate("INSERT INTO edx_moderation_bootstrap(id) VALUES(1) ON CONFLICT(id) DO NOTHING"); }
    }
    java.util.Optional<CaseRecord> caseById(java.util.UUID id) throws Exception {
        try (var sql = connection.prepareStatement("SELECT payload FROM edx_cases WHERE id=?")) {
            sql.setString(1, id.toString());
            try (var rows = sql.executeQuery()) { return rows.next() ? java.util.Optional.of(CaseRecord.decode(rows.getString(1))) : java.util.Optional.empty(); }
        }
    }
    List<CaseRecord> cases(int page) throws Exception {
        var result = new ArrayList<CaseRecord>();
        try (var sql = connection.prepareStatement("SELECT payload FROM edx_cases WHERE status='OPEN' ORDER BY updated_at DESC,id LIMIT 10 OFFSET ?")) {
            sql.setInt(1, Math.min(10000, Math.max(0, page)) * 10);
            try (var rows = sql.executeQuery()) { while (rows.next()) result.add(CaseRecord.decode(rows.getString(1))); }
        }
        return List.copyOf(result);
    }
    List<CaseRecord.Event> caseEvents(java.util.UUID id) throws SQLException {
        var result = new ArrayList<CaseRecord.Event>();
        try (var sql = connection.prepareStatement("SELECT sequence,action,actor_id,actor_name,detail,created_at FROM edx_case_events WHERE id=? ORDER BY sequence DESC LIMIT 20")) {
            sql.setString(1, id.toString());
            try (var rows = sql.executeQuery()) { while (rows.next()) result.add(new CaseRecord.Event(rows.getLong(1), rows.getString(2),
                    java.util.UUID.fromString(rows.getString(3)), rows.getString(4), rows.getString(5), rows.getLong(6))); }
        }
        return List.copyOf(result);
    }
    CasePage<CaseRecord> casePage(String status, int page, int size) throws Exception {
        String where = status.equals("ALL") ? "" : " WHERE status=?";
        long total;
        try (var count = connection.prepareStatement("SELECT COUNT(*) FROM edx_cases" + where)) {
            if (!status.equals("ALL")) count.setString(1, status);
            try (var rows = count.executeQuery()) { rows.next(); total = rows.getLong(1); }
        }
        int selected = clampPage(page, total, size);
        var result = new ArrayList<CaseRecord>();
        try (var sql = connection.prepareStatement("SELECT payload FROM edx_cases" + where + " ORDER BY updated_at DESC,id LIMIT ? OFFSET ?")) {
            int index = 1;
            if (!status.equals("ALL")) sql.setString(index++, status);
            sql.setInt(index++, size); sql.setLong(index, (long) selected * size);
            try (var rows = sql.executeQuery()) { while (rows.next()) result.add(CaseRecord.decode(rows.getString(1))); }
        }
        return new CasePage<>(result, total, selected, size);
    }
    CasePage<CaseRecord.Event> caseEventPage(java.util.UUID id, int page, int size) throws SQLException {
        long total;
        try (var count = connection.prepareStatement("SELECT COUNT(*) FROM edx_case_events WHERE id=?")) {
            count.setString(1, id.toString());
            try (var rows = count.executeQuery()) { rows.next(); total = rows.getLong(1); }
        }
        int selected = clampPage(page, total, size);
        var result = new ArrayList<CaseRecord.Event>();
        try (var sql = connection.prepareStatement("SELECT sequence,action,actor_id,actor_name,detail,created_at FROM edx_case_events WHERE id=? ORDER BY sequence DESC LIMIT ? OFFSET ?")) {
            sql.setString(1, id.toString()); sql.setInt(2, size); sql.setLong(3, (long) selected * size);
            try (var rows = sql.executeQuery()) { while (rows.next()) result.add(new CaseRecord.Event(rows.getLong(1), rows.getString(2),
                    java.util.UUID.fromString(rows.getString(3)), rows.getString(4), rows.getString(5), rows.getLong(6))); }
        }
        return new CasePage<>(result, total, selected, size);
    }
    private static int clampPage(int requested, long total, int size) {
        long last = total == 0 ? 0 : (total - 1) / size;
        return (int) Math.min(requested, Math.min(last, Integer.MAX_VALUE - 1L));
    }
    java.util.OptionalLong reportLimitTimestamp(java.util.UUID reporter, long cutoff, int maximum) throws SQLException {
        // The (reporter_id, created_at) index bounds the scan to at most maximum rows.
        try (var sql = connection.prepareStatement("SELECT created_at FROM edx_cases WHERE reporter_id=?"
                + " AND created_at>? ORDER BY created_at DESC LIMIT 1 OFFSET ?")) {
            sql.setString(1, reporter.toString());
            sql.setLong(2, cutoff);
            sql.setInt(3, maximum - 1);
            try (var rows = sql.executeQuery()) {
                return rows.next() ? java.util.OptionalLong.of(rows.getLong(1)) : java.util.OptionalLong.empty();
            }
        }
    }
    void saveCase(CaseRecord record, java.util.UUID actor, String actorName, String action, String detail) throws SQLException {
        var policy = notificationPolicy.get();
        connection.setAutoCommit(false);
        try (var current = connection.prepareStatement("INSERT INTO edx_cases(id,reporter_id,created_at,status,updated_at,payload) VALUES(?,?,?,?,?,?)"
                    + " ON CONFLICT(id) DO UPDATE SET status=excluded.status,updated_at=excluded.updated_at,payload=excluded.payload");
             var audit = connection.prepareStatement("INSERT INTO edx_case_events(id,action,actor_id,actor_name,detail,payload,created_at) VALUES(?,?,?,?,?,?,?)")) {
            String payload = record.encode();
            current.setString(1, record.id().toString()); current.setString(2, record.reporterId().toString()); current.setLong(3, record.createdAt());
            current.setString(4, record.status()); current.setLong(5, record.updatedAt()); current.setString(6, payload); current.executeUpdate();
            audit.setString(1, record.id().toString()); audit.setString(2, action); audit.setString(3, actor.toString()); audit.setString(4, actorName);
            audit.setString(5, detail); audit.setString(6, payload); audit.setLong(7, record.updatedAt()); audit.executeUpdate();
            com.dravorax.essentialsdx.discord.ModerationOutbox.enqueue(connection, policy, record.id(), action, true, System.currentTimeMillis());
            connection.commit();
        } catch (SQLException | RuntimeException failure) {
            rollback(failure); throw failure;
        } finally { if (!connection.isClosed()) connection.setAutoCommit(true); }
    }
    java.util.Optional<com.dravorax.essentialsdx.discord.ModerationOutbox.Notice> claimNotice(
            com.dravorax.essentialsdx.discord.ModerationNoticePolicy policy, long now, long reservationMillis) throws SQLException {
        return com.dravorax.essentialsdx.discord.ModerationOutbox.claim(connection, policy, now, reservationMillis);
    }
    void completeNotice(com.dravorax.essentialsdx.discord.ModerationOutbox.Notice notice, int status, long nextAt) throws SQLException {
        com.dravorax.essentialsdx.discord.ModerationOutbox.complete(connection, notice, status, nextAt);
    }
    com.dravorax.essentialsdx.discord.ModerationOutbox.Statistics noticeStatistics() throws SQLException {
        return com.dravorax.essentialsdx.discord.ModerationOutbox.statistics(connection);
    }
    private void rollback(Exception failure) {
        try { connection.rollback(); }
        catch (SQLException rollback) {
            failure.addSuppressed(rollback);
            // Never setAutoCommit(true) after a failed rollback: it may commit partial work.
            try { connection.close(); } catch (SQLException close) { failure.addSuppressed(close); }
        }
    }
    @Override public void close() throws SQLException { connection.close(); }
}
