package com.dravorax.essentialsdx.economy;

import static org.junit.jupiter.api.Assertions.*;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SqlEconomyLedgerTest {
    @TempDir Path root;
    SqlEconomyLedger ledger(Path path) { return new SqlEconomyLedger("jdbc:sqlite:" + path, "", "", 1); }
    static SqlEconomyLedger.Account account(String name) { return new SqlEconomyLedger.Account(UUID.randomUUID(), name); }
    @Test void transferAndItsRecordSurviveReopenAndReplay() {
        Path path = root.resolve("ledger.sqlite");
        var alice = account("Alice"); var bob = account("Bob"); var id = UUID.randomUUID();
        try (var ledger = ledger(path)) {
            var result = ledger.mutate(id, SqlEconomyLedger.Action.TRANSFER, alice, bob, new BigDecimal("25.12345678"),
                    new BigDecimal("100"), new BigDecimal("1000000000000"));
            assertTrue(result.successful());
            assertEquals(new BigDecimal("74.87654322"), result.balance());
        }
        try (var ledger = ledger(path)) {
            assertTrue(ledger.find(id).isPresent());
            var replay = ledger.mutate(id, SqlEconomyLedger.Action.TRANSFER, alice, bob, new BigDecimal("25.12345678"),
                    new BigDecimal("100"), new BigDecimal("1000000000000"));
            assertEquals(new BigDecimal("74.87654322"), replay.balance());
            assertEquals(new BigDecimal("125.12345678"), ledger.balance(bob, BigDecimal.ZERO));
        }
    }
    @Test void concurrentTransfersConserveMoneyAndNeverOverdraw() throws Exception {
        try (var ledger = ledger(root.resolve("concurrent.sqlite")); var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var alice = account("Alice"); var bob = account("Bob");
            ledger.balance(alice, BigDecimal.valueOf(100)); ledger.balance(bob, BigDecimal.ZERO);
            var jobs = new ArrayList<Future<Boolean>>();
            for (int i = 0; i < 200; i++) jobs.add(workers.submit(() -> ledger.mutate(UUID.randomUUID(),
                    SqlEconomyLedger.Action.TRANSFER, alice, bob, BigDecimal.ONE, BigDecimal.ZERO,
                    BigDecimal.valueOf(1000)).successful()));
            int successes = 0; for (var job : jobs) if (job.get(30, TimeUnit.SECONDS)) successes++;
            assertEquals(100, successes);
            assertEquals(0, ledger.balance(alice, BigDecimal.ZERO).compareTo(BigDecimal.ZERO));
            assertEquals(0, ledger.balance(bob, BigDecimal.ZERO).compareTo(BigDecimal.valueOf(100)));
        }
    }
    @Test void limitsAndFailedTransactionsLeaveBothAccountsUnchanged() {
        try (var ledger = ledger(root.resolve("limits.sqlite"))) {
            var a = account("A"); var b = account("B");
            var result = ledger.mutate(UUID.randomUUID(), SqlEconomyLedger.Action.TRANSFER, a, b,
                    BigDecimal.ONE, BigDecimal.TEN, BigDecimal.TEN);
            assertFalse(result.successful());
            assertEquals(BigDecimal.TEN, ledger.balance(a, BigDecimal.ZERO));
            assertEquals(BigDecimal.TEN, ledger.balance(b, BigDecimal.ZERO));
        }
    }
    @Test void backupCanBeRestoredAndHasExactLargeDecimals() {
        var account = account("Large");
        var amount = new BigDecimal("999999999999.12345678");
        Path backup = root.resolve("backup.sqlite");
        try (var ledger = ledger(root.resolve("source.sqlite"))) {
            ledger.mutate(UUID.randomUUID(), SqlEconomyLedger.Action.SET, account, null, amount,
                    BigDecimal.ZERO, new BigDecimal("1000000000000"));
            ledger.backupSqlite(backup);
        }
        try (var restored = ledger(backup)) { assertEquals(amount, restored.balance(account, BigDecimal.ZERO)); }
    }
    @Test void migrationRejectsNonemptyTargetsAndRollsBackBadSources() {
        try (var ledger = ledger(root.resolve("migration.sqlite"))) {
            var a = account("A");
            assertEquals(1, ledger.importEmpty(Map.of(a.id(), new EconomyService.BalanceEntry(a.id(), a.name(), BigDecimal.TEN))));
            assertThrows(IllegalStateException.class, () -> ledger.importEmpty(Map.of()));
            assertEquals(BigDecimal.TEN, ledger.balance(a, BigDecimal.ZERO));
        }
    }
    @Test void transactionIdCannotBeReusedForDifferentAmount() {
        try (var ledger = ledger(root.resolve("idempotency.sqlite"))) {
            var a = account("A"); var id = UUID.randomUUID();
            ledger.mutate(id, SqlEconomyLedger.Action.DEPOSIT, a, null, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.TEN);
            assertThrows(IllegalStateException.class, () -> ledger.mutate(id, SqlEconomyLedger.Action.DEPOSIT,
                    a, null, BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.TEN));
            assertEquals(BigDecimal.ONE, ledger.balance(a, BigDecimal.ZERO));
        }
    }
}
