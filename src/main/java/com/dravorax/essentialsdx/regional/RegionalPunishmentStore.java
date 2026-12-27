package com.dravorax.essentialsdx.regional;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravorax.essentialsdx.moderation.HistoryArchive;
import com.dravorax.essentialsdx.moderation.ModerationDeniedException;
import com.dravorax.essentialsdx.moderation.PunishmentRecord;
import com.dravorax.essentialsdx.moderation.PunishmentType;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** Durable regional punishment records and the outcome of worker-local enforcement. */
final class RegionalPunishmentStore {
    enum Outcome { RECORDED, DISPATCHED, ABORTED, UNCERTAIN }

    record Entry(PunishmentRecord punishment, Outcome outcome, HistoryArchive archive) { }
    record Page(List<Entry> entries, int page, int pages, long total, long active) { }

    record PresetReview(String offenceId, long lookbackMillis, long previousOffences) {
        PresetReview {
            if (offenceId == null || offenceId.isBlank() || offenceId.length() > 128
                    || offenceId.codePoints().anyMatch(Character::isISOControl)
                    || lookbackMillis < 0 || lookbackMillis > MAX_LOOKBACK_MILLIS || previousOffences < 0
                    || (lookbackMillis == 0 && previousOffences != 0))
                throw new IllegalArgumentException("Invalid punishment preset review");
        }
    }

    private static final long MAX_LOOKBACK_MILLIS = Duration.ofDays(36_500).toMillis();
    // Longer than the worker's delivery deadline. After a crash the unresolved receipt stays in history.
    private static final long DELIVERY_GRACE_MILLIS = Duration.ofSeconds(30).toMillis();
    private static final int ARCHIVE_BATCH = 1_000;
    private static final String ACTIVE_MUTE = "(m.punishment_id IS NOT NULL AND (m.expires_at IS NULL OR m.expires_at>CURRENT_TIMESTAMP))";
    private static final String ACTIVE_BAN = "(b.punishment_id IS NOT NULL AND (b.expires_at IS NULL OR b.expires_at>CURRENT_TIMESTAMP))";
    private static final String ACTIVE_FREEZE = "(f.punishment_id IS NOT NULL AND (f.expires_at IS NULL OR f.expires_at>CURRENT_TIMESTAMP))";
    private static final String ACTIVE_JAIL = "(j.punishment_id IS NOT NULL AND (j.expires_at IS NULL OR j.expires_at>CURRENT_TIMESTAMP))";
    private static final String ACTIVE = "(" + ACTIVE_MUTE + " OR " + ACTIVE_BAN + " OR " + ACTIVE_FREEZE + " OR " + ACTIVE_JAIL + ")";
    private static final String FILTER = """
            FROM edx_region_punishment p
            LEFT JOIN edx_region_punishment_archive a ON a.punishment_id=p.id
            LEFT JOIN edx_region_active_mute m ON m.punishment_id=p.id
            LEFT JOIN edx_region_active_ban b ON b.punishment_id=p.id
            LEFT JOIN edx_region_active_freeze f ON f.punishment_id=p.id
            LEFT JOIN edx_region_active_jail j ON j.punishment_id=p.id
            """;
    private static final String REVOCATION = """
            LEFT JOIN edx_region_mute_revoked l ON l.punishment_id=p.id
            LEFT JOIN edx_region_mute_revocation rev ON rev.id=l.revocation_id
            LEFT JOIN edx_region_ban_revoked bl ON bl.punishment_id=p.id
            LEFT JOIN edx_region_ban_revocation br ON br.id=bl.revocation_id
            LEFT JOIN edx_region_freeze_revoked frl ON frl.punishment_id=p.id
            LEFT JOIN edx_region_freeze_revocation fr ON fr.id=frl.revocation_id
            LEFT JOIN edx_region_jail_revoked jrl ON jrl.punishment_id=p.id
            LEFT JOIN edx_region_jail_revocation jr ON jr.id=jrl.revocation_id
            """;
    private static final String VIEW = """
            WHERE p.player_id=? AND (NOT ? OR (p.kind='WARN' AND p.outcome='DISPATCHED')) AND (? OR a.punishment_id IS NULL)
            """;

    private final RegionalLedger ledger;

    RegionalPunishmentStore(RegionalLedger ledger) {
        this.ledger = ledger;
    }

    static void initialize(Connection connection) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS edx_region_punishment (
                        id UUID PRIMARY KEY, player_id UUID NOT NULL, player_name TEXT NOT NULL,
                        staff_id UUID NOT NULL, staff_name TEXT NOT NULL, kind TEXT NOT NULL,
                        reason TEXT NOT NULL, evidence TEXT NOT NULL, ip_hash TEXT NOT NULL,
                        duration_millis BIGINT NOT NULL CHECK(duration_millis >= 0),
                        created_at TIMESTAMPTZ NOT NULL, expires_at TIMESTAMPTZ,
                        worker_id TEXT NOT NULL, session_id UUID NOT NULL, token BIGINT NOT NULL CHECK(token > 0),
                        outcome TEXT NOT NULL CHECK(outcome IN ('RECORDED','DISPATCHED','ABORTED','UNCERTAIN')),
                        finished_at TIMESTAMPTZ)
                    """);
            statement.execute("ALTER TABLE edx_region_punishment ADD COLUMN IF NOT EXISTS offence_id TEXT");
            statement.execute("""
                    CREATE INDEX IF NOT EXISTS edx_region_punishment_offence
                    ON edx_region_punishment(player_id, offence_id, created_at)
                    WHERE offence_id IS NOT NULL
                    """);
            statement.execute("""
                    CREATE INDEX IF NOT EXISTS edx_region_punishment_history
                    ON edx_region_punishment(player_id, created_at DESC, id)
                    """);
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS edx_region_history_archive (
                        operation_id UUID PRIMARY KEY, player_id UUID NOT NULL, actor_id UUID NOT NULL,
                        actor_name TEXT NOT NULL, reason TEXT NOT NULL, created_at TIMESTAMPTZ NOT NULL)
                    """);
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS edx_region_punishment_archive (
                        punishment_id UUID PRIMARY KEY REFERENCES edx_region_punishment(id),
                        operation_id UUID NOT NULL REFERENCES edx_region_history_archive(operation_id))
                    """);
        }
    }

    void record(PunishmentRecord record, FencedPlayerWrite authority) {
        if (!record.offenceId().isEmpty()) throw new IllegalArgumentException("Preset actions require a review");
        ledger.transaction(connection -> {
            RegionalLedger.fence(connection, record.playerId(), authority);
            insert(connection, record, authority, Outcome.RECORDED);
            return null;
        });
    }

    PresetReview previewPreset(UUID player, String offenceId, long lookbackMillis) {
        var request = new PresetReview(offenceId, lookbackMillis, 0);
        return ledger.transaction(connection -> new PresetReview(offenceId, lookbackMillis,
                previousOffences(connection, player, request)));
    }

    /** The pending receipt serializes delivery with other reviews of the same offence. */
    void record(PunishmentRecord record, FencedPlayerWrite authority, RegionalRestrictionStore.Binding actor,
                PresetReview reviewed, BooleanSupplier current) {
        Objects.requireNonNull(authority);
        Objects.requireNonNull(reviewed);
        if (!record.offenceId().equals(reviewed.offenceId()) || !record.staffId().equals(actor.id())
                || !record.staffName().equals(actor.name()) || record.playerId().equals(actor.id())
                || (record.type() != PunishmentType.WARN && record.type() != PunishmentType.KICK)
                || record.durationMillis() != 0 || record.expiresAtEpochMilli() != 0 || record.active())
            throw new IllegalArgumentException("Invalid immediate punishment preset");
        RegionalRestrictionStore.actorName(actor.id(), actor.name(), actor.authority());
        ledger.transaction(connection -> {
            RegionalRestrictionStore.lockFencedChange(connection, record.id(), actor, record.playerId(),
                    authority, current);
            RegionalRestrictionStore.rejectAnyRevocation(connection, record.id());
            requireReviewed(connection, record.playerId(), reviewed);
            long now = RegionalRestrictionStore.databaseTime(connection);
            var receipt = new PunishmentRecord(record.id(), record.playerId(), record.playerName(), record.staffId(),
                    record.staffName(), record.type(), record.reason(), 0, now, 0, record.ipHash(), record.evidence(),
                    false, 0, "", reviewed.offenceId(), "", "");
            insert(connection, receipt, authority, Outcome.RECORDED);
            RegionalRestrictionStore.requireCurrent(current);
            return null;
        });
    }

    static void requireReviewed(Connection connection, UUID player, PresetReview reviewed) throws SQLException {
        if (previousOffences(connection, player, reviewed) != reviewed.previousOffences())
            throw new ModerationDeniedException("Offence history changed. Open /punish and review the action again.");
    }

    private static long previousOffences(Connection connection, UUID player, PresetReview reviewed) throws SQLException {
        // One statement snapshot covers both the count and delivery window. Archives only change visibility.
        try (var query = connection.prepareStatement("""
                WITH sample AS MATERIALIZED (
                    SELECT clock_timestamp() AS now, ?::bigint AS lookback, ?::bigint AS delivery_grace
                )
                SELECT COUNT(*) FILTER (
                    WHERE sample.lookback>0 AND p.outcome='DISPATCHED'
                      AND p.created_at>=sample.now - sample.lookback * INTERVAL '1 millisecond'
                      AND ml.punishment_id IS NULL AND bl.punishment_id IS NULL
                      AND fl.punishment_id IS NULL AND jl.punishment_id IS NULL
                ), COALESCE(BOOL_OR(p.outcome='RECORDED' AND
                        p.created_at>=sample.now - sample.delivery_grace * INTERVAL '1 millisecond'), FALSE)
                FROM sample
                JOIN edx_region_punishment p ON p.created_at>=sample.now
                    - GREATEST(sample.lookback, sample.delivery_grace) * INTERVAL '1 millisecond'
                LEFT JOIN edx_region_mute_revoked ml ON ml.punishment_id=p.id
                LEFT JOIN edx_region_ban_revoked bl ON bl.punishment_id=p.id
                LEFT JOIN edx_region_freeze_revoked fl ON fl.punishment_id=p.id
                LEFT JOIN edx_region_jail_revoked jl ON jl.punishment_id=p.id
                WHERE p.player_id=? AND p.offence_id=?
                """)) {
            query.setLong(1, reviewed.lookbackMillis());
            query.setLong(2, DELIVERY_GRACE_MILLIS);
            query.setObject(3, player);
            query.setString(4, reviewed.offenceId());
            try (var rows = query.executeQuery()) {
                rows.next();
                if (rows.getBoolean(2))
                    throw new ModerationDeniedException("A recent action for this offence is still being delivered. Try again shortly.");
                return rows.getLong(1);
            }
        }
    }

    /** Reuse the existing record format when enforcement is itself committed in the caller's transaction. */
    static void insert(Connection connection, PunishmentRecord record, FencedPlayerWrite authority,
                       Outcome outcome) throws SQLException {
        try (var statement = connection.prepareStatement("""
                INSERT INTO edx_region_punishment(id,player_id,player_name,staff_id,staff_name,
                    kind,reason,evidence,ip_hash,duration_millis,created_at,expires_at,
                    worker_id,session_id,token,outcome,finished_at,offence_id)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """)) {
            statement.setObject(1, record.id());
            statement.setObject(2, record.playerId());
            statement.setString(3, record.playerName());
            statement.setObject(4, record.staffId());
            statement.setString(5, record.staffName());
            statement.setString(6, record.type().name());
            statement.setString(7, record.reason());
            statement.setString(8, record.evidence());
            statement.setString(9, record.ipHash());
            statement.setLong(10, record.durationMillis());
            var created = new Timestamp(record.createdAtEpochMilli());
            statement.setTimestamp(11, created);
            statement.setTimestamp(12, record.expiresAtEpochMilli() == 0L
                    ? null : new Timestamp(record.expiresAtEpochMilli()));
            statement.setString(13, authority.serverId());
            statement.setObject(14, authority.sessionId());
            statement.setLong(15, authority.fencingToken());
            statement.setString(16, outcome.name());
            statement.setTimestamp(17, outcome == Outcome.RECORDED ? null : created);
            statement.setString(18, record.offenceId().isEmpty() ? null : record.offenceId());
            statement.executeUpdate();
        }
    }

    void finish(UUID id, FencedPlayerWrite authority, Outcome outcome) {
        if (outcome == Outcome.RECORDED) throw new IllegalArgumentException("Recorded is not a final outcome");
        ledger.transaction(connection -> {
            UUID presetSubject = null;
            try (var query = connection.prepareStatement("""
                    SELECT player_id FROM edx_region_punishment WHERE id=? AND offence_id IS NOT NULL
                    """)) {
                query.setObject(1, id);
                try (var rows = query.executeQuery()) {
                    if (rows.next()) presetSubject = rows.getObject(1, UUID.class);
                }
            }
            // A late receipt finalization cannot change the count during another preset's commit.
            if (presetSubject != null) RegionalRestrictionStore.lockSubject(connection, presetSubject);
            // Finalization reports an effect on the original lease. It never modifies the new lease.
            try (var statement = connection.prepareStatement("""
                    UPDATE edx_region_punishment SET outcome=?,finished_at=clock_timestamp()
                    WHERE id=? AND session_id=? AND token=? AND worker_id=? AND outcome='RECORDED'
                    """)) {
                statement.setString(1, outcome.name());
                statement.setObject(2, id);
                statement.setObject(3, authority.sessionId());
                statement.setLong(4, authority.fencingToken());
                statement.setString(5, authority.serverId());
                if (statement.executeUpdate() != 1) throw new IllegalStateException("Punishment audit state changed");
            }
            return null;
        });
    }
    Page page(UUID player, boolean warningsOnly, boolean includeArchived, int page, int size) {
        if (size < 1 || size > 54) throw new IllegalArgumentException("Invalid history page size");
        return ledger.transaction(connection -> {
            connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            long total;
            long active;
            try (var count = connection.prepareStatement("SELECT COUNT(*), COUNT(*) FILTER (WHERE " + ACTIVE + ") " + FILTER + VIEW)) {
                viewParameters(count, player, warningsOnly, includeArchived);
                try (var rows = count.executeQuery()) {
                    rows.next();
                    total = rows.getLong(1);
                    active = rows.getLong(2);
                }
            }
            int pages = (int) Math.clamp(Math.ceilDiv(total, size), 1, Integer.MAX_VALUE);
            int selected = Math.clamp(page, 0, pages - 1);
            try (var query = connection.prepareStatement("""
                    SELECT p.id,p.player_name,p.staff_id,p.staff_name,p.kind,p.reason,p.duration_millis,
                        p.created_at,p.expires_at,p.ip_hash,p.evidence,p.outcome,
                        o.operation_id,o.actor_id,o.actor_name,o.reason,o.created_at,
                    """ + ACTIVE + """
                        AS active_restriction,COALESCE(rev.actor_id,br.actor_id,fr.actor_id,jr.actor_id),
                        COALESCE(rev.actor_name,br.actor_name,fr.actor_name,jr.actor_name),
                        COALESCE(rev.reason,br.reason,fr.reason,jr.reason),
                        COALESCE(rev.created_at,br.created_at,fr.created_at,jr.created_at),p.offence_id
                    """ + FILTER + REVOCATION + """
                    LEFT JOIN edx_region_history_archive o ON o.operation_id=a.operation_id
                    """ + VIEW + "ORDER BY p.created_at DESC,p.id LIMIT ? OFFSET ?")) {
                viewParameters(query, player, warningsOnly, includeArchived);
                query.setInt(4, size);
                query.setLong(5, (long) selected * size);
                try (var rows = query.executeQuery()) {
                    var entries = new ArrayList<Entry>(size);
                    while (rows.next()) entries.add(entry(player, rows));
                    return new Page(List.copyOf(entries), selected, pages, total, active);
                }
            }
        });
    }

    List<UUID> archiveCandidates(UUID player) {
        return ledger.transaction(connection -> archiveCandidates(connection, player));
    }

    int archive(UUID player, FencedPlayerWrite authority, List<UUID> reviewed, UUID operation,
                UUID actor, String actorName, String reason, BooleanSupplier valid) {
        if (actor.equals(player) || reviewed.isEmpty() || reviewed.size() > ARCHIVE_BATCH)
            throw new ModerationDeniedException("No eligible records, or the batch limit was exceeded.");
        var audit = new HistoryArchive(reviewed.getFirst(), operation, player, actor, actorName, reason,
                System.currentTimeMillis());
        return ledger.transaction(connection -> {
            RegionalLedger.fence(connection, player, authority);
            if (!valid.getAsBoolean() || !archiveCandidates(connection, player).equals(reviewed) || !valid.getAsBoolean())
                throw new ModerationDeniedException("History or session changed. Review /clearhistory again.");
            try (var receipt = connection.prepareStatement("""
                    INSERT INTO edx_region_history_archive(operation_id,player_id,actor_id,actor_name,reason,created_at)
                    VALUES (?,?,?,?,?,?)
                    """)) {
                receipt.setObject(1, operation);
                receipt.setObject(2, player);
                receipt.setObject(3, actor);
                receipt.setString(4, audit.actorName());
                receipt.setString(5, audit.reason());
                receipt.setTimestamp(6, new Timestamp(audit.archivedAt()));
                receipt.executeUpdate();
            }
            try (var links = connection.prepareStatement("""
                    INSERT INTO edx_region_punishment_archive(punishment_id,operation_id)
                    SELECT entry,? FROM unnest(?::uuid[]) AS approved(entry)
                    """)) {
                links.setObject(1, operation);
                var ids = connection.createArrayOf("uuid", reviewed.toArray(UUID[]::new));
                try {
                    links.setArray(2, ids);
                    return links.executeUpdate();
                } finally {
                    ids.free();
                }
            }
        });
    }

    private static List<UUID> archiveCandidates(Connection connection, UUID player) throws SQLException {
        try (var statement = connection.prepareStatement("SELECT p.id " + FILTER + """
                WHERE p.player_id=? AND a.punishment_id IS NULL
                    AND ((p.kind IN ('KICK','WARN') AND p.outcome IN ('DISPATCHED','ABORTED'))
                        OR (p.kind IN ('MUTE','TEMP_MUTE','BAN','TEMP_BAN','BLACKLIST','FREEZE','JAIL') AND p.outcome='DISPATCHED' AND NOT
                """ + ACTIVE + ")) ORDER BY p.id LIMIT ?")) {
            statement.setObject(1, player);
            statement.setInt(2, ARCHIVE_BATCH + 1);
            try (var rows = statement.executeQuery()) {
                var selected = new ArrayList<UUID>();
                while (rows.next()) selected.add(rows.getObject(1, UUID.class));
                return List.copyOf(selected);
            }
        }
    }

    private static void viewParameters(PreparedStatement statement, UUID player, boolean warningsOnly,
                                       boolean includeArchived) throws SQLException {
        statement.setObject(1, player);
        statement.setBoolean(2, warningsOnly);
        statement.setBoolean(3, includeArchived);
    }

    private static Entry entry(UUID player, ResultSet rows) throws SQLException {
        UUID id = rows.getObject(1, UUID.class);
        Timestamp expires = rows.getTimestamp(9);
        Timestamp revoked = rows.getTimestamp(22);
        var punishment = new PunishmentRecord(id, player, rows.getString(2), rows.getObject(3, UUID.class),
                rows.getString(4), PunishmentType.valueOf(rows.getString(5)), rows.getString(6), rows.getLong(7),
                rows.getTimestamp(8).getTime(), expires == null ? 0L : expires.getTime(),
                rows.getString(10), rows.getString(11), rows.getBoolean(18),
                revoked == null ? 0L : revoked.getTime(), rows.getString(20), rows.getString(23),
                rows.getString(19), rows.getString(21));
        UUID operation = rows.getObject(13, UUID.class);
        HistoryArchive archive = operation == null ? null : new HistoryArchive(id, operation, player,
                rows.getObject(14, UUID.class), rows.getString(15), rows.getString(16), rows.getTimestamp(17).getTime());
        return new Entry(punishment, Outcome.valueOf(rows.getString(12)), archive);
    }

}
