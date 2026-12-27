package com.dravorax.essentialsdx.economy;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.storage.PlayerDataCheckpoint;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Decision matrix: receipts authorize only matching saved-item recovery, never another inventory debit. */
class SqlSaleRecoveryMatrixTest {
    private static final NamespacedKey RECEIPT_KEY = new NamespacedKey("essentialsdx", SaleReceipt.IDENTIFIER);
    @TempDir Path root;
    SqlEconomyLedger ledger;
    SqlSaleCoordinator recovery;
    PlayerDataCheckpoint checkpoint;
    Path nativeFile;
    Player player;
    Map<NamespacedKey, String> pdc;
    final ArrayDeque<Runnable> workers = new ArrayDeque<>();

    @BeforeEach void setup() {
        ledger = new SqlEconomyLedger("jdbc:sqlite:" + root.resolve("matrix.sqlite"), "", "", 1);
        var configurations = mock(ConfigurationManager.class);
        var config = new YamlConfiguration();
        config.set("starting-balance", "0"); config.set("maximum-balance", "1000000"); config.set("decimal-places", 2);
        when(configurations.file("modules/economy/config.yml")).thenReturn(config);
        var scheduler = mock(PlatformScheduler.class);
        doAnswer(call -> { workers.add(call.getArgument(0)); return null; }).when(scheduler).runAsync(any(), any());
        var economy = new SqlEconomyService(ledger, configurations);
        checkpoint = mock(PlayerDataCheckpoint.class);
        nativeFile = root.resolve("player.dat");
        when(checkpoint.file(any(Player.class))).thenReturn(nativeFile);
        when(checkpoint.verify(eq(nativeFile), eq(SaleReceipt.IDENTIFIER), any(UUID.class)))
                .thenReturn(CompletableFuture.completedFuture(true));
        recovery = new SqlSaleCoordinator(economy, new SellService(economy, configurations), scheduler, checkpoint);
        pdc = new HashMap<>(); player = player(UUID.randomUUID());
    }
    Player player(UUID id) {
        var subject = mock(Player.class);
        when(subject.getUniqueId()).thenReturn(id);
        var container = mock(org.bukkit.persistence.PersistentDataContainer.class);
        when(subject.getPersistentDataContainer()).thenReturn(container);
        when(container.get(any(), eq(PersistentDataType.STRING))).thenAnswer(call -> pdc.get(call.getArgument(0)));
        return subject;
    }
    void drain() { while (!workers.isEmpty()) workers.remove().run(); }
    SqlEconomyLedger.SaleRecord sale(String state) {
        var sale = new SqlEconomyLedger.SaleRecord(UUID.randomUUID(), player.getUniqueId(), "Matrix", "items: []", BigDecimal.TEN, "PREPARED");
        ledger.prepareSale(sale);
        if (!state.equals("PREPARED")) ledger.saleState(sale.id(), "DEBIT_INTENT");
        if (state.equals("ITEMS_SAVED") || state.equals("COMPLETE")) ledger.saleState(sale.id(), "ITEMS_SAVED");
        if (state.equals("REVIEW") || state.equals("CANCELLED")) ledger.saleState(sale.id(), state);
        if (state.equals("COMPLETE")) assertTrue(ledger.completeSale(sale.id(), BigDecimal.ZERO, BigDecimal.valueOf(100)).successful());
        return sale;
    }
    @AfterEach void close() { ledger.close(); }

    @ParameterizedTest @ValueSource(strings = {"PREPARED", "REVIEW", "CANCELLED", "COMPLETE"})
    void ineligibleStatesStayUnchangedDespiteMatchingNativeReceipt(String state) {
        var sale = sale(state); pdc.put(RECEIPT_KEY, sale.id().toString());
        recovery.reconcile(player); drain(); recovery.reconcile(player); drain();
        assertEquals(state, ledger.findSale(sale.id()).orElseThrow().state());
        assertEquals(state.equals("COMPLETE"), ledger.hasAccounts());
        assertTrue(ledger.recoveryAudits(sale.id(), 10).isEmpty());
        verify(player, never()).getInventory(); verify(player, never()).saveData();
    }

    @ParameterizedTest @ValueSource(strings = {"missing", "malformed", "unknown"})
    void unprovenReceiptDoesNotFinalizeIntentOrReleaseDurableAdmission(String kind) {
        var sale = sale("DEBIT_INTENT");
        if (kind.equals("malformed")) pdc.put(RECEIPT_KEY, "not-a-uuid");
        if (kind.equals("unknown")) pdc.put(RECEIPT_KEY, UUID.randomUUID().toString());
        recovery.reconcile(player); drain(); recovery.reconcile(player); drain();
        assertEquals("DEBIT_INTENT", ledger.findSale(sale.id()).orElseThrow().state());
        assertFalse(ledger.hasAccounts());
        assertFalse(ledger.prepareSaleIfIdle(new SqlEconomyLedger.SaleRecord(UUID.randomUUID(), player.getUniqueId(),
                "Matrix", "items: []", BigDecimal.ONE, "PREPARED")));
        verify(player, never()).getInventory(); verify(player, never()).saveData();
    }

    @Test void unknownReceiptsReleaseAllSixtyFourProcessLocalSlots() {
        pdc.put(RECEIPT_KEY, UUID.randomUUID().toString());
        for (int round = 0; round < 3; round++) {
            for (int index = 0; index < 64; index++) recovery.reconcile(player(UUID.randomUUID()));
            assertEquals(64, workers.size(), "Earlier ignored receipts must not exhaust the server sale budget");
            drain();
        }
        assertFalse(ledger.hasAccounts());
    }

    @ParameterizedTest @ValueSource(strings = {"DEBIT_INTENT", "ITEMS_SAVED"})
    void failedDiskVerificationCannotRecoverEvenWhenLiveReceiptMatches(String state) {
        var sale = sale(state);
        pdc.put(RECEIPT_KEY, sale.id().toString());
        when(checkpoint.verify(nativeFile, SaleReceipt.IDENTIFIER, sale.id()))
                .thenReturn(CompletableFuture.failedFuture(new java.io.IOException("native file unreadable")));

        recovery.reconcile(player); drain(); recovery.reconcile(player); drain();
        assertEquals(state, ledger.findSale(sale.id()).orElseThrow().state());
        assertFalse(ledger.hasAccounts());
        verify(checkpoint, times(2)).verify(nativeFile, SaleReceipt.IDENTIFIER, sale.id());
        verify(player, never()).getInventory();
        verify(player, never()).saveData();
    }

    @Test void creditWriteFailureRetainsCheckpointAndFreshRetryCommitsOnce() throws Exception {
        var sale = sale("DEBIT_INTENT"); pdc.put(RECEIPT_KEY, sale.id().toString());
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + root.resolve("matrix.sqlite")); var sql = connection.createStatement()) {
            sql.execute("CREATE TRIGGER fail_recovery BEFORE INSERT ON edx_transactions BEGIN SELECT RAISE(ABORT,'test recovery failure'); END");
            recovery.reconcile(player); drain(); recovery.reconcile(player); drain();
            assertEquals("ITEMS_SAVED", ledger.findSale(sale.id()).orElseThrow().state()); assertFalse(ledger.hasAccounts());
            sql.execute("DROP TRIGGER fail_recovery");
        }
        recovery.reconcile(player); drain(); recovery.reconcile(player); drain();
        assertEquals("COMPLETE", ledger.findSale(sale.id()).orElseThrow().state());
        assertEquals(0, BigDecimal.TEN.compareTo(ledger.balance(new SqlEconomyLedger.Account(player.getUniqueId(), "Matrix"), BigDecimal.ZERO)));
        verify(player, never()).getInventory(); verify(player, never()).saveData();
    }
}
