package com.dravorax.essentialsdx.regional;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.kits.KitItems;
import com.dravorax.essentialsdx.kits.storage.KitLedger.Payload;
import java.util.Base64;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

/** One automatic supply entitlement per first shared survival profile. No player command. */
final class RegionalStarterSupplies {
    private static final String ENABLED = "features.first-join-supplies";

    private RegionalStarterSupplies() { }

    static boolean enabled(ConfigurationManager configs) {
        return configs.file(RegionalSettings.FILE).getBoolean(ENABLED, false);
    }

    /** Serialized once on startup, before any asynchronous profile saves. */
    static List<Payload> items(ConfigurationManager configs) {
        if (!enabled(configs)) return List.of();
        return List.of(payload(0, Material.WOODEN_SWORD, 1), payload(1, Material.WOODEN_PICKAXE, 1),
                payload(2, Material.WOODEN_AXE, 1), payload(3, Material.WOODEN_SHOVEL, 1),
                payload(4, Material.WOODEN_HOE, 1), payload(5, Material.COOKED_BEEF, 15));
    }

    private static Payload payload(int slot, Material material, int amount) {
        return new Payload(slot, Base64.getDecoder().decode(KitItems.encode(new ItemStack(material, amount))));
    }
}
