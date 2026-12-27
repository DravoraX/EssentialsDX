package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.*;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import java.sql.DriverManager;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named = "EDX_TEST_POSTGRES_URL", matches = "jdbc:postgresql://127\\.0\\.0\\.1:55439/edx_test.*")
class RegionalVanishStorePostgresTest {
    private static final String USER = "edxtest";

    @Test void everyProxyMustApplyTheExactHiddenRevisionBeforeHandoff() throws Exception {
        String url = isolated();
        var player = UUID.randomUUID();
        var proxies = Set.of("edge-eu", "edge-sa");
        try (var euLedger = new RegionalLedger(url, USER, ""); var saLedger = new RegionalLedger(url, USER, "")) {
            var eu = new RegionalVanishStore(euLedger);
            var sa = new RegionalVanishStore(saLedger);
            var old = new FencedPlayerWrite(UUID.randomUUID(), "eu-worker", "eu", 1, 1);
            var next = new FencedPlayerWrite(UUID.randomUUID(), "sa-worker", "sa", 2, 2);
            assertTrue(eu.readyToTransfer(player, proxies));
            assertFalse(eu.readyToTransfer(player, proxies, true));
            eu.set(player, true, old, () -> true);
            eu.set(player, true, old, () -> true);
            assertTrue(sa.hidden(player));
            assertEquals(1L, euLedger.transaction(connection -> RegionalVanishStore.revision(connection, player)).longValue());
            ack(euLedger, "edge-eu", 1, false);
            ack(euLedger, "edge-sa", 0, false);
            assertFalse(eu.readyToTransfer(player, proxies));
            ack(euLedger, "edge-sa", 1, true);
            assertFalse(eu.readyToTransfer(player, proxies));
            ack(euLedger, "edge-sa", 1, false);
            assertTrue(sa.readyToTransfer(player, proxies, true));
            assertFalse(sa.readyToTransfer(player, Set.of(), true));

            long reveal = sa.set(player, false, next, () -> true);
            assertEquals(2, reveal);
            assertFalse(sa.proxiesApplied(reveal, proxies));
            ack(euLedger, "edge-eu", reveal, false);
            ack(euLedger, "edge-sa", reveal, false);
            assertTrue(sa.proxiesApplied(reveal, proxies));
            assertFalse(eu.hidden(player));
            assertThrows(IllegalStateException.class, () -> eu.set(player, true, old, () -> true));
            sa.set(player, true, next, () -> true);
            assertEquals(3L, euLedger.transaction(connection -> RegionalVanishStore.revision(connection, player)).longValue());
            assertFalse(sa.readyToTransfer(player, proxies, true));
        }
    }

    @Test void lostAuthorityRollsBackVisibilityAndItsPublishedRevision() throws Exception {
        try (var ledger = new RegionalLedger(isolated(), USER, "")) {
            var store = new RegionalVanishStore(ledger);
            var player = UUID.randomUUID();
            var lease = new FencedPlayerWrite(UUID.randomUUID(), "eu-worker", "eu", 1, 1);
            var checks = new AtomicInteger();
            assertThrows(IllegalStateException.class, () -> store.set(player, true, lease, () -> checks.getAndIncrement() == 0));
            assertFalse(store.hidden(player));
            store.set(player, true, lease, () -> true);
            assertEquals(1L, ledger.transaction(connection -> RegionalVanishStore.revision(connection, player)).longValue());
        }
    }

    private static void ack(RegionalLedger ledger, String proxy, long revision, boolean old) {
        ledger.transaction(connection -> {
            try (var statement = connection.prepareStatement("""
                    INSERT INTO edx_region_vanish_proxy VALUES (?, ?, ?, CASE WHEN ? THEN 'epoch' ELSE clock_timestamp() END)
                    ON CONFLICT (proxy_id) DO UPDATE SET revision=EXCLUDED.revision, acknowledged_at=EXCLUDED.acknowledged_at
                    """)) {
                statement.setString(1, proxy);
                statement.setObject(2, UUID.randomUUID());
                statement.setLong(3, revision);
                statement.setBoolean(4, old);
                statement.executeUpdate();
            }
            return null;
        });
    }

    private static String isolated() throws Exception {
        String url = System.getenv("EDX_TEST_POSTGRES_URL");
        String schema = "edx_reg_vanish_" + UUID.randomUUID().toString().replace("-", "");
        try (var connection = DriverManager.getConnection(url, USER, ""); var sql = connection.createStatement()) {
            sql.execute("CREATE SCHEMA " + schema);
        }
        return url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema;
    }
}
