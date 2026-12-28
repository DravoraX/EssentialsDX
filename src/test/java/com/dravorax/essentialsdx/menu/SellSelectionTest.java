package com.dravorax.essentialsdx.menu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.economy.SellService;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.math.BigDecimal;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.junit.jupiter.api.Test;

@SuppressWarnings("try")
class SellSelectionTest {
    private static final BigDecimal VALUE = new BigDecimal("4.00");
    private static final String PERMISSION = "essentialsdx.command.sell";

    @Test
    void moveControlsSelectAndRemovePreviewsWithoutTouchingNativeItems() {
        var harness = new Harness();
        var preview = mock(ItemStack.class);
        when(harness.source.clone()).thenReturn(preview);
        harness.withOpenChest(() -> {
            harness.click(54, ClickType.SHIFT_LEFT);
            verify(harness.chest).setItem(0, preview);
            verify(harness.messages).menuLegacy(eq("Total <value>"), argThat(values -> "$4.00".equals(values.get("value"))));

            harness.click(0, ClickType.NUMBER_KEY);
            verify(harness.chest, never()).setItem(0, null);
            var drag = mock(InventoryDragEvent.class);
            when(drag.getView()).thenReturn(harness.chestView);
            when(drag.getWhoClicked()).thenReturn(harness.player);
            when(drag.getRawSlots()).thenReturn(Set.of(1, 53));
            harness.controller.onDrag(drag);
            verify(drag).setCancelled(true);

            harness.click(0, ClickType.SHIFT_LEFT);
            verify(harness.chest).setItem(0, null);
            harness.closeChest();
            harness.runQueued();

            verify(harness.selling, never()).sellAsync(any(), any(), anyString(), any(), any(), any());
            verify(harness.source, never()).setAmount(anyInt());
            verify(harness.inventory, never()).setItem(anyInt(), any());
            verify(harness.inventory, never()).addItem(any(ItemStack[].class));
        });
    }

    @Test
    void closingSubmitsExactlyOnceAndSuppliesTheOriginalPlayerStack() {
        var harness = new Harness();
        harness.withOpenChest(() -> {
            doAnswer(call -> {
                var stacks = call.<Supplier<List<ItemStack>>>getArgument(1);
                assertEquals(List.of(harness.source), stacks.get());
                assertTrue(call.<BooleanSupplier>getArgument(3).getAsBoolean());
                call.<Runnable>getArgument(4).run();
                return null;
            }).when(harness.selling).sellAsync(eq(harness.player), any(), eq(PERMISSION), any(), any(), any());
            harness.click(54, ClickType.LEFT);
            harness.closeChest();
            harness.closeChest();
            verify(harness.selling, never()).sellAsync(any(), any(), anyString(), any(), any(), any());

            harness.runQueued();

            verify(harness.selling).sellAsync(eq(harness.player), any(), eq(PERMISSION), any(), any(), any());
            verify(harness.player, never()).closeInventory();
        });
    }

    @Test
    void rapidConfirmClicksAndTheResultingCloseCannotSubmitTwice() {
        var harness = new Harness();
        harness.withOpenChest(() -> {
            harness.click(54, ClickType.LEFT);
            harness.click(53, ClickType.LEFT);
            harness.click(53, ClickType.RIGHT);

            verify(harness.player, never()).closeInventory();
            harness.runQueued();

            verify(harness.player).closeInventory();
            verify(harness.selling, times(1)).sellAsync(eq(harness.player), any(), eq(PERMISSION), any(), any(), any());
        });
    }

    @Test
    void disconnectBeforeCloseSubmissionKeepsItemsUnsold() {
        var harness = new Harness();
        harness.withOpenChest(() -> {
            harness.click(54, ClickType.LEFT);
            harness.closeChest();
            when(harness.player.isOnline()).thenReturn(false);
            harness.runQueued();

            verify(harness.selling, never()).sellAsync(any(), any(), anyString(), any(), any(), any());
        });
    }

    @Test
    void aPriceReloadBeforeCloseSubmissionKeepsItemsUnsold() {
        var harness = new Harness();
        harness.withOpenChest(() -> {
            harness.click(54, ClickType.LEFT);
            harness.closeChest();
            when(harness.configurations.revision()).thenReturn(2L);
            harness.runQueued();

            verify(harness.selling, never()).sellAsync(any(), any(), anyString(), any(), any(), any());
        });
    }

    @Test
    void changingASelectedStackBeforeCloseSubmissionKeepsItemsUnsold() {
        var harness = new Harness();
        harness.withOpenChest(() -> {
            harness.click(54, ClickType.LEFT);
            harness.closeChest();
            when(harness.inventory.getItem(0)).thenReturn(mock(ItemStack.class));
            harness.runQueued();

            verify(harness.selling, never()).sellAsync(any(), any(), anyString(), any(), any(), any());
        });
    }

    @Test
    void replacingTheSellChestWithAnotherMenuKeepsItemsUnsold() {
        var harness = new Harness();
        harness.withOpenChest(() -> {
            harness.click(54, ClickType.LEFT);
            harness.closeChest();
            var otherMenu = mock(InventoryView.class);
            var otherChest = mock(Inventory.class);
            when(otherMenu.getTopInventory()).thenReturn(otherChest);
            when(harness.player.getOpenInventory()).thenReturn(otherMenu);
            harness.runQueued();

            verify(harness.selling, never()).sellAsync(any(), any(), anyString(), any(), any(), any());
        });
    }

    private static final class Harness {
        final ConfigurationManager configurations = mock(ConfigurationManager.class);
        final SellService selling = mock(SellService.class);
        final MessageService messages = mock(MessageService.class);
        final PlatformScheduler scheduler = mock(PlatformScheduler.class);
        final Player player = mock(Player.class);
        final PlayerInventory inventory = mock(PlayerInventory.class);
        final Inventory chest = mock(Inventory.class);
        final InventoryView chestView = mock(InventoryView.class);
        final InventoryView closedView = mock(InventoryView.class);
        final ItemStack source = mock(ItemStack.class);
        final ArrayDeque<Runnable> queued = new ArrayDeque<>();
        final SellMenuController controller = new SellMenuController(configurations, messages, scheduler, selling);

        Harness() {
            var config = new YamlConfiguration();
            config.set("confirm-lore", List.of("Total <value>"));
            when(configurations.file(anyString())).thenReturn(config);
            when(configurations.revision()).thenReturn(1L);
            when(selling.price(any())).thenReturn(BigDecimal.ONE);
            when(selling.enabled()).thenReturn(true);
            when(selling.quote(any())).thenAnswer(call -> call.<Collection<ItemStack>>getArgument(0).isEmpty()
                    ? new SellService.Quote(0, 0, BigDecimal.ZERO) : new SellService.Quote(4, 1, VALUE));
            when(selling.format(VALUE)).thenReturn("$4.00");
            when(selling.format(BigDecimal.ZERO)).thenReturn("$0");
            when(messages.configuredLegacy(anyString(), anyString(), anyString())).thenReturn("Sell Items");
            when(messages.menuLegacy(anyString(), anyMap())).thenAnswer(call -> call.getArgument(0));
            when(player.getUniqueId()).thenReturn(UUID.randomUUID());
            when(player.isOnline()).thenReturn(true);
            when(player.hasPermission(PERMISSION)).thenReturn(true);
            when(player.getInventory()).thenReturn(inventory);
            when(inventory.getItem(0)).thenReturn(source);
            when(source.getAmount()).thenReturn(4);
            when(source.getType()).thenReturn(Material.IRON_INGOT);
            when(source.clone()).thenReturn(source);
            when(chest.getSize()).thenReturn(54);
            when(chestView.getTopInventory()).thenReturn(chest);
            when(chestView.getBottomInventory()).thenReturn(inventory);
            var crafting = mock(CraftingInventory.class);
            when(crafting.getSize()).thenReturn(5);
            when(closedView.getTopInventory()).thenReturn(crafting);
            when(player.getOpenInventory()).thenReturn(closedView);
            doAnswer(call -> {
                when(player.getOpenInventory()).thenReturn(chestView);
                return chestView;
            }).when(player).openInventory(chest);
            doAnswer(call -> {
                closeChest();
                return null;
            }).when(player).closeInventory();
            doAnswer(call -> {
                queued.add(call.getArgument(1));
                return null;
            }).when(scheduler).runLaterEntity(eq(player), any(), any(), eq(1L));
        }

        void withOpenChest(Runnable test) {
            try (var bukkit = mockStatic(Bukkit.class);
                 var materials = mockStatic(Material.class, CALLS_REAL_METHODS);
                 var stacks = mockConstruction(ItemStack.class,
                         (stack, context) -> when(stack.getItemMeta()).thenReturn(mock(ItemMeta.class)))) {
                var material = mock(Material.class);
                when(material.isItem()).thenReturn(true);
                materials.when(() -> Material.matchMaterial(anyString())).thenReturn(material);
                bukkit.when(() -> Bukkit.createInventory(any(InventoryHolder.class), eq(54), eq("Sell Items")))
                        .thenAnswer(call -> {
                            when(chest.getHolder()).thenReturn(call.getArgument(0));
                            return chest;
                        });
                controller.open(player);
                test.run();
            }
        }

        void click(int rawSlot, ClickType click) {
            var event = mock(InventoryClickEvent.class);
            when(event.getView()).thenReturn(chestView);
            when(event.getWhoClicked()).thenReturn(player);
            when(event.getRawSlot()).thenReturn(rawSlot);
            when(event.getClickedInventory()).thenReturn(rawSlot < 54 ? chest : inventory);
            when(event.getSlot()).thenReturn(rawSlot < 54 ? rawSlot : rawSlot - 54);
            when(event.getClick()).thenReturn(click);
            when(event.isLeftClick()).thenReturn(click.isLeftClick());
            when(event.isRightClick()).thenReturn(click.isRightClick());
            when(event.isShiftClick()).thenReturn(click.isShiftClick());
            controller.onClick(event);
            verify(event).setCancelled(true);
        }

        void closeChest() {
            var event = mock(InventoryCloseEvent.class);
            when(event.getInventory()).thenReturn(chest);
            when(event.getPlayer()).thenReturn(player);
            when(event.getView()).thenReturn(chestView);
            controller.onClose(event);
            when(player.getOpenInventory()).thenReturn(closedView);
        }

        void runQueued() {
            while (!queued.isEmpty()) queued.remove().run();
        }
    }
}
