package com.dravorax.essentialsdx.regional;

import com.dravorax.essentialsdx.access.AddressFingerprint;
import com.dravorax.essentialsdx.moderation.ModerationDeniedException;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Arrays;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** Shared address restrictions. Creation and revocation are durable receipts keyed by operation UUID. */
final class RegionalIpBanStore {
    static final long MAX_DURATION = Duration.ofDays(3_650).toMillis();
    private static final UUID CONSOLE = new UUID(0, 0);
    private static final int OPERATION_LOCK = 1942218541;
    private static final int ADDRESS_LOCK = 1942218542;

    private final RegionalLedger ledger;
    private final AddressFingerprint fingerprints;

    RegionalIpBanStore(RegionalLedger ledger) {
        this.ledger = ledger;
        fingerprints = ledger.transaction(connection -> {
            try (var statement = connection.createStatement();
                 var row = statement.executeQuery("SELECT secret FROM edx_region_ip_ban_key WHERE id=1")) {
                if (!row.next()) throw new SQLException("The shared address fingerprint key is missing");
                byte[] key = row.getBytes(1);
                try { return new AddressFingerprint(key); }
                finally { Arrays.fill(key, (byte) 0); }
            }
        });
    }

    static void initialize(Connection connection) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS edx_region_ip_ban_key (
                        id SMALLINT PRIMARY KEY CHECK(id=1),
                        secret BYTEA NOT NULL CHECK(octet_length(secret)=32)
                    )
                    """);
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS edx_region_ip_ban (
                        id UUID PRIMARY KEY, address_digest VARCHAR(64) NOT NULL CHECK(length(address_digest)=64),
                        player_id UUID NOT NULL, player_name VARCHAR(32) NOT NULL,
                        staff_id UUID NOT NULL, staff_name VARCHAR(128) NOT NULL,
                        duration_millis BIGINT NOT NULL CHECK(duration_millis BETWEEN 0 AND 315360000000),
                        reason VARCHAR(1000) NOT NULL, evidence VARCHAR(4000) NOT NULL,
                        created_at TIMESTAMPTZ NOT NULL, expires_at TIMESTAMPTZ,
                        CHECK ((duration_millis=0) = (expires_at IS NULL))
                    )
                    """);
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS edx_region_ip_ban_revocation (
                        id UUID PRIMARY KEY, ban_id UUID NOT NULL UNIQUE REFERENCES edx_region_ip_ban(id),
                        staff_id UUID NOT NULL, staff_name VARCHAR(128) NOT NULL,
                        reason VARCHAR(1000) NOT NULL, created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
                    )
                    """);
            statement.execute("""
                    CREATE INDEX IF NOT EXISTS edx_region_ip_ban_digest
                    ON edx_region_ip_ban(address_digest,expires_at DESC NULLS FIRST,created_at DESC)
                    """);
            try (var row = statement.executeQuery("SELECT 1 FROM edx_region_ip_ban_key WHERE id=1")) {
                if (row.next()) return;
            }
            // Missing key with existing records means the database was incompletely restored.
            try (var row = statement.executeQuery("SELECT 1 FROM edx_region_ip_ban LIMIT 1")) {
                if (row.next()) throw new SQLException("The address fingerprint key is missing for existing IP bans");
            }
        }
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        try (var insert = connection.prepareStatement("INSERT INTO edx_region_ip_ban_key(id,secret) VALUES(1,?) ON CONFLICT DO NOTHING")) {
            insert.setBytes(1, key);
            insert.executeUpdate();
        } finally { Arrays.fill(key, (byte) 0); }
    }

    String fingerprint(byte[] numericAddress) { return fingerprints.digest(numericAddress); }

    UUID active(String addressDigest) {
        return ledger.transaction(connection -> active(connection, addressDigest));
    }

    static UUID active(Connection connection, String addressDigest) throws SQLException {
        try (var statement = connection.prepareStatement("""
                SELECT ban.id FROM edx_region_ip_ban ban
                WHERE ban.address_digest=? AND (ban.expires_at IS NULL OR ban.expires_at>statement_timestamp())
                  AND NOT EXISTS (SELECT 1 FROM edx_region_ip_ban_revocation revoke WHERE revoke.ban_id=ban.id)
                ORDER BY ban.expires_at DESC NULLS FIRST, ban.created_at DESC LIMIT 1
                """)) {
            statement.setString(1, addressDigest);
            try (var row = statement.executeQuery()) { return row.next() ? row.getObject(1, UUID.class) : null; }
        }
    }

    void apply(UUID operation, RegionalBanStore.Actor actor, RegionalBanStore.Target target, String addressDigest,
               long durationMillis, String reason, String evidence, BooleanSupplier current) {
        Objects.requireNonNull(operation);
        if (target.authority() == null || actor.id().equals(target.id())
                || actor.authority() != null && !actor.authority().serverId().equals(target.authority().serverId())) {
            throw denied("IP bans require a different player on your current worker.");
        }
        if (durationMillis < 0 || durationMillis > MAX_DURATION) throw denied("IP bans last at most 3650 days or can be permanent.");
        if (addressDigest == null || !addressDigest.matches("[0-9a-f]{64}")) throw denied("The target's forwarded address is unavailable.");
        validateText(reason, 8, 1_000);
        validateText(evidence, 0, 4_000);

        ledger.transaction(connection -> {
            requireCurrent(current);
            lock(connection, OPERATION_LOCK, operation.hashCode());
            lock(connection, ADDRESS_LOCK, addressDigest.hashCode());
            fence(connection, actor, target);
            requireCurrent(current);
            if (recordedBan(connection, operation, actor, target, addressDigest, durationMillis, reason, evidence)) return null;
            rejectUsedOperation(connection, "edx_region_ip_ban_revocation", operation);
            if (active(connection, addressDigest) != null) throw denied("That connection already has an active IP ban.");
            try (var insert = connection.prepareStatement("""
                    WITH sample AS MATERIALIZED (SELECT clock_timestamp() AS created)
                    INSERT INTO edx_region_ip_ban
                        (id,address_digest,player_id,player_name,staff_id,staff_name,duration_millis,reason,evidence,created_at,expires_at)
                    SELECT ?,?,?,?,?,?,?,?,?,created,created+NULLIF(?,0)*INTERVAL '1 millisecond' FROM sample
                    """)) {
                insert.setObject(1, operation);
                insert.setString(2, addressDigest);
                insert.setObject(3, target.id());
                insert.setString(4, target.name());
                insert.setObject(5, actor.id());
                insert.setString(6, actor.name());
                insert.setLong(7, durationMillis);
                insert.setString(8, reason);
                insert.setString(9, evidence);
                insert.setLong(10, durationMillis);
                insert.executeUpdate();
            }
            requireCurrent(current);
            return null;
        });
    }

    boolean revoke(UUID operation, RegionalBanStore.Actor actor, UUID reference, String reason, BooleanSupplier current) {
        Objects.requireNonNull(operation);
        Objects.requireNonNull(reference);
        if (!CONSOLE.equals(actor.id()) || actor.authority() != null) throw denied("Use a worker console to revoke an IP ban.");
        validateText(reason, 1, 1_000);
        return ledger.transaction(connection -> {
            requireCurrent(current);
            lock(connection, OPERATION_LOCK, operation.hashCode());
            try (var receipt = connection.prepareStatement("""
                    SELECT ban_id,staff_id,staff_name,reason FROM edx_region_ip_ban_revocation WHERE id=?
                    """)) {
                receipt.setObject(1, operation);
                try (var row = receipt.executeQuery()) {
                    if (row.next()) {
                        if (!reference.equals(row.getObject(1, UUID.class)) || !actor.id().equals(row.getObject(2, UUID.class))
                                || !actor.name().equals(row.getString(3)) || !reason.equals(row.getString(4))) throw conflict();
                        return true;
                    }
                }
            }
            rejectUsedOperation(connection, "edx_region_ip_ban", operation);
            try (var query = connection.prepareStatement("SELECT address_digest FROM edx_region_ip_ban WHERE id=?")) {
                query.setObject(1, reference);
                try (var row = query.executeQuery()) {
                    if (!row.next()) return false;
                    lock(connection, ADDRESS_LOCK, row.getString(1).hashCode());
                }
            }
            int updated;
            try (var insert = connection.prepareStatement("""
                    INSERT INTO edx_region_ip_ban_revocation(id,ban_id,staff_id,staff_name,reason)
                    SELECT ?, ban.id, ?, ?, ? FROM edx_region_ip_ban ban
                    WHERE ban.id=? AND (ban.expires_at IS NULL OR ban.expires_at>statement_timestamp())
                    ON CONFLICT(ban_id) DO NOTHING
                    """)) {
                insert.setObject(1, operation);
                insert.setObject(2, actor.id());
                insert.setString(3, actor.name());
                insert.setString(4, reason);
                insert.setObject(5, reference);
                updated = insert.executeUpdate();
            }
            requireCurrent(current);
            return updated == 1;
        });
    }

    private static boolean recordedBan(Connection connection, UUID operation, RegionalBanStore.Actor actor,
                                       RegionalBanStore.Target target, String digest, long duration, String reason, String evidence)
            throws SQLException {
        try (var receipt = connection.prepareStatement("""
                SELECT player_id,player_name,staff_id,staff_name,address_digest,duration_millis,reason,evidence
                FROM edx_region_ip_ban WHERE id=?
                """)) {
            receipt.setObject(1, operation);
            try (var row = receipt.executeQuery()) {
                if (!row.next()) return false;
                if (!target.id().equals(row.getObject(1, UUID.class)) || !target.name().equals(row.getString(2))
                        || !actor.id().equals(row.getObject(3, UUID.class)) || !actor.name().equals(row.getString(4))
                        || !digest.equals(row.getString(5)) || duration != row.getLong(6)
                        || !reason.equals(row.getString(7)) || !evidence.equals(row.getString(8))) throw conflict();
                return true;
            }
        }
    }

    private static void rejectUsedOperation(Connection connection, String table, UUID operation) throws SQLException {
        try (var query = connection.prepareStatement("SELECT 1 FROM " + table + " WHERE id=?")) {
            query.setObject(1, operation);
            try (var row = query.executeQuery()) { if (row.next()) throw conflict(); }
        }
    }

    private static void lock(Connection connection, int namespace, int key) throws SQLException {
        try (var statement = connection.prepareStatement("SELECT pg_advisory_xact_lock(?,?)")) {
            statement.setInt(1, namespace);
            statement.setInt(2, key);
            statement.execute();
        }
    }

    private static void fence(Connection connection, RegionalBanStore.Actor actor, RegionalBanStore.Target target)
            throws SQLException {
        boolean actorFirst = actor.authority() != null && actor.id().compareTo(target.id()) < 0;
        if (actorFirst) RegionalLedger.fence(connection, actor.id(), actor.authority());
        RegionalLedger.fence(connection, target.id(), target.authority());
        if (!actorFirst && actor.authority() != null) RegionalLedger.fence(connection, actor.id(), actor.authority());
    }

    private static void requireCurrent(BooleanSupplier current) {
        if (!current.getAsBoolean()) throw denied("Authorization or worker session changed. Run the command again.");
    }

    private static void validateText(String value, int minimum, int maximum) {
        if (value == null || value.strip().length() < minimum || value.length() > maximum
                || value.codePoints().anyMatch(Character::isISOControl)) {
            throw denied("The audit reason or evidence has an invalid length or contains control characters.");
        }
    }

    private static ModerationDeniedException denied(String message) { return new ModerationDeniedException(message); }
    private static ModerationDeniedException conflict() { return denied("The operation reference already belongs to a different change."); }
}
