package com.dravorax.essentialsdx.settings;

import static org.junit.jupiter.api.Assertions.*;

import java.sql.DriverManager;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named = "EDX_TEST_POSTGRES_URL", matches = "jdbc:postgresql://127\\.0\\.0\\.1:55439/edx_test.*")
class RegionalPreferenceStorePostgresTest {
    @Test void workersReadCommittedChoicesAndStaleChangesCannotOverwriteThem() throws Exception {
        String database = System.getenv("EDX_TEST_POSTGRES_URL");
        String schema = "edx_pref_test_" + UUID.randomUUID().toString().replace("-", "");
        String isolated = database + (database.contains("?") ? "&" : "?") + "currentSchema=" + schema;
        try (var admin = DriverManager.getConnection(database, "edxtest", ""); var schemaSql = admin.createStatement()) {
            schemaSql.execute("CREATE SCHEMA " + schema);
            try (var first = DriverManager.getConnection(isolated, "edxtest", "");
                 var second = DriverManager.getConnection(isolated, "edxtest", "")) {
                UUID player = UUID.randomUUID();
                RegionalPreferenceStore.initialize(first);
                RegionalPreferenceStore.initialize(second);
                assertFalse(RegionalPreferenceStore.change(first, player, Preference.CHAT, false, true, true).applied());
                assertTrue(RegionalPreferenceStore.read(second, player).isEmpty());

                first.setAutoCommit(false);
                assertTrue(RegionalPreferenceStore.change(first, player, Preference.CHAT, true, false, true).applied());
                assertTrue(RegionalPreferenceStore.read(second, player).isEmpty());
                first.commit();

                assertEquals(Map.of(Preference.CHAT, false), RegionalPreferenceStore.read(second, player));
                var stale = RegionalPreferenceStore.change(second, player, Preference.CHAT, true, true, true);
                assertFalse(stale.applied());
                assertEquals(Map.of(Preference.CHAT, false), stale.values());
                assertTrue(RegionalPreferenceStore.change(second, player, Preference.CHAT, false, true, true).applied());
                assertEquals(Map.of(Preference.CHAT, true), RegionalPreferenceStore.read(first, player));
            } finally {
                schemaSql.execute("DROP SCHEMA " + schema + " CASCADE");
            }
        }
    }
}
