package com.dravorax.essentialsdx.user;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.dravorax.essentialsdx.user.PlayerSpeedRepository.Mode;
import com.dravorax.essentialsdx.user.PlayerSpeedRepository.Speeds;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named = "EDX_TEST_POSTGRES_URL", matches = "jdbc:postgresql://127\\.0\\.0\\.1:55439/edx_test.*")
class RegionalSpeedStorePostgresTest {
    @Test void independentModesCommitAcrossWorkersAndResetSeparately() throws Exception {
        String database = System.getenv("EDX_TEST_POSTGRES_URL");
        String schema = "edx_speed_test_" + UUID.randomUUID().toString().replace("-", "");
        String isolated = database + (database.contains("?") ? "&" : "?") + "currentSchema=" + schema;
        try (var admin = DriverManager.getConnection(database, "edxtest", ""); var schemaSql = admin.createStatement()) {
            schemaSql.execute("CREATE SCHEMA " + schema);
            try (var first = DriverManager.getConnection(isolated, "edxtest", "");
                 var second = DriverManager.getConnection(isolated, "edxtest", "")) {
                var player = UUID.randomUUID();
                RegionalSpeedStore.initialize(first);
                RegionalSpeedStore.initialize(second);
                first.setAutoCommit(false);
                assertEquals(new Speeds(5, null), RegionalSpeedStore.change(first, player, Mode.WALK, 5));
                assertEquals(new Speeds(null, null), RegionalSpeedStore.read(second, player));
                first.commit();
                assertEquals(new Speeds(5, 8), RegionalSpeedStore.change(second, player, Mode.FLY, 8));
                assertEquals(new Speeds(5, 8), RegionalSpeedStore.read(first, player));
                assertEquals(new Speeds(null, 8), RegionalSpeedStore.change(first, player, Mode.WALK, null));
                first.commit();
                assertEquals(new Speeds(null, 8), RegionalSpeedStore.read(second, player));
                assertThrows(SQLException.class, () -> RegionalSpeedStore.change(second, player, Mode.FLY, 11));
                assertEquals(new Speeds(null, null), RegionalSpeedStore.change(second, player, Mode.FLY, null));
            } finally {
                schemaSql.execute("DROP SCHEMA " + schema + " CASCADE");
            }
        }
    }
}
