package com.dravorax.essentialsdx.economy;

import static org.junit.jupiter.api.Assertions.*;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SqlSaleCancellationTest {
    @TempDir Path root;
    final SqlEconomyLedger.RecoveryActor actor = new SqlEconomyLedger.RecoveryActor(UUID.randomUUID(), "Owner");
    SqlEconomyLedger open(Path path) { return new SqlEconomyLedger("jdbc:sqlite:" + path, "", "", 1); }
    SqlEconomyLedger.SaleRecord sale() {
        return new SqlEconomyLedger.SaleRecord(UUID.randomUUID(), UUID.randomUUID(), "Seller",
                "items: [retained-original-payload]", BigDecimal.TEN, "PREPARED");
    }
    @Test void cancellationRetainsFactsAndOneDurableActorAuditWithoutMoneyMutation() {
        Path path = root.resolve("cancel.sqlite"); var original = sale();
        try (var ledger = open(path)) {
            assertTrue(ledger.prepareSaleIfIdle(original));
            assertTrue(ledger.cancelPreparedSale(original.id(), actor));
            assertFalse(ledger.cancelPreparedSale(original.id(), actor));
            var saved = ledger.findSale(original.id()).orElseThrow();
            assertEquals("CANCELLED", saved.state()); assertEquals(original.items(), saved.items());
            assertEquals(original.amount(), saved.amount()); assertEquals(original.playerId(), saved.playerId());
            assertFalse(ledger.hasAccounts()); assertTrue(ledger.find(original.id()).isEmpty());
            var audits = ledger.recoveryAudits(original.id(), 20); assertEquals(1, audits.size());
            assertEquals(actor.id(), audits.getFirst().actorId()); assertEquals(actor.name(), audits.getFirst().actorName());
            assertEquals(SqlEconomyLedger.RecoveryAction.CANCELLED_UNSTARTED, audits.getFirst().action());
            assertTrue(audits.getFirst().createdAt() > 0); assertFalse(ledger.hasPendingSale(original.playerId()));
        }
        try (var reopened = open(path)) {
            assertEquals("CANCELLED", reopened.findSale(original.id()).orElseThrow().state());
            assertEquals(1, reopened.recoveryAudits(original.id(), 20).size());
            assertTrue(reopened.prepareSaleIfIdle(new SqlEconomyLedger.SaleRecord(UUID.randomUUID(),
                    original.playerId(), "Seller", "items: []", BigDecimal.ONE, "PREPARED")));
        }
    }
    @Test void allPostIntentStatesAreRefusedWithoutErasingOriginalState() {
        try (var ledger = open(root.resolve("states.sqlite"))) {
            for (String target : new String[]{"DEBIT_INTENT", "ITEMS_SAVED", "REVIEW", "COMPLETE"}) {
                var row = sale(); ledger.prepareSale(row); ledger.saleState(row.id(), "DEBIT_INTENT");
                if (!target.equals("DEBIT_INTENT")) ledger.saleState(row.id(), "ITEMS_SAVED");
                if (target.equals("REVIEW")) ledger.saleState(row.id(), "REVIEW");
                if (target.equals("COMPLETE")) ledger.completeSale(row.id(), BigDecimal.ZERO, BigDecimal.valueOf(100));
                assertThrows(IllegalStateException.class, () -> ledger.cancelPreparedSale(row.id(), actor));
                assertEquals(target, ledger.findSale(row.id()).orElseThrow().state());
                assertTrue(ledger.recoveryAudits(row.id(), 20).isEmpty());
            }
            assertThrows(IllegalStateException.class, () -> ledger.cancelPreparedSale(UUID.randomUUID(), actor));
        }
    }
    @Test void failedAuditRollsBackCancellationAndCanBeRetried() throws Exception {
        Path path = root.resolve("rollback.sqlite"); var row = sale();
        try (var ledger = open(path); var connection = DriverManager.getConnection("jdbc:sqlite:" + path);
             var sql = connection.createStatement()) {
            ledger.prepareSale(row);
            sql.execute("CREATE TRIGGER fail_cancel_audit BEFORE INSERT ON edx_sale_recovery_audit BEGIN SELECT RAISE(ABORT,'fixture audit failure'); END");
            assertThrows(IllegalStateException.class, () -> ledger.cancelPreparedSale(row.id(), actor));
            assertEquals("PREPARED", ledger.findSale(row.id()).orElseThrow().state());
            assertTrue(ledger.recoveryAudits(row.id(), 20).isEmpty());
            sql.execute("DROP TRIGGER fail_cancel_audit"); assertTrue(ledger.cancelPreparedSale(row.id(), actor));
        }
    }
    @Test void contradictoryTransactionFailsClosed() {
        try (var ledger = open(root.resolve("inconsistent.sqlite"))) {
            var row = sale(); ledger.prepareSale(row);
            var account = new SqlEconomyLedger.Account(row.playerId(), "Seller");
            ledger.mutate(row.id(), SqlEconomyLedger.Action.DEPOSIT, account, null,
                    row.amount(), BigDecimal.ZERO, BigDecimal.valueOf(100));
            assertThrows(IllegalStateException.class, () -> ledger.cancelPreparedSale(row.id(), actor));
            assertEquals("PREPARED", ledger.findSale(row.id()).orElseThrow().state());
            assertEquals(0, row.amount().compareTo(ledger.balance(account, BigDecimal.ZERO)));
            assertTrue(ledger.recoveryAudits(row.id(), 20).isEmpty());
        }
    }
    @Test void independentPoolsRaceIntentAgainstCancellationWithoutCancellingDebitedIntent() throws Exception {
        Path path = root.resolve("race.sqlite");
        try (var first = open(path); var second = open(path); var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int round = 0; round < 24; round++) {
                var row = sale(); first.prepareSale(row); var start = new CountDownLatch(1);
                var cancel = workers.submit(() -> {
                    assertTrue(start.await(10, TimeUnit.SECONDS));
                    try { return first.cancelPreparedSale(row.id(), actor); } catch (IllegalStateException advanced) { return false; }
                });
                var intent = workers.submit(() -> {
                    assertTrue(start.await(10, TimeUnit.SECONDS));
                    try { second.saleState(row.id(), "DEBIT_INTENT"); return true; } catch (IllegalStateException cancelled) { return false; }
                });
                start.countDown(); boolean cancelled = cancel.get(20, TimeUnit.SECONDS), advanced = intent.get(20, TimeUnit.SECONDS);
                assertNotEquals(cancelled, advanced, "Exactly one transition must win");
                assertEquals(cancelled ? "CANCELLED" : "DEBIT_INTENT", first.findSale(row.id()).orElseThrow().state());
                assertEquals(cancelled ? 1 : 0, first.recoveryAudits(row.id(), 20).size());
            }
            assertFalse(first.hasAccounts());
        }
    }
}
