package com.dravorax.essentialsdx.kits;

import com.dravorax.essentialsdx.kits.storage.KitLedger;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.bukkit.entity.Player;

/** Owner-thread entry points used by the shared kit menus. */
public interface KitActions {
    void tell(Player player, String key);
    void tell(Player player, String key, Map<String, ?> values);
    void snapshot(Player player, Consumer<KitLedger.PlayerSnapshot> ready);
    List<KitItems.Stack> items(Player player, KitCatalog.Kit kit, int tier);
    void grant(Player player, String id, boolean upgrade, long reviewedRevision, int reviewedTier);
    void claim(Player player);
    void review(Player staff, UUID target);
}
