package com.dravorax.essentialsdx.menu;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.when;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.economy.SellService;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.math.BigDecimal;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.junit.jupiter.api.Test;

@SuppressWarnings("try")
class SellMenuLayoutTest {
    @Test
    void opensADoubleChestWithOnlyABottomRightConfirmButton() {
        var config = new YamlConfiguration();
        config.set("size", 27);
        config.set("fill-unused-slots", true);
        config.set("confirm-slot", 12);
        config.set("summary-slot", 4);
        config.set("cancel-slot", 18);
        var configurations = mock(ConfigurationManager.class);
        when(configurations.file(anyString())).thenReturn(config);
        var messages = mock(MessageService.class);
        when(messages.configuredLegacy(anyString(), anyString(), anyString())).thenReturn("Sell Items");
        when(messages.menuLegacy(anyString(), anyMap())).thenAnswer(call -> call.getArgument(0));
        var selling = mock(SellService.class);
        when(selling.quote(any())).thenReturn(new SellService.Quote(0, 0, BigDecimal.ZERO));
        when(selling.format(BigDecimal.ZERO)).thenReturn("$0");

        var chest = mock(Inventory.class);
        when(chest.getSize()).thenReturn(54);
        var player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        var previousView = mock(InventoryView.class);
        when(previousView.getTopInventory()).thenReturn(mock(Inventory.class));
        when(player.getOpenInventory()).thenReturn(previousView);
        var controller = new SellMenuController(configurations, messages, mock(PlatformScheduler.class), selling);
        try (var bukkit = mockStatic(Bukkit.class);
             var materials = mockStatic(Material.class, CALLS_REAL_METHODS);
             var stacks = mockConstruction(ItemStack.class,
                     (stack, context) -> when(stack.getItemMeta()).thenReturn(mock(ItemMeta.class)))) {
            var material = mock(Material.class);
            when(material.isItem()).thenReturn(true);
            materials.when(() -> Material.matchMaterial(anyString())).thenReturn(material);
            bukkit.when(() -> Bukkit.createInventory(any(InventoryHolder.class), eq(54), eq("Sell Items")))
                    .thenReturn(chest);

            controller.open(player);

            bukkit.verify(() -> Bukkit.createInventory(any(InventoryHolder.class), eq(54), eq("Sell Items")));
            verify(chest).setItem(eq(53), any(ItemStack.class));
            verify(chest, times(1)).setItem(anyInt(), any());
            verify(player).openInventory(chest);
        }
    }
}
