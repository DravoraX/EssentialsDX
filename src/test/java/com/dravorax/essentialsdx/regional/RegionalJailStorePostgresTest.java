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
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named = "EDX_TEST_POSTGRES_URL", matches = "jdbc:postgresql://127[.]0[.]0[.]1:55439/edx_test.*")
class RegionalJailStorePostgresTest {
    private static final UUID CONSOLE_ID = new UUID(0, 0);
    private static final RegionalJailStore.Actor CONSOLE = new RegionalJailStore.Actor(CONSOLE_ID, "Console", null);
    private static final RegionalFreezeStore.Actor FREEZE_CONSOLE = new RegionalFreezeStore.Actor(CONSOLE_ID, "Console", null);

    @Test void jailAndFreezeStayIndependentAcrossWorkersAndKeepTheirOwnRevocationAudit() throws Exception {
        try (var database = new Database(); var source = database.open(); var receivingWorker = database.open()) {
            var issuer = new RegionalJailStore(source);
            var jail = new RegionalJailStore(receivingWorker);
            var freeze = new RegionalFreezeStore(receivingWorker);
            var history = new RegionalPunishmentStore(receivingWorker);
            UUID player = UUID.randomUUID();
            var original = new RegionalJailStore.Target(player, "Target", authority("eu-worker", "eu"));
            var staff = new RegionalJailStore.Actor(UUID.randomUUID(), "Moderator", authority("eu-worker", "eu"));
            UUID jailId = UUID.randomUUID();
            UUID firstFreeze = UUID.randomUUID();
            UUID secondFreeze = UUID.randomUUID();

            var saved = issuer.apply(jailId, staff, original, 0, "Contain disruption", "Reviewed evidence", () -> true);
            assertEquals(jailId, saved.active().id());
            assertEquals(PunishmentType.JAIL, saved.active().type());
            assertEquals(-1, saved.remainingMillis());
            assertEquals(saved, issuer.apply(jailId, staff, original, 0, "Contain disruption", "Reviewed evidence", () -> true));
            assertEquals(saved, jail.read(player));

            // Adopt the destination fence as a transfer that was already routed would do.
            var transfer = arrival();
            receivingWorker.restore(player, transfer);
            assertEquals(saved, jail.read(player));
            assertThrowsExactly(IllegalStateException.class, () ->
                    issuer.revoke(UUID.randomUUID(), CONSOLE, original, "Retired worker", () -> true));
            var currentJailTarget = new RegionalJailStore.Target(player, original.name(), transfer.authority());
            var currentFreezeTarget = new RegionalFreezeStore.Target(player, original.name(), transfer.authority());
            freeze.apply(firstFreeze, FREEZE_CONSOLE, currentFreezeTarget, 0, "Pause movement", "", () -> true);
            var both = jail.readMovement(player, true, true);
            assertEquals(firstFreeze, both.freeze().active().id());
            assertEquals(jailId, both.jail().active().id());
            assertEquals(new RegionalJailStore.Movement(both.freeze(), RegionalJailStore.Snapshot.CLEAR),
                    jail.readMovement(player, true, false));
            assertEquals(new RegionalJailStore.Movement(RegionalFreezeStore.Snapshot.CLEAR, both.jail()),
                    jail.readMovement(player, false, true));
            assertEquals(new RegionalJailStore.Movement(RegionalFreezeStore.Snapshot.CLEAR, RegionalJailStore.Snapshot.CLEAR),
                    jail.readMovement(player, false, false));
            assertEquals(2, history.page(player, false, false, 0, 10).active());
            assertTrue(history.archiveCandidates(player).isEmpty());
            assertThrows(ModerationDeniedException.class, () ->
                    history.archive(player, transfer.authority(), List.of(jailId), UUID.randomUUID(),
                            CONSOLE_ID, CONSOLE.name(), "Active case", () -> true));

            UUID unfreeze = UUID.randomUUID();
            assertEquals(1, freeze.revoke(unfreeze, FREEZE_CONSOLE, currentFreezeTarget, "First freeze reviewed", () -> true).count());
            assertThrows(ModerationDeniedException.class, () ->
                    jail.revoke(unfreeze, CONSOLE, currentJailTarget, "Conflicting action", () -> true));
            assertEquals(RegionalFreezeStore.Snapshot.CLEAR, freeze.read(player));
            assertEquals(jailId, jail.read(player).active().id(), "Unfreeze leaves jail active");

            freeze.apply(secondFreeze, FREEZE_CONSOLE, currentFreezeTarget, 0, "Second freeze", "", () -> true);
            UUID unjail = UUID.randomUUID();
            var released = jail.revoke(unjail, CONSOLE, currentJailTarget, "Jail appeal approved", () -> true);
            assertEquals(1, released.count());
            assertEquals(released, jail.revoke(unjail, CONSOLE, currentJailTarget, "Jail appeal approved", () -> true));
            assertEquals(RegionalJailStore.Snapshot.CLEAR, issuer.read(player));
            assertEquals(secondFreeze, freeze.read(player).active().id(), "Unjail leaves freeze active");

            var page = history.page(player, false, false, 0, 10);
            assertEquals(1, page.active());
            assertEquals(3, page.total());
            var jailed = page.entries().stream().map(RegionalPunishmentStore.Entry::punishment)
                    .filter(record -> record.id().equals(jailId)).findFirst().orElseThrow();
            assertFalse(jailed.active());
            assertEquals(staff.id(), jailed.staffId());
            assertEquals("Reviewed evidence", jailed.evidence());
            assertEquals("Contain disruption", jailed.reason());
            assertEquals(CONSOLE_ID.toString(), jailed.revokedById());
            assertEquals(CONSOLE.name(), jailed.revokedBy());
            assertEquals("Jail appeal approved", jailed.revocationReason());
            assertTrue(jailed.revokedAtEpochMilli() >= jailed.createdAtEpochMilli());

            var candidates = history.archiveCandidates(player);
            assertEquals(2, candidates.size());
            assertTrue(candidates.containsAll(List.of(jailId, firstFreeze)));
            UUID archive = UUID.randomUUID();
            assertEquals(2, history.archive(player, transfer.authority(), candidates, archive,
                    CONSOLE_ID, CONSOLE.name(), "Hide resolved entries", () -> true));
            assertEquals(List.of(secondFreeze), history.page(player, false, false, 0, 10).entries().stream()
                    .map(entry -> entry.punishment().id()).toList());
            var archivedJail = history.page(player, false, true, 0, 10).entries().stream()
                    .filter(entry -> entry.punishment().id().equals(jailId)).findFirst().orElseThrow();
            assertEquals(archive, archivedJail.archive().operationId());
            assertEquals(jailed, archivedJail.punishment());
        }
    }

    @Test void expiredJailRemainsInHistoryWithoutRevokingAnOverlappingPermanentJail() throws Exception {
        try (var database = new Database(); var ledger = database.open()) {
            var store = new RegionalJailStore(ledger);
            var history = new RegionalPunishmentStore(ledger);
            var player = new RegionalJailStore.Target(UUID.randomUUID(), "Target", authority("eu-worker", "eu"));
            UUID timed = UUID.randomUUID();
            UUID permanent = UUID.randomUUID();
            long hour = Duration.ofHours(1).toMillis();
            var issue = store.apply(timed, CONSOLE, player, hour, "Timed jail", "", () -> true);
            assertEquals(timed, issue.active().id());
            assertTrue(issue.remainingMillis() > 0 && issue.remainingMillis() <= hour);
            assertEquals(hour, issue.active().expiresAtEpochMilli() - issue.active().createdAtEpochMilli());
            store.apply(permanent, CONSOLE, player, 0, "Permanent jail", "", () -> true);

            ledger.transaction(connection -> {
                try (var statement = connection.prepareStatement("""
                        WITH sample AS MATERIALIZED (SELECT clock_timestamp()-interval '2 hours' AS created),
                        audit AS (
                          UPDATE edx_region_punishment
                          SET created_at=sample.created,expires_at=sample.created+interval '1 hour'
                          FROM sample WHERE id=? RETURNING id,created_at,expires_at
                        )
                        UPDATE edx_region_active_jail
                        SET created_at=audit.created_at,expires_at=audit.expires_at
                        FROM audit WHERE punishment_id=audit.id
                        """)) {
                    statement.setObject(1, timed);
                    assertEquals(1, statement.executeUpdate());
                }
                return null;
            });

            assertEquals(permanent, store.read(player.id()).active().id());
            assertEquals(List.of(timed), history.archiveCandidates(player.id()));
            assertEquals(1, store.revoke(UUID.randomUUID(), CONSOLE, player, "Release remaining jail", () -> true).count());
            assertEquals(RegionalJailStore.Snapshot.CLEAR, store.read(player.id()));
            var expired = history.page(player.id(), false, false, 0, 10).entries().stream()
                    .filter(entry -> entry.punishment().id().equals(timed)).findFirst().orElseThrow().punishment();
            assertFalse(expired.active());
            assertEquals(0, expired.revokedAtEpochMilli());
            assertEquals(2, history.archiveCandidates(player.id()).size());
        }
    }

    @Test void currentOwnerAndFinalAuthorizationAreRequiredToIssueAndRevoke() throws Exception {
        try (var database = new Database(); var ledger = database.open()) {
            var store = new RegionalJailStore(ledger);
            var target = new RegionalJailStore.Target(UUID.randomUUID(), "Target", authority("eu-worker", "eu"));
            var otherWorker = new RegionalJailStore.Actor(UUID.randomUUID(), "Remote", authority("sa-worker", "sa"));
            var local = new RegionalJailStore.Actor(UUID.randomUUID(), "Moderator", authority("eu-worker", "eu"));
            assertThrows(NullPointerException.class, () -> new RegionalJailStore.Target(target.id(), target.name(), null));
            assertThrows(ModerationDeniedException.class, () ->
                    store.apply(UUID.randomUUID(), otherWorker, target, 0, "Wrong worker", "", () -> true));
            assertThrows(ModerationDeniedException.class, () ->
                    store.revoke(UUID.randomUUID(), otherWorker, target, "Wrong worker", () -> true));

            UUID issue = UUID.randomUUID();
            UUID revoke = UUID.randomUUID();
            var calls = new AtomicInteger();
            assertThrows(ModerationDeniedException.class, () ->
                    store.apply(issue, local, target, 0, "Retired request", "", () -> calls.incrementAndGet() < 3));
            assertEquals(0, new RegionalPunishmentStore(ledger).page(target.id(), false, false, 0, 10).total());
            store.apply(issue, local, target, 0, "Authorized issue", "", () -> true);
            calls.set(0);
            assertThrows(ModerationDeniedException.class, () ->
                    store.revoke(revoke, local, target, "Retired request", () -> calls.incrementAndGet() < 3));
            assertEquals(issue, store.read(target.id()).active().id());
            ledger.restore(local.id(), arrival());
            assertThrowsExactly(IllegalStateException.class, () ->
                    store.revoke(revoke, local, target, "Retired staff lease", () -> true));
            assertEquals(1, store.revoke(revoke, CONSOLE, target, "Authorized release", () -> true).count());
        }
    }

    private static FencedPlayerWrite authority(String worker, String region) {
        return new FencedPlayerWrite(UUID.randomUUID(), worker, region, 1, 0);
    }

    private static PlayerDataRestoreContext arrival() {
        return new PlayerDataRestoreContext(UUID.randomUUID(), UUID.randomUUID(), "sa-worker", "sa", 1, 2);
    }

    private static final class Database implements AutoCloseable {
        private final String url = System.getenv("EDX_TEST_POSTGRES_URL");
        private final String schema = "edx_jail_test_" + UUID.randomUUID().toString().replace("-", "");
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
