package com.dravorax.essentialsdx.moderation;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.nio.file.Path;
import java.util.UUID;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CaseRepositoryTest {
    @TempDir Path directory;
    ModerationRepository open() {
        var plugin = mock(JavaPlugin.class); when(plugin.getDataFolder()).thenReturn(directory.toFile());
        var scheduler = mock(PlatformScheduler.class);
        doAnswer(call -> { call.<Runnable>getArgument(0).run(); return null; }).when(scheduler).runAsync(any(Runnable.class), any(Runnable.class));
        var result = new ModerationRepository(plugin, scheduler, "moderation.yml"); result.load(); return result;
    }
    CaseRecord report(UUID reporter) {
        return report(reporter, System.currentTimeMillis());
    }
    CaseRecord report(UUID reporter, long now) {
        return new CaseRecord(UUID.randomUUID(), UUID.randomUUID(), reporter, "Reporter", "Possible repeated spam", "OPEN", "", "", "", now, now, 1);
    }
    @Test void reportEditsCloseAndReopenKeepAllAuditEventsAcrossRestart() throws Exception {
        var report = report(UUID.randomUUID()); var staff = UUID.randomUUID();
        try (var repository = open()) {
            assertEquals(report, repository.report(report, 3, 60_000).join());
            repository.updateCase(report.id(), staff, "Staff", "ASSIGN", staff.toString()).join();
            repository.updateCase(report.id(), staff, "Staff", "EVIDENCE", "First evidence reference").join();
            repository.updateCase(report.id(), staff, "Staff", "EVIDENCE", "Corrected evidence reference").join();
            repository.updateCase(report.id(), staff, "Staff", "APPEAL", "Appeal ticket 123").join();
            repository.updateCase(report.id(), staff, "Staff", "CLOSE", "Reviewed and resolved").join();
            assertTrue(repository.cases(0).join().isEmpty());
        }
        try (var repository = open()) {
            var current = repository.caseById(report.id()).join().orElseThrow();
            assertEquals("CLOSED", current.status()); assertEquals(6, current.revision());
            assertEquals("Corrected evidence reference", current.evidence());
            assertEquals(staff.toString(), current.assignee());
            assertTrue(repository.caseEvents(report.id()).join().stream().anyMatch(e -> e.detail().equals("First evidence reference")));
            repository.updateCase(report.id(), staff, "Staff", "REOPEN", "New information").join();
            assertEquals(1, repository.cases(0).join().size());
            assertEquals(7, repository.caseEvents(report.id()).join().size());
            assertTrue(repository.history(report.targetId()).isEmpty()); // reports do not punish
        }
        try (var connection = java.sql.DriverManager.getConnection("jdbc:sqlite:" + directory.resolve("moderation.yml.sqlite")); var sql = connection.createStatement()) {
            assertThrows(java.sql.SQLException.class, () -> sql.execute("DELETE FROM edx_case_events"));
        }
    }
    @Test void threeReportRollingWindowSurvivesReopenAndClosingACase() {
        var reporter = UUID.randomUUID();
        long time = 900_000;
        var first = report(reporter, time);
        var second = report(reporter, time + 1_000);
        var third = report(reporter, time + 5_000);
        var denied = report(reporter, time + 59_999);
        try (var repository = open()) {
            repository.report(first, 3, 60_000).join();
            repository.report(second, 3, 60_000).join();
            repository.report(third, 3, 60_000).join();
            assertEquals(third, repository.report(third, 3, 60_000).join());
            assertEquals(1, repository.caseEvents(third.id()).join().size());
            repository.updateCase(first.id(), UUID.randomUUID(), "Staff", "CLOSE", "Reviewed report").join();
        }
        try (var repository = open()) {
            var failure = assertThrows(java.util.concurrent.CompletionException.class,
                    () -> repository.report(denied, 3, 60_000).join());
            assertInstanceOf(ModerationDeniedException.class, failure.getCause());
            assertTrue(failure.getCause().getMessage().contains("Wait 1s"));
            assertTrue(repository.caseById(denied.id()).join().isEmpty());
            assertTrue(repository.caseEvents(denied.id()).join().isEmpty());
            assertEquals(2, repository.casePage("OPEN", 0, 10).join().total());
            assertDoesNotThrow(() -> repository.report(report(UUID.randomUUID(), time + 59_999), 3, 60_000).join());
            assertDoesNotThrow(() -> repository.report(report(reporter, time + 60_000), 3, 60_000).join());
            assertEquals(5, repository.casePage("ALL", 0, 10).join().total());
        }
    }
    @Test void concurrentReportsApplyTheConfiguredLimitWithoutCreatingExtraCases() throws Exception {
        var reporter = UUID.randomUUID();
        try (var repository = open(); var workers = java.util.concurrent.Executors.newFixedThreadPool(8)) {
            var gate = new java.util.concurrent.CountDownLatch(1);
            var results = new java.util.ArrayList<java.util.concurrent.Future<Boolean>>();
            for (int n = 0; n < 12; n++) {
                var request = report(reporter, 1_000_000);
                results.add(workers.submit(() -> {
                    gate.await();
                    try { repository.report(request, 2, 10_000).join(); return true; }
                    catch (java.util.concurrent.CompletionException refused) {
                        assertInstanceOf(ModerationDeniedException.class, refused.getCause());
                        return false;
                    }
                }));
            }
            gate.countDown();
            int saves = 0;
            for (var result : results) if (result.get(5, java.util.concurrent.TimeUnit.SECONDS)) saves++;
            assertEquals(2, saves);
            var page = repository.casePage("ALL", 0, 10).join();
            assertEquals(2, page.total());
            for (var saved : page.entries()) assertEquals(1, repository.caseEvents(saved.id()).join().size());
            assertDoesNotThrow(() -> repository.report(report(reporter, 1_010_000), 2, 10_000).join());
        }
    }
    @Test void invalidAssignmentDoesNotPoisonStorageOrOverwriteReason() {
        var report = report(UUID.randomUUID());
        try (var repository = open()) {
            repository.report(report, 3, 60_000).join();
            assertThrows(IllegalArgumentException.class, () -> repository.updateCase(report.id(), UUID.randomUUID(), "Staff", "ASSIGN", "invalid"));
            repository.updateCase(report.id(), UUID.randomUUID(), "Staff", "NOTE", "Correction, not an erasure").join();
            assertEquals(report.reason(), repository.caseById(report.id()).join().orElseThrow().reason());
        }
    }
    @Test void filteredPagesCoverEveryCaseAndClampOversizedRequests() {
        var ids = new java.util.HashSet<UUID>(); var staff = UUID.randomUUID();
        try (var repository = open()) {
            for (int i = 0; i < 25; i++) {
                var record = report(UUID.randomUUID()); ids.add(record.id()); repository.report(record, 3, 60_000).join();
                if (i < 4) repository.updateCase(record.id(), staff, "Staff", "CLOSE", "Reviewed closure", 1).join();
            }
            var seen = new java.util.HashSet<UUID>();
            for (int page = 0; page < 3; page++) {
                var result = repository.casePage("ALL", page, 9).join();
                assertEquals(25, result.total()); assertEquals(3, result.pages()); assertEquals(page < 2, result.hasNext());
                for (var record : result.entries()) assertTrue(seen.add(record.id()), "Duplicate across stable SQL pages");
                assertThrows(UnsupportedOperationException.class, () -> result.entries().clear());
            }
            assertEquals(ids, seen);
            var closed = repository.casePage("CLOSED", 100000, 9).join();
            assertEquals(4, closed.total()); assertEquals(0, closed.page()); assertEquals(4, closed.entries().size());
            assertTrue(closed.entries().stream().allMatch(r -> r.status().equals("CLOSED")));
            var last = repository.casePage("OPEN", Integer.MAX_VALUE - 1, 9).join();
            assertEquals(21, last.total()); assertEquals(2, last.page()); assertEquals(3, last.entries().size());
        }
    }
    @Test void fullAuditPagesSurviveRestartWithoutLatestTwentyTruncation() {
        var record = report(UUID.randomUUID()); var staff = UUID.randomUUID();
        try (var repository = open()) {
            repository.report(record, 3, 60_000).join();
            for (int i = 0; i < 26; i++) repository.updateCase(record.id(), staff, "Staff", "NOTE", "Audit note " + i, i + 1).join();
        }
        try (var repository = open()) {
            var seen = new java.util.HashSet<Long>(); long previous = Long.MAX_VALUE;
            for (int page = 0; page < 3; page++) {
                var result = repository.caseEventPage(record.id(), page, 9).join();
                assertEquals(27, result.total()); assertEquals(9, result.entries().size());
                for (var event : result.entries()) { assertTrue(event.sequence() < previous); previous = event.sequence(); assertTrue(seen.add(event.sequence())); }
            }
            assertEquals(27, seen.size()); assertEquals(20, repository.caseEvents(record.id()).join().size(), "Legacy API stays bounded");
            var empty = repository.caseEventPage(UUID.randomUUID(), 12, 9).join();
            assertEquals(0, empty.total()); assertEquals(0, empty.page()); assertEquals(1, empty.pages()); assertFalse(empty.hasNext());
        }
    }
    @Test void staleAndReplayedReviewCannotOverwriteStateOrAppendAudit() {
        var record = report(UUID.randomUUID()); var staff = UUID.randomUUID();
        try (var repository = open()) {
            repository.report(record, 3, 60_000).join();
            var next = repository.updateCase(record.id(), staff, "Staff", "EVIDENCE", "First reviewed reference", 1).join();
            for (int i = 0; i < 2; i++) {
                var failure = assertThrows(java.util.concurrent.CompletionException.class,
                        () -> repository.updateCase(record.id(), staff, "Staff", "EVIDENCE", "Stale reference", 1).join());
                assertInstanceOf(ModerationDeniedException.class, failure.getCause());
            }
            assertEquals(next, repository.caseById(record.id()).join().orElseThrow());
            assertEquals(2, repository.caseEventPage(record.id(), 0, 20).join().total());
            assertEquals(3, repository.updateCase(record.id(), staff, "Staff", "NOTE", "New authorized review", 2).join().revision());
        }
    }
    @Test void invalidPagingInputsFailBeforeStorageAndCannotPoisonValidRequests() {
        try (var repository = open()) {
            for (int page : new int[]{-1, Integer.MAX_VALUE}) {
                assertThrows(IllegalArgumentException.class, () -> repository.casePage("OPEN", page, 9));
                assertThrows(IllegalArgumentException.class, () -> repository.caseEventPage(UUID.randomUUID(), page, 9));
            }
            for (int size : new int[]{0, 21, Integer.MAX_VALUE}) {
                assertThrows(IllegalArgumentException.class, () -> repository.casePage("ALL", 0, size));
                assertThrows(IllegalArgumentException.class, () -> repository.caseEventPage(UUID.randomUUID(), 0, size));
            }
            assertThrows(IllegalArgumentException.class, () -> repository.casePage("DROP TABLE", 0, 9));
            assertEquals(0, repository.casePage("ALL", 0, 9).join().total());
            var page = new CasePage<>(java.util.List.of(), Long.MAX_VALUE, 0, 20);
            assertEquals((Long.MAX_VALUE - 1) / 20 + 1, page.pages()); assertTrue(page.hasNext());
        }
    }
    @Test void allStatusPaginationUsesAnOrderedIndexRatherThanSortingEveryCasePayload() throws Exception {
        try (var repository = open()) {
            repository.report(report(UUID.randomUUID()), 3, 60_000).join();
            try (var connection = java.sql.DriverManager.getConnection("jdbc:sqlite:" + directory.resolve("moderation.yml.sqlite"));
                 var query = connection.createStatement();
                 var rows = query.executeQuery("EXPLAIN QUERY PLAN SELECT payload FROM edx_cases ORDER BY updated_at DESC,id LIMIT 9 OFFSET 9")) {
                var plan = new StringBuilder(); while (rows.next()) plan.append(rows.getString("detail")).append('\n');
                assertTrue(plan.toString().contains("edx_case_updated_page"));
                assertFalse(plan.toString().contains("TEMP B-TREE"));
            }
        }
    }
}
