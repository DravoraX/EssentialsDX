package com.dravorax.essentialsdx.menu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class MenuSlotsTest {
    @Test void resizedFooterControlsRemainDistinctAndNeverHideContent() {
        var file = new org.bukkit.configuration.file.YamlConfiguration();
        var defaults = java.util.Map.of("overview", 4, "previous", 45, "close", 49, "next", 53);
        for (int size : List.of(27, 36, 45, 54)) {
            var controls = MenuSlots.controls(file, size, defaults);
            assertEquals(4, new java.util.HashSet<>(controls.values()).size());
            var reserved = java.util.Set.copyOf(controls.values());
            var slots = MenuSlots.content(List.of(4, 10, 12, 49, 53), size, reserved);
            assertFalse(slots.isEmpty());
            assertTrue(java.util.Collections.disjoint(slots, reserved));
        }
    }

    @Test void collidingConfiguredControlsAreAssignedSeparateSlots() {
        var file = new org.bukkit.configuration.file.YamlConfiguration();
        for (String key : List.of("confirm", "cancel", "close")) file.set(key + "-slot", 4);
        var result = MenuSlots.controls(file, 27, java.util.Map.of("confirm", 30, "cancel", 32, "close", 49));
        assertEquals(3, new java.util.HashSet<>(result.values()).size());
    }
    @Test
    void emptyAndInvalidLayoutsRemainInsideEverySupportedSize() {
        for (final int size : List.of(27, 36, 45, 54)) {
            for (final List<Integer> configured : List.of(List.<Integer>of(), List.of(-1, 54, 200))) {
                final List<Integer> result = MenuSlots.content(configured, size);
                assertFalse(result.isEmpty());
                assertTrue(result.stream().allMatch(slot -> slot >= 0 && slot < size));
            }
        }
        assertEquals(List.of(10, 12, 14, 16), MenuSlots.content(List.of(), 27));
    }

    @Test
    void validCustomOrderIsPreservedAndDuplicatesRemoved() {
        assertEquals(List.of(24, 3), MenuSlots.content(List.of(24, 3, -1, 24, 53), 27));
    }
}
