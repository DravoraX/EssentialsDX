package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravora.multiregion.api.player.PlayerDataRestoreContext;
import com.dravorax.essentialsdx.moderation.ModerationDeniedException;
import java.sql.DriverManager;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named = "EDX_TEST_POSTGRES_URL", matches = "jdbc:postgresql://127\\.0\\.0\\.1:55439/edx_test.*")
class RegionalMaintenanceStorePostgresTest {
    private static final UUID CONSOLE_ID = new UUID(0, 0);
    private static final RegionalMaintenanceStore.Actor CONSOLE =
            new RegionalMaintenanceStore.Actor(CONSOLE_ID, "Console", null, null);

    @Test void stateAndBothAllowlistFormsAreVisibleAcrossPoolsWithoutAPreviousLogin() throws Exception {
        withWorkers((first, second) -> {
            var writer = new RegionalMaintenanceStore(first);
            var reader = new RegionalMaintenanceStore(second);
            var baseline = new RegionalMaintenanceStore.State(false, "Server maintenance", 0);
            assertEquals(baseline, reader.status());
            UUID noOpId = UUID.randomUUID();
            var noOp = writer.setMode(noOpId, CONSOLE, false, "Server maintenance", false, () -> true);
            assertEquals(new RegionalMaintenanceStore.Change(noOpId, baseline, false), noOp);
            assertEquals(1, auditCount(second, noOpId));

            UUID enabledId = UUID.randomUUID();
            long before = databaseMillis(first);
            var on = writer.setMode(enabledId, CONSOLE, true, "Network upgrades", false, () -> true);
            long after = databaseMillis(second);
            assertEquals(new RegionalMaintenanceStore.State(true, "Network upgrades", 1), on.state());
            assertEquals(on.state(), reader.status());
            assertFalse(reader.admission(UUID.randomUUID(), "Never.Joined").allowlisted());
            first.transaction(connection -> {
                try (var query = connection.prepareStatement("""
                        SELECT actor_id,actor_name,operation,reference,reason,created_at FROM edx_region_maintenance_audit WHERE id=?
                        """)) {
                    query.setObject(1, enabledId);
                    try (var rows = query.executeQuery()) {
                        assertTrue(rows.next());
                        assertEquals(CONSOLE_ID, rows.getObject(1, UUID.class));
                        assertEquals("Console", rows.getString(2));
                        assertEquals("MAINTENANCE_ON", rows.getString(3));
                        assertEquals("network", rows.getString(4));
                        assertEquals("Network upgrades", rows.getString(5));
                        long created = rows.getTimestamp(6).getTime();
                        assertTrue(created >= before && created <= after);
                    }
                }
                return null;
            });

            UUID unknown = UUID.randomUUID();
            var named = writer.editAllowlist(UUID.randomUUID(), CONSOLE, "Never.Joined", true, () -> true);
            assertTrue(named.changed());
            assertEquals(2, named.state().revision());
            assertTrue(reader.admission(unknown, "NEVER.JOINED").allowlisted());
            assertFalse(reader.admission(unknown, "DifferentPlayer").allowlisted());

            var uuidAdded = reader.editAllowlist(UUID.randomUUID(), CONSOLE, unknown.toString().toUpperCase(Locale.ROOT), true, () -> true);
            assertEquals(3, uuidAdded.state().revision());
            assertTrue(writer.admission(unknown, null).allowlisted());
            assertEquals(new RegionalMaintenanceStore.Allowlist(List.of("never.joined"), 1, 1), writer.list());

            writer.editAllowlist(UUID.randomUUID(), CONSOLE, "NEVER.JOINED", false, () -> true);
            assertFalse(reader.admission(UUID.randomUUID(), "Never.Joined").allowlisted());
            assertTrue(reader.admission(unknown, "Never.Joined").allowlisted());
            reader.editAllowlist(UUID.randomUUID(), CONSOLE, unknown.toString(), false, () -> true);
            assertFalse(writer.admission(unknown, "Never.Joined").allowlisted());
            assertEquals(5, writer.status().revision());
        });
    }

    @Test void replaysHaveOneReceiptAndAnOldOwnerCannotRewritePolicyAfterTransfer() throws Exception {
        withWorkers((first, second) -> {
            var writer = new RegionalMaintenanceStore(first);
            var reader = new RegionalMaintenanceStore(second);
            UUID player = UUID.randomUUID();
            var sourceLease = new FencedPlayerWrite(UUID.randomUUID(), "eu-worker", "eu", 1, 0);
            var oldActor = new RegionalMaintenanceStore.Actor(player, "AllowedName", "RealName", sourceLease);
            writer.editAllowlist(UUID.randomUUID(), CONSOLE, "AllowedName", true, () -> true);
            assertThrows(ModerationDeniedException.class,
                    () -> writer.setMode(UUID.randomUUID(), oldActor, true, "Upgrade", false, () -> true));
            assertFalse(reader.status().active());
            writer.editAllowlist(UUID.randomUUID(), oldActor, "RealName", true, () -> true);

            UUID approved = UUID.randomUUID();
            var original = writer.setMode(approved, oldActor, true, "Upgrade", false, () -> true);
            assertEquals(original, reader.setMode(approved, oldActor, true, "Upgrade", false, () -> true));
            assertEquals(1, auditCount(first, approved));

            var transfer = new PlayerDataRestoreContext(UUID.randomUUID(), UUID.randomUUID(), "sa-worker", "sa", 1, 2);
            second.restore(player, transfer);
            assertThrows(IllegalStateException.class, () -> writer.setMode(UUID.randomUUID(), oldActor, false, "Early off", false, () -> true));
            reader.setMode(UUID.randomUUID(), CONSOLE, false, "Upgrade finished", false, () -> true);

            var newActor = new RegionalMaintenanceStore.Actor(player, "AllowedName", "RealName", transfer.authority());
            assertEquals(original, reader.setMode(approved, newActor, true, "Upgrade", false, () -> true));
            assertFalse(writer.status().active());
            assertEquals(1, auditCount(second, approved));
            assertThrows(ModerationDeniedException.class,
                    () -> reader.setMode(approved, CONSOLE, true, "Upgrade", false, () -> true));
            assertThrows(ModerationDeniedException.class,
                    () -> reader.setMode(approved, newActor, true, "Different reason", false, () -> true));
            assertThrows(IllegalArgumentException.class,
                    () -> new RegionalMaintenanceStore.Actor(CONSOLE_ID, "Console", null, sourceLease));
            assertThrows(IllegalArgumentException.class,
                    () -> new RegionalMaintenanceStore.Actor(player, "Player", "RealName", null));
        });
    }

    @Test void admissionReadsCommittedPolicyWhileConcurrentRemovalAndEnableSerialize() throws Exception {
        withWorkers((first, second) -> {
            var writer = new RegionalMaintenanceStore(first);
            var reader = new RegionalMaintenanceStore(second);
            var actor = new RegionalMaintenanceStore.Actor(UUID.randomUUID(), "StaffPlayer", "StaffPlayer",
                    new FencedPlayerWrite(UUID.randomUUID(), "eu-worker", "eu", 1, 0));
            writer.editAllowlist(UUID.randomUUID(), CONSOLE, "StaffPlayer", true, () -> true);
            UUID removal = UUID.randomUUID(), enable = UUID.randomUUID();
            var beforeCommit = new CountDownLatch(1);
            var commit = new CountDownLatch(1);
            var enableStarted = new CountDownLatch(1);
            var validityChecks = new AtomicInteger();
            try (var workers = Executors.newFixedThreadPool(2)) {
                var remove = workers.submit(() ->
                        writer.editAllowlist(removal, CONSOLE, "STAFFPLAYER", false, () -> {
                            if (validityChecks.incrementAndGet() == 3) {
                                beforeCommit.countDown();
                                await(commit);
                            }
                            return true;
                        }));
                try {
                    await(beforeCommit);
                    var turnOn = workers.submit(() ->
                            reader.setMode(enable, actor, true, "Planned work", false, () -> {
                                enableStarted.countDown();
                                return true;
                            }));
                    await(enableStarted);
                    var prior = reader.admission(actor.id(), "StaffPlayer");
                    assertFalse(prior.state().active());
                    assertTrue(prior.allowlisted(), "A concurrent login sees the last committed row without waiting for its writer");
                    assertFalse(turnOn.isDone());
                    commit.countDown();
                    assertTrue(remove.get(5, TimeUnit.SECONDS).changed());
                    var rejected = assertThrows(ExecutionException.class, () -> turnOn.get(5, TimeUnit.SECONDS));
                    assertInstanceOf(ModerationDeniedException.class, rejected.getCause());
                } finally {
                    commit.countDown();
                }
            }

            assertFalse(writer.status().active());
            assertFalse(reader.admission(actor.id(), "StaffPlayer").allowlisted());
            assertEquals(1, auditCount(second, removal));
            assertEquals(0, auditCount(second, enable));
            assertTrue(reader.setMode(UUID.randomUUID(), actor, true, "Allowed in configuration", true, () -> true).state().active());
        });
    }

    @Test void staleAuthorizationRollsBackStateMembershipAndItsAudit() throws Exception {
        withWorkers((first, second) -> {
            var writer = new RegionalMaintenanceStore(first);
            var reader = new RegionalMaintenanceStore(second);
            var validityChecks = new AtomicInteger();
            UUID allow = UUID.randomUUID(), mode = UUID.randomUUID();
            assertThrows(ModerationDeniedException.class,
                    () -> writer.editAllowlist(allow, CONSOLE, "Uncommitted", true, () -> validityChecks.incrementAndGet() < 3));
            assertEquals(3, validityChecks.get());
            assertEquals(0, auditCount(second, allow));
            assertFalse(reader.admission(UUID.randomUUID(), "Uncommitted").allowlisted());

            validityChecks.set(0);
            assertThrows(ModerationDeniedException.class,
                    () -> writer.setMode(mode, CONSOLE, true, "Network upgrades", false, () -> validityChecks.incrementAndGet() < 3));
            assertEquals(3, validityChecks.get());
            assertEquals(0, auditCount(second, mode));
            assertEquals(new RegionalMaintenanceStore.State(false, "Server maintenance", 0), reader.status());
        });
    }

    @Test void listAndAdmissionStayBoundedAtMaximumAllowlistSize() throws Exception {
        withWorkers((first, second) -> {
            var writer = new RegionalMaintenanceStore(first);
            first.transaction(connection -> {
                try (var statement = connection.createStatement()) {
                    statement.executeUpdate("""
                            INSERT INTO edx_region_maintenance_allowlist (kind,entry)
                            SELECT 'NAME','tester'||lpad(idx::text,5,'0') FROM generate_series(1,10000) AS idx
                            """);
                }
                return null;
            });
            var reader = new RegionalMaintenanceStore(second);
            var list = reader.list();
            assertEquals(10_000, list.nameCount());
            assertEquals(100, list.names().size());
            assertEquals("tester00001", list.names().getFirst());
            assertEquals("tester00100", list.names().getLast());
            assertTrue(reader.admission(UUID.randomUUID(), "TESTER10000").allowlisted());
            UUID overflow = UUID.randomUUID();
            assertThrows(ModerationDeniedException.class,
                    () -> writer.editAllowlist(overflow, CONSOLE, "Overflow", true, () -> true));
            assertEquals(0, auditCount(second, overflow));
            assertFalse(reader.admission(UUID.randomUUID(), "Overflow").allowlisted());
            assertEquals(10_000, reader.list().nameCount());
        });
    }

    private static long databaseMillis(RegionalLedger ledger) {
        return ledger.transaction(connection -> {
            try (var query = connection.createStatement();
                 var rows = query.executeQuery("SELECT clock_timestamp()")) {
                assertTrue(rows.next());
                return rows.getTimestamp(1).getTime();
            }
        });
    }

    private static long auditCount(RegionalLedger ledger, UUID id) {
        return ledger.transaction(connection -> {
            try (var query = connection.prepareStatement("SELECT COUNT(*) FROM edx_region_maintenance_audit WHERE id=?")) {
                query.setObject(1, id);
                try (var rows = query.executeQuery()) {
                    assertTrue(rows.next());
                    return rows.getLong(1);
                }
            }
        });
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(5, TimeUnit.SECONDS));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError(interrupted);
        }
    }

    @FunctionalInterface
    private interface WorkerTest { void run(RegionalLedger first, RegionalLedger second) throws Exception; }

    private static void withWorkers(WorkerTest test) throws Exception {
        String db = System.getenv("EDX_TEST_POSTGRES_URL");
        String schema = "edx_maintenance_test_" + UUID.randomUUID().toString().replace("-", "");
        try (var connection = DriverManager.getConnection(db, "edxtest", ""); var statement = connection.createStatement()) {
            statement.execute("CREATE SCHEMA " + schema);
        }
        String isolated = db + (db.contains("?") ? "&" : "?") + "currentSchema=" + schema;
        try (var first = new RegionalLedger(isolated, "edxtest", ""); var second = new RegionalLedger(isolated, "edxtest", "")) {
            test.run(first, second);
        } finally {
            try (var connection = DriverManager.getConnection(db, "edxtest", ""); var statement = connection.createStatement()) {
                statement.execute("DROP SCHEMA " + schema + " CASCADE");
            }
        }
    }
}

