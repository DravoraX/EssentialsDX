package com.dravorax.essentialsdx.menu;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.kits.KitCatalog;
import com.dravorax.essentialsdx.kits.KitItems;
import com.dravorax.essentialsdx.kits.KitService;
import com.dravorax.essentialsdx.kits.storage.KitLedger;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.junit.jupiter.api.Test;

/** Event tests explicitly assert cancellation: native transfers must never accompany copy-editor actions. */
@SuppressWarnings("try") // Scoped static mocks intentionally need only deterministic close.
class KitMenuControllerTest {
    @Test void kitEditorAcceptsExactDecimalPricesWithinTheConfiguredLimits() {
        assertEquals(new java.math.BigDecimal("23.75"), KitMenuController.parseMoney("23.75"));
        assertEquals(java.math.BigDecimal.ZERO, KitMenuController.parseMoney("0"));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> KitMenuController.parseMoney("1e-99999999"));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> KitMenuController.parseMoney("1000000001"));
    }

    @Test void foreignViewerCannotUseTheCapturedKitReviewOrCopyEditor() throws Exception {
        var h = new Harness(); Object session = h.session(true); h.draft(session);
        var other = mock(Player.class); when(other.getUniqueId()).thenReturn(UUID.randomUUID()); when(other.hasPermission(anyString())).thenReturn(true);
        when(other.isOnline()).thenReturn(true); var executed = new AtomicInteger(); h.action(session,51,p -> executed.incrementAndGet());
        var click = h.event(51,ClickType.LEFT); when(click.getWhoClicked()).thenReturn(other); h.controller.click(click);
        verify(click).setCancelled(true); assertTrue(h.queued.isEmpty()); assertEquals(0,executed.get());
        var drag = h.drag(Map.of(0,mock(ItemStack.class))); when(drag.getWhoClicked()).thenReturn(other); h.controller.drag(drag);
        verify(drag).setCancelled(true); assertTrue(h.draftItems(session).isEmpty());
    }
    @Test void previewFirstBrowserNeverGrantsOrChargesOnItsFirstClick() throws Exception {
        Harness h = new Harness(); var current = kit(11L);
        h.configs.file("modules/kits/menu.yml").set("primary-action", "PREVIEW");
        h.configs.file("modules/kits/menu.yml").set("title", "Kits");
        when(h.configs.revision()).thenReturn(11L); when(h.catalog.all()).thenReturn(List.of(current));
        when(h.catalog.allowed(h.player, current)).thenReturn(true); when(h.service.items(h.player, current, 1)).thenReturn(List.of());
        try (var nativeMenus = h.nativeMenus()) {
            Method browse = KitMenuController.class.getDeclaredMethod("browse", Player.class, KitLedger.PlayerSnapshot.class, int.class);
            browse.setAccessible(true); browse.invoke(h.controller, h.player, EMPTY, 0);
            h.click(13, ClickType.LEFT); h.runNext();
            verify(h.service).items(h.player, current, 1);
            verify(h.service, never()).grant(any(), anyString(), anyBoolean(), anyLong(), anyInt());
            verify(h.inventory, times(2)).setItem(eq(49), any());
        }
    }
    @Test void createCapturesEquipmentAndWritesOnlyAfterFinalConfirmation() throws Exception {
        var h = new Harness(); var captured = Map.of(0, "inventory-copy", 36, "boots-copy", 40, "offhand-copy");
        doAnswer(call -> { ((Runnable) call.getArgument(1)).run(); return null; })
                .when(h.scheduler).runEntity(eq(h.player), any(), any());
        try (var menus = h.nativeMenus(); var items = mockStatic(KitItems.class)) {
            items.when(() -> KitItems.capture(h.playerInventory)).thenReturn(captured);
            h.controller.command(new CommandContext(h.player, "kit", new String[]{"create", "warrior"}, h.messages));
            verify(h.configs, never()).saveReviewedChanges(anyList(), anyLong());
            h.click(51, ClickType.LEFT); h.runNext();
            var work = org.mockito.ArgumentCaptor.forClass(Runnable.class);
            verify(h.scheduler).runAsync(work.capture()); work.getValue().run();
            verify(h.configs).saveReviewedChanges(argThat(edits -> edits.stream().anyMatch(change ->
                    change.path().equals("kits.warrior.tiers.1.items")
                            && change.value().equals(Map.of("0", "inventory-copy", "36", "boots-copy", "40", "offhand-copy")))), eq(0L));
            verify(h.service).tell(h.player, "saved"); verifyNoInteractions(h.playerInventory);
        }
    }
    @Test void createRefusesDuplicateBeforeInventoryCapture() {
        var h = new Harness(); when(h.catalog.find("starter")).thenReturn(Optional.of(kit(0L)));
        h.controller.command(new CommandContext(h.player, "kit", new String[]{"create", "starter"}, h.messages));
        verify(h.service).tell(h.player, "already-exists");
        verify(h.player, never()).getInventory();
        verify(h.configs, never()).saveReviewedChanges(anyList(), anyLong());
    }
    @Test void createRequiresEditorPermission() {
        var h = new Harness(); when(h.player.hasPermission("essentialsdx.kits.edit")).thenReturn(false);
        h.controller.command(new CommandContext(h.player, "kit", new String[]{"create", "newkit"}, h.messages));
        verify(h.service).tell(h.player, "editor-usage"); verify(h.player, never()).getInventory();
    }
    @Test void previouslyNamedCreateKitStillUsesClaimPath() {
        var h = new Harness(); when(h.catalog.find("create")).thenReturn(Optional.of(kit(0L)));
        h.controller.command(new CommandContext(h.player, "kit", new String[]{"create"}, h.messages));
        verify(h.service).snapshot(eq(h.player), any());
        verify(h.service, never()).tell(h.player, "editor-usage");
    }
    private static final KitLedger.PlayerSnapshot EMPTY = new KitLedger.PlayerSnapshot(Map.of(), Map.of(), 0, 0);

    @Test void rapidConfirmClicksScheduleAndConsumeOnlyOnce() throws Exception {
        Harness h = new Harness(); Object session = h.session(false);
        var calls = new AtomicInteger(); h.action(session, 51, player -> calls.incrementAndGet());
        h.terminal(session).add(51);
        for (int n = 0; n < 20; n++) h.click(51, ClickType.LEFT);
        assertEquals(1, h.queued.size());
        h.runNext();
        assertEquals(1, calls.get());
        h.click(51, ClickType.LEFT);
        assertTrue(h.queued.isEmpty(), "The same confirmed inventory cannot be replayed");
    }

    @Test void inventoryShortcutTypesCannotActivateButtons() throws Exception {
        Harness h = new Harness(); Object session = h.session(false);
        var calls = new AtomicInteger(); h.action(session, 51, player -> calls.incrementAndGet());
        for (ClickType click : ClickType.values()) {
            if (click != ClickType.LEFT && click != ClickType.RIGHT) h.click(51, click);
        }
        assertTrue(h.queued.isEmpty()); assertEquals(0, calls.get());
        verify(h.inventory, never()).setItem(anyInt(), any());
        verifyNoInteractions(h.playerInventory);
    }

    @Test void anotherPluginCancellationIsRespected() throws Exception {
        Harness h = new Harness(); Object session = h.session(false);
        var calls = new AtomicInteger(); h.action(session, 51, player -> calls.incrementAndGet());
        InventoryClickEvent event = h.event(51, ClickType.LEFT);
        when(event.isCancelled()).thenReturn(true);
        h.controller.click(event);
        verify(event).setCancelled(true); assertTrue(h.queued.isEmpty());
    }

    @Test void editorPermissionRevocationBeforeClickBlocksEveryControl() throws Exception {
        Harness h = new Harness(); Object session = h.session(true);
        var calls = new AtomicInteger(); h.action(session, 48, player -> calls.incrementAndGet());
        when(h.player.hasPermission("essentialsdx.kits.edit")).thenReturn(false);
        h.click(48, ClickType.LEFT);
        assertTrue(h.queued.isEmpty()); assertEquals(0, calls.get());
        verify(h.service).tell(h.player, "no-permission");
    }

    @Test void editorPermissionRevocationDuringDelayedClickBlocksAction() throws Exception {
        Harness h = new Harness(); Object session = h.session(true);
        var calls = new AtomicInteger(); h.action(session, 48, player -> calls.incrementAndGet());
        h.click(48, ClickType.LEFT);
        when(h.player.hasPermission("essentialsdx.kits.edit")).thenReturn(false);
        h.runNext(); assertEquals(0, calls.get());
    }

    @Test void commandDisablingDuringDelayedClickBlocksAction() throws Exception {
        Harness h = new Harness(); Object session = h.session(false);
        var calls = new AtomicInteger(); h.action(session, 51, player -> calls.incrementAndGet());
        h.click(51, ClickType.LEFT);
        when(h.catalog.commandEnabled("kit")).thenReturn(false);
        h.runNext(); assertEquals(0, calls.get());
    }

    @Test void closedViewOrDisconnectedPlayerNeverExecutesPendingAction() throws Exception {
        for (boolean disconnected : List.of(false, true)) {
            Harness h = new Harness(); Object session = h.session(false);
            var calls = new AtomicInteger(); h.action(session, 51, player -> calls.incrementAndGet());
            h.click(51, ClickType.LEFT);
            if (disconnected) when(h.player.isOnline()).thenReturn(false);
            else when(h.view.getTopInventory()).thenReturn(mock(Inventory.class));
            h.runNext(); assertEquals(0, calls.get());
        }
    }

    @Test void staleDisplayedKitCannotCreateConfirmationAtNewRevision() throws Exception {
        Harness h = new Harness(); when(h.configs.revision()).thenReturn(12L);
        KitCatalog.Kit old = kit(11L);
        when(h.catalog.allowed(h.player, old)).thenReturn(true);
        h.confirm(old, false);
        verify(h.service).tell(h.player, "changed");
        verify(h.player, never()).openInventory(any(Inventory.class));
        verify(h.service, never()).grant(any(), anyString(), anyBoolean(), anyLong(), anyInt());
    }

    @Test void confirmCarriesReviewedKitRevisionNotLaterConfiguration() throws Exception {
        Harness h = new Harness(); when(h.configs.revision()).thenReturn(11L);
        KitCatalog.Kit current = kit(11L); when(h.catalog.allowed(h.player, current)).thenReturn(true);
        try (var nativeMenus = h.nativeMenus()) {
            h.confirm(current, false);
            when(h.configs.revision()).thenReturn(12L);
            h.click(51, ClickType.LEFT); h.runNext();
            verify(h.service).grant(h.player, "starter", false, 11L, 1);
        }
    }

    @Test void nextTierPreviewUsesEveryBoostedItemWithoutRewritingMetadata() throws Exception {
        Harness h = new Harness(); when(h.configs.revision()).thenReturn(11L);
        KitCatalog.Kit current = kit(11L); when(h.catalog.allowed(h.player, current)).thenReturn(true);
        ItemStack weapon = mock(ItemStack.class), offhand = mock(ItemStack.class);
        var material = mock(org.bukkit.Material.class); when(material.isItem()).thenReturn(true);
        for (var item : List.of(weapon, offhand)) {
            when(item.getType()).thenReturn(material); when(item.getAmount()).thenReturn(1); when(item.getMaxStackSize()).thenReturn(64);
        }
        when(weapon.clone()).thenReturn(weapon); when(offhand.clone()).thenReturn(offhand);
        var previewItems = List.of(new KitItems.Stack(0, weapon), new KitItems.Stack(40, offhand));
        when(h.service.items(h.player, current, 2)).thenReturn(previewItems);
        try (var nativeMenus = h.nativeMenus()) {
            Method preview = KitMenuController.class.getDeclaredMethod("preview", Player.class, KitCatalog.Kit.class, KitLedger.PlayerSnapshot.class, int.class, boolean.class);
            preview.setAccessible(true); preview.invoke(h.controller, h.player, current, EMPTY, 2, true);
            verify(h.inventory).setItem(0, weapon); verify(h.inventory).setItem(40, offhand);
            verify(weapon, never()).getItemMeta(); verify(offhand, never()).getItemMeta();
            verify(weapon, never()).setItemMeta(any()); verify(offhand, never()).setItemMeta(any());
            verify(h.player).openInventory(h.inventory);
        }
    }

    @Test void deniedEditorCanvasAndDragCannotModifyCopiesOrNativeInventory() throws Exception {
        Harness h = new Harness(); Object session = h.session(true); h.draft(session);
        when(h.player.hasPermission("essentialsdx.kits.edit")).thenReturn(false);
        h.click(0, ClickType.RIGHT);
        InventoryDragEvent drag = h.drag(Map.of(0, mock(ItemStack.class)));
        h.controller.drag(drag);
        verify(drag).setCancelled(true);
        assertTrue(h.draftItems(session).isEmpty());
        verify(h.inventory, never()).setItem(anyInt(), any());
        verifyNoInteractions(h.playerInventory);
    }

    @Test void dragCopiesOnlyCanvasSlotsAndCancelsOriginalTransfer() throws Exception {
        Harness h = new Harness(); Object session = h.session(true); h.draft(session);
        ItemStack source = mock(ItemStack.class), copy = mock(ItemStack.class);
        when(source.clone()).thenReturn(copy);
        try (var items = mockStatic(KitItems.class)) {
            items.when(() -> KitItems.encode(source)).thenReturn("encoded-copy");
            InventoryDragEvent drag = h.drag(Map.of(0, source, 40, source, 51, source, 54, source));
            h.controller.drag(drag);
            verify(drag).setCancelled(true);
            assertEquals(Map.of(0, "encoded-copy", 40, "encoded-copy"), h.draftItems(session));
            verify(h.inventory).setItem(0, copy); verify(h.inventory).setItem(40, copy);
            verify(h.inventory, never()).setItem(eq(51), any()); verify(h.inventory, never()).setItem(eq(54), any());
            verifyNoInteractions(h.playerInventory);
        }
    }

    @Test void invalidDragDoesNotPartiallyChangeDraft() throws Exception {
        Harness h = new Harness(); Object session = h.session(true); h.draft(session);
        ItemStack first = mock(ItemStack.class), oversized = mock(ItemStack.class);
        var proposals = new LinkedHashMap<Integer, ItemStack>(); proposals.put(0, first); proposals.put(1, oversized);
        try (var items = mockStatic(KitItems.class)) {
            items.when(() -> KitItems.encode(first)).thenReturn("first");
            items.when(() -> KitItems.encode(oversized)).thenThrow(new IllegalArgumentException("oversized"));
            InventoryDragEvent drag = h.drag(proposals); h.controller.drag(drag);
            verify(drag).setCancelled(true); assertTrue(h.draftItems(session).isEmpty());
            verify(h.inventory, never()).setItem(anyInt(), any()); verify(h.service).tell(h.player, "failed");
        }
    }

    @Test void pluralCommandCannotBypassDisabledSingularCommandToEdit() {
        Harness h = new Harness(); when(h.catalog.commandEnabled("kit")).thenReturn(false);
        assertTrue(h.controller.command(new CommandContext(h.player, "essentialsdx:kits", new String[]{"edit", "starter"}, h.messages)));
        verify(h.service).snapshot(eq(h.player), any());
        verify(h.catalog, never()).find(anyString());
        verify(h.player, never()).openInventory(any(Inventory.class));
    }

    private static KitCatalog.Kit kit(long revision) {
        return new KitCatalog.Kit("starter", "Starter", null, true, "essentialsdx.kits.starter", 3600, BigDecimal.TEN,
                Map.of(1, new KitCatalog.Tier(1, BigDecimal.ZERO, 0, Map.of(0, "material:STONE")),
                        2, new KitCatalog.Tier(2, BigDecimal.valueOf(500), 0, Map.of(0, "material:DIAMOND"))), revision);
    }

    private static final class Harness {
        final ConfigurationManager configs = mock(ConfigurationManager.class);
        final KitCatalog catalog = mock(KitCatalog.class);
        final KitService service = mock(KitService.class);
        final MessageService messages = mock(MessageService.class);
        final PlatformScheduler scheduler = mock(PlatformScheduler.class);
        final Player player = mock(Player.class);
        final PlayerInventory playerInventory = mock(PlayerInventory.class);
        final Inventory inventory = mock(Inventory.class);
        final InventoryView view = mock(InventoryView.class);
        final ArrayDeque<Runnable> queued = new ArrayDeque<>();
        final KitMenuController controller = new KitMenuController(configs, catalog, service, messages, scheduler);

        Harness() {
            when(player.getUniqueId()).thenReturn(UUID.randomUUID());
            var config = new YamlConfiguration(); config.set("confirm-title", "Confirm"); config.set("preview-title", "Preview");
            when(configs.file(anyString())).thenReturn(config);
            when(player.isOnline()).thenReturn(true); when(player.hasPermission(anyString())).thenReturn(true);
            when(player.getInventory()).thenReturn(playerInventory);
            when(player.getOpenInventory()).thenReturn(view); when(view.getTopInventory()).thenReturn(inventory);
            when(catalog.enabled()).thenReturn(true); when(catalog.commandEnabled(anyString())).thenReturn(true);
            when(messages.legacy(anyString(), anyMap())).thenAnswer(call -> call.getArgument(0));
            when(messages.menuLegacy(anyString(), anyMap())).thenAnswer(call -> call.getArgument(0));
            doAnswer(call -> { queued.add(call.getArgument(1)); return null; }).when(scheduler).runLaterEntity(eq(player), any(), any(), eq(1L));
        }

        Object session(boolean editing) throws Exception {
            Class<?> type = Class.forName(KitMenuController.class.getName() + "$Session");
            Constructor<?> constructor = type.getDeclaredConstructor(); constructor.setAccessible(true);
            Object session = constructor.newInstance(); set(session, "inventory", inventory); set(session, "editing", editing);
            set(session, "owner", player.getUniqueId());
            when(inventory.getHolder()).thenReturn((InventoryHolder) session); return session;
        }
        void draft(Object session) throws Exception {
            Class<?> type = Class.forName(KitMenuController.class.getName() + "$Draft");
            Constructor<?> constructor = type.getDeclaredConstructor(long.class, String.class, int.class, KitCatalog.Kit.class); constructor.setAccessible(true);
            set(session, "draft", constructor.newInstance(1L, "starter", 1, null));
        }
        @SuppressWarnings("unchecked") Map<Integer, String> draftItems(Object session) throws Exception { return (Map<Integer, String>) get(get(session, "draft"), "items"); }
        @SuppressWarnings("unchecked") Set<Integer> terminal(Object session) throws Exception { return (Set<Integer>) get(session, "terminal"); }
        @SuppressWarnings("unchecked") void action(Object session, int slot, Consumer<Player> action) throws Exception {
            ((Map<Integer, Consumer<Player>>) get(session, "actions")).put(slot, action);
        }
        InventoryClickEvent event(int slot, ClickType click) {
            InventoryClickEvent event = mock(InventoryClickEvent.class);
            when(event.getView()).thenReturn(view); when(event.getWhoClicked()).thenReturn(player);
            when(event.getRawSlot()).thenReturn(slot); when(event.getClick()).thenReturn(click);
            when(event.isRightClick()).thenReturn(click.isRightClick()); when(event.isShiftClick()).thenReturn(click.isShiftClick());
            return event;
        }
        void click(int slot, ClickType click) { InventoryClickEvent event = event(slot, click); controller.click(event); verify(event).setCancelled(true); }
        InventoryDragEvent drag(Map<Integer, ItemStack> proposed) {
            InventoryDragEvent event = mock(InventoryDragEvent.class);
            when(event.getView()).thenReturn(view); when(event.getWhoClicked()).thenReturn(player); when(event.getNewItems()).thenReturn(proposed); return event;
        }
        void runNext() { assertFalse(queued.isEmpty()); queued.removeFirst().run(); }
        void confirm(KitCatalog.Kit kit, boolean upgrade) throws Exception {
            Method confirm = KitMenuController.class.getDeclaredMethod("confirm", Player.class, KitCatalog.Kit.class, KitLedger.PlayerSnapshot.class, boolean.class);
            confirm.setAccessible(true); confirm.invoke(controller, player, kit, EMPTY, upgrade);
        }
        AutoCloseable nativeMenus() {
            var bukkit = mockStatic(Bukkit.class);
            var materials = mockStatic(org.bukkit.Material.class, CALLS_REAL_METHODS);
            materials.when(() -> org.bukkit.Material.matchMaterial(anyString())).thenAnswer(call -> {
                var material = mock(org.bukkit.Material.class); when(material.isItem()).thenReturn(true); when(material.isAir()).thenReturn(false); return material;
            });
            var stacks = mockConstruction(ItemStack.class, (stack, context) -> when(stack.getItemMeta()).thenReturn(mock(ItemMeta.class)));
            bukkit.when(() -> Bukkit.createInventory(any(InventoryHolder.class), eq(54), anyString())).thenAnswer(call -> {
                when(inventory.getHolder()).thenReturn(call.getArgument(0)); return inventory;
            });
            return () -> { stacks.close(); materials.close(); bukkit.close(); };
        }
        private static void set(Object object, String name, Object value) throws Exception { Field field = object.getClass().getDeclaredField(name); field.setAccessible(true); field.set(object, value); }
        private static Object get(Object object, String name) throws Exception { Field field = object.getClass().getDeclaredField(name); field.setAccessible(true); return field.get(object); }
    }
}
