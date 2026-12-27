package com.dravorax.essentialsdx.regional;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravora.multiregion.api.player.PlayerDataRestoreContext;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.*;
import java.util.*;

/** EssentialsDX-owned shared tables only. Every player mutation locks/adopts its
 * fence and commits its operation in the SAME transaction. Never called on ticks. */
final class RegionalLedger implements AutoCloseable {
    record Job(UUID id, UUID player, String region, String profile, String state, UUID claimant,
               RegionalSettings.Point point) { }
    private final HikariDataSource pool;
    RegionalLedger(String url, String user, String password) throws SQLException {
        var c = new HikariConfig(); c.setDriverClassName("org.postgresql.Driver");
        c.setJdbcUrl(url); c.setUsername(user); c.setPassword(password);
        c.setMaximumPoolSize(4); c.setMinimumIdle(0); c.setConnectionTimeout(3000); c.setValidationTimeout(1000);
        c.setConnectionInitSql("SET statement_timeout = '5s'"); c.setPoolName("EssentialsDX-regional");
        pool = new HikariDataSource(c);
        try (var connection = pool.getConnection(); var s = connection.createStatement()) {
            connection.setAutoCommit(false);
            // Our dedicated database bootstrap only; never MRDX session locks.
            s.execute("SELECT pg_advisory_xact_lock(1942218501)");
            s.execute("CREATE TABLE IF NOT EXISTS edx_region_authority (player_id UUID PRIMARY KEY, token BIGINT NOT NULL CHECK(token>0), session_id UUID NOT NULL, cooldown_until TIMESTAMPTZ NOT NULL DEFAULT 'epoch')");
            s.execute("CREATE TABLE IF NOT EXISTS edx_region_operation (id UUID PRIMARY KEY, player_id UUID NOT NULL, session_id UUID NOT NULL, token BIGINT NOT NULL, kind VARCHAR(16) NOT NULL, region VARCHAR(64) NOT NULL, profile VARCHAR(64) NOT NULL, state VARCHAR(24) NOT NULL, created TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(), expires TIMESTAMPTZ NOT NULL, claimant UUID, world VARCHAR(64), x DOUBLE PRECISION, y DOUBLE PRECISION, z DOUBLE PRECISION)");
            s.execute("""
                    DO $migration$
                    BEGIN
                        IF EXISTS (SELECT 1 FROM pg_attribute WHERE attrelid='edx_region_operation'::regclass
                                AND attname='kind' AND atttypmod BETWEEN 5 AND 13) THEN
                            ALTER TABLE edx_region_operation ALTER COLUMN kind TYPE VARCHAR(16);
                        END IF;
                    END
                    $migration$
                    """);
            s.execute("CREATE INDEX IF NOT EXISTS edx_region_pending_expiry ON edx_region_operation(region,expires,created) WHERE state='RESOLVING'");
            s.execute("CREATE INDEX IF NOT EXISTS edx_region_owner ON edx_region_operation(player_id,created)");
            s.execute("CREATE TABLE IF NOT EXISTS edx_region_restore (transfer_id UUID PRIMARY KEY, player_id UUID NOT NULL, token BIGINT NOT NULL, session_id UUID NOT NULL, snapshot BIGINT NOT NULL)");
            com.dravorax.essentialsdx.settings.RegionalPreferenceStore.initialize(connection);
            com.dravorax.essentialsdx.user.RegionalSpeedStore.initialize(connection);
            RegionalProfileStore.initialize(connection);
            RegionalNicknames.initialize(connection);
            RegionalPunishmentStore.initialize(connection);
            RegionalMuteStore.initialize(connection);
            RegionalBanStore.initialize(connection);
            RegionalFreezeStore.initialize(connection);
            RegionalJailStore.initialize(connection);
            RegionalIpBanStore.initialize(connection);
            RegionalSpawnStore.initialize(connection);
            RegionalCaseStore.initialize(connection);
            RegionalMaintenanceStore.initialize(connection);
            RegionalVanishStore.initialize(connection);
            connection.commit();
        } catch (SQLException | RuntimeException error) { pool.close(); throw error; }
    }

    boolean begin(UUID player, UUID op, FencedPlayerWrite authority, String kind, String region, String profile, int cooldown, int timeout) {
        return begin(player, op, authority, kind, region, profile, cooldown, timeout, false);
    }

    boolean begin(UUID player, UUID op, FencedPlayerWrite authority, String kind, String region, String profile,
                  int cooldown, int timeout, boolean networkRtp) {
        if (networkRtp && !kind.equals("RTP")) throw new IllegalArgumentException("Network search requires RTP");
        String initialState = networkRtp ? "NETWORK_SEARCH" : kind.equals("RTP") ? "RESOLVING" : "READY";
        return transaction(c -> {
            fence(c, player, authority);
            try (var p = c.prepareStatement("SELECT player_id,session_id,token,kind,region,profile FROM edx_region_operation WHERE id=?")) {
                p.setObject(1, op); try (var r = p.executeQuery()) { if (r.next()) {
                    if (!player.equals(r.getObject(1, UUID.class)) || !authority.sessionId().equals(r.getObject(2, UUID.class))
                            || authority.fencingToken() != r.getLong(3) || !kind.equals(r.getString(4)) || !region.equals(r.getString(5)) || !profile.equals(r.getString(6))) throw new IllegalStateException("Operation ID conflict");
                    return true;
                } }
            }
            try (var p = c.prepareStatement("SELECT cooldown_until>clock_timestamp() FROM edx_region_authority WHERE player_id=?")) {
                p.setObject(1, player); try (var r = p.executeQuery()) { r.next(); if (kind.equals("RTP") && r.getBoolean(1)) return false; }
            }
            try (var p = c.prepareStatement("INSERT INTO edx_region_operation(id,player_id,session_id,token,kind,region,profile,state,expires) VALUES (?,?,?,?,?,?,?, ?,clock_timestamp()+(? * INTERVAL '1 second'))")) {
                p.setObject(1, op); p.setObject(2, player); p.setObject(3, authority.sessionId()); p.setLong(4, authority.fencingToken());
                p.setString(5, kind); p.setString(6, region); p.setString(7, profile); p.setString(8, initialState); p.setInt(9, timeout); p.executeUpdate();
            }
            if (kind.equals("RTP")) try (var p = c.prepareStatement("UPDATE edx_region_authority SET cooldown_until=clock_timestamp()+(? * INTERVAL '1 second') WHERE player_id=?")) {
                p.setInt(1, cooldown); p.setObject(2, player); p.executeUpdate();
            }
            return true;
        });
    }

    /** Direct-search results can only be submitted by the player owner that reserved the operation. */
    void submitNetworkRtp(UUID player, UUID op, FencedPlayerWrite authority, RegionalSettings.Point point) {
        transaction(c -> {
            fence(c, player, authority);
            try (var p = c.prepareStatement("""
                    UPDATE edx_region_operation SET state='SUBMITTED',world=?,x=?,y=?,z=?
                    WHERE id=? AND player_id=? AND session_id=? AND token=? AND kind='RTP' AND state='NETWORK_SEARCH'
                    """)) {
                p.setString(1, point.worldId()); p.setDouble(2, point.x()); p.setDouble(3, point.y()); p.setDouble(4, point.z());
                p.setObject(5, op); p.setObject(6, player); p.setObject(7, authority.sessionId()); p.setLong(8, authority.fencingToken());
                if (p.executeUpdate() != 1) throw new IllegalStateException("Network RTP operation state changed");
            }
            return null;
        });
    }

    /** Used only before SDK dispatch, including cancellation while the submission write was in flight. */
    void abandonNetworkRtp(UUID player, UUID op, FencedPlayerWrite authority, String next) {
        if (!next.equals("CANCELLED") && !next.equals("REJECTED")) throw new IllegalArgumentException("Invalid RTP outcome");
        transaction(c -> {
            fence(c, player, authority);
            try (var p = c.prepareStatement("""
                    UPDATE edx_region_operation SET state=?
                    WHERE id=? AND player_id=? AND session_id=? AND token=? AND kind='RTP'
                    AND state IN ('NETWORK_SEARCH','SUBMITTED')
                    """)) {
                p.setString(1, next); p.setObject(2, op); p.setObject(3, player);
                p.setObject(4, authority.sessionId()); p.setLong(5, authority.fencingToken()); p.executeUpdate();
            }
            return null;
        });
    }

    void state(UUID player, UUID op, FencedPlayerWrite authority, String expected, String next) {
        transaction(c -> { fence(c, player, authority); state(c,player,op,authority,expected,next);return null; });
    }
    /** Caller must fence in this same transaction before changing an intent. */
    static void state(Connection c,UUID player,UUID op,FencedPlayerWrite authority,String expected,String next)throws SQLException {
        if (!Set.of("SUBMITTED", "LOCAL_COMPLETED", "REJECTED", "CANCELLED").contains(next)) throw new IllegalArgumentException("Invalid state");
            try (var p = c.prepareStatement("UPDATE edx_region_operation SET state=? WHERE id=? AND player_id=? AND session_id=? AND token=? AND state=?")) {
                p.setString(1, next); p.setObject(2, op); p.setObject(3, player); p.setObject(4, authority.sessionId()); p.setLong(5, authority.fencingToken()); p.setString(6, expected);
                if (p.executeUpdate() != 1) throw new IllegalStateException("Operation state changed");
            }
    }

    /** Capture is a read-only barrier after this worker's admitted writes. */
    void barrier() { transaction(c -> { try (var s = c.createStatement()) { s.execute("SELECT 1"); } return null; }); }
    void restore(UUID player, PlayerDataRestoreContext context) {
        transaction(c -> { fence(c, player, context.authority());
            try (var p = c.prepareStatement("INSERT INTO edx_region_restore(transfer_id,player_id,token,session_id,snapshot) VALUES (?,?,?,?,?) ON CONFLICT DO NOTHING")) {
                p.setObject(1, context.transferId()); p.setObject(2, player); p.setLong(3, context.fencingToken()); p.setObject(4, context.sessionId()); p.setLong(5, context.snapshotVersion()); p.executeUpdate();
            }
            try (var p = c.prepareStatement("SELECT player_id,token,session_id,snapshot FROM edx_region_restore WHERE transfer_id=?")) {
                p.setObject(1, context.transferId()); try (var r = p.executeQuery()) { r.next();
                    if (!player.equals(r.getObject(1, UUID.class)) || r.getLong(2) != context.fencingToken() || !context.sessionId().equals(r.getObject(3, UUID.class)) || r.getLong(4) != context.snapshotVersion()) throw new IllegalStateException("Restore ID conflict");
                }
            } return null;
        });
    }

    Optional<Job> claim(String region, UUID worker) {
        return transaction(c -> {
            try (var p = c.prepareStatement("SELECT id FROM edx_region_operation WHERE region=? AND state='RESOLVING' AND expires>CURRENT_TIMESTAMP ORDER BY expires,created LIMIT 1 FOR UPDATE SKIP LOCKED")) {
                p.setString(1, region); try (var r = p.executeQuery()) { if (!r.next()) return Optional.empty(); UUID id = r.getObject(1, UUID.class);
                    try (var update = c.prepareStatement("UPDATE edx_region_operation SET state='SEARCHING',claimant=? WHERE id=?")) { update.setObject(1, worker); update.setObject(2, id); update.executeUpdate(); }
                    return read(c, id);
                }
            }
        });
    }
    void answer(Job job, UUID worker, RegionalSettings.Point point) {
        transaction(c -> {
            try (var p = c.prepareStatement("UPDATE edx_region_operation SET state=?,world=?,x=?,y=?,z=? WHERE id=? AND claimant=? AND state='SEARCHING' AND expires>clock_timestamp()")) {
                p.setString(1, point == null ? "NO_LOCATION" : "READY"); p.setString(2, point == null ? null : point.worldId());
                p.setObject(3, point == null ? null : point.x()); p.setObject(4, point == null ? null : point.y()); p.setObject(5, point == null ? null : point.z()); p.setObject(6, job.id()); p.setObject(7, worker); p.executeUpdate();
            } return null;
        });
    }
    Optional<Job> read(UUID id) { return transaction(c -> read(c, id)); }
    private Optional<Job> read(Connection c, UUID id) throws SQLException {
        try (var p = c.prepareStatement("SELECT player_id,region,profile,state,claimant,world,x,y,z FROM edx_region_operation WHERE id=?")) {
            p.setObject(1, id); try (var r = p.executeQuery()) {
                if (!r.next()) return Optional.empty(); String world = r.getString(6);
                return Optional.of(new Job(id, r.getObject(1, UUID.class), r.getString(2), r.getString(3), r.getString(4), r.getObject(5, UUID.class),
                        world == null ? null : new RegionalSettings.Point(world, r.getDouble(7), r.getDouble(8), r.getDouble(9), 0, 0)));
            }
        }
    }
    static void fence(Connection c, UUID player, FencedPlayerWrite authority) throws SQLException {
        try (var p = c.prepareStatement("INSERT INTO edx_region_authority(player_id,token,session_id) VALUES (?,?,?) ON CONFLICT DO NOTHING")) {
            p.setObject(1, player); p.setLong(2, authority.fencingToken()); p.setObject(3, authority.sessionId()); p.executeUpdate();
        }
        try (var p = c.prepareStatement("SELECT token,session_id FROM edx_region_authority WHERE player_id=? FOR UPDATE")) {
            p.setObject(1, player); try (var r = p.executeQuery()) { r.next();
                if (authority.fencingToken() < r.getLong(1) || authority.fencingToken() == r.getLong(1) && !authority.sessionId().equals(r.getObject(2, UUID.class))) throw new IllegalStateException("Stale player authority");
            }
        }
        try (var p = c.prepareStatement("UPDATE edx_region_authority SET token=?,session_id=? WHERE player_id=?")) {
            p.setLong(1, authority.fencingToken()); p.setObject(2, authority.sessionId()); p.setObject(3, player); p.executeUpdate();
        }
    }
    @FunctionalInterface interface Transaction<T> { T run(Connection c) throws SQLException; }
    <T> T transaction(Transaction<T> work) {
        try (var c = pool.getConnection()) { c.setAutoCommit(false);
            try { T result = work.run(c); c.commit(); return result; }
            catch (SQLException | RuntimeException error) { try { c.rollback(); } catch (SQLException rollback) { error.addSuppressed(rollback); } throw error; }
        } catch (SQLException failure) { throw new IllegalStateException("Regional storage unavailable", failure); }
    }
    /** A fresh-login burst must not use a connection required to freeze or restore a player. */
    HikariDataSource openAdmissionReader() {
        var configuration = new HikariConfig();
        configuration.setDriverClassName("org.postgresql.Driver");
        configuration.setJdbcUrl(pool.getJdbcUrl());
        configuration.setUsername(pool.getUsername());
        configuration.setPassword(pool.getPassword());
        configuration.setMaximumPoolSize(2);
        configuration.setMinimumIdle(0);
        configuration.setConnectionTimeout(750);
        configuration.setValidationTimeout(500);
        configuration.setInitializationFailTimeout(-1);
        configuration.addDataSourceProperty("connectTimeout", "2");
        configuration.addDataSourceProperty("socketTimeout", "2");
        configuration.setReadOnly(true);
        configuration.setConnectionInitSql("SET statement_timeout = '1500ms'");
        configuration.setPoolName("EssentialsDX-regional-login");
        return new HikariDataSource(configuration);
    }

    @Override public void close() { pool.close(); }
}
