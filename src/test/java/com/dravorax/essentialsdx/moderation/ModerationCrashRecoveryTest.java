package com.dravorax.essentialsdx.moderation;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ModerationCrashRecoveryTest {
    @TempDir Path directory;
    @Test void committedPunishmentSurvivesAbruptProcessExit() throws Exception { crash("committed"); }
    @Test void uncommittedChangeIsRolledBackAfterAbruptProcessExit() throws Exception { crash("uncommitted"); }
    @Test void reservedNoticeSurvivesAbruptProcessExit() throws Exception { crash("reserved"); }
    @Test void acknowledgedNoticeDoesNotReappearAfterAbruptProcessExit() throws Exception { crash("acknowledged"); }
    @Test void committedArchiveAndOriginalAuditSurviveAbruptProcessExit() throws Exception { crash("archived"); }
    private void crash(String stage) throws Exception {
        Path database = directory.resolve("crash.sqlite"); UUID id = UUID.randomUUID();
        String executable = Path.of(System.getProperty("java.home"), "bin", System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java").toString();
        String classpath = System.getProperty("edx.test.classpath"); assertNotNull(classpath);
        Path log = directory.resolve("probe.log");
        var process = new ProcessBuilder(executable, "-Xms16m", "-Xmx96m", "-cp", classpath,
                ModerationCrashProbe.class.getName(), database.toString(), id.toString(), stage)
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            assertTrue(process.waitFor(30, java.util.concurrent.TimeUnit.SECONDS), "Crash probe timed out");
            assertEquals(0, process.exitValue(), () -> { try { return java.nio.file.Files.readString(log); } catch (Exception e) { return e.toString(); } });
        } finally { if (process.isAlive()) process.destroyForcibly().waitFor(5, java.util.concurrent.TimeUnit.SECONDS); }
        try (var ledger = new ModerationLedger(database)) {
            var records = ledger.load(); assertEquals(1, records.size()); assertEquals(id, records.getFirst().id());
            assertEquals(!stage.equals("archived"), records.getFirst().active());
            assertEquals(stage.equals("archived") ? 2 : 1, ledger.auditCount());
            assertEquals(stage.equals("archived") ? 1 : 0, ledger.loadArchives().size());
            if (stage.equals("archived")) assertEquals("Reviewed appeal", ledger.loadArchives().getFirst().reason());
            assertEquals("Crash case report", ledger.caseById(id).orElseThrow().reason());
            assertEquals(1, ledger.caseEvents(id).size());
            assertEquals(stage.equals("acknowledged") ? 1 : stage.equals("archived") ? 3 : 2, ledger.noticeStatistics().queued(),
                    "Only committed, unacknowledged punishment/case notices survive the crash");
            assertEquals(stage.equals("acknowledged") ? 1 : 0, ledger.noticeStatistics().delivered());
        }
        try (var db = java.sql.DriverManager.getConnection("jdbc:sqlite:" + database);
             var sql = db.createStatement(); var rows = sql.executeQuery("SELECT SUM(attempts) FROM edx_discord_outbox")) {
            assertTrue(rows.next()); assertEquals(stage.equals("reserved") ? 1 : 0, rows.getInt(1));
        }
    }
}
