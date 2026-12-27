package com.dravorax.essentialsdx.menu;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.economy.SellService;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.math.BigDecimal;
import java.util.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.junit.jupiter.api.Test;

@SuppressWarnings("try")
class SellSelectionTest {
    private static void field(Object target,String name,Object value)throws Exception {
        var field=target.getClass().getDeclaredField(name); field.setAccessible(true); field.set(target,value);
    }
    @Test void selectionAndCloseNeverOwnMoveRefundOrDropRealItemsAndShortcutsAreCancelled() throws Exception {
        var configs=mock(ConfigurationManager.class); when(configs.file(anyString())).thenReturn(new YamlConfiguration());
        var selling=mock(SellService.class); when(selling.price(any())).thenReturn(BigDecimal.ONE);
        when(selling.quote(anyCollection())).thenReturn(new SellService.Quote(4,1,BigDecimal.valueOf(4))); when(selling.format(any())).thenReturn("$4");
        var messages=mock(MessageService.class); when(messages.menuLegacy(anyString(),anyMap())).thenAnswer(call->call.getArgument(0));
        var controller=new SellMenuController(configs,messages,mock(PlatformScheduler.class),selling);
        UUID owner=UUID.randomUUID(); var player=mock(Player.class); when(player.getUniqueId()).thenReturn(owner);
        var inventory=mock(PlayerInventory.class); when(player.getInventory()).thenReturn(inventory);
        var source=mock(ItemStack.class); var preview=mock(ItemStack.class); when(source.clone()).thenReturn(preview); when(source.getAmount()).thenReturn(4); when(inventory.getItem(0)).thenReturn(source);
        var type=Class.forName("com.dravorax.essentialsdx.menu.SellMenuController$SellSession");
        var constructor=type.getDeclaredConstructor(Set.class,long.class); constructor.setAccessible(true);
        var session=constructor.newInstance(Set.of(10,11),0L);
        var top=mock(Inventory.class); when(top.getHolder()).thenReturn((InventoryHolder)session); when(top.getSize()).thenReturn(54);
        field(session,"inventory",top); field(session,"owner",owner); field(session,"infoSlot",4); field(session,"confirmSlot",48); field(session,"cancelSlot",50);
        var view=mock(InventoryView.class); when(view.getTopInventory()).thenReturn(top);
        var event=mock(InventoryClickEvent.class); when(event.getView()).thenReturn(view); when(event.getWhoClicked()).thenReturn(player);
        when(event.getRawSlot()).thenReturn(54); when(event.getSlot()).thenReturn(0); when(event.getClickedInventory()).thenReturn(inventory); when(event.getClick()).thenReturn(ClickType.LEFT);
        try(var materials=mockStatic(org.bukkit.Material.class, CALLS_REAL_METHODS);
            var created=mockConstruction(ItemStack.class,(mock,context)->when(mock.getItemMeta()).thenReturn(mock(ItemMeta.class)))) {
            var material=mock(org.bukkit.Material.class); when(material.isItem()).thenReturn(true);
            materials.when(()->org.bukkit.Material.matchMaterial(anyString())).thenReturn(material);
            controller.onClick(event); verify(event).setCancelled(true); verify(top).setItem(10,preview);
            verify(source,never()).setAmount(anyInt()); verify(inventory,never()).setItem(anyInt(),any());
            when(event.isShiftClick()).thenReturn(true); controller.onClick(event); verify(event,times(3)).setCancelled(true);
            var close=mock(InventoryCloseEvent.class); when(close.getInventory()).thenReturn(top); when(close.getPlayer()).thenReturn(player); controller.onClose(close);
            verify(inventory,never()).addItem(any(ItemStack[].class)); verify(player,never()).getWorld(); verify(source,never()).setAmount(anyInt());
        }
    }

    @Test void reloadingPricesInvalidatesTheOpenQuoteAndRequiresASeparateConfirmation() {
        var config = mock(ConfigurationManager.class);
        var revision = new java.util.concurrent.atomic.AtomicLong(3);
        when(config.revision()).thenAnswer(call -> revision.get());
        when(config.file(anyString())).thenReturn(new YamlConfiguration());
        var messages = mock(MessageService.class);
        when(messages.configuredLegacy(anyString(), anyString(), anyString())).thenReturn("Sell");
        var scheduler = mock(PlatformScheduler.class);
        doAnswer(call -> {
            call.<Runnable>getArgument(1).run();
            return null;
        }).when(scheduler).runLaterEntity(any(), any(), any(), anyLong());
        var selling = mock(SellService.class);
        when(selling.quote(anyCollection())).thenAnswer(call -> new SellService.Quote(4, 1,
                BigDecimal.valueOf(revision.get() == 3 ? 400 : 200)));
        when(selling.format(any())).thenAnswer(call -> "$" + call.getArgument(0));
        var controller = new SellMenuController(config, messages, scheduler, selling);
        var player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.hasPermission("essentialsdx.command.sell")).thenReturn(true);
        var top = mock(Inventory.class);
        when(top.getSize()).thenReturn(54);
        var view = mock(InventoryView.class);
        when(view.getTopInventory()).thenReturn(top);
        when(player.getOpenInventory()).thenReturn(view);
        var click = mock(InventoryClickEvent.class);
        when(click.getView()).thenReturn(view);
        when(click.getWhoClicked()).thenReturn(player);
        when(click.getRawSlot()).thenReturn(48);
        when(click.getClick()).thenReturn(ClickType.LEFT);

        try (var bukkit = mockStatic(org.bukkit.Bukkit.class);
             var materials = mockStatic(org.bukkit.Material.class, CALLS_REAL_METHODS);
             var stacks = mockConstruction(ItemStack.class, (item, context) ->
                     when(item.getItemMeta()).thenReturn(mock(ItemMeta.class)))) {
            var material = mock(org.bukkit.Material.class);
            when(material.isItem()).thenReturn(true);
            materials.when(() -> org.bukkit.Material.matchMaterial(anyString())).thenReturn(material);
            bukkit.when(() -> org.bukkit.Bukkit.createInventory(any(InventoryHolder.class), eq(54), eq("Sell")))
                    .thenAnswer(call -> {
                        when(top.getHolder()).thenReturn(call.getArgument(0));
                        return top;
                    });
            controller.open(player);
            verify(messages).menuLegacy(eq("summary"), eq(Map.of("items", 4, "stacks", 1, "value", "$400")));

            revision.incrementAndGet();
            controller.onClick(click);
            controller.onClick(click);
            verify(selling, never()).sellAsync(any(), any(), anyString(), any(), any(), any());
            verify(messages).send(eq(player), eq("economy.failed"), argThat(args -> args.get("reason").toString().contains("Reopen /sell")));
            verify(player).closeInventory();

            controller.open(player);
            verify(messages).menuLegacy(eq("summary"), eq(Map.of("items", 4, "stacks", 1, "value", "$200")));
            controller.onClick(click);
            verify(selling).sellAsync(eq(player), any(), eq("essentialsdx.command.sell"), any(), any(), any());
        }
    }
}
