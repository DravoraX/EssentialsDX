package com.dravorax.essentialsdx.discord;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ModerationOutboxTest {
    @TempDir Path directory;
    private Connection open() throws Exception {
        var db = DriverManager.getConnection("jdbc:sqlite:" + directory.resolve("outbox.sqlite"));
        ModerationOutbox.initialize(db); return db;
    }
    private ModerationNoticePolicy policy(int capacity, int attempts) {
        return new ModerationNoticePolicy("a".repeat(64), true, true, capacity, 60, attempts, "Test");
    }
    private void add(Connection db, ModerationNoticePolicy policy, boolean caseEvent, long now) throws Exception {
        db.setAutoCommit(false);
        ModerationOutbox.enqueue(db, policy, UUID.randomUUID(), "ISSUE", caseEvent, now);
        db.commit(); db.setAutoCommit(true);
    }
    @Test void enqueueMustShareTransactionAndRollbackDoesNotLeaveOrphanNotice() throws Exception {
        try (var db = open()) {
            assertThrows(java.sql.SQLException.class, () -> ModerationOutbox.enqueue(db, policy(10, 3), UUID.randomUUID(), "ISSUE", false, 1000));
            db.setAutoCommit(false);
            ModerationOutbox.enqueue(db, policy(10, 3), UUID.randomUUID(), "ISSUE", false, 1000);
            db.rollback(); db.setAutoCommit(true);
            assertEquals(0, ModerationOutbox.statistics(db).queued());
        }
    }
    @Test void restartPreservesReservationIdentityAttemptsAndRetryDeadline() throws Exception {
        ModerationOutbox.Notice original;
        try (var db = open()) {
            add(db, policy(10, 3), false, 1000);
            original = ModerationOutbox.claim(db, policy(10, 3), 1000, 1000).orElseThrow();
        }
        try (var db = open()) {
            assertTrue(ModerationOutbox.claim(db, policy(10, 3), 1999, 1000).isEmpty());
            var retry = ModerationOutbox.claim(db, policy(10, 3), 2000, 1000).orElseThrow();
            assertEquals(original.id(), retry.id()); assertEquals(2, retry.attempts());
            ModerationOutbox.complete(db, original, 204, 2000); // stale acknowledgement
            assertEquals(1, ModerationOutbox.statistics(db).queued());
            ModerationOutbox.complete(db, retry, 204, 4000);
            assertEquals(0, ModerationOutbox.statistics(db).queued());
            assertEquals(1, ModerationOutbox.statistics(db).delivered());
        }
    }
    @Test void retentionCapacityAndAttemptBudgetsAreBounded() throws Exception {
        try (var db = open()) {
            add(db, policy(1, 1), false, 1000); add(db, policy(1, 1), true, 1000);
            assertEquals(1, ModerationOutbox.statistics(db).queued());
            assertEquals(1, ModerationOutbox.statistics(db).discarded());
            var notice = ModerationOutbox.claim(db, policy(1, 1), 1000, 1000).orElseThrow();
            ModerationOutbox.complete(db, notice, 500, 2000);
            assertEquals(0, ModerationOutbox.statistics(db).queued());
            add(db, policy(1, 2), true, 2000);
            ModerationOutbox.claim(db, ModerationNoticePolicy.DISABLED, 62000, 1000);
            assertEquals(0, ModerationOutbox.statistics(db).queued());
            assertEquals(3, ModerationOutbox.statistics(db).discarded());
        }
    }
    @Test void finalAttemptLostToCrashExpiresAfterReservationWithoutSendingAgain() throws Exception {
        try (var db = open()) {
            add(db, policy(1, 1), false, 1000);
            ModerationOutbox.claim(db, policy(1, 1), 1000, 1000).orElseThrow();
            assertTrue(ModerationOutbox.claim(db, policy(1, 1), 2000, 1000).isEmpty());
            assertEquals(1, ModerationOutbox.statistics(db).discarded());
        }
    }
    @Test void disableAndRouteChangeNeverLeakBacklogToAnotherDestination() throws Exception {
        try (var db = open()) {
            add(db, policy(10, 3), true, 1000);
            var other = new ModerationNoticePolicy("b".repeat(64), true, true, 10, 60, 3, "Test");
            assertTrue(ModerationOutbox.claim(db, other, 1000, 1000).isEmpty());
            var noCases = new ModerationNoticePolicy("a".repeat(64), false, true, 10, 60, 3, "Test");
            assertTrue(ModerationOutbox.claim(db, noCases, 1000, 1000).isEmpty());
            assertEquals(0, ModerationOutbox.claim(db, policy(10, 3), 1000, 1000).orElseThrow().attempts() - 1);
        }
    }
    @Test void backoffPersistsAcrossRestartAndAppliesToNewMessagesToo() throws Exception {
        try (var db = open()) {
            add(db, policy(10, 3), false, 1000);
            var notice = ModerationOutbox.claim(db, policy(10, 3), 1000, 1000).orElseThrow();
            ModerationOutbox.complete(db, notice, 429, 20000);
        }
        try (var db = open()) {
            add(db, policy(10, 3), true, 2000);
            assertTrue(ModerationOutbox.claim(db, policy(10, 3), 19999, 1000).isEmpty());
            assertTrue(ModerationOutbox.claim(db, policy(10, 3), 20000, 1000).isPresent());
            assertEquals(1, ModerationOutbox.statistics(db).retried());
        }
    }
    @Test void invalidWebhookSuspensionSurvivesRestartAndDoesNotDestroyAudit() throws Exception {
        try (var db = open()) {
            add(db, policy(10, 3), false, 1000);
            var notice = ModerationOutbox.claim(db, policy(10, 3), 1000, 1000).orElseThrow();
            ModerationOutbox.complete(db, notice, 404, 2000);
        }
        try (var db = open()) {
            assertTrue(ModerationOutbox.claim(db, policy(10, 3), 2000, 1000).isEmpty());
            assertEquals(1, ModerationOutbox.statistics(db).blocked());
        }
    }
    @Test void permanentFailuresAreNotRetriedAndExtremeBackoffDoesNotOverflow() throws Exception {
        try (var db = open()) {
            add(db, policy(10, 3), false, 1000);
            ModerationOutbox.complete(db, ModerationOutbox.claim(db, policy(10, 3), 1000, 1000).orElseThrow(), 400, Long.MAX_VALUE);
            assertEquals(1, ModerationOutbox.statistics(db).discarded());
            assertEquals(Long.MAX_VALUE, ModerationOutbox.safeDeadline(1000, Long.MAX_VALUE));
        }
    }
}
