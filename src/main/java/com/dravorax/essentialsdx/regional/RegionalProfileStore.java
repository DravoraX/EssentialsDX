package com.dravorax.essentialsdx.regional;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravorax.essentialsdx.kits.storage.KitLedger.Payload;
import com.dravorax.essentialsdx.leaderboard.LeaderboardMetric;
import com.dravorax.essentialsdx.leaderboard.RankedActivity;
import java.util.ArrayList;
import java.util.List;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Shared activity records. An elapsed checkpoint is credited at most once. */
final class RegionalProfileStore {
    record Profile(UUID player, String name, long firstJoin, long lastSeen, long playMillis, long creditedMillis) { }

    static void initialize(Connection connection) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS edx_region_profile (
                        player_id UUID PRIMARY KEY, name VARCHAR(16) NOT NULL, first_join BIGINT NOT NULL,
                        last_seen BIGINT NOT NULL, play_millis BIGINT NOT NULL CHECK(play_millis >= 0))
                    """);
            statement.execute("CREATE INDEX IF NOT EXISTS edx_region_profile_name ON edx_region_profile(lower(name))");
            statement.execute("CREATE INDEX IF NOT EXISTS edx_region_profile_playtime ON edx_region_profile(play_millis DESC,player_id)");
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS edx_region_statistics (
                        player_id UUID NOT NULL REFERENCES edx_region_profile(player_id),
                        metric VARCHAR(20) NOT NULL, amount BIGINT NOT NULL CHECK(amount > 0),
                        PRIMARY KEY(player_id,metric))
                    """);
            statement.execute("CREATE INDEX IF NOT EXISTS edx_region_statistics_rank ON edx_region_statistics(metric,amount DESC,player_id)");
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS edx_region_statistics_credit (
                        player_id UUID NOT NULL, visit UUID NOT NULL, token BIGINT NOT NULL,
                        metric VARCHAR(20) NOT NULL, amount BIGINT NOT NULL CHECK(amount > 0),
                        PRIMARY KEY(player_id,visit,metric))
                    """);
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS edx_region_profile_credit (
                        player_id UUID NOT NULL, visit UUID NOT NULL, token BIGINT NOT NULL,
                        elapsed BIGINT NOT NULL CHECK(elapsed >= 0), PRIMARY KEY(player_id, visit))
                    """);
        }
    }

    private static boolean profileExists(Connection connection, UUID player) throws SQLException {
        try (var query = connection.prepareStatement("SELECT 1 FROM edx_region_profile WHERE player_id=?")) {
            query.setObject(1, player);
            try (var rows = query.executeQuery()) {
                return rows.next();
            }
        }
    }

    private final RegionalLedger ledger;
    private final List<Payload> starterItems;

    RegionalProfileStore(RegionalLedger ledger) {
        this(ledger, List.of());
    }

    RegionalProfileStore(RegionalLedger ledger, List<Payload> starterItems) {
        this.ledger = ledger;
        this.starterItems = List.copyOf(starterItems);
    }

    void checkpoint(UUID player, UUID visit, FencedPlayerWrite authority, String name,
                    long joined, long seen, long elapsed) {
        checkpoint(player, visit, authority, name, joined, seen, elapsed, Map.of());
    }

    void checkpoint(UUID player, UUID visit, FencedPlayerWrite authority, String name,
                    long joined, long seen, long elapsed, Map<LeaderboardMetric, Long> statistics) {
        ledger.transaction(connection -> {
            RegionalLedger.fence(connection, player, authority);
            boolean firstJoin = !starterItems.isEmpty() && !profileExists(connection, player);
            long previous = credited(connection, player, visit);
            try (var credit = connection.prepareStatement("""
                    INSERT INTO edx_region_profile_credit(player_id,visit,token,elapsed) VALUES (?,?,?,?)
                    ON CONFLICT(player_id,visit) DO UPDATE SET elapsed=GREATEST(edx_region_profile_credit.elapsed,EXCLUDED.elapsed)
                    """)) {
                credit.setObject(1, player);
                credit.setObject(2, visit);
                credit.setLong(3, authority.fencingToken());
                credit.setLong(4, elapsed);
                credit.executeUpdate();
            }
            try (var profile = connection.prepareStatement("""
                    INSERT INTO edx_region_profile(player_id,name,first_join,last_seen,play_millis) VALUES (?,?,?,?,?)
                    ON CONFLICT(player_id) DO UPDATE SET
                        name=CASE WHEN EXCLUDED.last_seen >= edx_region_profile.last_seen
                            THEN EXCLUDED.name ELSE edx_region_profile.name END,
                        first_join=LEAST(edx_region_profile.first_join,EXCLUDED.first_join),
                        last_seen=GREATEST(edx_region_profile.last_seen,EXCLUDED.last_seen),
                        play_millis=edx_region_profile.play_millis+EXCLUDED.play_millis
                    """)) {
                profile.setObject(1, player);
                profile.setString(2, name);
                profile.setLong(3, joined);
                profile.setLong(4, seen);
                profile.setLong(5, Math.max(0L, elapsed - previous));
                profile.executeUpdate();
            }
            if (firstJoin) RegionalKitStore.enqueueStarter(connection, player, authority, starterItems);
            for (var entry : statistics.entrySet()) {
                creditStatistic(connection, player, visit, authority.fencingToken(), entry.getKey(), entry.getValue());
            }
            try (var prune = connection.prepareStatement(
                    "DELETE FROM edx_region_statistics_credit WHERE player_id=? AND token<?")) {
                prune.setObject(1, player);
                prune.setLong(2, authority.fencingToken());
                prune.executeUpdate();
            }
            // An older lease cannot replay once its fence has been superseded.
            try (var prune = connection.prepareStatement(
                    "DELETE FROM edx_region_profile_credit WHERE player_id=? AND token<?")) {
                prune.setObject(1, player);
                prune.setLong(2, authority.fencingToken());
                prune.executeUpdate();
            }
            return null;
        });
    }

    private static void creditStatistic(Connection connection, UUID player, UUID visit, long token,
                                        LeaderboardMetric metric, long amount) throws SQLException {
        // The lease fence serializes writers for this player. Compare the previous cumulative
        // credit and apply only the positive difference, including after an ambiguous retry.
        try (var write = connection.prepareStatement("""
                WITH previous AS MATERIALIZED (
                    SELECT amount FROM edx_region_statistics_credit WHERE player_id=? AND visit=? AND metric=?
                ), credited AS (
                    INSERT INTO edx_region_statistics_credit(player_id,visit,token,metric,amount) VALUES (?,?,?,?,?)
                    ON CONFLICT(player_id,visit,metric) DO UPDATE SET amount=EXCLUDED.amount
                        WHERE EXCLUDED.amount>edx_region_statistics_credit.amount
                    RETURNING player_id,metric,amount
                )
                INSERT INTO edx_region_statistics(player_id,metric,amount)
                SELECT player_id,metric,amount-COALESCE((SELECT amount FROM previous),0) FROM credited
                ON CONFLICT(player_id,metric) DO UPDATE SET
                    amount=edx_region_statistics.amount+LEAST(EXCLUDED.amount,9223372036854775807-edx_region_statistics.amount)
                """)) {
            write.setObject(1, player);
            write.setObject(2, visit);
            write.setString(3, metric.key());
            write.setObject(4, player);
            write.setObject(5, visit);
            write.setLong(6, token);
            write.setString(7, metric.key());
            write.setLong(8, amount);
            write.executeUpdate();
        }
    }

    List<RankedActivity> top(LeaderboardMetric metric, int limit) {
        boolean playtime = metric == LeaderboardMetric.PLAYTIME;
        if (!playtime && !metric.tracked()) return List.of();
        return ledger.transaction(connection -> {
            String sql = playtime
                    ? "SELECT player_id,name,play_millis FROM edx_region_profile WHERE play_millis>0 ORDER BY play_millis DESC,player_id LIMIT ?"
                    : """
                        SELECT s.player_id,p.name,s.amount FROM edx_region_statistics s JOIN edx_region_profile p USING (player_id)
                        WHERE s.metric=? ORDER BY s.amount DESC,s.player_id LIMIT ?
                        """;
            try (var statement = connection.prepareStatement(sql)) {
                if (!playtime) statement.setString(1, metric.key());
                statement.setInt(playtime ? 1 : 2, Math.clamp(limit, 1, 100));
                try (var rows = statement.executeQuery()) {
                    var result = new ArrayList<RankedActivity>();
                    while (rows.next()) result.add(new RankedActivity(rows.getObject(1, UUID.class), rows.getString(2), rows.getLong(3)));
                    return List.copyOf(result);
                }
            }
        });
    }

    Optional<Profile> find(UUID player, String name, UUID localVisit) {
        return ledger.transaction(connection -> {
            String filter = player != null ? "p.player_id=?" : "lower(p.name)=lower(?)";
            try (var query = connection.prepareStatement("""
                    SELECT p.player_id,p.name,p.first_join,p.last_seen,p.play_millis,COALESCE(c.elapsed,0)
                    FROM edx_region_profile p
                    LEFT JOIN edx_region_profile_credit c ON c.player_id=p.player_id AND c.visit=?
                    """ + "WHERE " + filter + " LIMIT 2")) {
                query.setObject(1, localVisit);
                query.setObject(2, player != null ? player : name);
                try (var rows = query.executeQuery()) {
                    if (!rows.next()) return Optional.empty();
                    Profile profile = new Profile(rows.getObject(1, UUID.class), rows.getString(2),
                            rows.getLong(3), rows.getLong(4), rows.getLong(5), rows.getLong(6));
                    return rows.next() ? Optional.empty() : Optional.of(profile);
                }
            }
        });
    }

    Map<UUID, String> names(Collection<UUID> players) {
        if (players.isEmpty()) return Map.of();
        if (players.size() > 20) throw new IllegalArgumentException("Too many profile names");
        return ledger.transaction(connection -> {
            var ids = connection.createArrayOf("uuid", players.toArray(UUID[]::new));
            try (var query = connection.prepareStatement("SELECT player_id,name FROM edx_region_profile WHERE player_id=ANY(?)")) {
                query.setArray(1, ids);
                try (var rows = query.executeQuery()) {
                    var names = new HashMap<UUID, String>();
                    while (rows.next()) names.put(rows.getObject(1, UUID.class), rows.getString(2));
                    return names;
                }
            } finally { ids.free(); }
        });
    }

    private static long credited(Connection connection, UUID player, UUID visit) throws SQLException {
        try (var query = connection.prepareStatement(
                "SELECT elapsed FROM edx_region_profile_credit WHERE player_id=? AND visit=?")) {
            query.setObject(1, player);
            query.setObject(2, visit);
            try (var rows = query.executeQuery()) { return rows.next() ? rows.getLong(1) : 0L; }
        }
    }
}

