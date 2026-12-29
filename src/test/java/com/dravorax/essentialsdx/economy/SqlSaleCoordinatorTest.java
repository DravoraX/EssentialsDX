package com.dravorax.essentialsdx.economy;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.storage.PlayerDataCheckpoint;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

class SqlSaleCoordinatorTest {
    private static final NamespacedKey RECEIPT_KEY = new NamespacedKey("essentialsdx", SaleReceipt.IDENTIFIER);
    @TempDir Path root;
    SqlEconomyLedger ledger;
    SellService selling;
    PlayerDataCheckpoint checkpoint;
    Path nativeFile;
    Map<NamespacedKey, String> receipts;
    Player player;
    ItemStack diamonds;
    AtomicInteger count;
    Deque<Runnable> workers = new ArrayDeque<>(), entities = new ArrayDeque<>();
    List<SellService.Sale> results = new ArrayList<>();
    YamlConfiguration config, prices;
    boolean rejectWorkers;
    @BeforeEach void setup() {
        ledger = new SqlEconomyLedger("jdbc:sqlite:" + root.resolve("sales.sqlite"), "", "", 1);
        var configs = mock(ConfigurationManager.class);
        config = new YamlConfiguration();
        config.set("selling.enabled", true); config.set("selling.price-source", "ESSENTIALSDX");
        config.set("starting-balance", "0"); config.set("maximum-balance", "1000000000000"); config.set("decimal-places", 2);
        prices = new YamlConfiguration(); prices.set("enabled", true); prices.set("prices.DIAMOND", "10.00");
        when(configs.file("modules/economy/config.yml")).thenReturn(config);
        final var worth = new YamlConfiguration();
        when(configs.sellPricing()).thenAnswer(call -> SellPricing.load(config, prices, worth));
        var scheduler = mock(PlatformScheduler.class);
        doAnswer(call -> { workers.add(call.getArgument(0)); return null; }).when(scheduler).runAsync(any());
        doAnswer(call -> {
            if (rejectWorkers) call.<Runnable>getArgument(1).run();
            else workers.add(call.getArgument(0));
            return null;
        }).when(scheduler).runAsync(any(), any());
        doAnswer(call -> {
            Player subject = call.getArgument(0);
            Runnable task = call.getArgument(1), retired = call.getArgument(2);
            entities.add(() -> { if (subject.isOnline()) task.run(); else retired.run(); });
            return null;
        }).when(scheduler).runEntity(any(), any(), any());
        player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID()); when(player.getName()).thenReturn("SaleTest");
        when(player.isOnline()).thenReturn(true); when(player.hasPermission("essentialsdx.command.sell")).thenReturn(true);
        var pdc = mock(org.bukkit.persistence.PersistentDataContainer.class);
        receipts = new HashMap<>();
        when(player.getPersistentDataContainer()).thenReturn(pdc);
        when(pdc.get(any(), eq(PersistentDataType.STRING))).thenAnswer(call -> receipts.get(call.getArgument(0)));
        nativeFile = root.resolve("player.dat");
        checkpoint = mock(PlayerDataCheckpoint.class);
        when(checkpoint.file(player)).thenReturn(nativeFile);
        when(checkpoint.verify(eq(nativeFile), eq(SaleReceipt.IDENTIFIER), any(UUID.class)))
                .thenReturn(CompletableFuture.completedFuture(true));
        doAnswer(call -> {
            receipts.put(RECEIPT_KEY, call.<UUID>getArgument(2).toString());
            player.saveData();
            return null;
        }).when(checkpoint).markAndSave(eq(player), eq(SaleReceipt.IDENTIFIER), any(UUID.class));
        count = new AtomicInteger(4); diamonds = mock(ItemStack.class);
        when(diamonds.getType()).thenReturn(Material.DIAMOND); when(diamonds.getAmount()).thenAnswer(call -> count.get());
        when(diamonds.clone()).thenReturn(diamonds);
        when(diamonds.serialize()).thenReturn(Map.of("type", "DIAMOND", "amount", 4));
        doAnswer(call -> { count.set(call.getArgument(0)); return null; }).when(diamonds).setAmount(anyInt());
        selling = new SellService(new SqlEconomyService(ledger, configs), configs);
        selling.enableSqlSales(scheduler, checkpoint);
    }
    @AfterEach void close() { ledger.close(); }
    void begin() { selling.sellAsync(player, () -> List.of(diamonds), "essentialsdx.command.sell", () -> true, () -> {}, results::add); }
    void rejoin() {
        var event = mock(PlayerJoinEvent.class);
        when(event.getPlayer()).thenReturn(player);
        selling.onJoin(event);
    }
    void drain() {
        int steps = 0;
        while (!workers.isEmpty() || !entities.isEmpty()) {
            if (++steps > 30) fail("Unexpected scheduling loop");
            if (!workers.isEmpty()) workers.remove().run();
            else entities.remove().run();
        }
    }

    @Test void nativeReceiptRecoversDebitIntentExactlyOnceWithoutRemovingItemsAgain() {
        UUID id = UUID.randomUUID();
        ledger.prepareSale(new SqlEconomyLedger.SaleRecord(id, player.getUniqueId(), "SaleTest", "items: []", BigDecimal.TEN, "PREPARED"));
        ledger.saleState(id, "DEBIT_INTENT"); receipts.put(RECEIPT_KEY, id.toString());
        rejoin(); drain(); rejoin(); drain();
        assertEquals("COMPLETE", ledger.findSale(id).orElseThrow().state());
        assertEquals(0, BigDecimal.TEN.compareTo(ledger.balance(new SqlEconomyLedger.Account(player.getUniqueId(), "SaleTest"), BigDecimal.ZERO)));
        assertEquals(4, count.get(), "Recovery never repeats inventory debit"); verify(player, never()).saveData();
    }

    @Test void anotherPlayersNativeReceiptCannotCreditTheJoiningAccountOrRecordedAccount() {
        UUID id = UUID.randomUUID(), other = UUID.randomUUID();
        ledger.prepareSale(new SqlEconomyLedger.SaleRecord(id, other, "Other", "items: []", BigDecimal.TEN, "PREPARED"));
        ledger.saleState(id, "DEBIT_INTENT"); receipts.put(RECEIPT_KEY, id.toString());
        rejoin(); drain();
        assertFalse(ledger.hasAccounts()); assertEquals("DEBIT_INTENT", ledger.findSale(id).orElseThrow().state());
    }

    @Test void unprovenOldIntentBlocksNewSalesInsteadOfOverwritingItsReceipt() {
        UUID id = UUID.randomUUID();
        ledger.prepareSale(new SqlEconomyLedger.SaleRecord(id, player.getUniqueId(), "SaleTest", "items: []", BigDecimal.TEN, "PREPARED"));
        ledger.saleState(id, "DEBIT_INTENT"); begin(); drain();
        assertEquals(4, count.get()); assertFalse(ledger.hasAccounts());
        assertTrue(results.getFirst().error().contains("earlier sale"));
    }
    @Test void rapidClicksOnlyCreateOneSuccessfulSale() {
        begin(); begin(); drain();
        assertEquals(1, results.stream().filter(SellService.Sale::successful).count());
        assertEquals(0, count.get());
        assertEquals(0, ledger.balance(new SqlEconomyLedger.Account(player.getUniqueId(), player.getName()), BigDecimal.ZERO)
                .compareTo(BigDecimal.valueOf(40)));
        assertTrue(ledger.pendingSales().isEmpty());
        verify(player).saveData();
    }
    @Test void disconnectBeforeDebitKeepsItemsAndCreatesNoCredit() {
        begin(); workers.remove().run();
        when(player.isOnline()).thenReturn(false); drain();
        assertEquals(4, count.get());
        verify(player, never()).saveData();
        assertTrue(ledger.pendingSales().isEmpty());
        assertFalse(ledger.hasAccounts());
    }
    @Test void disconnectAfterInventorySaveStillCompletesExactlyOneDurableCredit() {
        begin(); workers.remove().run(); entities.remove().run();
        verify(player).saveData();
        when(player.isOnline()).thenReturn(false);
        drain();
        assertEquals(0, count.get());
        assertEquals(0, ledger.balance(new SqlEconomyLedger.Account(player.getUniqueId(), "SaleTest"), BigDecimal.ZERO)
                .compareTo(BigDecimal.valueOf(40)));
        assertTrue(ledger.pendingSales().isEmpty());
        assertTrue(results.isEmpty(), "Disconnected player must not receive a success callback");
        verify(player, times(1)).getName(); // Captured at admission, not read on the SQL worker.
    }
    @Test void permissionRevokedAfterIntentPreventsInventoryMutation() {
        begin(); workers.remove().run();
        when(player.hasPermission("essentialsdx.command.sell")).thenReturn(false); drain();
        assertEquals(4, count.get());
        assertFalse(ledger.hasAccounts());
        assertTrue(results.stream().noneMatch(SellService.Sale::successful));
    }
    @Test void failedNativeCheckpointIsNeverAutomaticallyCredited() {
        doThrow(new IllegalStateException("simulated save failure")).when(player).saveData();
        begin(); drain();
        assertFalse(ledger.hasAccounts());
        assertEquals("DEBIT_INTENT", ledger.pendingSales().getFirst().state());
        assertTrue(results.getFirst().error().contains("review"));
    }

    @Test void creditWaitsForTheExactAsynchronousCheckpoint() {
        var saved = new CompletableFuture<Boolean>();
        when(checkpoint.verify(eq(nativeFile), eq(SaleReceipt.IDENTIFIER), any(UUID.class))).thenReturn(saved);

        begin(); drain();
        var pending = ledger.pendingSales().getFirst();
        assertEquals("DEBIT_INTENT", pending.state());
        assertFalse(ledger.hasAccounts());
        assertTrue(results.isEmpty());
        assertEquals(0, count.get());
        verify(player).saveData();
        verify(checkpoint).verify(nativeFile, SaleReceipt.IDENTIFIER, pending.id());

        saved.complete(true);
        drain();
        assertEquals("COMPLETE", ledger.findSale(pending.id()).orElseThrow().state());
        assertTrue(results.getFirst().successful());
        assertEquals(0, BigDecimal.valueOf(40).compareTo(ledger.lookupBalance(player.getUniqueId(), BigDecimal.ZERO)));
    }

    @Test void reconnectDuringOutstandingCheckpointRecoversOnceAfterOldOperationFinishes() {
        var originalCheck = new CompletableFuture<Boolean>();
        when(checkpoint.verify(eq(nativeFile), eq(SaleReceipt.IDENTIFIER), any(UUID.class)))
                .thenReturn(originalCheck, CompletableFuture.completedFuture(true));
        begin(); drain();
        UUID id = ledger.pendingSales().getFirst().id();
        var reconnected = mock(Player.class);
        UUID playerId = player.getUniqueId();
        var data = player.getPersistentDataContainer();
        when(reconnected.getUniqueId()).thenReturn(playerId);
        when(reconnected.isOnline()).thenReturn(true);
        when(reconnected.getPersistentDataContainer()).thenReturn(data);
        when(checkpoint.file(reconnected)).thenReturn(nativeFile);
        when(player.isOnline()).thenReturn(false);
        var join = mock(PlayerJoinEvent.class);
        when(join.getPlayer()).thenReturn(reconnected);

        selling.onJoin(join);
        drain();
        assertFalse(ledger.hasAccounts());
        originalCheck.complete(false);
        drain();

        assertEquals("COMPLETE", ledger.findSale(id).orElseThrow().state());
        assertEquals(0, BigDecimal.valueOf(40).compareTo(ledger.lookupBalance(playerId, BigDecimal.ZERO)));
        verify(checkpoint, times(2)).verify(nativeFile, SaleReceipt.IDENTIFIER, id);
        verify(diamonds, times(1)).setAmount(0);
        verify(reconnected, never()).saveData();
    }

    @Test void aNormalSaveReturnAndLiveMarkerDoNotProveTheInventoryWasSaved() {
        when(checkpoint.verify(eq(nativeFile), eq(SaleReceipt.IDENTIFIER), any(UUID.class)))
                .thenReturn(CompletableFuture.completedFuture(false));
        begin(); drain();
        var pending = ledger.pendingSales().getFirst();
        assertEquals("DEBIT_INTENT", pending.state());
        assertEquals(Optional.of(pending.id()), SaleReceipt.read(player));
        verify(player).saveData();
        assertFalse(ledger.hasAccounts());
        assertTrue(results.getFirst().error().contains(pending.id().toString()));

        rejoin(); drain();
        assertEquals("DEBIT_INTENT", ledger.findSale(pending.id()).orElseThrow().state());
        assertFalse(ledger.hasAccounts());
        assertEquals(0, count.get());

        when(checkpoint.verify(nativeFile, SaleReceipt.IDENTIFIER, pending.id()))
                .thenReturn(CompletableFuture.completedFuture(true));
        rejoin(); drain(); rejoin(); drain();
        assertEquals("COMPLETE", ledger.findSale(pending.id()).orElseThrow().state());
        assertEquals(0, BigDecimal.valueOf(40).compareTo(ledger.lookupBalance(player.getUniqueId(), BigDecimal.ZERO)));
        verify(player, times(1)).saveData();
        verify(diamonds, times(1)).setAmount(0);
    }

    @Test void unavailablePlayerDataPathCancelsBeforeTakingItems() {
        when(checkpoint.file(player)).thenThrow(new IllegalStateException("native path unavailable"));
        begin(); drain();
        assertEquals(4, count.get());
        assertFalse(ledger.hasAccounts());
        assertTrue(ledger.pendingSales().isEmpty());
        assertTrue(results.getFirst().error().contains("Nothing was sold"));
        verify(player, never()).saveData();
        verify(checkpoint, never()).verify(any(), anyString(), any());
    }

    @Test void captureFailureReleasesBusyGateWithoutMutation() {
        selling.sellAsync(player, () -> { throw new IllegalStateException("inventory unavailable"); },
                "essentialsdx.command.sell", () -> true, () -> {}, results::add);
        begin(); drain();
        assertEquals(1, results.stream().filter(SellService.Sale::successful).count());
    }

    @Test void priceChangeBeforeDebitCancelsWithoutCredit() {
        begin(); workers.remove().run(); prices.set("prices.DIAMOND", "1.00"); drain();
        assertEquals(4, count.get());
        assertFalse(ledger.hasAccounts());
        assertTrue(ledger.pendingSales().isEmpty());
    }

    @Test void invalidationDuringFinalPriceReadCancelsDurableIntentBeforeRemovingItems() {
        var menu = new java.util.concurrent.atomic.AtomicBoolean(true);
        selling.sellAsync(player, () -> List.of(diamonds), "essentialsdx.command.sell",
                menu::get, () -> fail("Invalidated menu must not perform a native checkpoint"), results::add);
        workers.remove().run();
        assertEquals("DEBIT_INTENT", ledger.pendingSales().getFirst().state());

        var reads = new AtomicInteger();
        when(diamonds.getAmount()).thenAnswer(call -> {
            // The initial filter precedes the final quote. Invalidate during
            // the quote while leaving its price identical to the captured one.
            if (reads.incrementAndGet() == 2) menu.set(false);
            return count.get();
        });
        drain();
        assertFalse(menu.get());
        assertEquals(4, count.get());
        assertFalse(results.getFirst().successful());
        assertFalse(ledger.hasAccounts());
        assertTrue(ledger.pendingSales().isEmpty());
        verify(player, never()).saveData();
    }

    @Test void rejectedCreditRetainsRecoverableItemsWithoutUnsafeInventoryRefundOrDrop() {
        config.set("maximum-balance", "1");
        begin(); drain();
        assertEquals("REVIEW", ledger.pendingSales().getFirst().state());
        final var record = ledger.findSale(ledger.pendingSales().getFirst().id()).orElseThrow();
        assertTrue(record.items().contains("DIAMOND"));
        verify(player, never()).getInventory();
        verify(player, never()).getWorld();
        assertFalse(results.getFirst().successful());
    }

    @Test void completedSaleCannotRegressToAnUncertainState() {
        UUID id = UUID.randomUUID();
        ledger.prepareSale(new SqlEconomyLedger.SaleRecord(id, player.getUniqueId(), "Test", "items: []", BigDecimal.ONE, "PREPARED"));
        ledger.saleState(id, "DEBIT_INTENT"); ledger.saleState(id, "ITEMS_SAVED");
        ledger.completeSale(id, BigDecimal.ZERO, BigDecimal.TEN);
        ledger.completeSale(id, BigDecimal.ZERO, BigDecimal.TEN);
        assertThrows(IllegalStateException.class, () -> ledger.saleState(id, "REVIEW"));
        assertEquals("COMPLETE", ledger.findSale(id).orElseThrow().state());
    }

    @Test void rejectedInitialWorkerKeepsItemsAndReleasesBusyGate() {
        rejectWorkers = true;
        begin(); drain();
        assertEquals(4, count.get());
        assertFalse(ledger.hasAccounts());
        assertTrue(ledger.pendingSales().isEmpty());
        assertTrue(results.getFirst().error().contains("did not start"));
        rejectWorkers = false;
        begin(); drain();
        assertEquals(1, results.stream().filter(SellService.Sale::successful).count());
    }

    @Test void shutdownAfterDebitKeepsDurableRecoveryRecordAndNeverCreditsAutomatically() {
        begin(); workers.remove().run();
        rejectWorkers = true;
        drain();
        assertEquals(0, count.get());
        assertFalse(ledger.hasAccounts());
        assertEquals("DEBIT_INTENT", ledger.pendingSales().getFirst().state());
        assertTrue(ledger.findSale(ledger.pendingSales().getFirst().id()).orElseThrow().items().contains("DIAMOND"));
        assertTrue(results.getFirst().error().contains("review"));
        verify(player).saveData();
        begin(); drain();
        assertTrue(results.stream().noneMatch(result -> result.error().contains("already being processed")));
    }

    @Test void rejectedCancellationKeepsUntouchedIntentForReviewAndReleasesBusyGate() {
        begin(); workers.remove().run();
        rejectWorkers = true;
        when(player.hasPermission("essentialsdx.command.sell")).thenReturn(false);
        drain();
        assertEquals(4, count.get());
        assertFalse(ledger.hasAccounts());
        assertEquals("DEBIT_INTENT", ledger.pendingSales().getFirst().state());
        verify(player, never()).saveData();
        when(player.hasPermission("essentialsdx.command.sell")).thenReturn(true);
        rejectWorkers = false;
        begin(); drain();
        assertEquals(0, results.stream().filter(SellService.Sale::successful).count());
        assertEquals(4, count.get(), "Uncleared old intent blocks a new native receipt");
        assertTrue(results.getLast().error().contains("earlier sale"));
    }
}
