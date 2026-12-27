package com.dravorax.essentialsdx.economy;

import static org.junit.jupiter.api.Assertions.*;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SqlSaleCompletionTest {
    @TempDir Path root;
    static final BigDecimal AMOUNT = new BigDecimal("12.34");
    static final BigDecimal MAXIMUM = new BigDecimal("1000");
    static final SqlEconomyLedger.Account SELLER = new SqlEconomyLedger.Account(UUID.randomUUID(), "Seller");
    SqlEconomyLedger open(Path path) { return new SqlEconomyLedger("jdbc:sqlite:" + path, "", "", 1); }
    static void prepare(SqlEconomyLedger ledger, UUID id, SqlEconomyLedger.Account seller, String state) {
        ledger.prepareSale(new SqlEconomyLedger.SaleRecord(id, seller.id(), seller.name(), "items: []", AMOUNT, "PREPARED"));
        if (!state.equals("PREPARED")) ledger.saleState(id, "DEBIT_INTENT");
        if (state.equals("ITEMS_SAVED")) ledger.saleState(id, state);
        if (state.equals("CANCELLED") || state.equals("REVIEW")) ledger.saleState(id, state);
    }

    @Test void creditAndCompletionSurviveReopenAndReplay() {
        Path path = root.resolve("replay.sqlite"); UUID id = UUID.randomUUID();
        try (var ledger = open(path)) {
            prepare(ledger, id, SELLER, "ITEMS_SAVED");
            assertTrue(ledger.completeSale(id, BigDecimal.ZERO, MAXIMUM).successful());
        }
        try (var ledger = open(path)) {
            assertTrue(ledger.completeSale(id, BigDecimal.ZERO, MAXIMUM).successful());
            assertEquals("COMPLETE", ledger.findSale(id).orElseThrow().state());
            assertEquals(AMOUNT, ledger.balance(SELLER, BigDecimal.ZERO));
            assertTrue(ledger.pendingSales().isEmpty());
        }
    }

    @Test void completionFailureRollsBackCreditAndTransactionRecord() throws Exception {
        Path path = root.resolve("rollback.sqlite"); UUID id = UUID.randomUUID();
        try (var ledger = open(path)) {
            prepare(ledger, id, SELLER, "ITEMS_SAVED");
            try (var connection = DriverManager.getConnection("jdbc:sqlite:" + path); var sql = connection.createStatement()) {
                sql.execute("CREATE TRIGGER fail_completion BEFORE UPDATE OF state ON edx_sales "
                        + "WHEN NEW.state='COMPLETE' BEGIN SELECT RAISE(ABORT,'injected completion failure'); END");
            }
            assertThrows(IllegalStateException.class, () -> ledger.completeSale(id, BigDecimal.ZERO, MAXIMUM));
            assertFalse(ledger.hasAccounts());
            assertTrue(ledger.find(id).isEmpty());
            assertEquals("ITEMS_SAVED", ledger.findSale(id).orElseThrow().state());
            try (var connection = DriverManager.getConnection("jdbc:sqlite:" + path); var sql = connection.createStatement()) {
                sql.execute("DROP TRIGGER fail_completion"); // Only this test's injected trigger.
            }
            assertTrue(ledger.completeSale(id, BigDecimal.ZERO, MAXIMUM).successful());
            assertEquals(AMOUNT, ledger.balance(SELLER, BigDecimal.ZERO));
        }
    }

    @Test void legacyAlreadyCreditedSaleCompletesWithoutAnotherDeposit() {
        try (var ledger = open(root.resolve("legacy.sqlite"))) {
            UUID id = UUID.randomUUID(); prepare(ledger, id, SELLER, "ITEMS_SAVED");
            ledger.mutate(id, SqlEconomyLedger.Action.DEPOSIT, SELLER, null, AMOUNT, BigDecimal.ZERO, MAXIMUM);
            assertTrue(ledger.completeSale(id, BigDecimal.ZERO, MAXIMUM).successful());
            assertEquals(AMOUNT, ledger.balance(SELLER, BigDecimal.ZERO));
            assertEquals("COMPLETE", ledger.findSale(id).orElseThrow().state());
        }
    }

    @Test void rejectedCreditAndReviewCommitTogetherAndCannotBeRetriedWithHigherLimit() {
        try (var ledger = open(root.resolve("rejected.sqlite"))) {
            UUID id = UUID.randomUUID(); prepare(ledger, id, SELLER, "ITEMS_SAVED");
            assertFalse(ledger.completeSale(id, BigDecimal.ZERO, BigDecimal.ONE).successful());
            assertFalse(ledger.find(id).orElseThrow().successful());
            assertEquals("REVIEW", ledger.findSale(id).orElseThrow().state());
            assertThrows(IllegalStateException.class, () -> ledger.completeSale(id, BigDecimal.ZERO, MAXIMUM));
            assertEquals(BigDecimal.ZERO, ledger.balance(SELLER, BigDecimal.ZERO));
        }
    }

    @Test void unknownOrUncertainInventoryStatesCannotBeCredited() {
        try (var ledger = open(root.resolve("guard.sqlite"))) {
            assertThrows(IllegalStateException.class, () -> ledger.completeSale(UUID.randomUUID(), BigDecimal.ZERO, MAXIMUM));
            for (String state : new String[]{"PREPARED", "DEBIT_INTENT", "CANCELLED", "REVIEW"}) {
                UUID id = UUID.randomUUID(); prepare(ledger, id, SELLER, state);
                assertThrows(IllegalStateException.class, () -> ledger.completeSale(id, BigDecimal.ZERO, MAXIMUM));
                assertTrue(ledger.find(id).isEmpty());
                assertEquals(state, ledger.findSale(id).orElseThrow().state());
            }
            assertFalse(ledger.hasAccounts());
        }
    }

    @Test void transactionCollisionFailsClosedWithoutFinishingSale() {
        try (var ledger = open(root.resolve("collision.sqlite"))) {
            UUID id = UUID.randomUUID(); prepare(ledger, id, SELLER, "ITEMS_SAVED");
            ledger.mutate(id, SqlEconomyLedger.Action.DEPOSIT, SELLER, null, BigDecimal.ONE, BigDecimal.ZERO, MAXIMUM);
            assertThrows(IllegalStateException.class, () -> ledger.completeSale(id, BigDecimal.ZERO, MAXIMUM));
            assertEquals("ITEMS_SAVED", ledger.findSale(id).orElseThrow().state());
            assertEquals(BigDecimal.ONE, ledger.balance(SELLER, BigDecimal.ZERO));
        }
    }

    @Test void independentPoolsCannotDoubleCreditConcurrentRecovery() throws Exception {
        Path path = root.resolve("concurrent.sqlite"); UUID id = UUID.randomUUID();
        try (var first = open(path); var second = open(path); var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            prepare(first, id, SELLER, "ITEMS_SAVED");
            var jobs = new ArrayList<Future<Boolean>>();
            for (int i = 0; i < 20; i++) {
                var ledger = i % 2 == 0 ? first : second;
                jobs.add(workers.submit(() -> ledger.completeSale(id, BigDecimal.ZERO, MAXIMUM).successful()));
            }
            for (var job : jobs) assertTrue(job.get(30, TimeUnit.SECONDS));
            assertEquals(AMOUNT, first.balance(SELLER, BigDecimal.ZERO));
            assertEquals("COMPLETE", second.findSale(id).orElseThrow().state());
        }
    }

    @Test void stateOnlyCompletionIsRefused() {
        try (var ledger = open(root.resolve("state.sqlite"))) {
            UUID id = UUID.randomUUID(); prepare(ledger, id, SELLER, "ITEMS_SAVED");
            assertThrows(IllegalArgumentException.class, () -> ledger.saleState(id, "COMPLETE"));
            assertEquals("ITEMS_SAVED", ledger.findSale(id).orElseThrow().state());
            assertTrue(ledger.find(id).isEmpty());
        }
    }

    @Test void malformedLegacyCompleteWithoutCreditRequiresReview() throws Exception {
        Path path = root.resolve("invalid-complete.sqlite"); UUID id = UUID.randomUUID();
        try (var ledger = open(path)) {
            prepare(ledger, id, SELLER, "ITEMS_SAVED");
            try (var connection = DriverManager.getConnection("jdbc:sqlite:" + path); var sql = connection.createStatement()) {
                sql.executeUpdate("UPDATE edx_sales SET state='COMPLETE'"); // Deliberately malformed disposable legacy row.
            }
            assertThrows(IllegalStateException.class, () -> ledger.completeSale(id, BigDecimal.ZERO, MAXIMUM));
            assertTrue(ledger.find(id).isEmpty());
            assertFalse(ledger.hasAccounts());
        }
    }

    @Test void legacyRejectedCreditBecomesReviewWithoutOverridingItsRecordedDecision() {
        try (var ledger = open(root.resolve("legacy-rejected.sqlite"))) {
            UUID id = UUID.randomUUID(); prepare(ledger, id, SELLER, "ITEMS_SAVED");
            assertFalse(ledger.mutate(id, SqlEconomyLedger.Action.DEPOSIT, SELLER, null, AMOUNT,
                    BigDecimal.ZERO, BigDecimal.ONE).successful());
            assertFalse(ledger.completeSale(id, BigDecimal.ZERO, MAXIMUM).successful());
            assertEquals("REVIEW", ledger.findSale(id).orElseThrow().state());
            assertEquals(BigDecimal.ZERO, ledger.balance(SELLER, BigDecimal.ZERO));
        }
    }

    @Test void pendingPagesExposeTheEntireBacklogBeyondTheOldHundredRecordLimit() {
        try (var ledger = open(root.resolve("pages.sqlite"))) {
            List<UUID> ids = new ArrayList<>();
            for (int index = 0; index < 126; index++) {
                UUID id = UUID.randomUUID(); ids.add(id);
                ledger.prepareSale(new SqlEconomyLedger.SaleRecord(id, SELLER.id(), SELLER.name(),
                        "items: []", AMOUNT, "PREPARED"));
            }
            ledger.saleState(ids.getFirst(), "CANCELLED");
            var seen = new HashSet<UUID>();
            for (int page = 1; page <= 7; page++) {
                var batch = ledger.pendingSalePage(page, 20);
                assertEquals(125, batch.total());
                assertEquals(page == 7 ? 5 : 20, batch.records().size());
                batch.records().forEach(sale -> {
                    assertTrue(seen.add(sale.id()), "Pending sale appeared on more than one page");
                    assertEquals("", sale.items(), "List queries must not load sensitive item payloads");
                });
            }
            assertEquals(125, seen.size());
            assertFalse(seen.contains(ids.getFirst()));
            assertTrue(ledger.pendingSalePage(8, 20).records().isEmpty());
            assertEquals(100, ledger.pendingSales().size());
            assertThrows(IllegalArgumentException.class, () -> ledger.pendingSalePage(0, 20));
            assertThrows(IllegalArgumentException.class, () -> ledger.pendingSalePage(1, 101));
        }
    }

    @Test void staffRecoveryCreditAndAuditCommitTogetherAndReplayNeverCreditsTwice() {
        Path path = root.resolve("recovery-audit.sqlite");
        UUID id = UUID.randomUUID();
        var actor = new SqlEconomyLedger.RecoveryActor(UUID.randomUUID(), "RecoveryStaff");
        try (var ledger = open(path)) {
            prepare(ledger, id, SELLER, "ITEMS_SAVED");
            var outcome = ledger.completeSale(id, BigDecimal.ZERO, MAXIMUM, actor);
            assertTrue(outcome.transaction().successful());
            assertEquals(SqlEconomyLedger.RecoveryAction.APPLIED, outcome.action());
            assertEquals(1, ledger.recoveryAudits(id, 20).size());
        }
        try (var ledger = open(path)) {
            var outcome = ledger.completeSale(id, BigDecimal.ZERO, MAXIMUM, actor);
            assertEquals(SqlEconomyLedger.RecoveryAction.ALREADY_COMPLETE, outcome.action());
            assertEquals(AMOUNT, ledger.balance(SELLER, BigDecimal.ZERO));
            var audit = ledger.recoveryAudits(id, 20);
            assertEquals(2, audit.size());
            assertEquals(actor.id(), audit.getFirst().actorId());
            assertEquals(actor.name(), audit.getFirst().actorName());
            assertEquals(java.util.Set.of(SqlEconomyLedger.RecoveryAction.APPLIED,
                    SqlEconomyLedger.RecoveryAction.ALREADY_COMPLETE),
                    audit.stream().map(SqlEconomyLedger.RecoveryAudit::action).collect(java.util.stream.Collectors.toSet()));
        }
    }

    @Test void failedAuditInsertRollsBackStaffCreditAndState() throws Exception {
        Path path = root.resolve("audit-rollback.sqlite"); UUID id = UUID.randomUUID();
        var actor = new SqlEconomyLedger.RecoveryActor(UUID.randomUUID(), "Staff");
        try (var ledger = open(path)) {
            prepare(ledger, id, SELLER, "ITEMS_SAVED");
            try (var connection = DriverManager.getConnection("jdbc:sqlite:" + path); var sql = connection.createStatement()) {
                sql.execute("CREATE TRIGGER fail_recovery_audit BEFORE INSERT ON edx_sale_recovery_audit "
                        + "BEGIN SELECT RAISE(ABORT,'injected audit failure'); END");
            }
            assertThrows(IllegalStateException.class, () -> ledger.completeSale(id, BigDecimal.ZERO, MAXIMUM, actor));
            assertTrue(ledger.find(id).isEmpty());
            assertFalse(ledger.hasAccounts());
            assertEquals("ITEMS_SAVED", ledger.findSale(id).orElseThrow().state());
            assertTrue(ledger.recoveryAudits(id, 20).isEmpty());
            try (var connection = DriverManager.getConnection("jdbc:sqlite:" + path); var sql = connection.createStatement()) {
                sql.execute("DROP TRIGGER fail_recovery_audit");
            }
            assertEquals(SqlEconomyLedger.RecoveryAction.APPLIED,
                    ledger.completeSale(id, BigDecimal.ZERO, MAXIMUM, actor).action());
        }
    }

    @Test void rejectedStaffRecoveryLeavesDurableAuditForManualItemReview() {
        try (var ledger = open(root.resolve("rejected-audit.sqlite"))) {
            UUID id = UUID.randomUUID(); prepare(ledger, id, SELLER, "ITEMS_SAVED");
            var actor = new SqlEconomyLedger.RecoveryActor(UUID.randomUUID(), "Staff");
            var outcome = ledger.completeSale(id, BigDecimal.ZERO, BigDecimal.ONE, actor);
            assertFalse(outcome.transaction().successful());
            assertEquals(SqlEconomyLedger.RecoveryAction.CREDIT_REJECTED, outcome.action());
            assertEquals("REVIEW", ledger.findSale(id).orElseThrow().state());
            assertEquals(SqlEconomyLedger.RecoveryAction.CREDIT_REJECTED, ledger.recoveryAudits(id, 20).getFirst().action());
        }
    }

    @Test void auditTableIsAddedToAnExistingEconomyDatabaseWithoutChangingBalances() throws Exception {
        Path path = root.resolve("additive-audit.sqlite"); UUID id = UUID.randomUUID();
        try (var ledger = open(path)) { prepare(ledger, id, SELLER, "ITEMS_SAVED"); }
        // Simulate the 0.2.5 layout while preserving its existing sale and schema version.
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + path); var sql = connection.createStatement()) {
            sql.execute("DROP TABLE edx_sale_recovery_audit");
        }
        try (var ledger = open(path)) {
            var actor = new SqlEconomyLedger.RecoveryActor(UUID.randomUUID(), "Staff");
            assertEquals(SqlEconomyLedger.RecoveryAction.APPLIED,
                    ledger.completeSale(id, BigDecimal.ZERO, MAXIMUM, actor).action());
            assertEquals(1, ledger.recoveryAudits(id, 20).size());
            assertEquals(AMOUNT, ledger.balance(SELLER, BigDecimal.ZERO));
        }
    }
}
