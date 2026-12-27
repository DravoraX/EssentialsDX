package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.*;
import com.dravora.multiregion.api.player.*;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named = "EDX_TEST_POSTGRES_URL", matches = "jdbc:postgresql://127\\.0\\.0\\.1:55439/edx_test.*")
class RegionalLedgerPostgresTest {
    private String isolated() throws Exception {
        String url = System.getenv("EDX_TEST_POSTGRES_URL"), schema = "edx_reg_test_" + UUID.randomUUID().toString().replace("-", "");
        try (var c = DriverManager.getConnection(url, "edxtest", ""); var s = c.createStatement()) { s.execute("CREATE SCHEMA " + schema); }
        return url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema;
    }
    private static FencedPlayerWrite authority(UUID session, long token) { return new FencedPlayerWrite(session, "eu-worker", "eu", token, 1); }
    @Test void simultaneousWorkerBootstrapSerializesItsOwnSchemaDdl() throws Exception {
        String url = isolated(); var start = new CountDownLatch(1);
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var futures = new ArrayList<Future<Boolean>>();
            for (int i=0;i<2;i++) futures.add(workers.submit(() -> { start.await(); try (var ledger = new RegionalLedger(url,"edxtest","")) { ledger.barrier(); return true; } }));
            start.countDown(); for (var future : futures) assertTrue(future.get(20, TimeUnit.SECONDS));
        }
    }
    @Test void atomicFencesAndOperationReplaySurviveTwoPoolsAndReopen() throws Exception {
        String url = isolated(); UUID player = UUID.randomUUID(), session = UUID.randomUUID(), op = UUID.randomUUID();
        try (var a = new RegionalLedger(url, "edxtest", ""); var b = new RegionalLedger(url, "edxtest", "")) {
            assertTrue(a.begin(player, op, authority(session, 5), "RTP", "eu", "eu-overworld", 60, 30));
            assertTrue(b.begin(player, op, authority(session, 5), "RTP", "eu", "eu-overworld", 60, 30));
            assertFalse(b.begin(player, UUID.randomUUID(), authority(session, 5), "RTP", "eu", "eu-overworld", 60, 30));
            assertThrows(IllegalStateException.class, () -> b.begin(player, UUID.randomUUID(), authority(session, 4), "SPAWN", "eu", "eu-overworld", 0, 30));
            assertThrows(IllegalStateException.class, () -> b.begin(player, UUID.randomUUID(), authority(UUID.randomUUID(), 5), "SPAWN", "eu", "eu-overworld", 0, 30));
            assertThrows(IllegalStateException.class, () -> b.begin(player, op, authority(session, 5), "RTP", "sa", "eu-overworld", 60, 30));
            var context = new PlayerDataRestoreContext(UUID.randomUUID(), UUID.randomUUID(), "sa-worker", "sa", 2, 6);
            b.restore(player, context); a.restore(player, context);
            assertThrows(IllegalStateException.class, () -> a.state(player, op, authority(session, 5), "RESOLVING", "SUBMITTED"));
            assertThrows(IllegalStateException.class, () -> b.restore(UUID.randomUUID(), context));
            assertEquals("RESOLVING", a.read(op).orElseThrow().state());
        }
        try (var reopened = new RegionalLedger(url, "edxtest", "")) { assertEquals(player, reopened.read(op).orElseThrow().player()); }
    }
    @Test void concurrentRtpAdmissionsReserveOneCooldownAndSearchClaimHasOneOwner() throws Exception {
        String url = isolated(); UUID player = UUID.randomUUID(), session = UUID.randomUUID();
        try (var a = new RegionalLedger(url, "edxtest", ""); var b = new RegionalLedger(url, "edxtest", ""); var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var start = new CountDownLatch(1); var actions = new ArrayList<Future<Boolean>>();
            for (int i = 0; i < 24; i++) { var ledger = i % 2 == 0 ? a : b; actions.add(executor.submit(() -> { start.await(); return ledger.begin(player, UUID.randomUUID(), authority(session, 5), "RTP", "eu", "eu-overworld", 60, 30); })); }
            start.countDown(); int accepted = 0; for (var action : actions) if (action.get(20, TimeUnit.SECONDS)) accepted++; assertEquals(1, accepted);
            UUID claimant = UUID.randomUUID(); var job = a.claim("eu", claimant).orElseThrow(); assertTrue(b.claim("eu", UUID.randomUUID()).isEmpty());
            a.answer(job, UUID.randomUUID(), new RegionalSettings.Point("survival", 8.5, 65, 8.5, 0, 0)); assertEquals("SEARCHING", b.read(job.id()).orElseThrow().state());
            a.answer(job, claimant, new RegionalSettings.Point("survival", 8.5, 65.5, 8.5, 0, 0)); assertEquals(65.5, b.read(job.id()).orElseThrow().point().y());
            a.answer(job, claimant, null); assertEquals("READY", b.read(job.id()).orElseThrow().state());
            a.state(player, job.id(), authority(session, 5), "READY", "SUBMITTED");
            assertThrows(IllegalStateException.class, () -> b.state(player, job.id(), authority(session, 5), "READY", "SUBMITTED"));
        }
    }
    @Test void networkSearchSharesCooldownButIsolatedFromLegacyClaimsAndFencedAtSubmission() throws Exception {
        String url = isolated();
        UUID player = UUID.randomUUID(), session = UUID.randomUUID(), operation = UUID.randomUUID();
        var current = authority(session, 5);
        var selected = new RegionalSettings.Point("survival", -160.5, 65, 8.5, 0, 0);
        try (var source = new RegionalLedger(url, "edxtest", ""); var other = new RegionalLedger(url, "edxtest", "")) {
            assertTrue(source.begin(player, operation, current, "RTP", "eu", "eu-overworld", 60, 30, true));
            assertEquals("NETWORK_SEARCH", source.read(operation).orElseThrow().state());
            assertTrue(other.claim("eu", UUID.randomUUID()).isEmpty());
            assertFalse(other.begin(player, UUID.randomUUID(), current, "RTP", "eu", "eu-overworld", 60, 30));
            assertThrows(IllegalStateException.class, () -> other.submitNetworkRtp(player, operation, authority(session, 4), selected));
            source.submitNetworkRtp(player, operation, current, selected);
            var durable = other.read(operation).orElseThrow();
            assertEquals("SUBMITTED", durable.state());
            assertEquals(selected, durable.point());
            assertThrows(IllegalStateException.class, () -> source.submitNetworkRtp(player, operation, current, selected));
            source.abandonNetworkRtp(player, operation, current, "CANCELLED");
            assertEquals("CANCELLED", other.read(operation).orElseThrow().state());
            assertTrue(other.claim("eu", UUID.randomUUID()).isEmpty());
        }
    }
}
