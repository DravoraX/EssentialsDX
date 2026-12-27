package com.dravorax.essentialsdx.kits;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.economy.EconomyService;
import com.dravorax.essentialsdx.kits.storage.KitLedger;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.storage.PlayerDataCheckpoint;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Logger;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.*;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

class KitServiceTest {
    @Test void joinRemovesOnlyAnUnchangedTerminalKitReceipt() throws Exception {
        var h = new Harness("0");
        UUID another = UUID.randomUUID();
        var finished = new org.bukkit.NamespacedKey("essentialsdx", h.deliveryKey);
        var changed = new org.bukkit.NamespacedKey("essentialsdx", "kit_xp_receipt_" + another);
        var review = new org.bukkit.NamespacedKey("essentialsdx", h.xpKey);
        var outside = new org.bukkit.NamespacedKey("otherplugin", h.deliveryKey);
        var malformed = new org.bukkit.NamespacedKey("essentialsdx", "kit_delivery_receipt_broken");
        var data = mock(org.bukkit.persistence.PersistentDataContainer.class);
        var type = org.bukkit.persistence.PersistentDataType.STRING;
        when(h.player.getPersistentDataContainer()).thenReturn(data);
        when(data.getKeys()).thenReturn(Set.of(finished, changed, review, outside, malformed));
        when(data.has(finished, type)).thenReturn(true);
        when(data.get(finished, type)).thenReturn(h.reference);
        when(data.has(changed, type)).thenReturn(true);
        when(data.get(changed, type)).thenReturn("replacement marker");
        var delivery = new KitLedger.NativeReceipt(h.receipt, KitLedger.Kind.DELIVERY);
        var upgrade = new KitLedger.NativeReceipt(another, KitLedger.Kind.UPGRADE);
        var unsettled = new KitLedger.NativeReceipt(h.receipt, KitLedger.Kind.UPGRADE);
        when(h.ledger.terminalNativeReceipts(eq(h.player.getUniqueId()), anyList()))
                .thenAnswer(call -> {
                    assertEquals(Set.of(delivery, upgrade, unsettled), Set.copyOf(call.getArgument(1)));
                    return Set.of(delivery, upgrade);
                });
        var event = mock(org.bukkit.event.player.PlayerJoinEvent.class);
        when(event.getPlayer()).thenReturn(h.player);

        h.service.onJoin(event);
        verify(data, never()).remove(any());
        h.next(); // The ledger lookup is detached from Bukkit.
        verify(data, never()).remove(any());
        h.drain();

        verify(data).remove(finished);
        verify(data, never()).remove(changed);
        verify(data, never()).remove(review);
        verify(data, never()).remove(outside);
        verify(data, never()).remove(malformed);
        verify(h.player, never()).saveData();
    }

    @Test void permissionRevokedAfterReservationPreventsPaymentAndRestoresReservation() throws Exception {
        var h=new Harness("10");h.service.grant(h.player,"starter",false,1,1);
        h.next();h.next();h.next();when(h.player.hasPermission("essentialsdx.kits.starter")).thenReturn(false);
        when(h.catalog.allowed(h.player,h.kit)).thenReturn(false);h.drain();
        verify(h.ledger).cancelPrepared(h.reference);verify(h.economy,never()).withdraw(any(),any());verify(h.ledger,never()).commitPrepared(anyString());
    }
    @Test void shutdownBeforeQueuedGrantPreventsNativeOrCurrencyMutation() throws Exception {
        var h=new Harness("10");h.service.grant(h.player,"starter",false,1,1);h.service.stop();h.drain();
        verify(h.economy,never()).withdraw(any(),any());verify(h.ledger,never()).prepareGrant(any(),anyString(),anyLong(),anyLong(),anyList(),anyInt(),anyList());
    }
    @Test void uncertainProviderResponseIsReviewedAndNeverAutomaticallyRefundedOrDelivered() throws Exception {
        var h=new Harness("10");when(h.economy.withdraw(h.player,BigDecimal.TEN)).thenThrow(new IllegalStateException("provider uncertain"));
        h.service.grant(h.player,"starter",false,1,1);h.drain();
        verify(h.ledger).markReview(eq(h.reference),anyString());verify(h.ledger,never()).cancelPrepared(anyString());
        verify(h.economy,never()).deposit(any(),any());verify(h.ledger,never()).commitPrepared(anyString());
    }
    @Test void providerRoundingAndStaleMenuRevisionAreRejectedBeforeReservation() throws Exception {
        var h=new Harness("0.005");h.service.grant(h.player,"starter",false,1,1);h.drain();
        verify(h.ledger,never()).prepareGrant(any(),anyString(),anyLong(),anyLong(),anyList(),anyInt(),anyList());
        when(h.configs.revision()).thenReturn(2L);h.service.grant(h.player,"starter",false,1,1);h.drain();
        verify(h.economy,never()).withdraw(any(),any());
    }
    @Test void simultaneousClicksDoNotCreateTwoReservations() throws Exception {
        var h=new Harness("10");when(h.economy.withdraw(any(),any())).thenReturn(EconomyService.Transaction.failure(BigDecimal.TEN,BigDecimal.ZERO,"insufficient"));
        h.service.grant(h.player,"starter",false,1,1);h.service.grant(h.player,"starter",false,1,1);h.drain();
        verify(h.ledger,times(1)).prepareGrant(any(),anyString(),anyLong(),anyLong(),anyList(),anyInt(),anyList());verify(h.ledger).cancelPrepared(h.reference);
    }
    @Test void revokedClaimPermissionRequeuesExactReservedItemsWithoutTouchingInventory() throws Exception {
        var h=new Harness("0");when(h.ledger.reserveDelivery(any(),eq(41))).thenReturn(Optional.of(new KitLedger.Delivery(h.reference,List.of(new KitLedger.Payload(0,new byte[]{1})))));
        h.service.claim(h.player);h.next();when(h.player.hasPermission("essentialsdx.kits.claim")).thenReturn(false);h.drain();
        verify(h.ledger).cancelDelivery(h.reference);verify(h.player,never()).getInventory();verify(h.player,never()).saveData();
    }
    @Test void failedNativeCheckpointIsHeldForReviewWithoutAutomaticReplay() throws Exception {
        var h = new Harness("0");
        try (var nativeItems = h.reserveInventoryDelivery()) {
            doThrow(new IllegalStateException("disk failure"))
                    .when(h.checkpoint).markAndSave(h.player, h.deliveryKey, h.receipt);
            h.service.claim(h.player);
            h.drain();
        }
        verify(h.ledger).markReview(eq(h.reference), anyString());
        verify(h.ledger, never()).finishDelivery(anyString(), anyList());
        verify(h.ledger, never()).cancelDelivery(anyString());
    }

    @Test void nativeDeliveryFinalizesOnlyAfterExactPersistedReceipt() throws Exception {
        var h = new Harness("0");
        try (var nativeItems = h.reserveInventoryDelivery()) {
            h.service.claim(h.player);
            h.drain();
            verify(h.checkpoint).markAndSave(h.player, h.deliveryKey, h.receipt);
            verify(h.checkpoint).verify(h.playerFile, h.deliveryKey, h.receipt);
            verify(h.ledger, never()).finishDelivery(anyString(), anyList());
            when(h.player.isOnline()).thenReturn(false);
            h.proof.complete(true);
            h.drain();
            var completion = inOrder(h.ledger, h.checkpoint);
            completion.verify(h.ledger).finishDelivery(h.reference, List.of());
            completion.verify(h.checkpoint).clearLater(h.player, h.deliveryKey, h.receipt);
            verify(h.ledger, never()).markReview(anyString(), anyString());
        }
    }

    @Test void normalNativeSaveReturnWithoutReceiptHoldsTheDelivery() throws Exception {
        var h = new Harness("0");
        try (var nativeItems = h.reserveInventoryDelivery()) {
            h.service.claim(h.player);
            h.drain();
            h.proof.complete(false);
            h.drain();
            verify(h.ledger).markReview(eq(h.reference), contains(h.deliveryKey));
            verify(h.ledger, never()).finishDelivery(anyString(), anyList());
            verify(h.ledger, never()).cancelDelivery(anyString());
            verify(h.checkpoint, never()).clearLater(any(), anyString(), any());
        }
    }

    @Test void failedMarkerCleanupDoesNotChangeAConfirmedDelivery() throws Exception {
        var h = new Harness("0");
        try (var nativeItems = h.reserveInventoryDelivery()) {
            doThrow(new IllegalStateException("scheduler unavailable"))
                    .when(h.checkpoint).clearLater(h.player, h.deliveryKey, h.receipt);
            h.service.claim(h.player);
            h.drain();
            h.proof.complete(true);
            h.drain();
            verify(h.ledger).finishDelivery(h.reference, List.of());
            verify(h.ledger, never()).markReview(anyString(), anyString());
        }
    }

    @Test void xpUpgradeWaitsForReceiptAndPreventsAnotherChargeWhileChecking() throws Exception {
        var h = new Harness("0", 3);
        h.service.grant(h.player, "starter", true, 1, 1);
        h.drain();
        h.service.grant(h.player, "starter", true, 1, 1);
        h.drain();

        var order = inOrder(h.player, h.checkpoint);
        order.verify(h.checkpoint).file(h.player);
        order.verify(h.player).giveExpLevels(-3);
        order.verify(h.checkpoint).markAndSave(h.player, h.xpKey, h.receipt);
        order.verify(h.checkpoint).verify(h.playerFile, h.xpKey, h.receipt);
        verify(h.ledger, never()).commitUpgrade(anyString());

        h.proof.complete(true);
        h.drain();
        var completion = inOrder(h.ledger, h.checkpoint);
        completion.verify(h.ledger).commitUpgrade(h.reference);
        completion.verify(h.checkpoint).clearLater(h.player, h.xpKey, h.receipt);
        verify(h.player).giveExpLevels(-3);
        verify(h.ledger, never()).cancelUpgrade(anyString());
    }

    @Test void xpVerificationFailureHoldsTheChargeWithoutRefundingOrUpgrading() throws Exception {
        var h = new Harness("0", 3);
        h.service.grant(h.player, "starter", true, 1, 1);
        h.drain();
        h.proof.completeExceptionally(new IllegalStateException("unreadable player data"));
        h.drain();

        verify(h.player).giveExpLevels(-3);
        verify(h.player, never()).giveExpLevels(3);
        verify(h.ledger).markReview(eq(h.reference), contains(h.xpKey));
        verify(h.ledger, never()).commitUpgrade(anyString());
        verify(h.ledger, never()).cancelUpgrade(anyString());
        verify(h.checkpoint, never()).clearLater(any(), anyString(), any());
    }

    @Test void missingPlayerDataPathCancelsBeforeNativeXpMutation() throws Exception {
        var h = new Harness("0", 3);
        when(h.checkpoint.file(h.player)).thenThrow(new IllegalStateException("unavailable"));
        h.service.grant(h.player, "starter", true, 1, 1);
        h.drain();

        verify(h.ledger).cancelUpgrade(h.reference);
        verify(h.player, never()).giveExpLevels(anyInt());
        verify(h.checkpoint, never()).markAndSave(any(), anyString(), any());
        verify(h.ledger, never()).markReview(anyString(), anyString());
    }

    @Test void shutdownWhileCheckingXpDoesNotCommitOrCancelTheUnsettledCharge() throws Exception {
        var h = new Harness("0", 3);
        h.service.grant(h.player, "starter", true, 1, 1);
        h.drain();
        h.service.stop();
        h.proof.complete(true);
        h.drain();

        verify(h.player).giveExpLevels(-3);
        verify(h.ledger, never()).commitUpgrade(anyString());
        verify(h.ledger, never()).cancelUpgrade(anyString());
        verify(h.checkpoint, never()).clearLater(any(), anyString(), any());
    }
    @Test void snapshotInspectionFailureReleasesPerPlayerGate() throws Exception {
        var h=new Harness("0");when(h.player.getOpenInventory()).thenThrow(new IllegalStateException("inventory not available"));
        h.service.snapshot(h.player,state->fail());h.drain();
        var view=mock(InventoryView.class);var inventory=mock(Inventory.class);when(view.getTopInventory()).thenReturn(inventory);
        doReturn(view).when(h.player).getOpenInventory();var count=new java.util.concurrent.atomic.AtomicInteger();
        h.service.snapshot(h.player,state->count.incrementAndGet());h.drain();assertEquals(1,count.get());
    }
    private static class Harness {
        final KitLedger ledger=mock(KitLedger.class);final KitCatalog catalog=mock(KitCatalog.class);
        final ConfigurationManager configs=mock(ConfigurationManager.class);final PlatformScheduler scheduler=mock(PlatformScheduler.class);
        final EconomyService economy=mock(EconomyService.class);final MessageService messages=mock(MessageService.class);
        final Player player=mock(Player.class);final UUID receipt=UUID.randomUUID();final String reference=receipt.toString();
        final String xpKey = "kit_xp_receipt_" + receipt;
        final String deliveryKey = "kit_delivery_receipt_" + receipt;
        final ArrayDeque<Runnable> tasks=new ArrayDeque<>();
        final PlayerDataCheckpoint checkpoint = mock(PlayerDataCheckpoint.class);
        final Path playerFile = Path.of("playerdata", "player.dat");
        final CompletableFuture<Boolean> proof = new CompletableFuture<>();
        final KitService service;final KitCatalog.Kit kit;
        Harness(String price)throws Exception {
            this(price, 0);
        }
        Harness(String price, int xp)throws Exception {
            var first = new KitCatalog.Tier(1,BigDecimal.ZERO,0,Map.of(0,"material:STONE"));
            var tiers = xp == 0 ? Map.of(1, first) : Map.of(1, first,
                    2, new KitCatalog.Tier(2, BigDecimal.ZERO, xp, Map.of(0, "material:STONE")));
            kit=new KitCatalog.Kit("starter","Starter","CHEST",true,"essentialsdx.kits.starter",10,new BigDecimal(price),tiers,1);
            var config=new YamlConfiguration();config.set("enabled",true);config.set("decimal-places",2);config.set("overflow.auto-equip",true);config.set("overflow.max-stacks",216);
            when(configs.file(anyString())).thenReturn(config);when(configs.revision()).thenReturn(1L);
            when(player.getUniqueId()).thenReturn(UUID.randomUUID());when(player.isOnline()).thenReturn(true);when(player.hasPermission(anyString())).thenReturn(true);when(player.getLevel()).thenReturn(20);
            when(catalog.find("starter")).thenReturn(Optional.of(kit));when(catalog.allowed(player,kit)).thenReturn(true);when(catalog.commandEnabled(anyString())).thenReturn(true);
            when(ledger.snapshot(any())).thenReturn(new KitLedger.PlayerSnapshot(Map.of(),Map.of(),0,0));
            when(ledger.prepareGrant(any(),anyString(),anyLong(),anyLong(),anyList(),anyInt(),anyList())).thenReturn(reference);when(economy.providerName()).thenReturn("test");
            when(ledger.prepareUpgrade(any(), eq("starter"), eq(1), eq(2), anyLong())).thenReturn(reference);
            when(checkpoint.file(player)).thenReturn(playerFile);
            when(checkpoint.verify(eq(playerFile), anyString(), eq(receipt))).thenReturn(proof);
            doAnswer(call->{tasks.add(call.getArgument(0));return null;}).when(scheduler).runAsync(any(),any());
            doAnswer(call->{tasks.add(call.getArgument(1));return null;}).when(scheduler).runEntity(eq(player),any(),any());
            service=spy(new KitService(ledger,catalog,configs,scheduler,economy,messages,Logger.getAnonymousLogger(),checkpoint));
            doReturn(List.of()).when(service).items(any(),any(),anyInt());
        }
        MockedStatic<KitItems> reserveInventoryDelivery() throws Exception {
            var inventory = mock(PlayerInventory.class);
            when(player.getInventory()).thenReturn(inventory);
            when(inventory.getContents()).thenReturn(new ItemStack[41]);
            var payload = new KitLedger.Payload(0, new byte[]{1});
            when(ledger.reserveDelivery(any(), eq(41))).thenReturn(
                    Optional.of(new KitLedger.Delivery(reference, List.of(payload))));
            ItemStack item = KitItemsTest.stack(KitItemsTest.type("STONE"), 1, 64);
            var after = new ItemStack[41];
            after[0] = item;
            var plan = new KitItems.Plan(after, List.of(), 1);
            var nativeItems = mockStatic(KitItems.class, CALLS_REAL_METHODS);
            nativeItems.when(() -> KitItems.decode(anyString())).thenReturn(item);
            nativeItems.when(() -> KitItems.plan(any(), anyList(), eq(true))).thenReturn(plan);
            return nativeItems;
        }
        void next(){assertFalse(tasks.isEmpty());tasks.removeFirst().run();}
        void drain(){int count=0;while(!tasks.isEmpty()){assertTrue(count++<40,"unbounded callbacks");next();}}
    }
}
