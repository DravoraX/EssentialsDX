package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravora.multiregion.api.player.PlayerDataRestoreContext;
import com.dravorax.essentialsdx.leaderboard.LeaderboardMetric;
import java.util.Map;
import java.sql.DriverManager;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named = "EDX_TEST_POSTGRES_URL", matches = "jdbc:postgresql://127[.]0[.]0[.]1:55439/edx_test.*")
class RegionalProfilesPostgresTest {
    @Test
    void retriesAndRollbacksCreditElapsedOnceAndTransfersRejectTheOldWorker() throws Exception {
        String db = System.getenv("EDX_TEST_POSTGRES_URL");
        String schema = "edx_profiles_test_" + UUID.randomUUID().toString().replace("-", "");
        try (var connection = DriverManager.getConnection(db, "edxtest", "");
             var statement = connection.createStatement()) {
            statement.execute("CREATE SCHEMA " + schema);
        }
        try {
            String isolated = db + (db.contains("?") ? "&" : "?") + "currentSchema=" + schema;
            try (var source = new RegionalLedger(isolated, "edxtest", "");
                 var destination = new RegionalLedger(isolated, "edxtest", "")) {
                var before = new RegionalProfileStore(source);
                var after = new RegionalProfileStore(destination);
                UUID player = UUID.randomUUID();
                UUID sourceVisit = UUID.randomUUID();
                UUID rollbackVisit = UUID.randomUUID();
                UUID destinationVisit = UUID.randomUUID();
                var lease = new FencedPlayerWrite(UUID.randomUUID(), "eu-worker", "eu", 1, 0);
                var kills = LeaderboardMetric.KILLS;
                var fish = LeaderboardMetric.FISH_CAUGHT;
                before.checkpoint(player, sourceVisit, lease, "Basil", 10, 110, 100, Map.of(kills, 3L, fish, 9L));
                before.checkpoint(player, sourceVisit, lease, "Basil", 10, 110, 100, Map.of(kills, 3L, fish, 4L));
                before.checkpoint(player, sourceVisit, lease, "Basil", 10, 110, 100, Map.of(kills, 4L));
                assertEquals(4L, after.top(kills, 1).getFirst().value());
                assertEquals(9L, after.top(fish, 1).getFirst().value());
                before.checkpoint(player, rollbackVisit, lease, "Basil", 10, 150, 40);
                before.checkpoint(player, sourceVisit, lease, "Basil", 10, 110, 100);
                before.checkpoint(player, sourceVisit, lease, "Basil", 10, 75, 65);
                assertEquals(new RegionalProfileStore.Profile(player, "Basil", 10, 150, 140, 40),
                        after.find(null, "bASiL", rollbackVisit).orElseThrow());

                var restored = new PlayerDataRestoreContext(UUID.randomUUID(), UUID.randomUUID(), "sa-worker", "sa", 1, 2);
                destination.restore(player, restored);
                after.checkpoint(player, destinationVisit, restored.authority(), "Basil", 9, 200, 50, Map.of(kills, 2L));
                assertEquals(new RegionalProfileStore.Profile(player, "Basil", 9, 200, 190, 0),
                        before.find(player, null, sourceVisit).orElseThrow());
                assertThrows(IllegalStateException.class,
                        () -> before.checkpoint(player, sourceVisit, lease, "Changed", 1, 999, 999));
                assertEquals(190L, before.find(player, null, null).orElseThrow().playMillis());
                assertEquals(190L, before.top(LeaderboardMetric.PLAYTIME, 1).getFirst().value());
                assertThrows(IllegalStateException.class, () -> before.checkpoint(player, sourceVisit,
                        lease, "Changed", 1, 999, 999, Map.of(kills, 999L)));
                assertEquals(6L, before.top(kills, 1).getFirst().value());

                UUID another = UUID.randomUUID();
                after.checkpoint(another, UUID.randomUUID(), lease, "basil", 210, 211, 1);
                assertTrue(before.find(null, "basil", null).isEmpty());
                assertEquals(another, before.find(another, null, null).orElseThrow().player());
            }
        } finally {
            try (var connection = DriverManager.getConnection(db, "edxtest", "");
                 var statement = connection.createStatement()) {
                statement.execute("DROP SCHEMA " + schema + " CASCADE");
            }
        }
    }
}

