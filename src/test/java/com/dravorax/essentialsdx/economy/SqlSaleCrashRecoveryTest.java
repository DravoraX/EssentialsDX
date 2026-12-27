package com.dravorax.essentialsdx.economy;

import static org.junit.jupiter.api.Assertions.*;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.io.TempDir;

class SqlSaleCrashRecoveryTest {
    @TempDir Path root;
    @ParameterizedTest
    @ValueSource(strings = {"PREPARED", "DEBIT_INTENT", "ITEMS_SAVED", "LEGACY_CREDIT", "BEFORE_COMMIT", "COMPLETE"})
    void abruptExitPreservesExactRecoveryBoundary(String stage) throws Exception {
        Path database = root.resolve("crash.sqlite"), log = root.resolve("child.log");
        UUID id = UUID.randomUUID(), player = UUID.randomUUID();
        String executable = Path.of(System.getProperty("java.home"), "bin",
                System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java").toString();
        String classpath = System.getProperty("edx.test.classpath"); assertNotNull(classpath);
        var process = new ProcessBuilder(executable, "-Xms16m", "-Xmx96m", "-cp", classpath,
                SqlSaleCrashProbe.class.getName(), database.toString(), id.toString(), player.toString(), stage)
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            assertTrue(process.waitFor(30, TimeUnit.SECONDS), "Sale crash probe timed out");
            assertEquals(0, process.exitValue(), () -> {
                try { return Files.readString(log); } catch (Exception failure) { return failure.toString(); }
            });
        } finally { if (process.isAlive()) process.destroyForcibly().waitFor(5, TimeUnit.SECONDS); }
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + database); var sql = connection.createStatement()) {
            if (stage.equals("BEFORE_COMMIT")) sql.execute("DROP TRIGGER test_crash_completion");
            try (var result = sql.executeQuery("PRAGMA integrity_check")) {
                assertTrue(result.next()); assertEquals("ok", result.getString(1));
            }
        }
        try (var ledger = new SqlEconomyLedger("jdbc:sqlite:" + database, "", "", 1)) {
            String expected = switch (stage) {
                case "PREPARED", "DEBIT_INTENT", "COMPLETE" -> stage;
                default -> "ITEMS_SAVED";
            };
            assertEquals(expected, ledger.findSale(id).orElseThrow().state());
            boolean credited = stage.equals("LEGACY_CREDIT") || stage.equals("COMPLETE");
            assertEquals(credited, ledger.find(id).isPresent());
            assertEquals(credited, ledger.hasAccounts());
            if (expected.equals("PREPARED") || expected.equals("DEBIT_INTENT")) {
                assertThrows(IllegalStateException.class, () -> ledger.completeSale(id, BigDecimal.ZERO, new BigDecimal("1000")));
                assertFalse(ledger.hasAccounts());
            } else {
                assertTrue(ledger.completeSale(id, BigDecimal.ZERO, new BigDecimal("1000")).successful());
                assertTrue(ledger.completeSale(id, BigDecimal.ZERO, new BigDecimal("1000")).successful());
                assertEquals(new BigDecimal("12.34"), ledger.balance(new SqlEconomyLedger.Account(player, "CrashSeller"), BigDecimal.ZERO));
                assertEquals("COMPLETE", ledger.findSale(id).orElseThrow().state());
                assertTrue(ledger.pendingSales().isEmpty());
            }
        }
    }
}
