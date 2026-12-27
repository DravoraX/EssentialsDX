package com.dravorax.essentialsdx.storage;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FileTransactionCrashRecoveryTest {
    @TempDir Path root;
    @Test void abruptExitBeforeFirstReplacementRestoresOldGroup() throws Exception { verify("PREPARED:-1", false); }
    @Test void abruptExitBetweenSettingsAndSpawnsRestoresOldGroup() throws Exception { verify("REPLACED_FILE:0", false); }
    @Test void abruptExitAfterAllWritesBeforeDecisionRestoresOldGroup() throws Exception { verify("REPLACED_FILE:1", false); }
    @Test void abruptExitAfterDecisionKeepsCommittedGroup() throws Exception { verify("COMMITTED:-1", true); }
    @Test void secondCrashDuringRecoveryCanBeRecoveredAgain() throws Exception {
        initial(); halt("REPLACED_FILE:1"); halt("RECOVERED_FILE:0");
        assertEquals("ROLLED_BACK", new FileTransactionJournal(root).recover().outcome()); check(false);
    }
    private void verify(String checkpoint, boolean committed) throws Exception {
        initial(); halt(checkpoint);
        assertEquals(committed ? "COMPLETED" : "ROLLED_BACK", new FileTransactionJournal(root).recover().outcome());
        check(committed); assertEquals("NONE", new FileTransactionJournal(root).recover().outcome());
    }
    private void initial() throws Exception {
        Files.createDirectories(root.resolve("data"));
        Files.writeString(root.resolve("config.yml"), "old: config\n");
        Files.writeString(root.resolve("data/locations.yml"), "old: locations\n");
    }
    private void check(boolean committed) throws Exception {
        assertEquals((committed ? "new" : "old") + ": config\n", Files.readString(root.resolve("config.yml")));
        assertEquals((committed ? "new" : "old") + ": locations\n", Files.readString(root.resolve("data/locations.yml")));
    }
    private void halt(String checkpoint) throws Exception {
        Path log = root.resolve("probe-" + checkpoint.replace(':', '-') + ".log");
        String executable = Path.of(System.getProperty("java.home"), "bin", System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java").toString();
        var process = new ProcessBuilder(executable, "-Xms16m", "-Xmx96m", "-cp", System.getProperty("edx.test.classpath"),
                FileTransactionCrashProbe.class.getName(), root.toString(), checkpoint).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            assertTrue(process.waitFor(30, TimeUnit.SECONDS), "Crash probe timed out");
            assertEquals(0, process.exitValue(), () -> { try { return Files.readString(log); } catch (Exception e) { return e.toString(); } });
        } finally { if (process.isAlive()) process.destroyForcibly().waitFor(5, TimeUnit.SECONDS); }
    }
}
