package com.dravorax.essentialsdx.menu.dialog;

import java.io.IOException;
import java.util.Locale;
import java.util.Properties;
import org.bukkit.Material;

/** References to vanilla atlas entries. Sprites use the player's own textures. */
public record DialogSprite(String atlas, String path) {
    private static final Properties SPRITES = load();

    public static DialogSprite of(Material material) {
        String key = material.name();
        if (key.equals("AIR") || key.equals("CAVE_AIR") || key.equals("VOID_AIR") || key.startsWith("LEGACY_")) {
            return null;
        }
        String path = SPRITES.getProperty(key.toLowerCase(Locale.ROOT), "item/item_frame");
        return new DialogSprite(path.startsWith("block/") ? "minecraft:blocks" : "minecraft:items", "minecraft:" + path);
    }

    private static Properties load() {
        var entries = new Properties();
        try (var input = DialogSprite.class.getResourceAsStream("/dialog-sprites.properties")) {
            if (input != null) entries.load(input);
        } catch (IOException unavailable) {
            entries.clear();
        }
        return entries;
    }
}
