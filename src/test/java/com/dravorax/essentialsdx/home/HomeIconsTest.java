package com.dravorax.essentialsdx.home;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.util.List;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class HomeIconsTest {
    @Test void acceptsHumanNamesAndMinecraftKeysWithinABoundedQuery() {
        assertEquals("cherry_sapling", HomeIcons.token(" Cherry  Sapling "));
        assertEquals("cherry_sapling", HomeIcons.token("minecraft:CHERRY_SAPLING"));
        assertEquals("", HomeIcons.token("external:cherry_sapling"));
        assertEquals("", HomeIcons.token("cherry_sapling\ngrass_block"));
        assertEquals("", HomeIcons.token("a".repeat(81)));
    }

    @Test void everyPrefixMatchCanBeReachedAcrossPagesAndBlankShowsAll() {
        var items = List.of(Material.APPLE, Material.GHAST_TEAR, Material.GOLD_INGOT, Material.GRASS_BLOCK);
        assertEquals(4, HomeIcons.page(items, null, 0, 2).total());
        assertEquals(List.of(Material.GHAST_TEAR, Material.GOLD_INGOT), HomeIcons.page(items, "G", 0, 2).choices());
        assertEquals(List.of(Material.GRASS_BLOCK), HomeIcons.page(items, "G", 1, 2).choices());
        assertEquals(2, HomeIcons.page(items, "G", 1, 2).pages());
    }

    @Test void acceptsAnItemOutsideShortcutsUntilTheOwnerAppliesARestriction() {
        var settings = new YamlConfiguration();
        settings.set("home-icons.choices", List.of());
        var material = mock(Material.class);
        when(material.isItem()).thenReturn(true);
        try (var registry = mockStatic(Material.class, CALLS_REAL_METHODS)) {
            registry.when(() -> Material.matchMaterial("cherry_sapling")).thenReturn(material);
            registry.when(() -> Material.matchMaterial("CHERRY_SAPLING")).thenReturn(material);
            assertTrue(HomeIcons.allowed(settings, material));
            assertSame(material, HomeIcons.displayed(settings, "CHERRY_SAPLING"));

            settings.set("home-icons.allow-any-item", false);
            assertTrue(HomeIcons.search(settings, "Cherry Sapling").choices().isEmpty());
            assertFalse(HomeIcons.allowed(settings, material));
            assertNull(HomeIcons.displayed(settings, "CHERRY_SAPLING"));
        }
    }
}
