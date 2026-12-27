package com.dravorax.essentialsdx.config;

import static org.junit.jupiter.api.Assertions.*;
import java.util.Map;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class VisualPresetTest {
    @Test void presetCannotResetGameplayAccessItemsOrOwnersChatCommands() {
        for (String key : java.util.List.of("enabled", "categories.travel.enabled", "categories.travel.permission",
                "permission-templates.player.nodes", "actions.close", "show-ip-hash", "hide-locked"))
            assertFalse(VisualPreset.allowed("modules/player/help-menu.yml", key), key);
        for (String key : java.util.List.of("world", "permission", "slot", "minimum-y", "maximum-radius", "enabled"))
            assertFalse(VisualPreset.allowed("modules/rtp/worlds.yml", "destinations.nether." + key), key);
        for (String key : java.util.List.of("permission", "claim-money", "enabled", "tiers.1.items.0", "cooldown-seconds"))
            assertFalse(VisualPreset.allowed("modules/kits/definitions.yml", "kits.starter." + key), key);
        assertFalse(VisualPreset.allowed("messages.yml", "tpa.received"));
        assertFalse(VisualPreset.allowed("storage.yml", "storage.password"));
        assertFalse(VisualPreset.allowed("modules/utility/config.yml", "restart.mode"));
        assertFalse(VisualPreset.allowed("modules/kits/rewards.yml", "rewards.starter.commands"));
    }

    @Test void capturesOnlyPresentationLeavesAndDefensivelyCopiesLists() {
        var yaml = new YamlConfiguration(); yaml.set("title", "<title>Homes</title>");
        var lore = new java.util.ArrayList<>(java.util.List.of("Click to open"));
        yaml.set("entry-lore", lore); yaml.set("enabled", true); yaml.set("categories.one.permission", "private");
        var changes = VisualPreset.capture(Map.of("modules/homes/menu.yml", yaml));
        assertEquals(2, changes.size()); lore.add("must not leak into preset");
        assertEquals(java.util.List.of("Click to open"), changes.stream().filter(c -> c.path().equals("entry-lore")).findFirst().orElseThrow().value());
        assertThrows(UnsupportedOperationException.class, () -> changes.clear());
    }

    @Test void allMenuFamiliesAndSemanticColoursCanBeRefreshed() {
        for (String file : java.util.List.of("modules/core/admin-menu.yml", "modules/core/setup.yml", "modules/homes/menu.yml",
                "modules/warps/menu.yml", "modules/rtp/menu.yml", "modules/teleport/tpa-menu.yml", "modules/kits/menu.yml",
                "modules/kits/editor.yml", "modules/economy/sell-menu.yml", "modules/economy/baltop-menu.yml",
                "modules/player/help-menu.yml", "modules/joinquit/welcome-menu.yml", "modules/moderation/punish-menu.yml",
                "modules/moderation/history-menu.yml", "modules/moderation/case-menu.yml")) {
            assertTrue(VisualPreset.allowed(file, "title"), file);
            assertTrue(VisualPreset.allowed(file, "close-lore"), file);
        }
        assertTrue(VisualPreset.allowed("appearance.yml", "palette.title"));
        assertFalse(VisualPreset.allowed("appearance.yml", "sounds.enabled"));
        assertFalse(VisualPreset.allowed("appearance.yml", "typography.small-caps"));
    }
}
