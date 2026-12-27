package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.*;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravora.multiregion.api.player.PlayerDataRestoreContext;
import java.sql.DriverManager;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named = "EDX_TEST_POSTGRES_URL", matches = "jdbc:postgresql://127[.]0[.]0[.]1:55439/edx_test.*")
class RegionalSpawnStorePostgresTest {
    @Test void sharedRevisionsAndReceiptsProtectTravelAndSurviveAnOlderSchema() throws Exception {
        String db = System.getenv("EDX_TEST_POSTGRES_URL");
        String schema = "edx_spawn_test_" + UUID.randomUUID().toString().replace("-", "");
        try (var connection = DriverManager.getConnection(db, "edxtest", "");
             var statement = connection.createStatement()) {
            statement.execute("CREATE SCHEMA " + schema);
        }
        try {
            String isolated = db + (db.contains("?") ? "&" : "?") + "currentSchema=" + schema;
            UUID actor = UUID.randomUUID(), traveller = UUID.randomUUID();
            var editor = new FencedPlayerWrite(UUID.randomUUID(), "eu-worker", "eu", 1, 0);
            var moving = new FencedPlayerWrite(UUID.randomUUID(), "sa-worker", "sa", 1, 0);
            var regular = new RegionalSpawnStore.Key("eu-overworld", false);
            var first = new RegionalSpawnStore.Key("eu-overworld", true);
            var position = new RegionalSettings.Point("survival", 10.5, -60, 8.5, 20, 0);
            var welcome = new RegionalSettings.Point("survival", 18.5, -60, 8.5, 30, 2);
            var saved = new RegionalSpawnStore.Edit(UUID.randomUUID(), actor, regular, 0, position);
            UUID oldRoute = UUID.randomUUID();
            try (var former = new RegionalLedger(isolated, "edxtest", "")) {
                former.transaction(c -> {
                    try (var sql = c.createStatement()) {
                        sql.execute("ALTER TABLE edx_region_operation ALTER COLUMN kind TYPE VARCHAR(8)");
                    }
                    return null;
                });
                assertTrue(former.begin(traveller, oldRoute, moving, "SPAWN", "eu", regular.destination(), 0, 30));
            }
            try (var source = new RegionalLedger(isolated, "edxtest", "");
                 var destination = new RegionalLedger(isolated, "edxtest", "")) {
                var writer = new RegionalSpawnStore(source);
                var reader = new RegionalSpawnStore(destination);
                assertEquals(Optional.empty(), reader.find(regular));
                assertTrue(writer.save(saved, editor, () -> true));
                assertTrue(writer.save(saved, editor, () -> true));
                assertEquals(new RegionalSpawnStore.Spawn(1, position), reader.find(regular).orElseThrow());
                assertFalse(reader.admit(regular, Optional.empty(), traveller, oldRoute, moving));
                assertEquals("READY", source.read(oldRoute).orElseThrow().state());

                var alternative = new RegionalSpawnStore.Edit(UUID.randomUUID(), actor, regular, 0, welcome);
                assertFalse(writer.save(alternative, editor, () -> true));
                assertFalse(writer.save(alternative, editor, () -> true));
                assertThrows(IllegalStateException.class, () -> writer.save(
                        new RegionalSpawnStore.Edit(saved.operation(), actor, regular, 1, welcome), editor, () -> true));
                assertEquals(1L, reader.find(regular).orElseThrow().revision());

                assertTrue(writer.save(new RegionalSpawnStore.Edit(UUID.randomUUID(), actor, first, 0, welcome), editor, () -> true));
                assertEquals(welcome, reader.find(first).orElseThrow().point());
                UUID firstRoute = UUID.randomUUID();
                assertTrue(destination.begin(traveller, firstRoute, moving, "FIRSTSPAWN", "eu", first.destination(), 0, 30));
                assertTrue(reader.admit(first, reader.find(first), traveller, firstRoute, moving));
                assertEquals("SUBMITTED", source.read(firstRoute).orElseThrow().state());

                destination.restore(actor, new PlayerDataRestoreContext(UUID.randomUUID(), UUID.randomUUID(),
                        "sa-worker", "sa", 1, 2));
                assertThrows(IllegalStateException.class, () -> writer.save(
                        new RegionalSpawnStore.Edit(UUID.randomUUID(), actor, regular, 1, welcome), editor, () -> true));
                assertEquals(position, reader.find(regular).orElseThrow().point());
            }
        } finally {
            try (var connection = DriverManager.getConnection(db, "edxtest", "");
                 var statement = connection.createStatement()) {
                statement.execute("DROP SCHEMA " + schema + " CASCADE");
            }
        }
    }
}

