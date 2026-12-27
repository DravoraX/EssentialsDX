package com.dravorax.essentialsdx.menu;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.module.ModuleManager;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.junit.jupiter.api.Test;

class AdminPaginationRegressionTest {
    @Test void twentySevenSlotAdminLayoutPaginatesEveryModule() throws Exception {
        var file = new YamlConfiguration(); file.set("size", 27);
        var configs = mock(ConfigurationManager.class); when(configs.file(anyString())).thenReturn(file);
        var modules = new ModuleManager(configs); modules.reload();
        var messages = mock(MessageService.class);
        when(messages.configuredLegacy(anyString(), anyString(), anyString())).thenReturn("Admin");
        when(messages.menuLegacy(anyString(), anyMap())).thenReturn("Item");
        var player = mock(Player.class); when(player.hasPermission(anyString())).thenReturn(true);
        var holder = new AtomicReference<InventoryHolder>(); var inventory = mock(Inventory.class);
        try (var bukkit = mockStatic(Bukkit.class); var materials = mockStatic(Material.class);
             var items = mockConstruction(ItemStack.class, (stack, context) -> when(stack.getItemMeta()).thenReturn(mock(ItemMeta.class)))) {
            bukkit.when(() -> Bukkit.createInventory(any(InventoryHolder.class), eq(27), anyString())).thenAnswer(c -> {
                holder.set(c.getArgument(0)); return inventory;
            });
            materials.when(() -> Material.matchMaterial(anyString())).thenAnswer(c -> {
                var icon = mock(Material.class); when(icon.isItem()).thenReturn(true); return icon;
            });
            var controller = new AdminMenuController(configs, modules, messages, mock(PlatformScheduler.class)); controller.open(player);
            var field = holder.get().getClass().getDeclaredField("actions"); field.setAccessible(true);
            var displayed = (Map<?, ?>) field.get(holder.get());
            assertEquals(23, displayed.size());
            var allModules = new java.util.HashSet<Object>(displayed.values());
            var nextPage = AdminMenuController.class.getDeclaredMethod("openPage", Player.class, int.class); nextPage.setAccessible(true);
            nextPage.invoke(controller, player, 1);
            allModules.addAll(((Map<?, ?>) field.get(holder.get())).values());
            assertEquals(java.util.Set.of(ModuleManager.Module.values()), allModules);
            assertFalse(displayed.containsValue(ModuleManager.Module.MAINTENANCE));
            assertFalse(displayed.containsValue(ModuleManager.Module.IP_BANS));
        }
    }
}
