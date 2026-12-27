package com.dravorax.essentialsdx.menu;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.dravorax.essentialsdx.api.model.StoredLocation;
import com.dravorax.essentialsdx.api.service.HomeService;
import com.dravorax.essentialsdx.api.service.TeleportService;
import com.dravorax.essentialsdx.api.service.TpaService.Direction;
import com.dravorax.essentialsdx.api.service.TpaService.PendingRequest;
import com.dravorax.essentialsdx.api.service.WarpService;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.junit.jupiter.api.Test;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;

/** Real selector rendering/click dispatch, mocked native items; no client-rendering claim. */
@SuppressWarnings("try")
class TravelMenuControllerTest {
    @Test void spaciousWarpCardsPaginateWithoutOverwritingHeaderOrFooter() {
        try (var h = new Harness()) {
            var config = h.config("modules/warps/menu.yml");
            config.set("content-slots", List.of(10, 12, 14, 16, 28, 30, 32, 34));
            config.set("header-name", "Where to?"); config.set("empty-name", "No warps");
            for (int n = 0; n < 10; n++) h.warp("warp" + n, A);
            h.openWarps();
            assertNotNull(h.item(4)); assertNull(h.item(0)); assertNull(h.item(22));
            h.click(4, ClickType.LEFT); assertTrue(h.queued.isEmpty());
            h.click(53, ClickType.LEFT); h.tick();
            h.click(10, ClickType.LEFT); h.tick();
            verify(h.teleports).request(eq(h.player), eq(A), eq("warp"), any());
        }
    }

    @Test void emptySelectorHasHelpfulCardOnlyWhenEmptyAndShrunkLayoutsKeepAllEntries() {
        try (var h = new Harness()) {
            var config = h.config("modules/warps/menu.yml"); config.set("size", 27);
            config.set("content-slots", List.of(10, 12, 14, 16, 28, 30, 32, 34));
            config.set("empty-name", "Nothing here yet"); h.openWarps();
            assertEquals("Nothing here yet", h.item(13).getItemMeta().getDisplayName());
            for (int n = 0; n < 5; n++) h.warp("warp" + n, A);
            h.openWarps(); assertNull(h.item(13));
            h.click(26, ClickType.LEFT); h.tick();
            h.click(10, ClickType.LEFT); h.tick(); verify(h.teleports).request(eq(h.player), eq(A), eq("warp"), any());
        }
    }
    static final StoredLocation A = new StoredLocation("world", 10, 70, 20, 0, 0, null, null);
    static final StoredLocation B = new StoredLocation("world", 40, 80, 50, 0, 0, null, null);

    @Test void warpSelectionRunsOnceOnNextOwnerTickAndHasALiveDestinationGuard() {
        try (var h = new Harness()) {
            h.warp("market", A); h.openWarps(); h.click(0, ClickType.LEFT);
            verifyNoInteractions(h.teleports); assertEquals(1, h.queued.size()); h.tick();
            verify(h.teleports).request(eq(h.player), eq(A), eq("warp"), any());
            assertTrue(h.guards.getFirst().getAsBoolean());
            h.liveWarps.put("market", B); assertFalse(h.guards.getFirst().getAsBoolean());
        }
    }

    @Test void rapidClicksAdmitOnlyOneOwnerTaskPerView() {
        try (var h = new Harness()) {
            h.warp("market", A); h.openWarps();
            for (int n = 0; n < 100; n++) h.click(0, ClickType.LEFT);
            assertEquals(1, h.queued.size(), "Do not enqueue a task for every duplicate click");
            h.tick(); verify(h.teleports, times(1)).request(eq(h.player), eq(A), eq("warp"), any());
        }
    }

    @Test void onlyPlainLeftAndRightClicksActivateAnySelector() {
        try (var h = new Harness()) {
            h.warp("market", A); h.openWarps();
            for (var click : ClickType.values()) if (click != ClickType.LEFT && click != ClickType.RIGHT) h.click(0, click);
            assertTrue(h.queued.isEmpty(), "Shift, number, drop, double-click and offhand gestures are not confirmations");
        }
    }

    @Test void alreadyCancelledAndBottomOutsideOrUnboundSlotsNeverActivate() {
        try (var h = new Harness()) {
            h.warp("market", A); h.openWarps();
            h.click(h.player, 0, ClickType.LEFT, true);
            for (int slot : List.of(-999, -1, 5, 54, 80)) h.click(slot, ClickType.LEFT);
            assertTrue(h.queued.isEmpty()); verifyNoInteractions(h.teleports);
        }
    }

    @Test void anotherPlayerCannotActivateAnOwnersCapturedCallback() {
        try (var h = new Harness()) {
            h.controller.openRtp(h.player, id -> fail("A different player activated the owner's callback"));
            var foreign = Harness.other("Foreign"); h.click(foreign, 13, ClickType.LEFT, false);
            assertTrue(h.queued.isEmpty()); verifyNoInteractions(h.scheduler);
        }
    }

    @Test void permissionModuleCommandAndReloadAreRecheckedAfterTheClick() {
        for (String change : List.of("permission", "module", "command", "revision")) try (var h = new Harness()) {
            h.warp("market", A); h.openWarps(); h.click(0, ClickType.LEFT);
            switch (change) {
                case "permission" -> h.permissions.put("essentialsdx.command.warp", false);
                case "module" -> h.config("modules/warps/config.yml").set("enabled", false);
                case "command" -> h.config("modules/warps/config.yml").set("commands.warp", false);
                case "revision" -> h.revision++;
            }
            h.tick(); verifyNoInteractions(h.teleports);
        }
    }

    @Test void closedReplacedOrOfflineViewCannotPerformAQueuedAction() {
        for (String change : List.of("closed", "replaced", "offline", "retired")) try (var h = new Harness()) {
            h.warp("market", A); h.openWarps(); h.click(0, ClickType.LEFT);
            switch (change) {
                case "closed", "replaced" -> h.current = mock(Inventory.class);
                case "offline" -> when(h.player.isOnline()).thenReturn(false);
                case "retired" -> { h.queued.clear(); h.retired.removeFirst().run(); }
            }
            if (!h.queued.isEmpty()) h.tick(); verifyNoInteractions(h.teleports);
        }
    }

    @Test void closeEventPermissionAndRevisionChangesAreAlsoRechecked() {
        for (String change : List.of("permission", "revision", "offline")) try (var h = new Harness()) {
            h.warp("market", A); h.openWarps(); h.click(0, ClickType.LEFT);
            h.onClose = () -> { if (change.equals("revision")) h.revision++;
                else if (change.equals("offline")) when(h.player.isOnline()).thenReturn(false);
                else h.permissions.put("essentialsdx.command.warp", false); };
            h.tick(); verifyNoInteractions(h.teleports);
        }
    }

    @Test void removedOrChangedWarpIsNeverSubstitutedUnderAnOldCard() {
        for (boolean remove : List.of(true, false)) try (var h = new Harness()) {
            h.warp("market", A); h.openWarps(); h.click(0, ClickType.RIGHT);
            if (remove) h.liveWarps.clear(); else h.liveWarps.put("market", B);
            h.tick(); verifyNoInteractions(h.teleports); verify(h.messages).send(h.player, "error.no-destination");
        }
    }

    @Test void mutableCallerMapCannotRewriteTheRenderedDestinationSnapshot() {
        try (var h = new Harness()) {
            h.warp("market", A); h.controller.openWarps(h.player, h.liveWarps);
            h.liveWarps.put("market", B); h.click(0, ClickType.LEFT); h.tick();
            verifyNoInteractions(h.teleports);
        }
    }

    @Test void warpPaginationPreservesOrderingClampsPagesAndDoesNotTravelOnNavigation() {
        try (var h = new Harness()) {
            h.config("modules/warps/menu.yml").set("size", 27);
            for (int n = 0; n < 20; n++) h.warp("warp" + n, n == 18 ? B : A);
            h.openWarps(); Inventory first = h.current; h.click(26, ClickType.LEFT); h.tick();
            assertNotSame(first, h.current); verifyNoInteractions(h.teleports);
            h.click(0, ClickType.LEFT); h.tick();
            verify(h.teleports).request(eq(h.player), eq(B), eq("warp"), any());
        }
    }

    @Test void destinationGuardRechecksPermissionModuleCommandAndConfigurationDuringWarmup() {
        for (String change : List.of("permission", "module", "command", "revision", "offline")) try (var h = new Harness()) {
            h.warp("market", A); h.openWarps(); h.click(0, ClickType.LEFT); h.tick();
            BooleanSupplier guard = h.guards.getFirst(); assertTrue(guard.getAsBoolean());
            switch (change) {
                case "permission" -> h.permissions.put("essentialsdx.command.warp", false);
                case "module" -> h.config("modules/warps/config.yml").set("enabled", false);
                case "command" -> h.config("modules/warps/config.yml").set("commands.warp", false);
                case "revision" -> h.revision++;
                case "offline" -> when(h.player.isOnline()).thenReturn(false);
            }
            assertFalse(guard.getAsBoolean(), change);
        }
    }

    @Test void rtpRendersOnlyEnabledLoadedAndPermittedProfiles() {
        try (var h = new Harness()) {
            h.destination("disabled", "world", 12); h.worlds.set("destinations.disabled.enabled", false);
            h.destination("missing", "missing", 14);
            h.destination("locked", "world", 16); h.worlds.set("destinations.locked.permission", "rtp.locked");
            h.permissions.put("rtp.locked", false);
            h.controller.openRtp(h.player, id -> {});
            assertEquals(Set.of(13, 49), h.actionableSlots(), "Exactly one visible destination and close");
            assertEquals("overworld", h.item(13).getItemMeta().getDisplayName());
        }
    }

    @Test void rtpCollisionResolutionNeverOverwritesCloseOrAnotherProfile() {
        try (var h = new Harness()) {
            h.config("modules/rtp/menu.yml").set("close-slot", 13);
            h.destination("nether", "world", 13); h.destination("end", "world", 13);
            var selected = new ArrayList<String>(); h.controller.openRtp(h.player, selected::add);
            assertEquals(4, h.actionableSlots().size());
            assertNotEquals("overworld", h.item(13).getItemMeta().getDisplayName());
            h.click(53, ClickType.LEFT); h.tick(); assertEquals(List.of("overworld"), selected);
        }
    }

    @Test void rtpEmptyCardAndCloseNeverStartASearch() {
        try (var h = new Harness()) {
            h.worlds.set("destinations.overworld.enabled", false);
            h.controller.openRtp(h.player, id -> fail("Empty/close activated RTP"));
            assertTrue(h.slots.get(h.current).containsKey(22));
            h.click(22, ClickType.LEFT); assertTrue(h.queued.isEmpty());
            h.click(49, ClickType.LEFT); h.tick(); assertNotSame(h.lastOpened, h.current);
        }
    }

    @Test void rtpConfigurationRevisionOrBasePermissionChangeInvalidatesQueuedSelection() {
        for (boolean reload : List.of(true, false)) try (var h = new Harness()) {
            var calls = new AtomicInteger(); h.controller.openRtp(h.player, id -> calls.incrementAndGet());
            h.click(13, ClickType.LEFT);
            if (reload) h.revision++; else h.permissions.put("essentialsdx.command.rtp", false);
            h.tick(); assertEquals(0, calls.get());
        }
    }

    @Test void tpaPlayerReResolutionRefusesDisconnectedAndNowHiddenPlayers() {
        for (String change : List.of("disconnected", "hidden", "missing")) try (var h = new Harness()) {
            var target = Harness.other("Target"); h.players.put(target.getUniqueId(), target);
            h.controller.openTpaPlayers(h.player, List.of(target), p -> fail("Unavailable player selected"));
            h.click(0, ClickType.LEFT);
            if (change.equals("missing")) h.players.clear();
            if (change.equals("disconnected")) when(target.isOnline()).thenReturn(false);
            if (change.equals("hidden")) when(h.player.canSee(target)).thenReturn(false);
            h.tick(); verify(h.messages).send(h.player, "error.player-not-found", Map.of("player", "Target"));
        }
    }

    @Test void pendingTpaLeftAndRightKeepTheExactReviewedIdentityAndDirection() {
        for (ClickType click : List.of(ClickType.LEFT, ClickType.RIGHT)) try (var h = new Harness()) {
            var request = h.pending(Direction.TARGET_TO_SENDER);
            var accepted = new ArrayList<PendingRequest>(); var denied = new ArrayList<PendingRequest>();
            h.controller.openPendingTpa(h.player, List.of(request), accepted::add, denied::add);
            h.click(0, click); h.tick();
            assertEquals(click == ClickType.LEFT ? List.of(request) : List.of(), accepted);
            assertEquals(click == ClickType.RIGHT ? List.of(request) : List.of(), denied);
        }
    }

    @Test void allSharedSelectorsCancelDragsAndLeaveForeignInventoriesUntouched() {
        try (var h = new Harness()) {
            h.openWarps(); var event = mock(InventoryDragEvent.class); when(event.getView()).thenReturn(h.view);
            h.controller.onDrag(event); verify(event).setCancelled(true);
            h.current = mock(Inventory.class); var foreign = mock(InventoryClickEvent.class);
            when(foreign.getView()).thenReturn(h.view); h.controller.onClick(foreign);
            verify(foreign, never()).setCancelled(anyBoolean());
        }
    }

    @Test void hereSelectorUsesConfigurableHereLoreAcrossPagesAndPreservesLegacyOverload() {
        try (var h = new Harness()) {
            var menu = h.config("modules/teleport/tpa-menu.yml"); menu.set("size", 27);
            menu.set("player-lore", List.of("Go to <player>"));
            menu.set("player-here-lore", List.of("Bring <player> to you"));
            var players = new ArrayList<Player>();
            for (int n = 0; n < 20; n++) players.add(Harness.other("Target" + n));
            h.controller.openTpaPlayers(h.player, players, p -> {});
            assertEquals(List.of("Go to Target0"), h.item(0).getItemMeta().getLore());
            h.controller.openTpaPlayers(h.player, players, Direction.TARGET_TO_SENDER, p -> {});
            assertEquals(List.of("Bring Target0 to you"), h.item(0).getItemMeta().getLore());
            h.click(26, ClickType.LEFT); h.tick();
            assertEquals(List.of("Bring Target18 to you"), h.item(0).getItemMeta().getLore());
        }
    }

    @Test void hereLoreSupportsAnExplicitEmptyListAndAnUnmigratedConfigFallback() {
        try (var h = new Harness()) {
            var target = Harness.other("Target");
            h.controller.openTpaPlayers(h.player, List.of(target), Direction.TARGET_TO_SENDER, p -> {});
            assertTrue(h.item(0).getItemMeta().getLore().getFirst().contains("to you"));
            h.config("modules/teleport/tpa-menu.yml").set("player-here-lore", List.of());
            h.controller.openTpaPlayers(h.player, List.of(target), Direction.TARGET_TO_SENDER, p -> {});
            assertEquals(List.of(), h.item(0).getItemMeta().getLore());
        }
    }

    @Test void expiredRequestSnapshotShowsZeroRatherThanOneSecond() {
        try (var h = new Harness()) {
            h.config("modules/teleport/tpa-menu.yml").set("request-lore", List.of("<direction> / <seconds>"));
            var expired = new PendingRequest(UUID.randomUUID(), UUID.randomUUID(), "Sender", h.player.getUniqueId(),
                    "Owner", Direction.TO_TARGET, 1L);
            h.controller.openPendingTpa(h.player, List.of(expired), r -> {}, r -> {});
            assertEquals(List.of("They teleport to you / 0"), h.item(0).getItemMeta().getLore());
        }
    }

    @Test void supportedAndMalformedSizesStayBoundedWithAWorkingCloseControl() {
        for (int configured : List.of(27, 36, 45, 54, -1, 50, 100)) try (var h = new Harness()) {
            h.config("modules/warps/menu.yml").set("size", configured); h.openWarps();
            int expected = Math.max(27, Math.min(54, configured)); expected -= expected % 9;
            assertEquals(expected, h.current.getSize());
            assertTrue(h.slots.get(h.current).keySet().stream().allMatch(slot -> slot >= 0 && slot < h.current.getSize()));
            h.click(expected - 5, ClickType.RIGHT); h.tick(); assertNotSame(h.lastOpened, h.current);
            verifyNoInteractions(h.teleports);
        }
    }

    static final class Harness implements AutoCloseable {
        final ConfigurationManager configs = mock(ConfigurationManager.class);
        final MessageService messages = mock(MessageService.class);
        final TeleportService teleports = mock(TeleportService.class);
        final PlatformScheduler scheduler = mock(PlatformScheduler.class);
        final HomeService homes = mock(HomeService.class);
        final WarpService warps = mock(WarpService.class);
        final Player player = other("Owner");
        final InventoryView view = mock(InventoryView.class);
        final Map<String, YamlConfiguration> files = new HashMap<>();
        final YamlConfiguration worlds = config("modules/rtp/worlds.yml");
        final Map<String, Boolean> permissions = new HashMap<>();
        final Map<String, StoredLocation> liveWarps = new LinkedHashMap<>();
        final Map<UUID, Player> players = new HashMap<>();
        final Map<Inventory, Map<Integer, ItemStack>> slots = new IdentityHashMap<>();
        final Map<String, Material> materialsByName = new HashMap<>();
        final List<Runnable> queued = new ArrayList<>(), retired = new ArrayList<>();
        final List<BooleanSupplier> guards = new ArrayList<>();
        final MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
        final MockedStatic<Material> materials = mockStatic(Material.class, CALLS_REAL_METHODS);
        final MockedConstruction<ItemStack> items;
        final MenuController controller;
        Inventory current = mock(Inventory.class), lastOpened;
        Runnable onClose = () -> {};
        long revision = 1;
        boolean ownerTask;

        Harness() {
            when(configs.file(anyString())).thenAnswer(call -> config(call.getArgument(0)));
            when(configs.revision()).thenAnswer(call -> revision);
            when(player.hasPermission(anyString())).thenAnswer(call -> permissions.getOrDefault(call.getArgument(0), true));
            when(player.canSee(any(Player.class))).thenReturn(true);
            when(player.getOpenInventory()).thenReturn(view); when(view.getTopInventory()).thenAnswer(call -> current);
            doAnswer(call -> { current = call.getArgument(0); lastOpened = current; return null; }).when(player).openInventory(any(Inventory.class));
            doAnswer(call -> { current = mock(Inventory.class); onClose.run(); return null; }).when(player).closeInventory();
            when(messages.configuredLegacy(anyString(), anyString(), anyString())).thenAnswer(call -> call.getArgument(2));
            when(messages.menuLegacy(anyString(), anyMap())).thenAnswer(call -> {
                String text = call.getArgument(0); Map<String, ?> values = call.getArgument(1);
                for (var entry : values.entrySet()) text = text.replace("<" + entry.getKey() + ">", entry.getValue().toString());
                return text;
            });
            when(warps.find(anyString())).thenAnswer(call -> Optional.ofNullable(liveWarps.get(call.getArgument(0))));
            when(warps.list()).thenAnswer(call -> new LinkedHashMap<>(liveWarps));
            doAnswer(call -> { assertTrue(ownerTask, "Teleport request must run on the next owner tick");
                guards.add(call.getArgument(3)); return java.util.concurrent.CompletableFuture.completedFuture(true); })
                    .when(teleports).request(any(), any(), anyString(), any());
            doAnswer(call -> { queued.add(call.getArgument(1)); retired.add(call.getArgument(2)); return null; })
                    .when(scheduler).runLaterEntity(eq(player), any(), any(), eq(1L));
            bukkit.when(() -> Bukkit.createInventory(any(InventoryHolder.class), anyInt(), anyString())).thenAnswer(call -> {
                Inventory inventory = mock(Inventory.class); int size = call.getArgument(1);
                when(inventory.getHolder()).thenReturn(call.getArgument(0)); when(inventory.getSize()).thenReturn(size);
                var contents = new HashMap<Integer, ItemStack>(); slots.put(inventory, contents);
                doAnswer(set -> { contents.put(set.getArgument(0), set.getArgument(1)); return null; })
                        .when(inventory).setItem(anyInt(), any(ItemStack.class));
                return inventory;
            });
            bukkit.when(() -> Bukkit.getWorld("world")).thenReturn(mock(World.class));
            bukkit.when(() -> Bukkit.getPlayer(any(UUID.class))).thenAnswer(call -> players.get(call.getArgument(0)));
            materials.when(() -> Material.matchMaterial(anyString())).thenAnswer(call -> materialsByName.computeIfAbsent(call.getArgument(0), name -> {
                Material icon = mock(Material.class); when(icon.isItem()).thenReturn(true); return icon;
            }));
            items = mockConstruction(ItemStack.class, (stack, context) -> {
                if(context.arguments().getFirst() instanceof Material material)when(stack.getType()).thenReturn(material);
                ItemMeta meta = mock(ItemMeta.class); when(stack.getItemMeta()).thenReturn(meta);
                var name = new java.util.concurrent.atomic.AtomicReference<String>();
                var lore = new java.util.concurrent.atomic.AtomicReference<List<String>>();
                doAnswer(call -> { name.set(call.getArgument(0)); return null; }).when(meta).setDisplayName(anyString());
                when(meta.getDisplayName()).thenAnswer(call -> name.get());
                doAnswer(call -> { lore.set(call.getArgument(0)); return null; }).when(meta).setLore(anyList());
                when(meta.getLore()).thenAnswer(call -> lore.get());
            });
            destination("overworld", "world", 13);
            controller = new MenuController(configs, messages, teleports, scheduler, homes, warps);
        }
        static Player other(String name) { Player p = mock(Player.class); when(p.getUniqueId()).thenReturn(UUID.randomUUID());
            when(p.getName()).thenReturn(name); when(p.isOnline()).thenReturn(true); return p; }
        YamlConfiguration config(String file) { return files.computeIfAbsent(file, key -> new YamlConfiguration()); }
        void destination(String id, String world, int slot) { String root = "destinations." + id + ".";
            worlds.set(root + "world", world); worlds.set(root + "name", id); worlds.set(root + "slot", slot); }
        void warp(String name, StoredLocation location) { liveWarps.put(name, location); }
        void openWarps() { controller.openWarps(player, new LinkedHashMap<>(liveWarps)); }
        PendingRequest pending(Direction direction) { return new PendingRequest(UUID.randomUUID(), UUID.randomUUID(), "Sender",
                player.getUniqueId(), "Owner", direction, Long.MAX_VALUE); }
        ItemStack item(int slot) { return slots.get(current).get(slot); }
        Set<Integer> actionableSlots() { return slots.get(current).entrySet().stream()
                .filter(e -> !Objects.equals(e.getValue().getItemMeta().getDisplayName(), " "))
                .map(Map.Entry::getKey).collect(java.util.stream.Collectors.toSet()); }
        void click(int slot, ClickType click) { click(player, slot, click, false); }
        void click(Player who, int slot, ClickType click, boolean cancelled) {
            var event = mock(InventoryClickEvent.class); when(event.getView()).thenReturn(view);
            when(event.getWhoClicked()).thenReturn(who); when(event.getRawSlot()).thenReturn(slot);
            when(event.getClick()).thenReturn(click); when(event.isCancelled()).thenReturn(cancelled);
            controller.onClick(event); verify(event).setCancelled(true);
        }
        void tick() { assertFalse(queued.isEmpty()); Runnable next = queued.removeFirst();
            ownerTask = true; try { next.run(); } finally { ownerTask = false; } }
        @Override public void close() { items.close(); materials.close(); bukkit.close(); }
    }
}
