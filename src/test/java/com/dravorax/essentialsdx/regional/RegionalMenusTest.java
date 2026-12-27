package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.*;
import java.util.concurrent.atomic.*;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.junit.jupiter.api.Test;

class RegionalMenusTest {
    @Test void twoRegionLayoutIsSpacedAndRapidClicksCannotDoubleSubmit() throws Exception {
        var yaml = RegionalSettingsTest.defaults(); yaml.set("destinations.eu-overworld.enabled",true); yaml.set("destinations.sa-overworld.enabled",true);
        var configs=mock(ConfigurationManager.class); when(configs.file(anyString())).thenReturn(yaml);
        var messages=mock(MessageService.class); when(messages.legacy(anyString(),anyMap())).thenReturn("Regions"); when(messages.menuLegacy(anyString(),anyMap())).thenReturn("Item");
        var actor=mock(Player.class); when(actor.getUniqueId()).thenReturn(UUID.randomUUID()); when(actor.isOnline()).thenReturn(true); when(actor.hasPermission(anyString())).thenReturn(true);
        var scheduler=mock(PlatformScheduler.class); var actions=new ArrayList<Runnable>(); doAnswer(call->{actions.add(call.getArgument(1));return null;}).when(scheduler).runEntity(any(),any(),any());
        var travel=mock(RegionalTravel.class); var inventory=mock(Inventory.class); var view=mock(InventoryView.class); when(view.getTopInventory()).thenReturn(inventory); when(actor.getOpenInventory()).thenReturn(view);
        var spawns=mock(RegionalSpawns.class); var session=new Object();
        when(spawns.stamp(actor)).thenReturn(session);when(spawns.stamp(actor.getUniqueId())).thenReturn(session);
        var settings=RegionalSettings.parse(yaml); var menu=new RegionalMenus(settings,configs,messages,scheduler,travel,spawns);
        try(var bukkit=mockStatic(Bukkit.class);var materials=mockStatic(Material.class);var stacks=mockConstruction(ItemStack.class,(stack,context)->when(stack.getItemMeta()).thenReturn(mock(ItemMeta.class)))) {
            bukkit.when(()->Bukkit.createInventory(any(InventoryHolder.class),eq(54),anyString())).thenAnswer(call->{when(inventory.getHolder()).thenReturn(call.getArgument(0));return inventory;});
            var icon=mock(Material.class);when(icon.isItem()).thenReturn(true);materials.when(()->Material.matchMaterial(anyString())).thenReturn(icon);
            menu.open(actor,"SPAWN");
            var field=inventory.getHolder().getClass().getDeclaredField("actions");field.setAccessible(true);assertEquals(Set.of(20,24,49),((Map<?,?>)field.get(inventory.getHolder())).keySet());
            var event=mock(InventoryClickEvent.class);when(event.getView()).thenReturn(view);when(event.getWhoClicked()).thenReturn(actor);when(event.getRawSlot()).thenReturn(20);when(event.getClick()).thenReturn(ClickType.LEFT);
            menu.click(event);menu.click(event);verify(event,times(2)).setCancelled(true);assertEquals(1,actions.size());actions.getFirst().run();
            verify(spawns,times(1)).go(eq(actor),eq("SPAWN"),any(),any());
            var drag=mock(InventoryDragEvent.class);when(drag.getView()).thenReturn(view);menu.drag(drag);verify(drag).setCancelled(true);
        }
    }
    @Test void permissionFiltersCardsAndStaleViewCannotScheduleAction() throws Exception {
        var yaml=RegionalSettingsTest.defaults();yaml.set("destinations.eu-overworld.enabled",true);yaml.set("destinations.eu-overworld.permission","rank.eu");
        var settings=RegionalSettings.parse(yaml);var configs=mock(ConfigurationManager.class);when(configs.file(anyString())).thenReturn(yaml);
        var messages=mock(MessageService.class);when(messages.legacy(anyString(),anyMap())).thenReturn("Regions");when(messages.menuLegacy(anyString(),anyMap())).thenReturn("Item");
        var actor=mock(Player.class);when(actor.getUniqueId()).thenReturn(UUID.randomUUID());var scheduler=mock(PlatformScheduler.class);var inventory=mock(Inventory.class);var view=mock(InventoryView.class);when(view.getTopInventory()).thenReturn(inventory);
        var spawns=mock(RegionalSpawns.class); var session=new Object();
        when(spawns.stamp(actor)).thenReturn(session);when(spawns.stamp(actor.getUniqueId())).thenReturn(session);
        var menu=new RegionalMenus(settings,configs,messages,scheduler,mock(RegionalTravel.class),spawns);
        try(var bukkit=mockStatic(Bukkit.class);var materials=mockStatic(Material.class);var stacks=mockConstruction(ItemStack.class,(stack,context)->when(stack.getItemMeta()).thenReturn(mock(ItemMeta.class)))) {
            bukkit.when(()->Bukkit.createInventory(any(InventoryHolder.class),eq(54),anyString())).thenAnswer(call->{when(inventory.getHolder()).thenReturn(call.getArgument(0));return inventory;});
            var icon=mock(Material.class);when(icon.isItem()).thenReturn(true);materials.when(()->Material.matchMaterial(anyString())).thenReturn(icon);
            menu.open(actor,"RTP");var field=inventory.getHolder().getClass().getDeclaredField("actions");field.setAccessible(true);assertEquals(Set.of(49),((Map<?,?>)field.get(inventory.getHolder())).keySet());
            when(configs.revision()).thenReturn(1L);var event=mock(InventoryClickEvent.class);when(event.getView()).thenReturn(view);when(event.getWhoClicked()).thenReturn(actor);when(event.getRawSlot()).thenReturn(49);when(event.getClick()).thenReturn(ClickType.LEFT);menu.click(event);
            verify(event).setCancelled(true);verifyNoInteractions(scheduler);
        }
    }
}
