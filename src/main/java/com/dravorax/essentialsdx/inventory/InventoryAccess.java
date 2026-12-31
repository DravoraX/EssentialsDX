package com.dravorax.essentialsdx.inventory;

import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.*;
import java.util.function.*;
import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.*;
import static com.dravorax.essentialsdx.kits.KitItems.empty;

/** A regional lease alone is insufficient. A reconnect or rollback must also invalidate old menus. */
record InventoryAccess(PlatformScheduler scheduler, Function<UUID, Object> session, Predicate<Player> busy) {
    Object token(Player player) {
        return player != null && player.isOnline() ? session.apply(player.getUniqueId()) : null;
    }

    boolean current(Player player, Object captured) {
        return captured != null && captured.equals(token(player));
    }

    boolean owns(Player player) {
        if (!scheduler.isFolia()) return Bukkit.isPrimaryThread();
        try {
            return (boolean) Bukkit.class.getMethod("isOwnedByCurrentRegion", Entity.class).invoke(null, player);
        } catch (ReflectiveOperationException unavailable) {
            return false;
        }
    }

    boolean available(Player player) {
        return !player.isDead() && !busy.test(player) && empty(player.getItemOnCursor());
    }

    static boolean idle(Player player) {
        Inventory top = player.getOpenInventory().getTopInventory();
        return top instanceof CraftingInventory && top.getSize() == 5 && Arrays.stream(top.getContents()).allMatch(i -> empty(i));
    }

    static ItemStack[] copy(Inventory inventory, int slots) {
        ItemStack[] result = new ItemStack[slots];
        for (int i = 0; i < slots; i++) {
            var item = inventory.getItem(i);
            if (!empty(item)) result[i] = item.clone();
        }
        return result;
    }

    static void replace(Inventory inventory, ItemStack[] items) {
        for (int i = 0; i < items.length; i++) {
            var before = inventory.getItem(i);
            if (!Objects.equals(empty(before) ? null : before, items[i]))
                inventory.setItem(i, items[i] == null ? null : items[i].clone());
        }
        if (!Arrays.equals(copy(inventory, items.length), items)) throw new IllegalStateException("Inventory rejected edit");
    }
}
