package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.*;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravora.multiregion.api.player.PlayerDataRestoreContext;
import com.dravorax.essentialsdx.moderation.ModerationDeniedException;
import com.dravorax.essentialsdx.moderation.PunishmentType;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named = "EDX_TEST_POSTGRES_URL", matches = "jdbc:postgresql://127\\.0\\.0\\.1:55439/edx_test.*")
class RegionalBanStorePostgresTest {
    private static final UUID CONSOLE_ID = new UUID(0, 0);
    private static final RegionalBanStore.Actor CONSOLE = new RegionalBanStore.Actor(CONSOLE_ID, "Console", null);

    @Test void aCommittedBanIsVisibleToAnotherWorkersLoginReaderAndCanBeRevokedOfflineByConsole() throws Exception {
        try (var database = new Database(); var source = database.open(); var destination = database.open();
             var loginReads = destination.openAdmissionReader()) {
            var writer = new RegionalBanStore(source);
            var destinationStore = new RegionalBanStore(destination);
            var target = target("eu-worker", "eu");
            var staff = new RegionalBanStore.Actor(UUID.randomUUID(), "Moderator", authority("eu-worker", "eu"));
            var id = UUID.randomUUID();
            var issued = writer.apply(id, staff, target, PunishmentType.BAN, 0, "Account ban", "Case reference", () -> true);
            assertEquals(id, issued.active().id());
            assertEquals(-1, issued.remainingMillis());

            try (var login = loginReads.getConnection()) {
                assertEquals(RegionalBanStore.Snapshot.CLEAR, RegionalBanStore.read(login, UUID.randomUUID()));
                assertEquals(issued, RegionalBanStore.read(login, target.id()));
            }

            var transfer = new PlayerDataRestoreContext(UUID.randomUUID(), UUID.randomUUID(), "sa-worker", "sa", 1, 2);
            destination.restore(target.id(), transfer);
            assertThrows(IllegalStateException.class, () -> writer.revoke(UUID.randomUUID(), CONSOLE, target,
                    "Retired source request", () -> true));
            var offline = new RegionalBanStore.Target(target.id(), target.name(), null);
            assertThrows(ModerationDeniedException.class, () -> destinationStore.revoke(UUID.randomUUID(), staff, offline,
                    "Only console can revoke offline", () -> true));
            assertThrows(ModerationDeniedException.class, () -> destinationStore.apply(UUID.randomUUID(), CONSOLE, offline,
                    PunishmentType.BAN, 0, "No offline issue", "", () -> true));

            UUID revocationId = UUID.randomUUID();
            var revoked = destinationStore.revoke(revocationId, CONSOLE, offline, "Appeal accepted", () -> true);
            assertEquals(1, revoked.count());
            assertEquals(RegionalBanStore.Snapshot.CLEAR, revoked.snapshot());
            assertEquals(revoked, writer.revoke(revocationId, CONSOLE, offline, "Appeal accepted", () -> true));
            try (var login = loginReads.getConnection()) {
                assertEquals(RegionalBanStore.Snapshot.CLEAR, RegionalBanStore.read(login, target.id()));
            }

            var record = new RegionalPunishmentStore(destination).page(target.id(), false, false, 0, 10)
                    .entries().getFirst().punishment();
            assertEquals("Account ban", record.reason());
            assertEquals("Case reference", record.evidence());
            assertEquals(staff.id(), record.staffId());
            assertEquals("Appeal accepted", record.revocationReason());
            assertEquals(CONSOLE_ID.toString(), record.revokedById());
            assertEquals(2L, authorityToken(destination, target.id()), "Offline revocation should never adopt a lease");
        }
    }

    @Test void preLoginReadUsesDatabaseExpiryAndKeepsASeparateActiveBan() throws Exception {
        try (var database = new Database(); var ledger = database.open()) {
            var store = new RegionalBanStore(ledger);
            var target = target("eu-worker", "eu");
            UUID temporary = UUID.randomUUID();
            long duration = Duration.ofDays(1).toMillis();
            var timed = store.apply(temporary, CONSOLE, target, PunishmentType.TEMP_BAN, duration,
                    "Timed review", "", () -> true);
            assertEquals(duration, timed.active().expiresAtEpochMilli() - timed.active().createdAtEpochMilli());
            assertTrue(timed.remainingMillis() > 0 && timed.remainingMillis() <= duration);

            UUID indefinite = UUID.randomUUID();
            var permanent = store.apply(indefinite, CONSOLE, target, PunishmentType.BAN, 0,
                    "Separate lasting ban", "", () -> true);
            assertEquals(indefinite, permanent.active().id());
            ledger.transaction(connection -> {
                try (var update = connection.prepareStatement(
                        "UPDATE edx_region_active_ban SET expires_at=clock_timestamp()-interval '1 second' WHERE punishment_id=?")) {
                    update.setObject(1, temporary);
                    assertEquals(1, update.executeUpdate());
                }
                return null;
            });
            assertEquals(indefinite, store.read(target.id()).active().id());
            assertEquals(1, store.revoke(UUID.randomUUID(), CONSOLE, target, "Only revoke active bans", () -> true).count());
            assertEquals(RegionalBanStore.Snapshot.CLEAR, store.read(target.id()));
            assertEquals(1, count(ledger, "edx_region_ban_revoked"));
        }
    }

    @Test void cancelledAuthorizationRollsBackBanAndAuditAsOneChange() throws Exception {
        try (var database = new Database(); var ledger = database.open()) {
            var store = new RegionalBanStore(ledger);
            var target = target("eu-worker", "eu");
            var operation = UUID.randomUUID();
            var checks = new AtomicInteger();
            assertThrows(ModerationDeniedException.class, () -> store.apply(operation, CONSOLE, target,
                    PunishmentType.BAN, 0, "Pending approval", "", () -> checks.incrementAndGet() < 3));
            assertEquals(RegionalBanStore.Snapshot.CLEAR, store.read(target.id()));
            assertEquals(0, count(ledger, "edx_region_punishment"));

            store.apply(operation, CONSOLE, target, PunishmentType.BAN, 0, "Approved", "", () -> true);
            checks.set(0);
            var offline = new RegionalBanStore.Target(target.id(), target.name(), null);
            assertThrows(ModerationDeniedException.class, () -> store.revoke(UUID.randomUUID(), CONSOLE, offline,
                    "Retired console request", () -> checks.incrementAndGet() < 3));
            assertEquals(operation, store.read(target.id()).active().id());
            assertEquals(0, count(ledger, "edx_region_ban_revocation"));
            assertEquals(0, count(ledger, "edx_region_ban_revoked"));
        }
    }

    @Test void offlineRevokeSerializesWithAnUncommittedOnlineIssue() throws Exception {
        try (var database = new Database(); var source = database.open(); var remote = database.open();
             var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var writer = new RegionalBanStore(source);
            var reader = new RegionalBanStore(remote);
            var target = target("eu-worker", "eu");
            var offline = new RegionalBanStore.Target(target.id(), target.name(), null);
            var issueReady = new CountDownLatch(1);
            var revokeStarted = new CountDownLatch(1);
            var commitIssue = new CountDownLatch(1);
            var checks = new AtomicInteger();
            UUID operation = UUID.randomUUID();
            var issue = threads.submit(() -> writer.apply(operation, CONSOLE, target, PunishmentType.BAN, 0,
                    "Committed before revocation", "", () -> {
                        if (checks.incrementAndGet() == 3) {
                            issueReady.countDown();
                            return await(commitIssue);
                        }
                        return true;
                    }));
            try {
                assertTrue(await(issueReady));
                assertEquals(RegionalBanStore.Snapshot.CLEAR, reader.read(target.id()));
                var revoke = threads.submit(() -> reader.revoke(UUID.randomUUID(), CONSOLE, offline,
                        "Operator resolved the ban", () -> { revokeStarted.countDown(); return true; }));
                assertTrue(await(revokeStarted));
                commitIssue.countDown();
                assertEquals(operation, issue.get(8, TimeUnit.SECONDS).active().id());
                assertEquals(1, revoke.get(8, TimeUnit.SECONDS).count());
                assertEquals(RegionalBanStore.Snapshot.CLEAR, reader.read(target.id()));
            } finally { commitIssue.countDown(); }
        }
    }

    private static boolean await(CountDownLatch latch) {
        try { return latch.await(3, TimeUnit.SECONDS); }
        catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static RegionalBanStore.Target target(String worker, String region) {
        return new RegionalBanStore.Target(UUID.randomUUID(), "Target", authority(worker, region));
    }

    private static FencedPlayerWrite authority(String worker, String region) {
        return new FencedPlayerWrite(UUID.randomUUID(), worker, region, 1, 0);
    }

    private static long authorityToken(RegionalLedger ledger, UUID player) {
        return ledger.transaction(connection -> {
            try (var query = connection.prepareStatement("SELECT token FROM edx_region_authority WHERE player_id=?")) {
                query.setObject(1, player);
                try (var rows = query.executeQuery()) { assertTrue(rows.next()); return rows.getLong(1); }
            }
        });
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
        private final String schema = "edx_ban_test_" + UUID.randomUUID().toString().replace("-", "");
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

