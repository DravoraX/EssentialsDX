package com.dravorax.essentialsdx.economy;

import static org.junit.jupiter.api.Assertions.*;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SqlSaleAdmissionTest {
    @TempDir Path root;
    SqlEconomyLedger open(Path path) { return new SqlEconomyLedger("jdbc:sqlite:" + path, "", "", 1); }
    static SqlEconomyLedger.SaleRecord sale(UUID player) {
        return new SqlEconomyLedger.SaleRecord(UUID.randomUUID(), player, "AdmissionTest", "items: []", BigDecimal.TEN, "PREPARED");
    }

    @Test void independentPoolsAdmitOnlyOneUnresolvedSaleForAnOwner() throws Exception {
        Path path = root.resolve("concurrent.sqlite"); UUID owner = UUID.randomUUID();
        try (var first = open(path); var second = open(path); var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var start = new CountDownLatch(1); List<Future<Boolean>> jobs = new ArrayList<>();
            for (int index = 0; index < 32; index++) {
                var ledger = index % 2 == 0 ? first : second;
                jobs.add(workers.submit(() -> { assertTrue(start.await(10, TimeUnit.SECONDS)); return ledger.prepareSaleIfIdle(sale(owner)); }));
            }
            start.countDown(); int admitted = 0;
            for (var job : jobs) if (job.get(30, TimeUnit.SECONDS)) admitted++;
            assertEquals(1, admitted); assertEquals(1, first.pendingSalePage(1, 100).total());
            assertFalse(first.hasAccounts(), "Admission must not initialize balances");
        }
        try (var reopened = open(path)) {
            assertFalse(reopened.prepareSaleIfIdle(sale(owner)), "Restart does not discard the unresolved reservation");
            var pending = reopened.pendingSales().getFirst(); reopened.saleState(pending.id(), "CANCELLED");
            assertTrue(reopened.prepareSaleIfIdle(sale(owner)), "A definite pre-debit cancellation releases admission");
        }
    }

    @Test void differentOwnersAndFinalizedSalesRemainIndependent() {
        try (var ledger = open(root.resolve("owners.sqlite"))) {
            UUID owner = UUID.randomUUID(); var first = sale(owner);
            assertTrue(ledger.prepareSaleIfIdle(first)); assertTrue(ledger.prepareSaleIfIdle(sale(UUID.randomUUID())));
            ledger.saleState(first.id(), "DEBIT_INTENT"); assertFalse(ledger.prepareSaleIfIdle(sale(owner)));
            ledger.saleState(first.id(), "ITEMS_SAVED"); assertFalse(ledger.prepareSaleIfIdle(sale(owner)));
            assertTrue(ledger.completeSale(first.id(), BigDecimal.ZERO, BigDecimal.valueOf(100)).successful());
            assertTrue(ledger.prepareSaleIfIdle(sale(owner)));
        }
    }

    @Test void legacyMultiplePendingRecordsArePreservedAndBlockNewAdmission() {
        try (var ledger = open(root.resolve("legacy.sqlite"))) {
            UUID owner = UUID.randomUUID(); var first = sale(owner); var second = sale(owner);
            ledger.prepareSale(first); ledger.prepareSale(second); // Historical backlog, not live admission.
            assertFalse(ledger.prepareSaleIfIdle(sale(owner)));
            assertEquals(2, ledger.pendingSalePage(1, 20).total());
            ledger.saleState(first.id(), "CANCELLED"); assertFalse(ledger.prepareSaleIfIdle(sale(owner)));
            ledger.saleState(second.id(), "CANCELLED"); assertTrue(ledger.prepareSaleIfIdle(sale(owner)));
        }
    }

    @Test void failedReservationRollsBackOwnerRowAndDoesNotBlockRetry() throws Exception {
        Path path = root.resolve("rollback.sqlite"); UUID owner = UUID.randomUUID();
        try (var ledger = open(path)) {
            try (var connection = DriverManager.getConnection("jdbc:sqlite:" + path); var sql = connection.createStatement()) {
                sql.execute("CREATE TRIGGER fail_admission BEFORE INSERT ON edx_sales BEGIN SELECT RAISE(ABORT,'fixture admission failure'); END");
            }
            assertThrows(IllegalStateException.class, () -> ledger.prepareSaleIfIdle(sale(owner)));
            try (var connection = DriverManager.getConnection("jdbc:sqlite:" + path); var sql = connection.createStatement()) {
                try (var rows = sql.executeQuery("SELECT COUNT(*) FROM edx_sale_admission")) { assertTrue(rows.next()); assertEquals(0, rows.getInt(1)); }
                sql.execute("DROP TRIGGER fail_admission");
            }
            assertFalse(ledger.hasPendingSale(owner)); assertTrue(ledger.prepareSaleIfIdle(sale(owner)));
        }
    }
}
