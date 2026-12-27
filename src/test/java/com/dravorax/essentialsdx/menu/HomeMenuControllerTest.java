package com.dravorax.essentialsdx.menu;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.dravorax.essentialsdx.api.service.TeleportService;
import com.dravorax.essentialsdx.api.model.StoredLocation;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.home.DefaultHomeService;
import com.dravorax.essentialsdx.home.HomeIcons;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.region.RegionProviderRegistry;
import com.dravorax.essentialsdx.storage.LocationRepository;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.junit.jupiter.api.Test;

@SuppressWarnings("try")
class HomeMenuControllerTest {
    @Test void expectedStoragePauseShowsAReasonAndAllowsALaterReviewedRetry() {
        var h = new Harness(); var calls = new AtomicInteger();
        h.session.actions.put(15, player -> {
            if (calls.incrementAndGet() == 1) throw new com.dravorax.essentialsdx.storage.StorageUnavailableException("Saving; retry.");
        });
        h.click(15, ClickType.LEFT); h.queued.removeFirst().run();
        verify(h.messages).sendRaw(h.player, "<orange><problem></orange>", Map.of("problem", "Saving; retry."));
        assertFalse(h.session.pending); h.click(15, ClickType.LEFT); h.queued.removeFirst().run();
        assertEquals(2, calls.get());
    }
    @Test void rapidClicksQueueOnlyOncePerDispatch() {
        var h = new Harness(); var calls = new AtomicInteger();
        h.session.actions.put(15, player -> calls.incrementAndGet());
        for (int n = 0; n < 30; n++) h.click(15, ClickType.LEFT);
        assertEquals(1, h.queued.size()); h.queued.removeFirst().run();
        assertEquals(1, calls.get());
        h.click(15, ClickType.LEFT); h.queued.removeFirst().run();
        assertEquals(2, calls.get());
    }
    @Test void revokedPermissionReloadAndClosedViewInvalidatePendingAction() {
        for (int scenario = 0; scenario < 3; scenario++) {
            var h = new Harness(); var calls = new AtomicInteger(); h.session.actions.put(15, player -> calls.incrementAndGet());
            h.click(15, ClickType.LEFT);
            if (scenario == 0) when(h.player.hasPermission(anyString())).thenReturn(false);
            if (scenario == 1) when(h.configs.revision()).thenReturn(2L);
            if (scenario == 2) when(h.view.getTopInventory()).thenReturn(mock(Inventory.class));
            h.queued.removeFirst().run(); assertEquals(0, calls.get());
        }
    }
    @Test void allTransferShortcutsAndDragsAreCancelled() {
        var h = new Harness(); h.session.actions.put(15, player -> fail("Shortcut activated action"));
        for (var click : ClickType.values()) if (click != ClickType.LEFT && click != ClickType.RIGHT) h.click(15, click);
        var event = mock(InventoryDragEvent.class); when(event.getView()).thenReturn(h.view);
        h.controller.drag(event); verify(event).setCancelled(true); assertTrue(h.queued.isEmpty());
    }
    @Test void anotherPlayersInventoryCannotAuthorizeActions() {
        var h = new Harness(); when(h.player.getUniqueId()).thenReturn(UUID.randomUUID());
        h.session.actions.put(15, player -> fail("Wrong owner")); h.click(15, ClickType.LEFT); assertTrue(h.queued.isEmpty());
    }
    @Test void emptyDashboardDisplaysFivePairedSlotsWithoutFullGlassFiller() {
        var h = new Harness(); when(h.homes.limit(h.player)).thenReturn(5);
        when(h.inventory.getSize()).thenReturn(36);
        var assigned = new HashMap<Integer, ItemStack>();
        doAnswer(call -> { assigned.put(call.getArgument(0), call.getArgument(1)); return null; }).when(h.inventory).setItem(anyInt(), any());
        try (var materials = mockStatic(org.bukkit.Material.class, CALLS_REAL_METHODS);
             var bukkit = mockStatic(Bukkit.class);
             var items = mockConstruction(ItemStack.class, (item, context) -> when(item.getItemMeta()).thenReturn(mock(ItemMeta.class)))) {
            // Offline layout fixture: item registry behavior is tested on real servers.
            var material = mock(org.bukkit.Material.class);
            when(material.isItem()).thenReturn(true);
            materials.when(() -> org.bukkit.Material.matchMaterial(anyString())).thenReturn(material);
            bukkit.when(() -> Bukkit.createInventory(any(InventoryHolder.class), eq(36), anyString())).thenAnswer(call -> {
                when(h.inventory.getHolder()).thenReturn(call.getArgument(0)); return h.inventory;
            });
            h.controller.open(h.player);
            assertTrue(assigned.keySet().containsAll(List.of(11, 12, 13, 14, 15, 20, 21, 22, 23, 24)));
            assertEquals(12, assigned.size(), "Five beds/dyes, info and close; no blanket filler");
            verify(h.player).openInventory(h.inventory);
        }
    }

    @Test void homeOptionsRechecksIconPermissionAndBlocksRepeatsWhileSaving() {
        var h = new Harness();
        var choices = new YamlConfiguration();
        choices.set("home-icons.allow-any-item", false);
        choices.set("home-icons.choices", List.of("CHERRY_SAPLING"));
        when(h.configs.file("modules/homes/menu.yml")).thenReturn(choices);
        var home = new LocationRepository.HomeEntry(new StoredLocation("world", 3.5, 65, 8.5, 0, 0, null, null), null);
        when(h.homes.limit(h.player)).thenReturn(5);
        when(h.repository.homeEntries(h.player.getUniqueId())).thenReturn(Map.of("base", home));
        when(h.repository.homeEntry(h.player.getUniqueId(), "base")).thenReturn(Optional.of(home));
        var saved = new CompletableFuture<LocationRepository.HomeChange>();
        when(h.repository.setHomeIconDurably(h.player.getUniqueId(), "base", home, "CHERRY_SAPLING")).thenReturn(saved);
        try (var materials = mockStatic(Material.class, CALLS_REAL_METHODS);
             var bukkit = mockStatic(Bukkit.class);
             var items = mockConstruction(ItemStack.class,
                     (item, context) -> when(item.getItemMeta()).thenReturn(mock(ItemMeta.class)))) {
            var material = mock(Material.class);
            when(material.isItem()).thenReturn(true);
            when(material.name()).thenReturn("CHERRY_SAPLING");
            materials.when(() -> Material.matchMaterial(anyString())).thenReturn(material);
            bukkit.when(() -> Bukkit.createInventory(any(InventoryHolder.class), anyInt(), anyString())).thenAnswer(call -> {
                when(h.inventory.getHolder()).thenReturn(call.getArgument(0)); return h.inventory;
            });
            h.controller.open(h.player);
            h.click(11, ClickType.RIGHT); h.queued.removeFirst().run();
            h.click(13, ClickType.LEFT); h.queued.removeFirst().run();
            var picker = (HomeMenuController.Session) h.inventory.getHolder();
            int iconSlot = HomeIcons.slot(0);
            assertTrue(picker.actions.containsKey(iconSlot));
            when(h.player.hasPermission(HomeIcons.PERMISSION)).thenReturn(false);
            h.click(iconSlot, ClickType.LEFT); h.queued.removeFirst().run();
            verify(h.repository, never()).setHomeIconDurably(any(), anyString(), any(), any());
            verify(h.messages).send(h.player, "error.no-permission");
            assertFalse(picker.pending);

            when(h.player.hasPermission(HomeIcons.PERMISSION)).thenReturn(true);
            h.click(iconSlot, ClickType.LEFT); h.queued.removeFirst().run();
            assertTrue(picker.pending);
            h.click(iconSlot, ClickType.LEFT);
            assertTrue(h.queued.isEmpty());
            verify(h.repository).setHomeIconDurably(h.player.getUniqueId(), "base", home, "CHERRY_SAPLING");
        }
    }

    @Test void nativeIconGridIgnoresReplacedViewsAndClosesOnRevokedIconAccess() {
        var h = new Harness();
        var home = new LocationRepository.HomeEntry(new StoredLocation("world", 3.5, 65, 8.5, 0, 0, null, null), null);
        when(h.repository.homeEntry(h.player.getUniqueId(), "base")).thenReturn(Optional.of(home));
        var select = new AtomicReference<Consumer<Material>>();
        try (var bukkit = mockStatic(Bukkit.class);
             var presentation = mockStatic(MenuPresentation.class, CALLS_REAL_METHODS);
             var grid = mockStatic(HomeIconGrid.class)) {
            presentation.when(() -> MenuPresentation.usesDialog(h.messages, "homes-icon-picker")).thenReturn(true);
            bukkit.when(() -> Bukkit.createInventory(any(InventoryHolder.class), eq(27), anyString())).thenAnswer(call -> {
                when(h.inventory.getHolder()).thenReturn(call.getArgument(0));
                return h.inventory;
            });
            grid.when(() -> HomeIconGrid.open(eq(h.messages), eq(h.player), eq(h.inventory), any(), eq("G"), any(), any(), any()))
                    .thenAnswer(call -> {
                        select.set(call.getArgument(6));
                        return true;
                    });

            h.controller.searchIcons(h.player, "base", "G");
            assertNotNull(select.get());
            when(h.view.getTopInventory()).thenReturn(mock(Inventory.class));
            select.get().accept(Material.GRASS_BLOCK);
            verify(h.player, never()).closeInventory();
            verify(h.repository, never()).setHomeIconDurably(any(), anyString(), any(), any());

            when(h.view.getTopInventory()).thenReturn(h.inventory);
            when(h.player.hasPermission(HomeIcons.PERMISSION)).thenReturn(false);
            select.get().accept(Material.GRASS_BLOCK);
            verify(h.messages).send(h.player, "error.no-permission");
            verify(h.player).closeInventory();
            verify(h.repository, never()).setHomeIconDurably(any(), anyString(), any(), any());
        }
    }

    private static class Harness {
        final ConfigurationManager configs = mock(ConfigurationManager.class);
        final DefaultHomeService homes = mock(DefaultHomeService.class);
        final LocationRepository repository = mock(LocationRepository.class);
        final MessageService messages = mock(MessageService.class);
        final PlatformScheduler scheduler = mock(PlatformScheduler.class);
        final Player player = mock(Player.class);
        final Inventory inventory = mock(Inventory.class);
        final InventoryView view = mock(InventoryView.class);
        final List<Runnable> queued = new ArrayList<>();
        final HomeMenuController.Session session;
        final HomeMenuController controller;
        Harness() {
            UUID id = UUID.randomUUID(); session = new HomeMenuController.Session(id, 1); session.inventory = inventory;
            when(configs.file(anyString())).thenReturn(new YamlConfiguration()); when(configs.revision()).thenReturn(1L);
            when(player.getUniqueId()).thenReturn(id); when(player.isOnline()).thenReturn(true); when(player.hasPermission(anyString())).thenReturn(true);
            when(player.getOpenInventory()).thenReturn(view); when(view.getTopInventory()).thenReturn(inventory); when(inventory.getHolder()).thenReturn(session);
            when(messages.menuLegacy(anyString(), anyMap())).thenAnswer(call -> call.getArgument(0));
            doAnswer(call -> { queued.add(call.getArgument(1)); return null; }).when(scheduler).runLaterEntity(eq(player), any(), any(), eq(1L));
            controller = new HomeMenuController(configs, homes, repository, mock(RegionProviderRegistry.class), mock(TeleportService.class), scheduler, messages);
        }
        void click(int slot, ClickType type) {
            var event = mock(InventoryClickEvent.class); when(event.getView()).thenReturn(view); when(event.getWhoClicked()).thenReturn(player);
            when(event.getClick()).thenReturn(type); when(event.getRawSlot()).thenReturn(slot); when(event.isRightClick()).thenReturn(type.isRightClick());
            controller.click(event); verify(event).setCancelled(true);
        }
    }
}
