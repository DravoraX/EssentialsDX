package com.dravorax.essentialsdx.regional;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** Shared spawn coordinates, optimistic edit revisions, and durable publication receipts. */
final class RegionalSpawnStore {
    private static final int SPAWN_LOCK = 1942218504;
    record Key(String destination, boolean first) {
        Key {
            if (destination == null || !destination.matches("[a-z][a-z0-9._-]{0,63}"))
                throw new IllegalArgumentException("Invalid regional destination ID");
        }
    }
    record Spawn(long revision, RegionalSettings.Point point) { }
    record Edit(UUID operation, UUID actor, Key key, long expectedRevision, RegionalSettings.Point point) {
        Edit {
            Objects.requireNonNull(operation);
            Objects.requireNonNull(actor);
            Objects.requireNonNull(key);
            Objects.requireNonNull(point);
            if (expectedRevision < 0 || point.y() != Math.rint(point.y())) throw new IllegalArgumentException("Invalid spawn edit");
        }
    }

    private final RegionalLedger ledger;
    RegionalSpawnStore(RegionalLedger ledger) { this.ledger = ledger; }

    /** Called under the ledger startup migration lock. */
    static void initialize(Connection connection) throws SQLException {
        try (var s = connection.createStatement()) {
            s.execute("""
                    CREATE TABLE IF NOT EXISTS edx_region_spawn (
                        destination VARCHAR(64) NOT NULL, first_spawn BOOLEAN NOT NULL,
                        revision BIGINT NOT NULL CHECK(revision>0), world VARCHAR(64) NOT NULL,
                        x DOUBLE PRECISION NOT NULL CHECK(x BETWEEN -32000000 AND 32000000),
                        y DOUBLE PRECISION NOT NULL CHECK(y BETWEEN -2048 AND 4096 AND y=trunc(y)),
                        z DOUBLE PRECISION NOT NULL CHECK(z BETWEEN -32000000 AND 32000000),
                        yaw REAL NOT NULL CHECK(yaw BETWEEN -360 AND 360),
                        pitch REAL NOT NULL CHECK(pitch BETWEEN -90 AND 90),
                        PRIMARY KEY (destination,first_spawn))
                    """);
            s.execute("""
                    CREATE TABLE IF NOT EXISTS edx_region_spawn_edit (
                        operation UUID PRIMARY KEY, actor UUID NOT NULL, session_id UUID NOT NULL,
                        token BIGINT NOT NULL CHECK(token>0), destination VARCHAR(64) NOT NULL,
                        first_spawn BOOLEAN NOT NULL, expected BIGINT NOT NULL CHECK(expected>=0),
                        world VARCHAR(64) NOT NULL, x DOUBLE PRECISION NOT NULL, y DOUBLE PRECISION NOT NULL,
                        z DOUBLE PRECISION NOT NULL, yaw REAL NOT NULL, pitch REAL NOT NULL,
                        applied BOOLEAN NOT NULL, created TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp())
                    """);
        }
    }

    Optional<Spawn> find(Key key) {
        return ledger.transaction(connection -> find(connection, key));
    }

    boolean save(Edit edit, FencedPlayerWrite authority, BooleanSupplier current) {
        return ledger.transaction(c -> {
            RegionalLedger.fence(c, edit.actor(), authority);
            lock(c, edit.key(), false);
            if (!current.getAsBoolean()) return false;
            Boolean prior = prior(c, edit, authority);
            if (prior != null) return prior;
            long revision = find(c, edit.key()).map(Spawn::revision).orElse(0L);
            boolean applied = revision == edit.expectedRevision() && current.getAsBoolean();
            if (applied) {
                try (var q = c.prepareStatement("""
                        INSERT INTO edx_region_spawn(destination,first_spawn,revision,world,x,y,z,yaw,pitch)
                        VALUES (?,?,?,?,?,?,?,?,?) ON CONFLICT (destination,first_spawn) DO UPDATE SET
                            revision=EXCLUDED.revision,world=EXCLUDED.world,x=EXCLUDED.x,y=EXCLUDED.y,
                            z=EXCLUDED.z,yaw=EXCLUDED.yaw,pitch=EXCLUDED.pitch
                        """)) {
                    bindKey(q, 1, edit.key());
                    q.setLong(3, Math.addExact(revision, 1L));
                    bindPoint(q, 4, edit.point());
                    q.executeUpdate();
                }
            }
            try (var q = c.prepareStatement("""
                    INSERT INTO edx_region_spawn_edit(operation,actor,session_id,token,destination,first_spawn,
                        expected,world,x,y,z,yaw,pitch,applied) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                    """)) {
                q.setObject(1, edit.operation());
                q.setObject(2, edit.actor());
                q.setObject(3, authority.sessionId());
                q.setLong(4, authority.fencingToken());
                bindKey(q, 5, edit.key());
                q.setLong(7, edit.expectedRevision());
                bindPoint(q, 8, edit.point());
                q.setBoolean(14, applied);
                q.executeUpdate();
            }
            return applied;
        });
    }

    /** Share the destination edit lock, including when the reviewed coordinate is a YAML fallback. */
    boolean admit(Key key, Optional<Spawn> reviewed, UUID player, UUID operation, FencedPlayerWrite authority) {
        return ledger.transaction(c -> {
            RegionalLedger.fence(c, player, authority);
            lock(c, key, true);
            if (!reviewed.equals(find(c, key))) return false;
            RegionalLedger.state(c, player, operation, authority, "READY", "SUBMITTED");
            return true;
        });
    }

    private static void lock(Connection c, Key key, boolean shared) throws SQLException {
        var sql = shared ? "SELECT pg_advisory_xact_lock_shared(?,hashtext(?))" : "SELECT pg_advisory_xact_lock(?,hashtext(?))";
        try (var q = c.prepareStatement(sql)) {
            q.setInt(1, SPAWN_LOCK);
            q.setString(2, (key.first() ? "first:" : "spawn:") + key.destination());
            q.execute();
        }
    }

    private static Optional<Spawn> find(Connection c, Key key) throws SQLException {
        try (var q = c.prepareStatement("""
                SELECT revision,world,x,y,z,yaw,pitch FROM edx_region_spawn
                WHERE destination=? AND first_spawn=?
                """)) {
            bindKey(q, 1, key);
            try (var rows = q.executeQuery()) {
                return rows.next() ? Optional.of(new Spawn(rows.getLong(1), point(rows, 2))) : Optional.empty();
            }
        }
    }

    private static Boolean prior(Connection c, Edit edit, FencedPlayerWrite authority) throws SQLException {
        try (var q = c.prepareStatement("""
                SELECT actor,session_id,token,destination,first_spawn,expected,world,x,y,z,yaw,pitch,applied
                FROM edx_region_spawn_edit WHERE operation=?
                """)) {
            q.setObject(1, edit.operation());
            try (var row = q.executeQuery()) {
                if (!row.next()) return null;
                var stored = new Edit(edit.operation(), row.getObject(1, UUID.class),
                        new Key(row.getString(4), row.getBoolean(5)), row.getLong(6), point(row, 7));
                if (!edit.equals(stored) || !authority.sessionId().equals(row.getObject(2, UUID.class))
                        || authority.fencingToken() != row.getLong(3)) throw new IllegalStateException("Spawn edit ID conflict");
                return row.getBoolean(13);
            }
        }
    }

    private static RegionalSettings.Point point(ResultSet row, int index) throws SQLException {
        return new RegionalSettings.Point(row.getString(index), row.getDouble(index + 1), row.getDouble(index + 2),
                row.getDouble(index + 3), row.getFloat(index + 4), row.getFloat(index + 5));
    }

    private static void bindKey(PreparedStatement q, int index, Key key) throws SQLException {
        q.setString(index, key.destination());
        q.setBoolean(index + 1, key.first());
    }

    private static void bindPoint(PreparedStatement q, int index, RegionalSettings.Point point) throws SQLException {
        q.setString(index, point.worldId());
        q.setDouble(index + 1, point.x());
        q.setDouble(index + 2, point.y());
        q.setDouble(index + 3, point.z());
        q.setFloat(index + 4, point.yaw());
        q.setFloat(index + 5, point.pitch());
    }
}

