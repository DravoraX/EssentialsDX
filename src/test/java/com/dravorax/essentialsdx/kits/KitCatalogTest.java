package com.dravorax.essentialsdx.kits;

import static org.junit.jupiter.api.Assertions.*;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class KitCatalogTest {
    org.mockito.MockedStatic<org.bukkit.Material> materials;
    @org.junit.jupiter.api.BeforeEach void materialRegistry() {
        materials = org.mockito.Mockito.mockStatic(org.bukkit.Material.class, org.mockito.Mockito.withSettings().defaultAnswer(org.mockito.Mockito.CALLS_REAL_METHODS).stubOnly());
        materials.when(() -> org.bukkit.Material.matchMaterial(org.mockito.ArgumentMatchers.anyString())).thenAnswer(call -> {
            org.bukkit.Material actual = (org.bukkit.Material) call.callRealMethod(); if (actual == null) return null;
            var icon = org.mockito.Mockito.mock(org.bukkit.Material.class, org.mockito.Mockito.withSettings().stubOnly());
            boolean item; try { org.bukkit.inventory.ItemType.class.getField(actual.name()); item = true; } catch (NoSuchFieldException absent) { item = false; }
            org.mockito.Mockito.when(icon.isItem()).thenReturn(item);
            org.mockito.Mockito.when(icon.isAir()).thenReturn(actual == org.bukkit.Material.AIR);
            org.mockito.Mockito.when(icon.getMaxStackSize()).thenReturn(actual.name().endsWith("_SWORD") ? 1 : 64);
            return icon;
        });
    }
    @org.junit.jupiter.api.AfterEach void closeRegistry() { materials.close(); }

    @Test void malformedStarterEntriesAndNoncanonicalSlotsAreRejectedBeforePublication() throws Exception {
        for (String invalid : new String[]{"material:AIR", "material:NOT_AN_ITEM", "material:STONE:0", "material:STONE:65", "material:DIAMOND_SWORD:2", "material:STONE:1:extra", "material:STONE:not-a-count"}) {
            var defs = read(KitCatalog.DEFINITIONS); defs.set("kits.starter.tiers.1.items.0", invalid);
            assertFalse(KitCatalog.validate(read(KitCatalog.CONFIG), defs).isEmpty(), invalid);
        }
        var defs = read(KitCatalog.DEFINITIONS); defs.set("kits.starter.tiers.1.items.00", "material:STONE");
        assertFalse(KitCatalog.validate(read(KitCatalog.CONFIG), defs).isEmpty());
        defs = read(KitCatalog.DEFINITIONS); defs.set("kits.starter.enabled", "false");
        assertFalse(KitCatalog.validate(read(KitCatalog.CONFIG), defs).isEmpty());
    }
    private YamlConfiguration read(String path) throws Exception {
        try (var in = new InputStreamReader(getClass().getClassLoader().getResourceAsStream(path), StandardCharsets.UTF_8)) {
            var yaml = new YamlConfiguration(); yaml.load(in); return yaml;
        }
    }
    @Test void bundledLibraryIsValid() throws Exception {
        assertTrue(KitCatalog.validate(read(KitCatalog.CONFIG), read(KitCatalog.DEFINITIONS)).isEmpty());
    }
    @Test void pathTraversalAndControlNamesAreNotKitIds() {
        for (String id : new String[]{"../op", "a.b", "save", "kit x", "A", "a".repeat(33), ""}) assertFalse(KitCatalog.validId(id), id);
        for (String id : new String[]{"starter", "warrior-2", "a_b", "a".repeat(32)}) assertTrue(KitCatalog.validId(id), id);
    }
    @Test void invalidCostsCannotReachNativeItemDecode() throws Exception {
        for (String price : new String[]{"-1", "1e100000000", "0e-2147483647", "NaN", "1000000001", "0.000000001"}) {
            var defs = read(KitCatalog.DEFINITIONS); defs.set("kits.starter.claim-money", price);
            assertFalse(KitCatalog.validate(read(KitCatalog.CONFIG), defs).isEmpty(), price);
        }
    }
    @Test void mixedCurrencyAndSkippedTiersFailValidation() throws Exception {
        var defs = read(KitCatalog.DEFINITIONS); defs.set("kits.starter.tiers.2.upgrade-money", "100");
        assertFalse(KitCatalog.validate(read(KitCatalog.CONFIG), defs).isEmpty());
        defs = read(KitCatalog.DEFINITIONS); defs.set("kits.starter.tiers.1", null);
        assertFalse(KitCatalog.validate(read(KitCatalog.CONFIG), defs).isEmpty());
    }
    @Test void invalidMetadataAndSlotsFailBeforePublication() throws Exception {
        for (String value : new String[]{"not base64!!!", "a".repeat(350000)}) {
            var defs = read(KitCatalog.DEFINITIONS); defs.set("kits.starter.tiers.1.items.0", value);
            assertFalse(KitCatalog.validate(read(KitCatalog.CONFIG), defs).isEmpty());
        }
        var defs = read(KitCatalog.DEFINITIONS); defs.set("kits.starter.tiers.1.items.41", "material:STONE:1");
        assertFalse(KitCatalog.validate(read(KitCatalog.CONFIG), defs).isEmpty());
    }
    @Test void integerSettingsCannotSilentlyDefaultTruncateOrWrap() throws Exception {
        for (Object value : new Object[]{"tomorrow", "60", 1.5, 4294967296L, -1L}) {
            for (String path : new String[]{"kits.starter.cooldown-seconds", "kits.starter.tiers.2.upgrade-levels"}) {
                var defs = read(KitCatalog.DEFINITIONS); defs.set(path, value);
                assertFalse(KitCatalog.validate(read(KitCatalog.CONFIG), defs).isEmpty(), path + "=" + value);
            }
        }
        var defs = read(KitCatalog.DEFINITIONS);
        defs.set("kits.starter.cooldown-seconds", 60L); defs.set("kits.starter.tiers.2.upgrade-levels", 10L);
        assertTrue(KitCatalog.validate(read(KitCatalog.CONFIG), defs).isEmpty());
    }
}
