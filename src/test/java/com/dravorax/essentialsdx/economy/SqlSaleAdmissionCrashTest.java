package com.dravorax.essentialsdx.economy;

import static org.junit.jupiter.api.Assertions.*;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SqlSaleAdmissionCrashTest {
    @TempDir Path root;
    @ParameterizedTest @ValueSource(strings = {"BEFORE_COMMIT", "AFTER_COMMIT"})
    void abruptExitCannotLeaveAnUnrecordedAdmissionOrForgetACommittedOne(String stage) throws Exception {
        Path database = root.resolve("crash.sqlite"), log = root.resolve("child.log"); UUID owner = UUID.randomUUID();
        String executable = Path.of(System.getProperty("java.home"), "bin",
                System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java").toString();
        var process = new ProcessBuilder(executable, "-Xms16m", "-Xmx96m", "-cp",
                System.getProperty("edx.test.classpath"), SqlSaleAdmissionCrashProbe.class.getName(),
                database.toString(), owner.toString(), stage).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            assertTrue(process.waitFor(30, TimeUnit.SECONDS), "Admission crash probe timed out");
            assertEquals(0, process.exitValue(), () -> {
                try { return Files.readString(log); } catch (Exception failure) { return failure.toString(); }
            });
        } finally { if (process.isAlive()) process.destroyForcibly().waitFor(5, TimeUnit.SECONDS); }
        boolean committed = stage.equals("AFTER_COMMIT");
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + database); var sql = connection.createStatement()) {
            if (!committed) sql.execute("DROP TRIGGER admission_crash");
            try (var rows = sql.executeQuery("PRAGMA integrity_check")) { assertTrue(rows.next()); assertEquals("ok", rows.getString(1)); }
            for (String table : new String[]{"edx_sales", "edx_sale_admission"}) {
                try (var rows = sql.executeQuery("SELECT COUNT(*) FROM " + table)) { assertTrue(rows.next()); assertEquals(committed ? 1 : 0, rows.getInt(1)); }
            }
        }
        try (var ledger = new SqlEconomyLedger("jdbc:sqlite:" + database, "", "", 1)) {
            assertEquals(committed, ledger.hasPendingSale(owner));
            assertEquals(!committed, ledger.prepareSaleIfIdle(new SqlEconomyLedger.SaleRecord(UUID.randomUUID(), owner,
                    "AfterRestart", "items: []", BigDecimal.ONE, "PREPARED")));
            assertFalse(ledger.hasAccounts());
        }
    }
}
