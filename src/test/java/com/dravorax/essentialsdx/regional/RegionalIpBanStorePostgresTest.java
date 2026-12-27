package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.*;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravora.multiregion.api.player.PlayerDataRestoreContext;
import com.dravorax.essentialsdx.moderation.ModerationDeniedException;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named = "EDX_TEST_POSTGRES_URL", matches = "jdbc:postgresql://127[.]0[.]0[.]1:55439/edx_test.*")
class RegionalIpBanStorePostgresTest {
    private static final UUID CONSOLE_ID = new UUID(0, 0);
    private static final RegionalBanStore.Actor CONSOLE = new RegionalBanStore.Actor(CONSOLE_ID, "Console", null);
    private static final byte[] CLIENT = {(byte) 192, 0, 2, 44};
    private static final byte[] OTHER_CLIENT = {(byte) 192, 0, 2, 45};

    @Test void sharesOneKeyAndRetainsIssueAndRevocationAcrossWorkers() throws Exception {
        try (var database = new Database(); var source = database.open(); var destination = database.open();
             var loginReads = destination.openAdmissionReader()) {
            var writer = new RegionalIpBanStore(source);
            var reader = new RegionalIpBanStore(destination);
            var target = target("eu-worker", "eu");
            var moderator = new RegionalBanStore.Actor(UUID.randomUUID(), "Moderator", authority("eu-worker", "eu"));
            var issue = UUID.randomUUID();
            var revoke = UUID.randomUUID();
            var digest = writer.fingerprint(CLIENT);
            assertTrue(digest.matches("[0-9a-f]{64}"));
            assertEquals(digest, reader.fingerprint(CLIENT));
            var mapped = new byte[16];
            mapped[10] = (byte) 0xff;
            mapped[11] = (byte) 0xff;
            System.arraycopy(CLIENT, 0, mapped, 12, CLIENT.length);
            assertEquals(digest, reader.fingerprint(mapped));
            var otherDigest = reader.fingerprint(OTHER_CLIENT);
            assertNotEquals(digest, otherDigest);

            writer.apply(issue, moderator, target, digest, 0, "Repeated evasion", "Evidence case 42", () -> true);
            writer.apply(issue, moderator, target, digest, 0, "Repeated evasion", "Evidence case 42", () -> true);
            assertThrows(ModerationDeniedException.class, () ->
                    writer.apply(issue, moderator, target, digest, 0, "Changed intent", "Evidence case 42", () -> true));
            try (var login = loginReads.getConnection()) {
                assertEquals(issue, RegionalIpBanStore.active(login, digest));
                assertNull(RegionalIpBanStore.active(login, otherDigest));
            }
            assertThrows(ModerationDeniedException.class, () ->
                    writer.revoke(UUID.randomUUID(), moderator, issue, "Console authorization required", () -> true));

            assertTrue(reader.revoke(revoke, CONSOLE, issue, "Appeal accepted", () -> true));
            assertTrue(writer.revoke(revoke, CONSOLE, issue, "Appeal accepted", () -> true));
            assertThrows(ModerationDeniedException.class, () ->
                    writer.revoke(revoke, CONSOLE, issue, "Changed revocation", () -> true));
            assertFalse(writer.revoke(UUID.randomUUID(), CONSOLE, issue, "Already resolved", () -> true));
            try (var login = loginReads.getConnection()) {
                assertNull(RegionalIpBanStore.active(login, digest));
            }

            destination.transaction(connection -> {
                try (var statement = connection.prepareStatement("""
                        SELECT b.address_digest,b.player_id,b.player_name,b.staff_id,b.staff_name,b.duration_millis,
                               b.reason,b.evidence,b.created_at,b.expires_at,
                               r.id,r.staff_id,r.staff_name,r.reason,r.created_at
                        FROM edx_region_ip_ban b JOIN edx_region_ip_ban_revocation r ON r.ban_id=b.id
                        WHERE b.id=?
                        """)) {
                    statement.setObject(1, issue);
                    try (var row = statement.executeQuery()) {
                        assertTrue(row.next());
                        assertEquals(digest, row.getString(1));
                        assertEquals(target.id(), row.getObject(2, UUID.class));
                        assertEquals(target.name(), row.getString(3));
                        assertEquals(moderator.id(), row.getObject(4, UUID.class));
                        assertEquals(moderator.name(), row.getString(5));
                        assertEquals(0, row.getLong(6));
                        assertEquals("Repeated evasion", row.getString(7));
                        assertEquals("Evidence case 42", row.getString(8));
                        var issued = row.getTimestamp(9);
                        assertNotNull(issued);
                        assertNull(row.getTimestamp(10));
                        assertEquals(revoke, row.getObject(11, UUID.class));
                        assertEquals(CONSOLE_ID, row.getObject(12, UUID.class));
                        assertEquals(CONSOLE.name(), row.getString(13));
                        assertEquals("Appeal accepted", row.getString(14));
                        assertFalse(row.getTimestamp(15).before(issued));
                        assertFalse(row.next());
                    }
                }
                return null;
            });
        }
    }

    @Test void expiryUsesTheDatabaseClockAndAllowsAReplacementWithoutDeletingHistory() throws Exception {
        try (var database = new Database(); var ledger = database.open()) {
            var store = new RegionalIpBanStore(ledger);
            var firstTarget = target("eu-worker", "eu");
            var nextTarget = target("sa-worker", "sa");
            var oldIssue = UUID.randomUUID();
            var newIssue = UUID.randomUUID();
            var digest = store.fingerprint(CLIENT);
            var hour = Duration.ofHours(1).toMillis();
            store.apply(oldIssue, CONSOLE, firstTarget, digest, hour, "One-hour review", "", () -> true);
            assertEquals(oldIssue, store.active(digest));
            ledger.transaction(connection -> {
                try (var query = connection.prepareStatement(
                        "SELECT created_at,expires_at FROM edx_region_ip_ban WHERE id=?")) {
                    query.setObject(1, oldIssue);
                    try (var row = query.executeQuery()) {
                        assertTrue(row.next());
                        var duration = Duration.between(row.getTimestamp(1).toInstant(), row.getTimestamp(2).toInstant());
                        assertEquals(hour, duration.toMillis());
                    }
                }
                try (var update = connection.prepareStatement("""
                        WITH clock AS MATERIALIZED (SELECT clock_timestamp() AS now)
                        UPDATE edx_region_ip_ban
                        SET created_at=clock.now-interval '2 hours',expires_at=clock.now-interval '1 hour'
                        FROM clock WHERE id=?
                        """)) {
                    update.setObject(1, oldIssue);
                    assertEquals(1, update.executeUpdate());
                }
                return null;
            });

            assertNull(store.active(digest));
            store.apply(newIssue, CONSOLE, nextTarget, digest, 0, "New incident at same address", "", () -> true);
            assertEquals(newIssue, store.active(digest));
            assertEquals(2, count(ledger, "SELECT count(*) FROM edx_region_ip_ban"));
            assertEquals(0, count(ledger, "SELECT count(*) FROM edx_region_ip_ban_revocation"));
        }
    }

    @Test void competingWorkersCannotCommitTwoActiveBansForTheSameAddress() throws Exception {
        try (var database = new Database(); var source = database.open(); var destination = database.open();
             var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var eu = new RegionalIpBanStore(source);
            var sa = new RegionalIpBanStore(destination);
            var digest = eu.fingerprint(CLIENT);
            var ready = new CountDownLatch(2);
            var start = new CountDownLatch(1);
            var euCase = UUID.randomUUID();
            var saCase = UUID.randomUUID();

            var euWrite = executor.submit(() -> tryIssue(eu, euCase, target("eu-worker", "eu"), digest, ready, start));
            var saWrite = executor.submit(() -> tryIssue(sa, saCase, target("sa-worker", "sa"), digest, ready, start));
            try {
                assertTrue(ready.await(5, TimeUnit.SECONDS));
            } finally {
                start.countDown();
            }
            boolean euWon = euWrite.get(8, TimeUnit.SECONDS);
            boolean saWon = saWrite.get(8, TimeUnit.SECONDS);
            assertNotEquals(euWon, saWon);
            assertEquals(euWon ? euCase : saCase, sa.active(digest));
            assertEquals(1, count(destination, "SELECT count(*) FROM edx_region_ip_ban"));
        }
    }

    @Test void restartingWorkersKeepsTheAddressKeyAndAnIncompleteRestoreCannotReplaceIt() throws Exception {
        try (var database = new Database()) {
            var issue = UUID.randomUUID();
            String digest;
            try (var ledger = database.open()) {
                var first = new RegionalIpBanStore(ledger);
                digest = first.fingerprint(CLIENT);
                first.apply(issue, CONSOLE, target("eu-worker", "eu"), digest, 0, "Persisted address ban", "", () -> true);
            }
            try (var ledger = database.open()) {
                var restarted = new RegionalIpBanStore(ledger);
                assertEquals(digest, restarted.fingerprint(CLIENT));
                assertEquals(issue, restarted.active(digest));
                // Model a partial backup restore in this test's disposable schema.
                ledger.transaction(connection -> {
                    try (var remove = connection.prepareStatement("DELETE FROM edx_region_ip_ban_key WHERE id=1")) {
                        assertEquals(1, remove.executeUpdate());
                    }
                    return null;
                });
            }
            var failure = assertThrows(SQLException.class, database::open);
            assertTrue(failure.getMessage().contains("fingerprint key is missing"));
        }
    }

    @Test void staleTargetAndActorLeasesCannotStoreABan() throws Exception {
        try (var database = new Database(); var source = database.open(); var destination = database.open()) {
            var store = new RegionalIpBanStore(source);
            var moderator = new RegionalBanStore.Actor(UUID.randomUUID(), "Moderator", authority("eu-worker", "eu"));
            var target = target("eu-worker", "eu");
            var digest = store.fingerprint(CLIENT);
            assertThrows(ModerationDeniedException.class, () ->
                    store.apply(UUID.randomUUID(), moderator, target, digest, 0, "Authorization retired", "", () -> false));
            destination.restore(moderator.id(), arrival());
            assertThrows(IllegalStateException.class, () ->
                    store.apply(UUID.randomUUID(), moderator, target, digest, 0, "Old actor lease", "", () -> true));

            destination.restore(target.id(), arrival());
            assertThrows(IllegalStateException.class, () ->
                    store.apply(UUID.randomUUID(), CONSOLE, target, digest, 0, "Old target lease", "", () -> true));
            var offline = new RegionalBanStore.Target(target.id(), target.name(), null);
            assertThrows(ModerationDeniedException.class, () ->
                    store.apply(UUID.randomUUID(), CONSOLE, offline, digest, 0, "No live target lease", "", () -> true));
            assertNull(store.active(digest));
            assertEquals(0, count(source, "SELECT count(*) FROM edx_region_ip_ban"));
        }
    }

    @Test void persistenceFailuresRollBackBothTheIssueFenceAndTheRevocation() throws Exception {
        try (var database = new Database(); var ledger = database.open()) {
            var store = new RegionalIpBanStore(ledger);
            var target = target("eu-worker", "eu");
            var digest = store.fingerprint(CLIENT);
            var issue = UUID.randomUUID();
            var revoke = UUID.randomUUID();
            ledger.transaction(connection -> {
                try (var statement = connection.createStatement()) {
                    statement.execute("""
                            ALTER TABLE edx_region_ip_ban ADD CONSTRAINT fixture_reject_issue
                            CHECK (reason <> 'Fixture reject issue')
                            """);
                    statement.execute("""
                            ALTER TABLE edx_region_ip_ban_revocation ADD CONSTRAINT fixture_reject_revoke
                            CHECK (reason <> 'Fixture reject revocation')
                            """);
                }
                return null;
            });

            assertThrowsExactly(IllegalStateException.class, () ->
                    store.apply(issue, CONSOLE, target, digest, 0, "Fixture reject issue", "", () -> true));
            assertEquals(0, count(ledger, "SELECT count(*) FROM edx_region_authority"));
            assertEquals(0, count(ledger, "SELECT count(*) FROM edx_region_ip_ban"));
            assertNull(store.active(digest));
            store.apply(issue, CONSOLE, target, digest, 0, "Valid issue after rollback", "", () -> true);

            assertThrowsExactly(IllegalStateException.class, () ->
                    store.revoke(revoke, CONSOLE, issue, "Fixture reject revocation", () -> true));
            assertEquals(issue, store.active(digest));
            assertEquals(0, count(ledger, "SELECT count(*) FROM edx_region_ip_ban_revocation"));
            assertTrue(store.revoke(revoke, CONSOLE, issue, "Valid revocation after rollback", () -> true));
            assertNull(store.active(digest));
        }
    }

    private static boolean tryIssue(RegionalIpBanStore store, UUID id, RegionalBanStore.Target target, String digest,
                                    CountDownLatch ready, CountDownLatch start) throws InterruptedException {
        ready.countDown();
        assertTrue(start.await(5, TimeUnit.SECONDS));
        try {
            store.apply(id, CONSOLE, target, digest, 0, "Concurrent address restriction", "", () -> true);
            return true;
        } catch (ModerationDeniedException duplicate) {
            return false;
        }
    }

    private static RegionalBanStore.Target target(String worker, String region) {
        return new RegionalBanStore.Target(UUID.randomUUID(), "Target", authority(worker, region));
    }

    private static FencedPlayerWrite authority(String worker, String region) {
        return new FencedPlayerWrite(UUID.randomUUID(), worker, region, 1, 0);
    }

    private static PlayerDataRestoreContext arrival() {
        return new PlayerDataRestoreContext(UUID.randomUUID(), UUID.randomUUID(), "sa-worker", "sa", 1, 2);
    }

    private static long count(RegionalLedger ledger, String sql) {
        return ledger.transaction(connection -> {
            try (var statement = connection.createStatement(); var row = statement.executeQuery(sql)) {
                assertTrue(row.next());
                return row.getLong(1);
            }
        });
    }

    private static final class Database implements AutoCloseable {
        private final String url = System.getenv("EDX_TEST_POSTGRES_URL");
        private final String schema = "edx_ip_ban_test_" + UUID.randomUUID().toString().replace("-", "");
        private final String isolated = url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema;

        Database() throws SQLException {
            try (var connection = DriverManager.getConnection(url, "edxtest", ""); var statement = connection.createStatement()) {
                statement.execute("CREATE SCHEMA " + schema);
            }
        }

        RegionalLedger open() throws SQLException {
            return new RegionalLedger(isolated, "edxtest", "");
        }

        @Override public void close() throws SQLException {
            try (var connection = DriverManager.getConnection(url, "edxtest", ""); var statement = connection.createStatement()) {
                statement.execute("DROP SCHEMA " + schema + " CASCADE");
            }
        }
    }
}
