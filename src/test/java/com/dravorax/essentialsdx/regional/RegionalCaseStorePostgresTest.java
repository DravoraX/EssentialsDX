package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravora.multiregion.api.player.PlayerDataRestoreContext;
import com.dravorax.essentialsdx.moderation.CaseRecord;
import com.dravorax.essentialsdx.moderation.ModerationDeniedException;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named = "EDX_TEST_POSTGRES_URL", matches = "jdbc:postgresql://127\\.0\\.0\\.1:55439/edx_test.*")
class RegionalCaseStorePostgresTest {
    private static final UUID CONSOLE = new UUID(0, 0);

    @Test void concurrentReportsShareQuotaAndAnOldOwnerCannotWriteAfterTransfer() throws Exception {
        withWorkers((first, second) -> {
            var source = new RegionalCaseStore(first);
            var destination = new RegionalCaseStore(second);
            UUID reporter = UUID.randomUUID();
            UUID subject = UUID.randomUUID();
            var originalLease = lease("eu", 1);
            var transfer = new PlayerDataRestoreContext(UUID.randomUUID(), UUID.randomUUID(), "sa-worker", "sa", 1, 2);
            var firstDraft = draft(reporter, subject);
            var initial = source.report(firstDraft, 3, 60_000, originalLease, () -> true);
            assertTrue(initial.createdAt() > firstDraft.createdAt());
            assertEquals(initial.createdAt(), initial.updatedAt());
            assertEquals(initial, destination.caseById(initial.id()).orElseThrow());
            second.restore(reporter, transfer);
            assertThrows(IllegalStateException.class, () -> source.report(draft(reporter, subject), 3, 60_000, originalLease, () -> true));
            assertEquals(initial, destination.report(firstDraft, 3, 60_000, transfer.authority(), () -> true));

            var start = new CountDownLatch(1);
            try (var threads = Executors.newFixedThreadPool(4)) {
                var writes = new ArrayList<Future<Boolean>>();
                for (int index = 0; index < 4; index++) {
                    var worker = index % 2 == 0 ? source : destination;
                    writes.add(threads.submit(() -> {
                        assertTrue(start.await(10, TimeUnit.SECONDS));
                        try {
                            worker.report(draft(reporter, subject), 3, 60_000, transfer.authority(), () -> true);
                            return true;
                        } catch (ModerationDeniedException rejected) {
                            assertTrue(rejected.getMessage().startsWith("Report limit reached."));
                            return false;
                        }
                    }));
                }
                start.countDown();
                assertEquals(2, countSuccesses(writes));
            }

            assertEquals(3, destination.casePage("OPEN", 0, 20).total());
            assertEquals(1, destination.caseEventPage(initial.id(), 0, 20).total());
            assertThrows(ModerationDeniedException.class, () -> destination.report(
                    new CaseRecord(initial.id(), UUID.randomUUID(), reporter, "Reporter", "Observed possible cheating",
                            "OPEN", "", "", "", 1, 1, 1), 3, 60_000, transfer.authority(), () -> true));
            destination.updateCase(initial.id(), CONSOLE, "Console", "CLOSE", "Reviewed and closed", 1, null, () -> true);
            assertEquals("CLOSED", destination.report(firstDraft, 3, 60_000, transfer.authority(), () -> true).status());
            assertThrows(ModerationDeniedException.class, () -> destination.report(draft(reporter, subject), 3, 60_000, transfer.authority(), () -> true));
        });
    }

    @Test void competingReviewsProduceOneRevisionAndConsistentCrossWorkerPages() throws Exception {
        withWorkers((first, second) -> {
            var source = new RegionalCaseStore(first);
            var destination = new RegionalCaseStore(second);
            UUID subject = UUID.randomUUID();
            var initial = source.report(draft(CONSOLE, subject), 1, 60_000, null, () -> true);
            assertThrows(ModerationDeniedException.class, () -> destination.report(draft(CONSOLE, subject), 1, 60_000, null, () -> true));
            destination.report(draft(UUID.randomUUID(), subject), 1, 60_000, lease("sa", 1), () -> true);
            var start = new CountDownLatch(1);
            try (var threads = Executors.newFixedThreadPool(2)) {
                var edits = List.of(threads.submit(() -> attemptReview(source, initial.id(), start, "eu")),
                        threads.submit(() -> attemptReview(destination, initial.id(), start, "sa")));
                start.countDown();
                assertEquals(1, countSuccesses(edits));
            }
            var edited = source.caseById(initial.id()).orElseThrow();
            assertEquals("CLOSED", edited.status());
            assertEquals(2, edited.revision());
            var recent = source.caseEventPage(initial.id(), 0, 1);
            assertEquals(2, recent.total());
            assertTrue(recent.hasNext());
            assertEquals(2, recent.entries().getFirst().sequence());
            assertEquals("CLOSE", recent.entries().getFirst().action());
            var earlier = destination.caseEventPage(initial.id(), 99, 1);
            assertEquals(1, earlier.page());
            assertFalse(earlier.hasNext());
            assertEquals("REPORT", earlier.entries().getFirst().action());
            assertEquals(2, destination.casePage("ALL", 0, 20).total());
            assertEquals(1, source.casePage("OPEN", 0, 20).total());
            assertEquals(List.of(edited), source.casePage("CLOSED", 22, 1).entries());
            assertEquals(0, source.caseEventPage(UUID.randomUUID(), 0, 1).total());
        });
    }

    @Test void sessionLossDuringWriteRollsBackBothRecordAndEvent() throws Exception {
        withWorkers((first, second) -> {
            var writer = new RegionalCaseStore(first);
            var reader = new RegionalCaseStore(second);
            UUID reporter = UUID.randomUUID();
            var draft = draft(reporter, UUID.randomUUID());
            var authority = lease("eu", 1);
            var calls = new AtomicInteger();
            assertThrows(ModerationDeniedException.class,
                    () -> writer.report(draft, 1, 60_000, authority, () -> calls.incrementAndGet() < 3));
            assertEquals(3, calls.get());
            assertTrue(reader.caseById(draft.id()).isEmpty());
            assertEquals(0, reader.caseEventPage(draft.id(), 0, 20).total());
            var initial = writer.report(draft, 1, 60_000, authority, () -> true);

            calls.set(0);
            UUID staff = UUID.randomUUID();
            var staffLease = lease("sa", 1);
            assertThrows(ModerationDeniedException.class, () -> reader.updateCase(initial.id(), staff, "Moderator", "EVIDENCE",
                    "Reviewed evidence", 1, staffLease, () -> calls.incrementAndGet() < 3));
            assertEquals(3, calls.get());
            assertEquals(initial, writer.caseById(initial.id()).orElseThrow());
            assertEquals(1, writer.caseEventPage(initial.id(), 0, 20).total());
            var edited = reader.updateCase(initial.id(), staff, "Moderator", "ASSIGN", staff.toString(), 0, staffLease, () -> true);
            assertEquals(staff.toString(), edited.assignee());
            assertEquals(2, writer.caseEventPage(initial.id(), 0, 20).total());
        });
    }

    private static boolean attemptReview(RegionalCaseStore store, UUID id, CountDownLatch start, String region) throws InterruptedException {
        assertTrue(start.await(10, TimeUnit.SECONDS));
        try {
            store.updateCase(id, UUID.randomUUID(), "Moderator", "CLOSE", "Reviewed by a moderator", 1, lease(region, 1), () -> true);
            return true;
        } catch (ModerationDeniedException stale) {
            assertTrue(stale.getMessage().startsWith("Case changed during review."));
            return false;
        }
    }

    private static int countSuccesses(List<Future<Boolean>> results) throws Exception {
        int successful = 0;
        for (var result : results) {
            if (result.get(10, TimeUnit.SECONDS)) successful++;
        }
        return successful;
    }

    private static FencedPlayerWrite lease(String region, long token) {
        return new FencedPlayerWrite(UUID.randomUUID(), region + "-worker", region, token, 0);
    }

    private static CaseRecord draft(UUID reporter, UUID subject) {
        return new CaseRecord(UUID.randomUUID(), subject, reporter, reporter.equals(CONSOLE) ? "Console" : "Reporter",
                "Observed possible cheating", "OPEN", "", "", "", 1, 1, 1);
    }

    @FunctionalInterface
    private interface WorkerTest { void run(RegionalLedger first, RegionalLedger second) throws Exception; }

    private static void withWorkers(WorkerTest test) throws Exception {
        String db = System.getenv("EDX_TEST_POSTGRES_URL");
        String schema = "edx_case_test_" + UUID.randomUUID().toString().replace("-", "");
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
