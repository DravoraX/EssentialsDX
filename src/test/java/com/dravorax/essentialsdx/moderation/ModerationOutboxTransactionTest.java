package com.dravorax.essentialsdx.moderation;

import static org.junit.jupiter.api.Assertions.*;
import com.dravorax.essentialsdx.discord.ModerationNoticePolicy;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ModerationOutboxTransactionTest {
    @TempDir Path directory;
    private final ModerationNoticePolicy enabled = new ModerationNoticePolicy("a".repeat(64), true, true, 1000, 86400, 12, "Test");
    private PunishmentRecord punishment() {
        return new PunishmentRecord(UUID.randomUUID(), UUID.randomUUID(), "PrivateTarget", UUID.randomUUID(), "PrivateStaff",
                PunishmentType.MUTE, "PrivateReason", 0, 1, 0, "PrivateEvidence", "PrivateAddress", true, 0, "");
    }
    @Test void punishmentRevocationAndCaseEditsSavePrivacyLimitedNoticesInSameCommit() throws Exception {
        Path file = directory.resolve("moderation.sqlite");
        try (var ledger = new ModerationLedger(file)) {
            ledger.notificationPolicy(() -> enabled);
            var record = punishment();
            ledger.commit(List.of(record), "ISSUE");
            ledger.commit(List.of(record.revoked("PrivateRevoker", 2)), "REVOKE");
            var report = new CaseRecord(UUID.randomUUID(), record.playerId(), record.staffId(), "PrivateReporter",
                    "PrivateReason", "OPEN", "", "PrivateEvidence", "PrivateAppeal", 1, 1, 1);
            ledger.saveCase(report, report.reporterId(), report.reporterName(), "REPORT", report.reason());
            assertEquals(3, ledger.noticeStatistics().queued());
            assertEquals(2, ledger.auditCount());
            assertEquals(1, ledger.caseEvents(report.id()).size());
        }
        try (var db = DriverManager.getConnection("jdbc:sqlite:" + file); var sql = db.createStatement();
             var rows = sql.executeQuery("SELECT content FROM edx_discord_outbox")) {
            int count = 0;
            while (rows.next()) { count++; assertFalse(rows.getString(1).contains("Private")); assertTrue(rows.getString(1).contains("notice ")); }
            assertEquals(3, count);
        }
    }
    @Test void outboxFailureRollsBackPunishmentAndAuditTogether() throws Exception {
        Path file = directory.resolve("moderation.sqlite");
        try (var ledger = new ModerationLedger(file); var db = DriverManager.getConnection("jdbc:sqlite:" + file); var sql = db.createStatement()) {
            ledger.notificationPolicy(() -> enabled);
            sql.execute("CREATE TRIGGER reject_notice BEFORE INSERT ON edx_discord_outbox BEGIN SELECT RAISE(ABORT, 'simulated fault'); END");
            assertThrows(java.sql.SQLException.class, () -> ledger.commit(List.of(punishment()), "ISSUE"));
            assertEquals(0, ledger.auditCount()); assertTrue(ledger.load().isEmpty());
            assertEquals(0, ledger.noticeStatistics().queued());
            var report = new CaseRecord(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "Reporter", "Reason", "OPEN", "", "", "", 1, 1, 1);
            assertThrows(java.sql.SQLException.class, () -> ledger.saveCase(report, report.reporterId(), "Reporter", "REPORT", "Reason"));
            assertTrue(ledger.caseById(report.id()).isEmpty()); assertTrue(ledger.caseEvents(report.id()).isEmpty());
        }
    }
    @Test void disabledEventsAndLegacyImportsDoNotGenerateHistoricalNotifications() throws Exception {
        try (var ledger = new ModerationLedger(directory.resolve("moderation.sqlite"))) {
            ledger.commit(List.of(punishment()), "ISSUE");
            ledger.notificationPolicy(() -> enabled);
            ledger.commit(List.of(punishment()), "IMPORT");
            assertEquals(0, ledger.noticeStatistics().queued());
        }
    }
}
