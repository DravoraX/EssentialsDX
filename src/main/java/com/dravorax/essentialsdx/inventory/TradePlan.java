package com.dravorax.essentialsdx.inventory;

import java.util.*;
import org.bukkit.inventory.ItemStack;
import static com.dravorax.essentialsdx.kits.KitItems.empty;

/** Pure planning. Give each side the space freed by its own offer before checking capacity. */
final class TradePlan {
    private TradePlan() {}

    record Offer(ItemStack original, int quantity) {
        Offer {
            if (empty(original) || original.getAmount() > original.getMaxStackSize()
                    || quantity < 1 || quantity > original.getAmount()) throw new IllegalArgumentException("Invalid offer");
            original = original.clone();
        }
        ItemStack selected() {
            var item = original.clone();
            item.setAmount(quantity);
            return item;
        }
    }

    record Side(ItemStack[] before, ItemStack[] after) {}
    record Swap(Side left, Side right) {}

    static Optional<Swap> plan(ItemStack[] left, Map<Integer, Offer> giveLeft, int leftMax,
                               ItemStack[] right, Map<Integer, Offer> giveRight, int rightMax) {
        if (giveLeft.isEmpty() && giveRight.isEmpty()) return Optional.empty();
        Side a = side(left, giveLeft, giveRight.values(), leftMax);
        if (a == null) return Optional.empty();
        Side b = side(right, giveRight, giveLeft.values(), rightMax);
        return b == null ? Optional.empty() : Optional.of(new Swap(a, b));
    }

    private static Side side(ItemStack[] slots, Map<Integer, Offer> give, Collection<Offer> take, int max) {
        ItemStack[] next = Arrays.stream(slots).map(i -> empty(i) ? null : i.clone()).toArray(ItemStack[]::new);
        for (var entry : give.entrySet()) {
            int slot = entry.getKey();
            var offer = entry.getValue();
            if (slot < 0 || slot >= slots.length || !offer.original.equals(next[slot])) return null;
            int keep = next[slot].getAmount() - offer.quantity;
            if (keep == 0) next[slot] = null;
            else next[slot].setAmount(keep);
        }
        for (var offer : take) {
            int left = offer.quantity;
            int limit = Math.min(max, offer.original.getMaxStackSize());
            if (limit < 1) return null;
            for (var existing : next) {
                if (left == 0) break;
                if (existing == null || !existing.isSimilar(offer.original)) continue;
                int moved = Math.min(left, Math.max(0, limit - existing.getAmount()));
                existing.setAmount(existing.getAmount() + moved);
                left -= moved;
            }
            for (int i = 0; i < next.length && left > 0; i++) {
                if (next[i] != null) continue;
                next[i] = offer.original.clone();
                next[i].setAmount(Math.min(limit, left));
                left -= next[i].getAmount();
            }
            if (left != 0) return null;
        }
        return new Side(slots, next);
    }
}
