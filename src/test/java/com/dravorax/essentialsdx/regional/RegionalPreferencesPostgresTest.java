package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravora.multiregion.api.player.PlayerDataRestoreContext;
import com.dravorax.essentialsdx.settings.PlayerPreferences.SharedChange;
import com.dravorax.essentialsdx.settings.Preference;
import com.dravorax.essentialsdx.settings.RegionalPreferenceStore;
import java.sql.DriverManager;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named = "EDX_TEST_POSTGRES_URL", matches = "jdbc:postgresql://127\\.0\\.0\\.1:55439/edx_test.*")
class RegionalPreferencesPostgresTest {
    @Test void transfersAdoptNewAuthorityAndRetainCommittedPreferences() throws Exception {
        String db = System.getenv("EDX_TEST_POSTGRES_URL");
        String schema = "edx_preferences_test_" + UUID.randomUUID().toString().replace("-", "");
        try (var connection = DriverManager.getConnection(db, "edxtest", ""); var statement = connection.createStatement()) {
            statement.execute("CREATE SCHEMA " + schema);
        }
        String isolated = db + (db.contains("?") ? "&" : "?") + "currentSchema=" + schema;
        UUID player = UUID.randomUUID();
        var sourceAuthority = new FencedPlayerWrite(UUID.randomUUID(), "eu-worker", "eu", 1, 0);
        try (var source = new RegionalLedger(isolated, "edxtest", ""); var destination = new RegionalLedger(isolated, "edxtest", "")) {
            assertTrue(change(source, player, sourceAuthority, true, false).applied());
            var restored = new PlayerDataRestoreContext(UUID.randomUUID(), UUID.randomUUID(), "sa-worker", "sa", 1, 2);
            destination.restore(player, restored);

            assertEquals(Map.of(Preference.REQUESTS, false), destination.transaction(c -> RegionalPreferenceStore.read(c, player)));
            assertThrows(IllegalStateException.class, () -> change(source, player, sourceAuthority, false, true));
            var staleScreen = change(destination, player, restored.authority(), true, true);
            assertFalse(staleScreen.applied());
            assertEquals(Map.of(Preference.REQUESTS, false), staleScreen.values());
            assertTrue(change(destination, player, restored.authority(), false, true).applied());
            assertEquals(Map.of(Preference.REQUESTS, true), source.transaction(c -> RegionalPreferenceStore.read(c, player)));
        }
    }

    private static SharedChange change(RegionalLedger ledger, UUID player, FencedPlayerWrite authority, boolean expected, boolean next) {
        return ledger.transaction(connection -> {
            RegionalLedger.fence(connection, player, authority);
            return RegionalPreferenceStore.change(connection, player, Preference.REQUESTS, expected, next, true);
        });
    }
}
