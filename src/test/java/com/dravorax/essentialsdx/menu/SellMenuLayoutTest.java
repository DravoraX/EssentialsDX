package com.dravorax.essentialsdx.menu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class SellMenuLayoutTest {
    @Test
    void depositSlotsExcludeControlsAndOutOfBoundsValues() {
        assertEquals(Set.of(10, 11), SellMenuController.safeDepositSlots(
                27, List.of(-1, 4, 10, 11, 21, 23, 27, 53), Set.of(4, 21, 23)));
    }

    @Test
    void smallMenuFallbackNeverExceedsItsInventory() {
        final Set<Integer> slots = SellMenuController.safeDepositSlots(27, List.of(), Set.of(4, 21, 23));
        assertFalse(slots.isEmpty());
        assertTrue(slots.stream().allMatch(slot -> slot >= 0 && slot < 27));
        assertTrue(java.util.Collections.disjoint(slots, Set.of(4, 21, 23)));
    }

    @Test
    void controlsNeverOverlapEvenWhenAllConfiguredAtTheSameSlot() {
        final Set<Integer> occupied = new HashSet<>();
        assertEquals(4, SellMenuController.controlSlot(4, 27, occupied));
        assertEquals(26, SellMenuController.controlSlot(4, 27, occupied));
        assertEquals(25, SellMenuController.controlSlot(4, 27, occupied));
        assertEquals(3, occupied.size());
    }

    @Test
    void entirelyInvalidDepositLayoutGetsSafeFallbackSlots() {
        final Set<Integer> slots = SellMenuController.safeDepositSlots(
                54, List.of(-1, 54, 4, 48, 50), Set.of(4, 48, 50));
        assertEquals(21, slots.size());
        assertTrue(java.util.Collections.disjoint(slots, Set.of(4, 48, 50)));
    }
}
