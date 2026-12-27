package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.kits.KitItems;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

class RegionalStarterSuppliesTest {
    @Test void optInSuppliesAreExactlyFiveWoodenToolsAndFifteenSteak() {
        var configs = mock(ConfigurationManager.class);
        var region = new YamlConfiguration();
        when(configs.file(RegionalSettings.FILE)).thenReturn(region);
        assertTrue(RegionalStarterSupplies.items(configs).isEmpty());

        var supplies = new ArrayList<List<?>>();
        region.set("features.first-join-supplies", true);
        try (var items = mockConstruction(ItemStack.class, (item, context) -> supplies.add(context.arguments()));
             var codec = mockStatic(KitItems.class)) {
            codec.when(() -> KitItems.encode(any(ItemStack.class))).thenReturn("AQ==");
            assertEquals(6, RegionalStarterSupplies.items(configs).size());
            assertEquals(6, items.constructed().size());
        }
        assertEquals(List.of(
                List.of(Material.WOODEN_SWORD, 1),
                List.of(Material.WOODEN_PICKAXE, 1),
                List.of(Material.WOODEN_AXE, 1),
                List.of(Material.WOODEN_SHOVEL, 1),
                List.of(Material.WOODEN_HOE, 1),
                List.of(Material.COOKED_BEEF, 15)), supplies);
    }
}
