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
class RegionalFreezeStorePostgresTest {
    private static final UUID CONSOLE_ID = new UUID(0, 0);
    private static final RegionalFreezeStore.Actor CONSOLE = new RegionalFreezeStore.Actor(CONSOLE_ID, "Console", null);

    @Test void freezeFollowsDurableAuthorityAndOnlyResolvedRecordsCanBeArchived() throws Exception {
        try (var database = new Database(); var source = database.open(); var destination = database.open()) {
            var issuer = new RegionalFreezeStore(source);
            var receiver = new RegionalFreezeStore(destination);
            var history = new RegionalPunishmentStore(destination);
            var staff = new RegionalFreezeStore.Actor(UUID.randomUUID(), "Moderator", authority("eu-worker", "eu"));
            var target = target("eu-worker", "eu");
            UUID issue = UUID.randomUUID();
            UUID revoke = UUID.randomUUID();

            var saved = issuer.apply(issue, staff, target, 0, "Review live behavior", "Case notes", () -> true);
            assertEquals(issue, saved.active().id());
            assertEquals(PunishmentType.FREEZE, saved.active().type());
            assertEquals(-1, saved.remainingMillis());
            assertEquals(saved, issuer.apply(issue, staff, target, 0, "Review live behavior", "Case notes", () -> true));
            assertThrows(ModerationDeniedException.class, () ->
                    issuer.apply(issue, staff, target, 0, "Changed action", "Case notes", () -> true));
            assertEquals(saved, receiver.read(target.id()));

            var activeHistory = history.page(target.id(), false, false, 0, 10);
            assertEquals(1, activeHistory.total());
            assertEquals(1, activeHistory.active());
            assertEquals(saved.active(), activeHistory.entries().getFirst().punishment());
            assertTrue(history.archiveCandidates(target.id()).isEmpty());
            assertThrows(ModerationDeniedException.class, () -> history.archive(target.id(), target.authority(),
                    List.of(issue), UUID.randomUUID(), CONSOLE_ID, CONSOLE.name(), "Premature archive", () -> true));

            var transfer = arrival();
            destination.restore(target.id(), transfer);
            assertEquals(saved, receiver.read(target.id()));
            assertThrowsExactly(IllegalStateException.class, () ->
                    issuer.revoke(revoke, CONSOLE, target, "Stale source", () -> true));
            var arrived = new RegionalFreezeStore.Target(target.id(), target.name(), transfer.authority());
            var released = receiver.revoke(revoke, CONSOLE, arrived, "Review resolved", () -> true);
            assertEquals(1, released.count());
            assertEquals(RegionalFreezeStore.Snapshot.CLEAR, released.snapshot());
            assertEquals(released, receiver.revoke(revoke, CONSOLE, arrived, "Review resolved", () -> true));
            assertEquals(RegionalFreezeStore.Snapshot.CLEAR, issuer.read(target.id()));
            assertEquals(List.of(issue), history.archiveCandidates(target.id()));

            UUID archive = UUID.randomUUID();
            assertEquals(1, history.archive(target.id(), transfer.authority(), List.of(issue),
                    archive, CONSOLE_ID, CONSOLE.name(), "Retire resolved entry", () -> true));
            assertTrue(history.page(target.id(), false, false, 0, 10).entries().isEmpty());
            var entry = history.page(target.id(), false, true, 0, 10).entries().getFirst();
            assertEquals(archive, entry.archive().operationId());
            assertEquals("Retire resolved entry", entry.archive().reason());
            var record = entry.punishment();
            assertEquals(RegionalPunishmentStore.Outcome.DISPATCHED, entry.outcome());
            assertEquals("Review live behavior", record.reason());
            assertEquals("Case notes", record.evidence());
            assertEquals(staff.id(), record.staffId());
            assertEquals("Review resolved", record.revocationReason());
            assertEquals(CONSOLE_ID.toString(), record.revokedById());
            assertEquals(CONSOLE.name(), record.revokedBy());
            assertTrue(record.revokedAtEpochMilli() >= record.createdAtEpochMilli());
            assertFalse(record.active());
        }
    }

    @Test void databaseExpiryKeepsTheTimedRecordAndDoesNotCancelAnOverlappingPermanentFreeze() throws Exception {
        try (var database = new Database(); var ledger = database.open()) {
            var store = new RegionalFreezeStore(ledger);
            var history = new RegionalPunishmentStore(ledger);
            var target = target("eu-worker", "eu");
            UUID timedId = UUID.randomUUID();
            UUID permanentId = UUID.randomUUID();
            long duration = Duration.ofHours(1).toMillis();
            var timed = store.apply(timedId, CONSOLE, target, duration, "Time-limited review", "", () -> true);
            assertEquals(timedId, timed.active().id());
            assertEquals(PunishmentType.FREEZE, timed.active().type());
            assertEquals(duration, timed.active().expiresAtEpochMilli() - timed.active().createdAtEpochMilli());
            assertTrue(timed.remainingMillis() > 0 && timed.remainingMillis() <= duration);

            store.apply(permanentId, CONSOLE, target, 0, "Lasting review", "", () -> true);
            assertEquals(permanentId, store.read(target.id()).active().id());
            setExpiryInThePast(ledger, timedId);
            assertEquals(permanentId, store.read(target.id()).active().id());
            assertEquals(List.of(timedId), history.archiveCandidates(target.id()));
            assertEquals(1, store.revoke(UUID.randomUUID(), CONSOLE, target, "Review finished", () -> true).count());
            assertEquals(RegionalFreezeStore.Snapshot.CLEAR, store.read(target.id()));

            var page = history.page(target.id(), false, false, 0, 10);
            assertEquals(0, page.active());
            assertEquals(2, page.total());
            var expired = page.entries().stream().filter(e -> e.punishment().id().equals(timedId))
                    .findFirst().orElseThrow().punishment();
            assertFalse(expired.active());
            assertEquals(0, expired.revokedAtEpochMilli());
            assertEquals(2, history.archiveCandidates(target.id()).size());
        }
    }

    @Test void freezeAndOtherRestrictionsCannotReuseAnOperationForDifferentIntent() throws Exception {
        try (var database = new Database(); var ledger = database.open()) {
            var freezes = new RegionalFreezeStore(ledger);
            var mutes = new RegionalMuteStore(ledger);
            var bans = new RegionalBanStore(ledger);
            var target = target("eu-worker", "eu");
            var muteTarget = new RegionalMuteStore.Target(target.id(), target.name(), target.authority());
            var banTarget = new RegionalBanStore.Target(target.id(), target.name(), target.authority());
            var muteActor = new RegionalMuteStore.Actor(CONSOLE_ID, "Console", null);
            var banActor = new RegionalBanStore.Actor(CONSOLE_ID, "Console", null);
            UUID issue = UUID.randomUUID();
            UUID freezeReceipt = UUID.randomUUID();
            UUID muteReceipt = UUID.randomUUID();
            UUID banReceipt = UUID.randomUUID();

            freezes.apply(issue, CONSOLE, target, 0, "Freeze issue", "", () -> true);
            assertThrows(ModerationDeniedException.class, () ->
                    mutes.apply(issue, muteActor, muteTarget, PunishmentType.MUTE, 0, "Different family", "", () -> true));
            freezes.revoke(freezeReceipt, CONSOLE, target, "Freeze revoked", () -> true);
            assertThrows(ModerationDeniedException.class, () ->
                    mutes.revoke(freezeReceipt, muteActor, muteTarget, "Mute revoke", () -> true));
            assertThrows(ModerationDeniedException.class, () ->
                    bans.apply(freezeReceipt, banActor, banTarget, PunishmentType.BAN, 0, "Ban issue", "", () -> true));

            assertEquals(0, mutes.revoke(muteReceipt, muteActor, muteTarget, "Independent receipt", () -> true).count());
            assertEquals(0, bans.revoke(banReceipt, banActor, banTarget, "Another independent receipt", () -> true).count());
            assertThrows(ModerationDeniedException.class, () ->
                    freezes.revoke(muteReceipt, CONSOLE, target, "Reused mute receipt", () -> true));
            assertThrows(ModerationDeniedException.class, () ->
                    freezes.apply(banReceipt, CONSOLE, target, 0, "Reused ban receipt", "", () -> true));
        }
    }

    @Test void actorAndTargetMustShareTheCurrentWorkerAndStaleLeasesNeverStoreChanges() throws Exception {
        try (var database = new Database(); var source = database.open(); var destination = database.open()) {
            var store = new RegionalFreezeStore(source);
            var target = target("eu-worker", "eu");
            var actor = new RegionalFreezeStore.Actor(UUID.randomUUID(), "Moderator", authority("eu-worker", "eu"));
            var remote = new RegionalFreezeStore.Actor(UUID.randomUUID(), "Remote", authority("sa-worker", "sa"));
            assertThrows(NullPointerException.class, () -> new RegionalFreezeStore.Target(target.id(), target.name(), null));
            assertThrows(ModerationDeniedException.class, () ->
                    store.apply(UUID.randomUUID(), remote, target, 0, "Wrong worker", "", () -> true));
            assertThrows(ModerationDeniedException.class, () ->
                    store.revoke(UUID.randomUUID(), remote, target, "Wrong worker", () -> true));
            var self = new RegionalFreezeStore.Actor(target.id(), target.name(), target.authority());
            assertThrows(ModerationDeniedException.class, () ->
                    store.apply(UUID.randomUUID(), self, target, 0, "Self freeze", "", () -> true));
            destination.restore(actor.id(), arrival());
            assertThrowsExactly(IllegalStateException.class, () ->
                    store.apply(UUID.randomUUID(), actor, target, 0, "Old actor lease", "", () -> true));
            destination.restore(target.id(), arrival());
            assertThrowsExactly(IllegalStateException.class, () ->
                    store.apply(UUID.randomUUID(), CONSOLE, target, 0, "Old target lease", "", () -> true));
            assertEquals(RegionalFreezeStore.Snapshot.CLEAR, store.read(target.id()));
            assertEquals(0, new RegionalPunishmentStore(destination).page(target.id(), false, false, 0, 10).total());
        }
    }

    @Test void aFailedFinalAuthorizationRollsBackRestrictionAndItsAuditTogether() throws Exception {
        try (var database = new Database(); var ledger = database.open()) {
            var store = new RegionalFreezeStore(ledger);
            var target = target("eu-worker", "eu");
            UUID issue = UUID.randomUUID();
            UUID revoke = UUID.randomUUID();
            var checks = new AtomicInteger();
            assertThrows(ModerationDeniedException.class, () ->
                    store.apply(issue, CONSOLE, target, 0, "First review", "", () -> checks.incrementAndGet() < 3));
            assertEquals(RegionalFreezeStore.Snapshot.CLEAR, store.read(target.id()));
            assertEquals(0, new RegionalPunishmentStore(ledger).page(target.id(), false, false, 0, 10).total());
            store.apply(issue, CONSOLE, target, 0, "Approved review", "", () -> true);

            checks.set(0);
            assertThrows(ModerationDeniedException.class, () ->
                    store.revoke(revoke, CONSOLE, target, "Retired request", () -> checks.incrementAndGet() < 3));
            assertEquals(issue, store.read(target.id()).active().id());
            assertEquals(1, store.revoke(revoke, CONSOLE, target, "Approved revocation", () -> true).count());
            assertEquals(RegionalFreezeStore.Snapshot.CLEAR, store.read(target.id()));
        }
    }

    private static void setExpiryInThePast(RegionalLedger ledger, UUID id) {
        ledger.transaction(connection -> {
            for (String entry : List.of("UPDATE edx_region_active_freeze SET expires_at=clock_timestamp()-interval '1 second' WHERE punishment_id=?",
                    "UPDATE edx_region_punishment SET expires_at=clock_timestamp()-interval '1 second' WHERE id=?")) {
                try (var statement = connection.prepareStatement(entry)) {
                    statement.setObject(1, id);
                    assertEquals(1, statement.executeUpdate());
                }
            }
            return null;
        });
    }

    private static RegionalFreezeStore.Target target(String worker, String region) {
        return new RegionalFreezeStore.Target(UUID.randomUUID(), "Target", authority(worker, region));
    }

    private static FencedPlayerWrite authority(String worker, String region) {
        return new FencedPlayerWrite(UUID.randomUUID(), worker, region, 1, 0);
    }

    private static PlayerDataRestoreContext arrival() {
        return new PlayerDataRestoreContext(UUID.randomUUID(), UUID.randomUUID(), "sa-worker", "sa", 1, 2);
    }

    private static final class Database implements AutoCloseable {
        private final String url = System.getenv("EDX_TEST_POSTGRES_URL");
        private final String schema = "edx_freeze_test_" + UUID.randomUUID().toString().replace("-", "");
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
