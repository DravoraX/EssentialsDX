package com.dravorax.essentialsdx.menu;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class HomeMenuLayoutTest {
    @Test void fiveSlotsAreCenteredWithAlignedDyes() {
        var pairs = HomeMenuLayout.pairs(List.of(), 36, 5, Set.of(4, 27, 31, 35));
        assertEquals(List.of(11, 12, 13, 14, 15), pairs.stream().map(HomeMenuLayout.Pair::home).toList());
        assertEquals(List.of(20, 21, 22, 23, 24), pairs.stream().map(HomeMenuLayout.Pair::manage).toList());
    }
    @Test void allowanceExpandsWithoutHidingOldHomes() {
        assertEquals(5, HomeMenuLayout.visibleCount(1, 5, 5));
        assertEquals(7, HomeMenuLayout.visibleCount(1, 7, 5));
        assertEquals(8, HomeMenuLayout.visibleCount(8, 3, 5));
        assertEquals(6, HomeMenuLayout.visibleCount(5, Integer.MAX_VALUE, 5));
        assertEquals(0, HomeMenuLayout.visibleCount(0, 0, 5));
        assertEquals(7, HomeMenuLayout.pairs(List.of(), 36, 7, Set.of()).size());
    }
    @Test void invalidCustomPairsCannotOverlapEachOtherOrFooter() {
        var pairs = HomeMenuLayout.pairs(List.of(-1, 0, 11, 11, 20, 17, 26, 49, Integer.MAX_VALUE), 36, 5, Set.of(4, 31));
        assertEquals(List.of(new HomeMenuLayout.Pair(11, 20), new HomeMenuLayout.Pair(17, 26)), pairs);
    }
    @Test void kitCollectionsStayCenteredAndBounded() {
        assertEquals(List.of(13), MenuSlots.centered(1, 54));
        assertEquals(List.of(12, 14), MenuSlots.centered(2, 54));
        assertEquals(8, MenuSlots.centered(200, 54).size());
        assertTrue(MenuSlots.centered(200, 27).stream().allMatch(slot -> slot >= 9 && slot < 18));
    }
    @Test void texturePathsCannotUseOtherHostsOrCredentials() {
        String hash = "a".repeat(64);
        assertTrue(MenuItems.texture(hash).isPresent());
        assertTrue(MenuItems.texture("https://textures.minecraft.net/texture/" + hash).isPresent());
        for (String bad : List.of("http://localhost/private", "https://evil.test/texture/" + hash,
                "https://textures.minecraft.net.evil.test/texture/" + hash, "https://user:secret@textures.minecraft.net/texture/" + hash,
                "https://textures.minecraft.net/texture/" + hash + "?secret=value", "file:///secrets")) assertTrue(MenuItems.texture(bad).isEmpty());
    }
}
