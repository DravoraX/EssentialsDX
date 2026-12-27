package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravora.multiregion.api.player.PlayerDataRestoreContext;
import com.dravorax.essentialsdx.moderation.ModerationDeniedException;
import com.dravorax.essentialsdx.moderation.PunishmentRecord;
import com.dravorax.essentialsdx.moderation.PunishmentType;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named = "EDX_TEST_POSTGRES_URL", matches = "jdbc:postgresql://127\\.0\\.0\\.1:55439/edx_test.*")
class RegionalPunishmentStorePostgresTest {
    @Test void auditsAreDurableAndAnOldLeaseCannotStartAnotherKick() throws Exception {
        String db = System.getenv("EDX_TEST_POSTGRES_URL");
        String schema = "edx_punishments_test_" + UUID.randomUUID().toString().replace("-", "");
        try (var connection = DriverManager.getConnection(db, "edxtest", ""); var statement = connection.createStatement()) {
            statement.execute("CREATE SCHEMA " + schema);
        }
        String isolated = db + (db.contains("?") ? "&" : "?") + "currentSchema=" + schema;
        UUID player = UUID.randomUUID();
        UUID staff = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        var lease = new FencedPlayerWrite(UUID.randomUUID(), "eu-worker", "eu", 1, 0);
        var transfer = new PlayerDataRestoreContext(UUID.randomUUID(), UUID.randomUUID(), "sa-worker", "sa", 1, 2);
        try (var source = new RegionalLedger(isolated, "edxtest", "");
             var destination = new RegionalLedger(isolated, "edxtest", "")) {
            var store = new RegionalPunishmentStore(source);
            store.record(record(id, player, staff), lease);
            destination.restore(player, transfer);
            assertThrows(IllegalStateException.class, () -> store.record(record(UUID.randomUUID(), player, staff), lease));
            assertThrows(IllegalStateException.class, () -> store.finish(id, transfer.authority(), RegionalPunishmentStore.Outcome.DISPATCHED));
            store.finish(id, lease, RegionalPunishmentStore.Outcome.ABORTED);
            assertThrows(IllegalStateException.class, () -> store.finish(id, lease, RegionalPunishmentStore.Outcome.DISPATCHED));
            destination.transaction(connection -> {
                try (var query = connection.prepareStatement("""
                        SELECT staff_id, reason, evidence, duration_millis, expires_at, outcome
                        FROM edx_region_punishment WHERE id=?
                        """)) {
                    query.setObject(1, id);
                    try (var rows = query.executeQuery()) {
                        assertTrue(rows.next());
                        assertEquals(staff, rows.getObject("staff_id", UUID.class));
                        assertEquals("Reason", rows.getString("reason"));
                        assertEquals("Evidence", rows.getString("evidence"));
                        assertEquals(0L, rows.getLong("duration_millis"));
                        assertNull(rows.getTimestamp("expires_at"));
                        assertEquals("ABORTED", rows.getString("outcome"));
                    }
                }
                return null;
            });
        } finally {
            try (var connection = DriverManager.getConnection(db, "edxtest", ""); var statement = connection.createStatement()) {
                statement.execute("DROP SCHEMA " + schema + " CASCADE");
            }
        }
    }

    @Test void workerHistoryPagesAndArchivesPreserveRecordsAndUncertainAttempts() throws Exception {
        String db = System.getenv("EDX_TEST_POSTGRES_URL");
        String schema = "edx_history_test_" + UUID.randomUUID().toString().replace("-", "");
        try (var connection = DriverManager.getConnection(db, "edxtest", ""); var statement = connection.createStatement()) {
            statement.execute("CREATE SCHEMA " + schema);
        }
        String isolated = db + (db.contains("?") ? "&" : "?") + "currentSchema=" + schema;
        UUID player = UUID.randomUUID();
        UUID staff = UUID.randomUUID();
        UUID warned = UUID.randomUUID();
        UUID pending = UUID.randomUUID();
        UUID later = UUID.randomUUID();
        UUID archived = UUID.randomUUID();
        var lease = new FencedPlayerWrite(UUID.randomUUID(), "eu-worker", "eu", 1, 0);
        var transfer = new PlayerDataRestoreContext(UUID.randomUUID(), UUID.randomUUID(), "sa-worker", "sa", 1, 2);
        try (var source = new RegionalLedger(isolated, "edxtest", "");
             var destination = new RegionalLedger(isolated, "edxtest", "")) {
            var writer = new RegionalPunishmentStore(source);
            var reader = new RegionalPunishmentStore(destination);
            writer.record(new PunishmentRecord(warned, player, "Target", staff, "Moderator", PunishmentType.WARN,
                    "Verified warning", 0, 100, 0, "", "Evidence", false, 0, ""), lease);
            writer.finish(warned, lease, RegionalPunishmentStore.Outcome.DISPATCHED);
            writer.record(record(pending, player, staff), lease);
            writer.finish(pending, lease, RegionalPunishmentStore.Outcome.UNCERTAIN);
            assertEquals(java.util.List.of(warned), reader.archiveCandidates(player));
            assertEquals(pending, reader.page(player, false, false, 0, 1).entries().getFirst().punishment().id());
            assertEquals(warned, reader.page(player, false, false, 14, 1).entries().getFirst().punishment().id());
            assertEquals(1L, reader.page(player, true, false, 0, 20).total());

            var reviewed = reader.archiveCandidates(player);
            writer.record(record(later, player, staff), lease);
            writer.finish(later, lease, RegionalPunishmentStore.Outcome.DISPATCHED);
            assertThrows(IllegalStateException.class, () -> writer.archive(player, lease, reviewed,
                    archived, staff, "Moderator", "Audit reason", () -> true));
            assertEquals(3L, reader.page(player, false, false, 0, 20).total());

            destination.restore(player, transfer);
            var current = reader.archiveCandidates(player);
            assertThrows(IllegalStateException.class, () -> writer.archive(player, lease, current,
                    archived, staff, "Moderator", "Audit reason", () -> true));
            assertThrows(IllegalStateException.class, () -> reader.archive(player, transfer.authority(), current,
                    archived, staff, "Moderator", "Audit reason", () -> false));
            var staleAfterRead = new java.util.concurrent.atomic.AtomicBoolean(true);
            assertThrows(IllegalStateException.class, () -> reader.archive(player, transfer.authority(), current,
                    archived, staff, "Moderator", "Audit reason", () -> staleAfterRead.getAndSet(false)));
            assertEquals(2, reader.archive(player, transfer.authority(), current,
                    archived, staff, "Moderator", "Audit reason", () -> true));
            var visible = writer.page(player, false, false, 0, 20);
            assertEquals(1L, visible.total());
            assertEquals(RegionalPunishmentStore.Outcome.UNCERTAIN, visible.entries().getFirst().outcome());
            assertEquals(0L, writer.page(player, true, false, 0, 20).total());
            var audit = writer.page(player, true, true, 0, 20).entries().getFirst();
            assertEquals(warned, audit.punishment().id());
            assertEquals("Evidence", audit.punishment().evidence());
            assertEquals(archived, audit.archive().operationId());
            assertEquals("Audit reason", audit.archive().reason());
        } finally {
            try (var connection = DriverManager.getConnection(db, "edxtest", ""); var statement = connection.createStatement()) {
                statement.execute("DROP SCHEMA " + schema + " CASCADE");
            }
        }
    }

    @Test void presetsFollowDispatchedOffencesAcrossWorkersArchivesAndRevocations() throws Exception {
        withIsolatedLedgers((source, destination) -> {
            var writer = new RegionalPunishmentStore(source);
            var reader = new RegionalPunishmentStore(destination);
            var ban = new RegionalRestrictionStore(destination, RegionalRestrictionStore.Family.BAN);
            UUID player = UUID.randomUUID();
            UUID staff = UUID.randomUUID();
            var lease = new FencedPlayerWrite(UUID.randomUUID(), "eu-worker", "eu", 1, 0);
            var actor = new RegionalBanStore.Actor(staff, "Moderator",
                    new FencedPlayerWrite(UUID.randomUUID(), "eu-worker", "eu", 1, 0));
            var target = new RegionalBanStore.Target(player, "Target", lease);
            String offence = "combat-cheats";
            long lookback = Duration.ofDays(30).toMillis();
            var empty = reader.previewPreset(player, offence, lookback);
            var warning = presetRecord(UUID.randomUUID(), player, staff, offence, PunishmentType.WARN);
            writer.record(warning, lease, actor, empty, () -> true);
            assertThrows(ModerationDeniedException.class, () -> reader.previewPreset(player, offence, lookback));
            assertThrows(ModerationDeniedException.class, () -> ban.apply(UUID.randomUUID(), actor, target,
                    PunishmentType.BLACKLIST, 0, "Cheating", "Evidence", empty, () -> true));
            assertEquals(0L, reader.previewPreset(player, "unrelated-offence", lookback).previousOffences());

            writer.finish(warning.id(), lease, RegionalPunishmentStore.Outcome.DISPATCHED);
            assertThrows(ModerationDeniedException.class, () -> ban.apply(UUID.randomUUID(), actor, target,
                    PunishmentType.BLACKLIST, 0, "Cheating", "Evidence", empty, () -> true));
            var first = reader.previewPreset(player, offence, lookback);
            assertEquals(1L, first.previousOffences());
            assertEquals(0L, reader.previewPreset(player, offence, 0).previousOffences());
            assertEquals(1, writer.archive(player, lease, List.of(warning.id()), UUID.randomUUID(),
                    staff, "Moderator", "Reviewed", () -> true));
            assertEquals(first, reader.previewPreset(player, offence, lookback));

            UUID banned = UUID.randomUUID();
            var restriction = ban.apply(banned, actor, target, PunishmentType.BLACKLIST, 0,
                    "Cheating", "Evidence", first, () -> true);
            assertEquals(PunishmentType.BLACKLIST, restriction.active().type());
            assertEquals(offence, restriction.active().offenceId());
            assertEquals(-1L, restriction.remainingMillis());
            assertEquals(offence, reader.page(player, false, false, 0, 54).entries().getFirst().punishment().offenceId());
            assertEquals(2L, reader.previewPreset(player, offence, lookback).previousOffences());
            assertEquals(banned, ban.apply(banned, actor, target, PunishmentType.BLACKLIST, 0,
                    "Cheating", "Evidence", first, () -> true).active().id());
            assertThrows(ModerationDeniedException.class, () -> ban.apply(banned, actor, target,
                    PunishmentType.BLACKLIST, 0, "Cheating", "Evidence", () -> true));

            var console = new RegionalBanStore.Actor(new UUID(0, 0), "Console", null);
            var offline = new RegionalBanStore.Target(player, "Target", null);
            assertEquals(1, ban.revoke(UUID.randomUUID(), console, offline, "Appeal verified", () -> true).count());
            assertEquals(1L, reader.previewPreset(player, offence, lookback).previousOffences());
            assertEquals(List.of(banned), reader.archiveCandidates(player));

            var pending = presetRecord(UUID.randomUUID(), player, staff, offence, PunishmentType.KICK);
            writer.record(pending, lease, actor, first, () -> true);
            destination.transaction(connection -> {
                try (var edit = connection.prepareStatement("""
                        UPDATE edx_region_punishment SET created_at=clock_timestamp()-INTERVAL '31 seconds'
                        WHERE id=?
                        """)) {
                    edit.setObject(1, pending.id());
                    assertEquals(1, edit.executeUpdate());
                }
                return null;
            });
            assertEquals(first, reader.previewPreset(player, offence, lookback));
            assertTrue(reader.page(player, false, false, 0, 54).entries().stream().anyMatch(entry ->
                    entry.punishment().id().equals(pending.id())
                    && entry.outcome() == RegionalPunishmentStore.Outcome.RECORDED));
        });
    }

    @Test void twoWorkersCannotApplyTheSamePresetReviewConcurrently() throws Exception {
        withIsolatedLedgers((source, destination) -> {
            var writer = new RegionalPunishmentStore(source);
            var reader = new RegionalPunishmentStore(destination);
            var mute = new RegionalRestrictionStore(destination, RegionalRestrictionStore.Family.MUTE);
            UUID player = UUID.randomUUID();
            UUID staff = UUID.randomUUID();
            var lease = new FencedPlayerWrite(UUID.randomUUID(), "eu-worker", "eu", 1, 0);
            var actor = new RegionalBanStore.Actor(staff, "Moderator",
                    new FencedPlayerWrite(UUID.randomUUID(), "eu-worker", "eu", 1, 0));
            var target = new RegionalBanStore.Target(player, "Target", lease);
            String offence = "spam";
            long lookback = Duration.ofDays(30).toMillis();
            var review = reader.previewPreset(player, offence, lookback);
            var warning = presetRecord(UUID.randomUUID(), player, staff, offence, PunishmentType.WARN);
            Callable<Boolean> warn = () -> {
                try {
                    writer.record(warning, lease, actor, review, () -> true);
                    return true;
                } catch (ModerationDeniedException denied) {
                    return false;
                }
            };
            Callable<Boolean> restrict = () -> {
                try {
                    mute.apply(UUID.randomUUID(), actor, target, PunishmentType.TEMP_MUTE, 60_000,
                            "Spam", "Evidence", review, () -> true);
                    return true;
                } catch (ModerationDeniedException denied) {
                    return false;
                }
            };
            try (var executor = Executors.newFixedThreadPool(2)) {
                var results = executor.invokeAll(List.of(warn, restrict), 10, TimeUnit.SECONDS);
                boolean warned = results.get(0).get();
                boolean muted = results.get(1).get();
                assertTrue(warned ^ muted);
                if (warned) writer.finish(warning.id(), lease, RegionalPunishmentStore.Outcome.DISPATCHED);
            }
            assertEquals(1L, reader.page(player, false, true, 0, 54).total());
            assertEquals(1L, reader.previewPreset(player, offence, lookback).previousOffences());
        });
    }

    @FunctionalInterface
    private interface LedgerTest {
        void run(RegionalLedger source, RegionalLedger destination) throws Exception;
    }

    private static void withIsolatedLedgers(LedgerTest test) throws Exception {
        String db = System.getenv("EDX_TEST_POSTGRES_URL");
        String schema = "edx_presets_test_" + UUID.randomUUID().toString().replace("-", "");
        try (var connection = DriverManager.getConnection(db, "edxtest", ""); var statement = connection.createStatement()) {
            statement.execute("CREATE SCHEMA " + schema);
        }
        String isolated = db + (db.contains("?") ? "&" : "?") + "currentSchema=" + schema;
        try (var source = new RegionalLedger(isolated, "edxtest", "");
             var destination = new RegionalLedger(isolated, "edxtest", "")) {
            test.run(source, destination);
        } finally {
            try (var connection = DriverManager.getConnection(db, "edxtest", ""); var statement = connection.createStatement()) {
                statement.execute("DROP SCHEMA " + schema + " CASCADE");
            }
        }
    }

    private static PunishmentRecord presetRecord(UUID id, UUID player, UUID staff, String offence,
                                                 PunishmentType type) {
        return new PunishmentRecord(id, player, "Target", staff, "Moderator", type, "Reason", 0,
                System.currentTimeMillis(), 0, "", "Evidence", false, 0, "", offence, "", "");
    }

    private static PunishmentRecord record(UUID id, UUID player, UUID staff) {
        return new PunishmentRecord(id, player, "Target", staff, "Moderator", PunishmentType.KICK,
                "Reason", 0, System.currentTimeMillis(), 0, "", "Evidence", false, 0, "");
    }
}
