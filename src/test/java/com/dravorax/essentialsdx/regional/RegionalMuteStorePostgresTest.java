package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.*;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravora.multiregion.api.player.PlayerDataRestoreContext;
import com.dravorax.essentialsdx.moderation.ModerationDeniedException;
import com.dravorax.essentialsdx.moderation.PunishmentType;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named = "EDX_TEST_POSTGRES_URL", matches = "jdbc:postgresql://127\\.0\\.0\\.1:55439/edx_test.*")
class RegionalMuteStorePostgresTest {
    private static final UUID CONSOLE_ID = new UUID(0, 0);
    private static final RegionalMuteStore.Actor CONSOLE = new RegionalMuteStore.Actor(CONSOLE_ID, "Console", null);

    @Test void muteSurvivesWorkerTransferAndRevocationRetainsTheOriginalAuditAndReason() throws Exception {
        try (var database = new Database();
             var source = database.open();
             var destination = database.open()) {
            var writer = new RegionalMuteStore(source);
            var reader = new RegionalMuteStore(destination);
            var target = target("eu-worker", "eu");
            var actor = new RegionalMuteStore.Actor(UUID.randomUUID(), "Moderator", authority("eu-worker", "eu"));
            var id = UUID.randomUUID();
            var issued = writer.apply(id, actor, target, PunishmentType.MUTE, 0,
                    "Sustained spam", "Case reference", () -> true);
            assertEquals(-1, issued.remainingMillis());
            assertEquals(id, issued.active().id());
            assertEquals(RegionalMuteStore.Snapshot.CLEAR, reader.read(UUID.randomUUID()));
            assertEquals(issued, reader.read(target.id()));

            var history = new RegionalPunishmentStore(destination);
            assertTrue(history.archiveCandidates(target.id()).isEmpty(), "An active mute cannot be archived");
            assertTrue(history.page(target.id(), false, false, 0, 10).entries().getFirst().punishment().active());

            var transfer = new PlayerDataRestoreContext(UUID.randomUUID(), UUID.randomUUID(), "sa-worker", "sa", 1, 2);
            destination.restore(target.id(), transfer);
            assertEquals(issued, reader.read(target.id()), "Handoff leaves the shared policy unchanged");
            var operation = UUID.randomUUID();
            assertThrows(IllegalStateException.class,
                    () -> writer.revoke(operation, CONSOLE, target, "Stale console request", () -> true));
            var arrived = new RegionalMuteStore.Target(target.id(), target.name(), transfer.authority());
            var revoked = reader.revoke(operation, CONSOLE, arrived, "Appeal accepted", () -> true);
            assertEquals(1, revoked.count());
            assertEquals(RegionalMuteStore.Snapshot.CLEAR, revoked.snapshot());
            assertEquals(RegionalMuteStore.Snapshot.CLEAR, writer.read(target.id()));
            assertEquals(revoked, reader.revoke(operation, CONSOLE, arrived, "Appeal accepted", () -> true));
            assertEquals(List.of(id), history.archiveCandidates(target.id()));

            var result = history.page(target.id(), false, false, 0, 10).entries().getFirst();
            assertEquals(RegionalPunishmentStore.Outcome.DISPATCHED, result.outcome());
            assertEquals("Sustained spam", result.punishment().reason());
            assertEquals("Case reference", result.punishment().evidence());
            assertFalse(result.punishment().active());
            assertEquals(CONSOLE_ID.toString(), result.punishment().revokedById());
            assertEquals("Appeal accepted", result.punishment().revocationReason());
            assertTrue(result.punishment().revokedAtEpochMilli() >= issued.active().createdAtEpochMilli());
            assertEquals(1L, count(destination, "edx_region_mute_revocation"));
        }
    }

    @Test void clockExpiryNeverMakesAnOverlappingLongerMuteEndEarly() throws Exception {
        try (var database = new Database(); var ledger = database.open()) {
            var store = new RegionalMuteStore(ledger);
            var target = target("eu-worker", "eu");
            var shorter = UUID.randomUUID();
            var longer = UUID.randomUUID();
            var duration = Duration.ofMinutes(1).toMillis();
            var initial = store.apply(shorter, CONSOLE, target, PunishmentType.TEMP_MUTE, duration,
                    "Chat flood", "", () -> true);
            assertEquals(shorter, initial.active().id());
            assertTrue(initial.remainingMillis() > 0 && initial.remainingMillis() <= duration);
            assertEquals(duration, initial.active().expiresAtEpochMilli() - initial.active().createdAtEpochMilli());

            var permanent = store.apply(longer, CONSOLE, target, PunishmentType.MUTE, 0,
                    "Severe language", "", () -> true);
            assertEquals(longer, permanent.active().id());
            assertEquals(-1, permanent.remainingMillis());
            // Move the fixture expiry to just before the database clock. No JVM clock or sleeps drive the assertion.
            ledger.transaction(connection -> {
                for (String table : List.of("edx_region_active_mute", "edx_region_punishment")) {
                    String key = table.equals("edx_region_active_mute") ? "punishment_id" : "id";
                    try (var update = connection.prepareStatement("UPDATE " + table
                            + " SET expires_at=clock_timestamp()-INTERVAL '1 millisecond' WHERE " + key + "=?")) {
                        update.setObject(1, shorter);
                        assertEquals(1, update.executeUpdate());
                    }
                }
                return null;
            });
            assertEquals(permanent, store.read(target.id()));
            var history = new RegionalPunishmentStore(ledger);
            assertEquals(List.of(shorter), history.archiveCandidates(target.id()));
            var revoked = store.revoke(UUID.randomUUID(), CONSOLE, target, "Appeal accepted", () -> true);
            assertEquals(1, revoked.count(), "Expiry is not reported as a revocation");
            assertEquals(RegionalMuteStore.Snapshot.CLEAR, store.read(target.id()));
            assertEquals(2, history.archiveCandidates(target.id()).size());
            assertEquals(1L, count(ledger, "edx_region_mute_revoked"));
            assertEquals(0L, count(ledger, "edx_region_active_mute"));
        }
    }

    @Test void aRetiredOwnerCannotPartiallyWriteAnIssueOrRevocation() throws Exception {
        try (var database = new Database(); var ledger = database.open()) {
            var store = new RegionalMuteStore(ledger);
            var target = target("eu-worker", "eu");
            var operation = UUID.randomUUID();
            var checks = new AtomicInteger();
            assertThrows(ModerationDeniedException.class, () -> store.apply(operation, CONSOLE, target,
                    PunishmentType.MUTE, 0, "Spam", "", () -> checks.incrementAndGet() < 3));
            assertEquals(0L, count(ledger, "edx_region_punishment"));
            assertEquals(RegionalMuteStore.Snapshot.CLEAR, store.read(target.id()));
            store.apply(operation, CONSOLE, target, PunishmentType.MUTE, 0, "Spam", "", () -> true);

            checks.set(0);
            assertThrows(ModerationDeniedException.class, () -> store.revoke(UUID.randomUUID(), CONSOLE, target,
                    "Appeal accepted", () -> checks.incrementAndGet() < 3));
            assertEquals(0L, count(ledger, "edx_region_mute_revocation"));
            assertEquals(0L, count(ledger, "edx_region_mute_revoked"));
            assertEquals(operation, store.read(target.id()).active().id());
        }
    }

    @Test void theSameConcurrentOperationCannotBeIssuedAndRevokedForDifferentTargets() throws Exception {
        try (var database = new Database(); var west = database.open(); var east = database.open();
             var tasks = Executors.newVirtualThreadPerTaskExecutor()) {
            var westStore = new RegionalMuteStore(west);
            var eastStore = new RegionalMuteStore(east);
            var first = target("eu-worker", "eu");
            var second = target("sa-worker", "sa");
            var operation = UUID.randomUUID();
            var begin = new CountDownLatch(1);
            var apply = tasks.submit(() -> admitted(begin, () -> westStore.apply(operation, CONSOLE, first,
                    PunishmentType.MUTE, 0, "Spam", "", () -> true)));
            var revoke = tasks.submit(() -> admitted(begin, () -> eastStore.revoke(operation, CONSOLE, second,
                    "Different subject", () -> true)));
            begin.countDown();
            assertNotEquals(apply.get(12, TimeUnit.SECONDS), revoke.get(12, TimeUnit.SECONDS));
            assertEquals(1L, count(west, "edx_region_punishment") + count(west, "edx_region_mute_revocation"));
        }
    }

    private static boolean admitted(CountDownLatch begin, Runnable work) throws InterruptedException {
        assertTrue(begin.await(2, TimeUnit.SECONDS));
        try { work.run(); return true; }
        catch (ModerationDeniedException conflict) { return false; }
    }

    private static RegionalMuteStore.Target target(String worker, String region) {
        return new RegionalMuteStore.Target(UUID.randomUUID(), "Target", authority(worker, region));
    }

    private static FencedPlayerWrite authority(String worker, String region) {
        return new FencedPlayerWrite(UUID.randomUUID(), worker, region, 1, 0);
    }

    private static long count(RegionalLedger ledger, String table) {
        return ledger.transaction(connection -> {
            try (var query = connection.createStatement(); var rows = query.executeQuery("SELECT COUNT(*) FROM " + table)) {
                assertTrue(rows.next());
                return rows.getLong(1);
            }
        });
    }

    private static final class Database implements AutoCloseable {
        private final String url = System.getenv("EDX_TEST_POSTGRES_URL");
        private final String schema = "edx_mute_test_" + UUID.randomUUID().toString().replace("-", "");
        private final String isolated = url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema;

        Database() throws SQLException {
            try (var connection = DriverManager.getConnection(url, "edxtest", ""); var statement = connection.createStatement()) {
                statement.execute("CREATE SCHEMA " + schema);
            }
        }

        RegionalLedger open() throws SQLException { return new RegionalLedger(isolated, "edxtest", ""); }

        @Override public void close() throws SQLException {
            try (var connection = DriverManager.getConnection(url, "edxtest", ""); var statement = connection.createStatement()) {
                statement.execute("DROP SCHEMA " + schema + " CASCADE");
            }
        }
    }
}

