package com.dravorax.essentialsdx.inventory;

import java.util.*;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class TradePlanTest {
    private static final Material TYPE = mock(Material.class);
    private static final class Stack extends ItemStack {
        private final int tag;
        Stack(int tag, int count) { this.tag = tag; setAmount(count); }
        @Override public Material getType() { return TYPE; }
        @Override public int getMaxStackSize() { return 64; }
        @Override public boolean isSimilar(ItemStack item) { return item instanceof Stack s && s.tag == tag; }
        @Override public boolean equals(Object item) { return item instanceof Stack s && isSimilar(s) && getAmount() == s.getAmount(); }
        @Override public int hashCode() { return Objects.hash(tag,getAmount()); }
        @Override public Stack clone() { return new Stack(tag,getAmount()); }
        @Override public String toString() { return tag + " x " + getAmount(); }
    }

    @Test void fullInventoriesCanExchangeUsingOnlyVacatedSlots() {
        var a = new ItemStack[]{new Stack(1,64)};
        var b = new ItemStack[]{new Stack(2,16)};
        var plan = TradePlan.plan(a,Map.of(0,new TradePlan.Offer(a[0],64)),64,b,
                Map.of(0,new TradePlan.Offer(b[0],16)),64).orElseThrow();
        assertArrayEquals(a,plan.right().after());
        assertArrayEquals(b,plan.left().after());
        assertNotSame(b[0],plan.left().after()[0]);
    }

    @Test void fullReceiverAndChangedOfferFailWithoutTouchingEitherSide() {
        var a = new ItemStack[]{new Stack(1,64)};
        var b = new ItemStack[]{new Stack(2,16)};
        var give = Map.of(0,new TradePlan.Offer(a[0],1));
        assertTrue(TradePlan.plan(a,give,64,b,Map.of(),64).isEmpty());
        assertEquals(64,a[0].getAmount());
        assertEquals(16,b[0].getAmount());
        b[0] = null;
        a[0].setAmount(63);
        assertTrue(TradePlan.plan(a,give,64,b,Map.of(),64).isEmpty());
        a[0] = new Stack(3,64);
        assertTrue(TradePlan.plan(a,give,64,b,Map.of(),64).isEmpty());
        assertTrue(TradePlan.plan(a,Map.of(),64,b,Map.of(),64).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> new TradePlan.Offer(a[0],65));
    }

    @Test void partialOffersMergeOnlyMatchingMetadataAndRespectBothLimits() {
        var a = new ItemStack[]{new Stack(1,64)};
        var b = new ItemStack[]{new Stack(2,3),new Stack(1,14),null,null};
        var swap = TradePlan.plan(a,Map.of(0,new TradePlan.Offer(a[0],21)),64,b,Map.of(),16).orElseThrow();
        assertArrayEquals(new ItemStack[]{new Stack(2,3),new Stack(1,16),new Stack(1,16),new Stack(1,3)},swap.right().after());
        assertEquals(43,swap.left().after()[0].getAmount());
        assertEquals(64,a[0].getAmount());
        assertEquals(14,b[1].getAmount());
    }

    @Test void randomizedSwapsConserveItemsIncludingMetadataAndNeverExceedCapacity() {
        var rng = new Random(3236);
        for (int i = 0; i < 1000; i++) {
            ItemStack[][] before = new ItemStack[2][9];
            var offers = List.of(new LinkedHashMap<Integer,TradePlan.Offer>(), new LinkedHashMap<Integer,TradePlan.Offer>());
            for (int s=0; s<2; s++) for (int j=0; j<9; j++) {
                if (rng.nextInt(4)==0) continue;
                var slot = new Stack(rng.nextInt(4),rng.nextInt(1,65));
                before[s][j] = slot;
                if (rng.nextBoolean()) offers.get(s).put(j,new TradePlan.Offer(slot,rng.nextInt(1,slot.getAmount()+1)));
            }
            int[] expected = totals(before);
            var swap = TradePlan.plan(before[0],offers.get(0),64,before[1],offers.get(1),64);
            assertArrayEquals(expected,totals(before));
            swap.ifPresent(x -> assertArrayEquals(expected,totals(x.left().after(),x.right().after())));
        }
    }
    private static int[] totals(ItemStack[]... slots) {
        int[] counts = new int[4];
        for (var items : slots) for (var item : items) if (item instanceof Stack stack) {
            assertTrue(stack.getAmount() > 0 && stack.getAmount() <= 64);
            counts[stack.tag] += stack.getAmount();
        }
        return counts;
    }
}
