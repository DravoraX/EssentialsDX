package com.dravorax.essentialsdx.regional;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravorax.essentialsdx.moderation.ModerationDeniedException;
import com.dravorax.essentialsdx.moderation.PunishmentRecord;
import com.dravorax.essentialsdx.moderation.PunishmentType;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.Arrays;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;

/** Durable player restriction transitions. Table names come only from the enum. */
final class RegionalRestrictionStore {
    private static final UUID CONSOLE = new UUID(0, 0);
    private static final int OPERATION_LOCK_NAMESPACE = 1942218507;
    private static final int SUBJECT_LOCK_NAMESPACE = 1942218508;
    private static final long MAX_DURATION = Duration.ofDays(3650).toMillis();

    interface Binding {
        UUID id();
        String name();
        FencedPlayerWrite authority();
    }

    record Snapshot(PunishmentRecord active, long remainingMillis) {
        static final Snapshot CLEAR = new Snapshot(null, 0);
    }

    record Revocation(int count, Snapshot snapshot) { }

    enum Family {
        MUTE("mute", PunishmentType.MUTE, PunishmentType.TEMP_MUTE),
        BAN("ban", PunishmentType.BAN, PunishmentType.TEMP_BAN),
        FREEZE("freeze", PunishmentType.FREEZE, PunishmentType.FREEZE),
        JAIL("jail", PunishmentType.JAIL, PunishmentType.JAIL);

        final String label;
        final String activeTable;
        final String revocationTable;
        final String revokedTable;
        final PunishmentType permanent;
        final PunishmentType temporary;

        Family(String label, PunishmentType permanent, PunishmentType temporary) {
            this.label = label;
            this.activeTable = "edx_region_active_" + label;
            this.revocationTable = "edx_region_" + label + "_revocation";
            this.revokedTable = "edx_region_" + label + "_revoked";
            this.permanent = permanent;
            this.temporary = temporary;
        }
    }

    private final RegionalLedger ledger;
    private final Family family;
    private final String foreignRevocationQuery;

    RegionalRestrictionStore(RegionalLedger ledger, Family family) {
        this.ledger = ledger;
        this.family = family;
        foreignRevocationQuery = "WITH operation(id) AS (VALUES (?::uuid)) "
                + revocationQueries(family);
    }

    private static String revocationQueries(Family excluded) {
        return Arrays.stream(Family.values())
                .filter(other -> other != excluded)
                .map(other -> "SELECT 1 FROM " + other.revocationTable + " WHERE id=(SELECT id FROM operation)")
                .collect(Collectors.joining(" UNION ALL "));
    }

    static void initialize(Connection connection, Family family) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS %s (
                        punishment_id UUID PRIMARY KEY REFERENCES edx_region_punishment(id),
                        player_id UUID NOT NULL, created_at TIMESTAMPTZ NOT NULL, expires_at TIMESTAMPTZ)
                    """.formatted(family.activeTable));
            statement.execute("""
                    CREATE INDEX IF NOT EXISTS %1$s_expiry
                    ON %1$s(player_id,expires_at DESC NULLS FIRST,created_at DESC,punishment_id)
                    """.formatted(family.activeTable));
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS %s (
                        id UUID PRIMARY KEY, player_id UUID NOT NULL, actor_id UUID NOT NULL,
                        actor_name VARCHAR(64) NOT NULL, reason VARCHAR(1000) NOT NULL, created_at TIMESTAMPTZ NOT NULL)
                    """.formatted(family.revocationTable));
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS %s (
                        punishment_id UUID PRIMARY KEY REFERENCES edx_region_punishment(id),
                        revocation_id UUID NOT NULL REFERENCES %s(id))
                    """.formatted(family.revokedTable, family.revocationTable));
            statement.execute("""
                    CREATE INDEX IF NOT EXISTS %1$s_operation
                    ON %1$s(revocation_id)
                    """.formatted(family.revokedTable));
        }
    }

    static String actorName(UUID id, String name, FencedPlayerWrite authority) {
        Objects.requireNonNull(id);
        if (CONSOLE.equals(id) != (authority == null))
            throw new IllegalArgumentException("Expected a fenced staff member or authenticated console");
        return text(name, 64, false);
    }

    static String targetName(UUID id, String name) {
        Objects.requireNonNull(id);
        if (CONSOLE.equals(id)) throw new IllegalArgumentException("Expected a player");
        return text(name, 64, false);
    }

    Snapshot read(UUID player) {
        return ledger.transaction(connection -> read(connection, player, family));
    }

    Snapshot apply(UUID operation, Binding actor, Binding target, PunishmentType type, long durationMillis,
                   String reason, String evidence, BooleanSupplier current) {
        return apply(operation, actor, target, type, durationMillis, reason, evidence, null, current);
    }

    Snapshot apply(UUID operation, Binding actor, Binding target, PunishmentType type, long durationMillis,
                   String reason, String evidence, RegionalPunishmentStore.PresetReview reviewed,
                   BooleanSupplier current) {
        Objects.requireNonNull(operation);
        boolean blacklist = family == Family.BAN && type == PunishmentType.BLACKLIST && durationMillis == 0;
        if (durationMillis < 0 || durationMillis > MAX_DURATION
                || (!blacklist && type != (durationMillis == 0 ? family.permanent : family.temporary)))
            throw new IllegalArgumentException("Invalid restriction type or duration");
        String safeReason = text(reason, 1_000, false);
        String safeEvidence = text(evidence, 4_000, true);
        String offence = reviewed == null ? null : reviewed.offenceId();
        return ledger.transaction(connection -> {
            lock(connection, operation, actor, target, false, current);
            if (!matchesIssue(connection, operation, actor.id(), target.id(), type, durationMillis,
                    safeReason, safeEvidence, offence)) {
                if (revokedCount(connection, operation, actor.id(), target.id(), safeReason) != null) throw conflict();
                if (reviewed != null) RegionalPunishmentStore.requireReviewed(connection, target.id(), reviewed);
                long now = databaseTime(connection);
                long expiry = durationMillis == 0 ? 0 : Math.addExact(now, durationMillis);
                prune(connection, target.id(), now);
                var punishment = new PunishmentRecord(operation, target.id(), target.name(), actor.id(), actor.name(),
                        type, safeReason, durationMillis, now, expiry, "", safeEvidence, true, 0, "",
                        offence, "", "");
                RegionalPunishmentStore.insert(connection, punishment, target.authority(), RegionalPunishmentStore.Outcome.DISPATCHED);
                try (var statement = connection.prepareStatement("""
                        INSERT INTO %s(punishment_id,player_id,created_at,expires_at) VALUES (?,?,?,?)
                        """.formatted(family.activeTable))) {
                    statement.setObject(1, operation);
                    statement.setObject(2, target.id());
                    statement.setTimestamp(3, new Timestamp(now));
                    statement.setTimestamp(4, expiry == 0 ? null : new Timestamp(expiry));
                    statement.executeUpdate();
                }
            }
            Snapshot snapshot = read(connection, target.id(), family);
            requireCurrent(current);
            return snapshot;
        });
    }

    Revocation revoke(UUID operation, Binding actor, Binding target, String reason, BooleanSupplier current) {
        Objects.requireNonNull(operation);
        String safeReason = text(reason, 1_000, false);
        return ledger.transaction(connection -> {
            lock(connection, operation, actor, target, true, current);
            Integer affected = revokedCount(connection, operation, actor.id(), target.id(), safeReason);
            if (affected == null) {
                if (hasPunishment(connection, operation)) throw conflict();
                long now = databaseTime(connection);
                prune(connection, target.id(), now);
                try (var statement = connection.prepareStatement("""
                        INSERT INTO %s(id,player_id,actor_id,actor_name,reason,created_at) VALUES (?,?,?,?,?,?)
                        """.formatted(family.revocationTable))) {
                    statement.setObject(1, operation);
                    statement.setObject(2, target.id());
                    statement.setObject(3, actor.id());
                    statement.setString(4, actor.name());
                    statement.setString(5, safeReason);
                    statement.setTimestamp(6, new Timestamp(now));
                    statement.executeUpdate();
                }
                try (var statement = connection.prepareStatement("""
                        WITH removed AS (DELETE FROM %s WHERE player_id=? RETURNING punishment_id)
                        INSERT INTO %s(punishment_id,revocation_id)
                        SELECT punishment_id,? FROM removed
                        """.formatted(family.activeTable, family.revokedTable))) {
                    statement.setObject(1, target.id());
                    statement.setObject(2, operation);
                    affected = statement.executeUpdate();
                }
            }
            Snapshot snapshot = read(connection, target.id(), family);
            requireCurrent(current);
            return new Revocation(affected, snapshot);
        });
    }

    private void lock(Connection connection, UUID operation, Binding actor, Binding target, boolean revoking,
                      BooleanSupplier current) throws SQLException {
        if (actor.id().equals(target.id()))
            throw new ModerationDeniedException("You cannot change your own " + family.label + ".");
        var subjectAuthority = target.authority();
        if (subjectAuthority == null && !(family == Family.BAN && revoking && CONSOLE.equals(actor.id())))
            throw new ModerationDeniedException("An active player owner is required for this " + family.label + " change.");
        lockFencedChange(connection, operation, actor, target.id(), subjectAuthority, current);
        rejectRevocation(connection, operation, foreignRevocationQuery);
    }

    static void lockFencedChange(Connection connection, UUID operation, Binding actor, UUID subject,
                                 FencedPlayerWrite subjectAuthority, BooleanSupplier current) throws SQLException {
        if (actor.authority() != null && (subjectAuthority == null
                || !actor.authority().serverId().equals(subjectAuthority.serverId())))
            throw new ModerationDeniedException("Restriction changes require the subject on your current worker.");
        requireCurrent(current);
        advisoryLock(connection, OPERATION_LOCK_NAMESPACE, operation.hashCode());
        // Offline BAN revocations do not have a lease. They still serialize with all preset writes.
        lockSubject(connection, subject);
        // A stable UUID order prevents staff from taking their two lease fences in opposite order.
        boolean actorFirst = actor.authority() != null && actor.id().compareTo(subject) < 0;
        if (actorFirst) RegionalLedger.fence(connection, actor.id(), actor.authority());
        if (subjectAuthority != null) RegionalLedger.fence(connection, subject, subjectAuthority);
        if (!actorFirst && actor.authority() != null) RegionalLedger.fence(connection, actor.id(), actor.authority());
        requireCurrent(current);
    }

    private static final String ANY_REVOCATION_QUERY = "WITH operation(id) AS (VALUES (?::uuid)) "
            + revocationQueries(null);

    static void rejectAnyRevocation(Connection connection, UUID operation) throws SQLException {
        rejectRevocation(connection, operation, ANY_REVOCATION_QUERY);
    }

    private static void rejectRevocation(Connection connection, UUID operation, String sql) throws SQLException {
        try (var query = connection.prepareStatement(sql)) {
            query.setObject(1, operation);
            try (var rows = query.executeQuery()) { if (rows.next()) throw conflict(); }
        }
    }

    static void lockSubject(Connection connection, UUID subject) throws SQLException {
        advisoryLock(connection, SUBJECT_LOCK_NAMESPACE, subject.hashCode());
    }

    private static void advisoryLock(Connection connection, int namespace, int key) throws SQLException {
        try (var statement = connection.prepareStatement("SELECT pg_advisory_xact_lock(?,?)")) {
            statement.setInt(1, namespace);
            statement.setInt(2, key);
            statement.execute();
        }
    }

    static void requireCurrent(BooleanSupplier current) {
        if (!current.getAsBoolean())
            throw new ModerationDeniedException("Authorization or worker session changed. Run the command again.");
    }

    private void prune(Connection connection, UUID player, long now) throws SQLException {
        try (var statement = connection.prepareStatement(
                "DELETE FROM " + family.activeTable + " WHERE player_id=? AND expires_at<=?")) {
            statement.setObject(1, player);
            statement.setTimestamp(2, new Timestamp(now));
            statement.executeUpdate();
        }
    }

    static long databaseTime(Connection connection) throws SQLException {
        try (var statement = connection.createStatement(); var rows = statement.executeQuery("SELECT clock_timestamp()")) {
            rows.next();
            return rows.getTimestamp(1).getTime();
        }
    }

    static Snapshot read(Connection connection, UUID player, Family family) throws SQLException {
        Objects.requireNonNull(player);
        // A permanent or last-to-expire restriction covers all overlapping restrictions.
        try (var query = connection.prepareStatement("""
                WITH sample AS MATERIALIZED (SELECT clock_timestamp() AS checked_at)
                SELECT p.id,p.player_name,p.staff_id,p.staff_name,p.kind,p.reason,
                    p.duration_millis,p.created_at,p.expires_at,p.evidence,
                    CASE WHEN m.expires_at IS NULL THEN -1
                        ELSE CEIL(EXTRACT(EPOCH FROM (m.expires_at-sample.checked_at))*1000)::bigint END,
                    p.offence_id
                FROM %s m
                JOIN edx_region_punishment p ON p.id=m.punishment_id
                CROSS JOIN sample
                WHERE m.player_id=? AND (m.expires_at IS NULL OR m.expires_at>sample.checked_at)
                ORDER BY m.expires_at DESC NULLS FIRST,m.created_at DESC,m.punishment_id LIMIT 1
                """.formatted(family.activeTable))) {
            query.setObject(1, player);
            try (var rows = query.executeQuery()) {
                if (!rows.next()) return Snapshot.CLEAR;
                Timestamp expiry = rows.getTimestamp(9);
                var record = new PunishmentRecord(rows.getObject(1, UUID.class), player, rows.getString(2),
                        rows.getObject(3, UUID.class), rows.getString(4), PunishmentType.valueOf(rows.getString(5)),
                        rows.getString(6), rows.getLong(7), rows.getTimestamp(8).getTime(),
                        expiry == null ? 0 : expiry.getTime(), "", rows.getString(10), true, 0, "",
                        rows.getString(12), "", "");
                return new Snapshot(record, rows.getLong(11));
            }
        }
    }

    private static boolean matchesIssue(Connection connection, UUID operation, UUID actor, UUID target,
                                        PunishmentType type, long duration, String reason, String evidence,
                                        String offence) throws SQLException {
        try (var query = connection.prepareStatement("""
                SELECT player_id,staff_id,kind,duration_millis,reason,evidence,offence_id
                FROM edx_region_punishment WHERE id=?
                """)) {
            query.setObject(1, operation);
            try (var rows = query.executeQuery()) {
                if (!rows.next()) return false;
                if (!target.equals(rows.getObject(1, UUID.class)) || !actor.equals(rows.getObject(2, UUID.class))
                        || !type.name().equals(rows.getString(3)) || duration != rows.getLong(4)
                        || !reason.equals(rows.getString(5)) || !evidence.equals(rows.getString(6))
                        || !Objects.equals(offence, rows.getString(7))) throw conflict();
                return true;
            }
        }
    }

    private Integer revokedCount(Connection connection, UUID operation, UUID actor, UUID target, String reason) throws SQLException {
        try (var query = connection.prepareStatement("""
                SELECT r.player_id,r.actor_id,r.reason,(SELECT COUNT(*) FROM %s WHERE revocation_id=r.id)
                FROM %s r WHERE r.id=?
                """.formatted(family.revokedTable, family.revocationTable))) {
            query.setObject(1, operation);
            try (var rows = query.executeQuery()) {
                if (!rows.next()) return null;
                if (!target.equals(rows.getObject(1, UUID.class)) || !actor.equals(rows.getObject(2, UUID.class))
                        || !reason.equals(rows.getString(3))) throw conflict();
                return Math.toIntExact(rows.getLong(4));
            }
        }
    }

    private static boolean hasPunishment(Connection connection, UUID operation) throws SQLException {
        try (var query = connection.prepareStatement("SELECT 1 FROM edx_region_punishment WHERE id=?")) {
            query.setObject(1, operation);
            try (var rows = query.executeQuery()) { return rows.next(); }
        }
    }

    private static ModerationDeniedException conflict() {
        return new ModerationDeniedException("Restriction operation ID already belongs to a different action.");
    }

    private static String text(String value, int limit, boolean allowEmpty) {
        if (value == null || (!allowEmpty && value.isBlank()) || value.length() > limit
                || value.codePoints().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Invalid moderation name, reason, or evidence");
        return value.strip();
    }
}

