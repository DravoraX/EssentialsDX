package com.dravorax.essentialsdx.menu;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.economy.EconomyService;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.math.BigDecimal;
import java.util.*;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.junit.jupiter.api.Test;

class BalanceTopMenuControllerTest {
    @Test void snapshotsSortDescendingWithDeterministicTiesAndSafeLimit() {
        var first = new EconomyService.BalanceEntry(new UUID(0, 1), "First", BigDecimal.TEN);
        var second = new EconomyService.BalanceEntry(new UUID(0, 2), "Second", BigDecimal.TEN);
        var small = new EconomyService.BalanceEntry(UUID.randomUUID(), "Small", BigDecimal.ONE);
        assertEquals(List.of(first, second), BalanceTopMenuController.snapshot(List.of(small, second, first), 2));
        assertEquals(100, BalanceTopMenuController.snapshot(Collections.nCopies(110, first), 1000).size());
    }
    @Test void asyncLoadingDoesNotReopenAClosedViewOrExposeDataAfterRevocationReloadOrShutdown() {
        for (int scenario = 0; scenario < 4; scenario++) try (var f = new Fixture()) {
            f.controller.open(f.player); assertEquals(1, f.work.size());
            f.work.removeFirst().run();
            switch (scenario) {
                case 0 -> when(f.view.getTopInventory()).thenReturn(mock(Inventory.class));
                case 1 -> when(f.player.hasPermission(anyString())).thenReturn(false);
                case 2 -> when(f.configs.revision()).thenReturn(2L);
                default -> f.controller.close();
            }
            f.drain(); assertEquals(1, f.created.size()); // only loading view, no late menu
        }
    }
    @Test void spacedPaginationReusesSnapshotAndCancelsAllTransferShortcuts() {
        try (var f = new Fixture()) {
            f.controller.open(f.player); f.controller.open(f.player); assertEquals(1, f.work.size());
            f.work.removeFirst().run(); f.drain();
            assertEquals(2, f.created.size()); var page = f.created.getLast();
            verify(page).setItem(eq(10), any()); verify(page).setItem(eq(34), any());
            for (ClickType type : ClickType.values()) if (type != ClickType.LEFT && type != ClickType.RIGHT) f.click(53, type);
            assertTrue(f.queued.isEmpty()); f.click(53, ClickType.LEFT); f.drain();
            assertEquals(3, f.created.size()); verify(f.economy, times(1)).top(10);
            var drag = mock(InventoryDragEvent.class); when(drag.getView()).thenReturn(f.view);
            f.controller.onDrag(drag); verify(drag).setCancelled(true);
        }
    }
    @Test void hiddenPlayersDoNotRevealOnlineStatusThroughProfileDecoration() {
        try (var f = new Fixture()) {
            f.configs.file(BalanceTopMenuController.FILE).set("player-heads", true);
            var hidden = mock(Player.class);
            f.bukkit.when(() -> Bukkit.getPlayer(any(UUID.class))).thenReturn(hidden);
            when(f.player.canSee(hidden)).thenReturn(false);
            f.controller.open(f.player); f.work.removeFirst().run(); f.drain();
            verify(f.scheduler, never()).runEntity(eq(hidden), any(), any());
            verify(hidden, never()).getPlayerProfile();
        }
    }

    @Test void concurrentOpeningsShareOneReadAndReloadInvalidatesTheSnapshot() {
        try (var f = new Fixture()) {
            for (int index = 0; index < 32; index++) {
                when(f.player.getUniqueId()).thenReturn(UUID.randomUUID());
                when(f.view.getTopInventory()).thenReturn(mock(Inventory.class));
                f.controller.open(f.player);
            }
            assertEquals(1, f.work.size());
            f.work.removeFirst().run();
            f.drain();
            verify(f.economy, times(1)).top(10);
            when(f.view.getTopInventory()).thenReturn(mock(Inventory.class));
            f.controller.open(f.player);
            f.drain();
            assertTrue(f.work.isEmpty());
            when(f.configs.revision()).thenReturn(2L);
            when(f.view.getTopInventory()).thenReturn(mock(Inventory.class));
            f.controller.open(f.player);
            assertEquals(1, f.work.size());
            f.work.removeFirst().run();
            f.drain();
            verify(f.economy, times(2)).top(10);
        }
    }
    private static class Fixture implements AutoCloseable {
        final ConfigurationManager configs = mock(ConfigurationManager.class);
        final EconomyService economy = mock(EconomyService.class);
        final PlatformScheduler scheduler = mock(PlatformScheduler.class);
        final MessageService messages = mock(MessageService.class);
        final Player player = mock(Player.class); final InventoryView view = mock(InventoryView.class);
        final List<Runnable> work = new ArrayList<>(), queued = new ArrayList<>();
        final List<Inventory> created = new ArrayList<>();
        final org.mockito.MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
        final org.mockito.MockedStatic<MenuItems> items = mockStatic(MenuItems.class);
        final BalanceTopMenuController controller;
        Fixture() {
            var config = new YamlConfiguration(); config.set("player-heads", false);
            when(configs.file(anyString())).thenReturn(config); when(configs.revision()).thenReturn(1L);
            when(player.isOnline()).thenReturn(true); when(player.hasPermission(anyString())).thenReturn(true);
            when(player.getUniqueId()).thenReturn(UUID.randomUUID()); when(player.getOpenInventory()).thenReturn(view);
            when(view.getTopInventory()).thenReturn(mock(Inventory.class));
            when(messages.menuLegacy(anyString(), anyMap())).thenAnswer(call -> call.getArgument(0));
            items.when(() -> MenuItems.configured(any(), anyString(), any(), anyString(), anyList(), any(), anyMap())).thenReturn(mock(ItemStack.class));
            bukkit.when(() -> Bukkit.createInventory(any(InventoryHolder.class), anyInt(), anyString())).thenAnswer(call -> {
                var inventory = mock(Inventory.class); when(inventory.getHolder()).thenReturn(call.getArgument(0));
                when(inventory.getSize()).thenReturn(call.getArgument(1)); created.add(inventory); return inventory;
            });
            doAnswer(call -> { when(view.getTopInventory()).thenReturn(call.getArgument(0)); return null; }).when(player).openInventory(any(Inventory.class));
            when(economy.requiresAsyncLeaderboard()).thenReturn(true); when(economy.providerName()).thenReturn("Fixture"); when(economy.format(any())).thenReturn("$10");
            when(economy.top(10)).thenReturn(java.util.stream.IntStream.range(0, 10).mapToObj(i -> new EconomyService.BalanceEntry(UUID.randomUUID(), "P" + i, BigDecimal.TEN)).toList());
            doAnswer(call -> { work.add(call.getArgument(0)); return null; }).when(scheduler).runAsync(any(), any());
            doAnswer(call -> { queued.add(call.getArgument(1)); return null; }).when(scheduler).runEntity(eq(player), any(), any());
            doAnswer(call -> { queued.add(call.getArgument(1)); return null; }).when(scheduler).runLaterEntity(eq(player), any(), any(), eq(1L));
            controller = new BalanceTopMenuController(configs, messages, scheduler, economy);
        }
        void click(int slot, ClickType type) {
            var event = mock(InventoryClickEvent.class); when(event.getView()).thenReturn(view); when(event.getWhoClicked()).thenReturn(player);
            when(event.getRawSlot()).thenReturn(slot); when(event.getClick()).thenReturn(type);
            controller.onClick(event); verify(event).setCancelled(true);
        }
        void drain() { while (!queued.isEmpty()) queued.removeFirst().run(); }
        public void close() { controller.close(); bukkit.close(); items.close(); }
    }
}
