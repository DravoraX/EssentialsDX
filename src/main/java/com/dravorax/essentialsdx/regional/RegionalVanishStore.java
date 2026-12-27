package com.dravorax.essentialsdx.regional;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** Shared staff visibility and the revisions applied by trusted proxy instances. */
final class RegionalVanishStore {
    static final int MAX_HIDDEN = 1024;
    private final RegionalLedger ledger;

    RegionalVanishStore(RegionalLedger ledger) { this.ledger = ledger; }

    static void initialize(Connection connection) throws SQLException {
        try (var sql = connection.createStatement()) {
            sql.execute("""
                    CREATE TABLE IF NOT EXISTS edx_region_vanish_version (
                      singleton BOOLEAN PRIMARY KEY CHECK(singleton), revision BIGINT NOT NULL CHECK(revision >= 0)
                    )
                    """);
            sql.execute("INSERT INTO edx_region_vanish_version VALUES (TRUE, 0) ON CONFLICT DO NOTHING");
            sql.execute("""
                    CREATE TABLE IF NOT EXISTS edx_region_vanish (
                      player_id UUID PRIMARY KEY, revision BIGINT NOT NULL CHECK(revision > 0)
                    )
                    """);
            sql.execute("""
                    CREATE TABLE IF NOT EXISTS edx_region_vanish_proxy (
                      proxy_id VARCHAR(64) PRIMARY KEY, instance_id UUID NOT NULL,
                      revision BIGINT NOT NULL CHECK(revision >= 0), acknowledged_at TIMESTAMPTZ NOT NULL
                    )
                    """);
        }
    }

    /**
     * The same player-write stripe must serialize this with capture. The version row
     * serializes rare visibility changes across players so an acknowledged snapshot
     * cannot skip a lower revision that is still uncommitted.
     */
    long set(UUID player, boolean hidden, FencedPlayerWrite lease, BooleanSupplier current) {
        return ledger.transaction(connection -> {
            requireCurrent(current);
            RegionalLedger.fence(connection, player, lease);
            long latest;
            try (var query = connection.prepareStatement(
                    "SELECT revision FROM edx_region_vanish_version WHERE singleton=TRUE FOR UPDATE");
                 var rows = query.executeQuery()) {
                if (!rows.next()) throw new SQLException("Visibility version is unavailable");
                latest = rows.getLong(1);
            }
            long existing = revision(connection, player);
            if ((existing > 0) == hidden) {
                requireCurrent(current);
                return latest;
            }
            long revision = Math.incrementExact(latest);
            if (hidden) {
                try (var count = connection.prepareStatement("SELECT COUNT(*) FROM edx_region_vanish");
                     var rows = count.executeQuery()) {
                    if (!rows.next() || rows.getInt(1) >= MAX_HIDDEN)
                        throw new IllegalStateException("Network vanish capacity exceeded");
                }
                try (var insert = connection.prepareStatement("INSERT INTO edx_region_vanish VALUES (?, ?)")) {
                    insert.setObject(1, player);
                    insert.setLong(2, revision);
                    insert.executeUpdate();
                }
            } else {
                try (var delete = connection.prepareStatement("DELETE FROM edx_region_vanish WHERE player_id=?")) {
                    delete.setObject(1, player);
                    delete.executeUpdate();
                }
            }
            try (var update = connection.prepareStatement("UPDATE edx_region_vanish_version SET revision=? WHERE singleton=TRUE")) {
                update.setLong(1, revision);
                update.executeUpdate();
            }
            requireCurrent(current);
            return revision;
        });
    }

    boolean hidden(UUID player) {
        return ledger.transaction(connection -> revision(connection, player) > 0);
    }

    static long revision(Connection connection, UUID player) throws SQLException {
        try (var query = connection.prepareStatement("SELECT revision FROM edx_region_vanish WHERE player_id=?")) {
            query.setObject(1, player);
            try (var rows = query.executeQuery()) {
                return rows.next() ? rows.getLong(1) : 0;
            }
        }
    }

    /** An unacknowledged or expired proxy cannot carry a newly hidden player. */
    boolean readyToTransfer(UUID player, Set<String> expectedProxies) {
        return readyToTransfer(player, expectedProxies, false);
    }

    boolean readyToTransfer(UUID player, Set<String> expectedProxies, boolean nativeHidden) {
        return ledger.transaction(connection -> {
            long required = revision(connection, player);
            if (required == 0) return !nativeHidden;
            return proxiesApplied(connection, required, expectedProxies);
        });
    }

    boolean proxiesApplied(long required, Set<String> expectedProxies) {
        return ledger.transaction(connection -> proxiesApplied(connection, required, expectedProxies));
    }

    private static boolean proxiesApplied(Connection connection, long revision, Set<String> expectedProxies) throws SQLException {
        if (expectedProxies.isEmpty()) return false;
        Set<String> applied = new HashSet<>();
        try (var query = connection.prepareStatement("""
                SELECT proxy_id FROM edx_region_vanish_proxy
                WHERE revision >= ? AND acknowledged_at > clock_timestamp() - INTERVAL '10 seconds'
                """)) {
            query.setLong(1, revision);
            try (var rows = query.executeQuery()) {
                while (rows.next()) applied.add(rows.getString(1));
            }
        }
        return applied.containsAll(expectedProxies);
    }

    private static void requireCurrent(BooleanSupplier current) {
        if (!current.getAsBoolean()) throw new IllegalStateException("Visibility change lost player authority");
    }
}
