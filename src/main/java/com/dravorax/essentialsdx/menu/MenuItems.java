package com.dravorax.essentialsdx.menu;

import com.dravorax.essentialsdx.messaging.MessageService;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;

/** Shared icon rendering. Textures are assigned locally; no profile update or HTTP fetch is performed here. */
public final class MenuItems {
    private MenuItems() { }

    public static ItemStack configured(ConfigurationSection config, String key, Material fallback,
                                       String defaultName, List<String> defaultLore,
                                       MessageService messages, Map<String, ?> values) {
        return configured(config, key, fallback, defaultName, defaultLore, messages, values, null);
    }

    public static ItemStack configured(ConfigurationSection config, String key, Material fallback,
                                       String defaultName, List<String> defaultLore,
                                       MessageService messages, Map<String, ?> values, Material preferred) {
        return configured(config, key, key, fallback, defaultName, defaultLore, messages, values, preferred);
    }

    public static ItemStack configured(ConfigurationSection config, String key, String skinKey, Material fallback,
                                       String defaultName, List<String> defaultLore,
                                       MessageService messages, Map<String, ?> values, Material preferred) {
        Material material = preferred;
        if (material == null) {
            String name = config.getString(key + "-material", config.getString(skinKey + "-material", fallback.name()));
            material = Material.matchMaterial(name == null ? "" : name);
            if (material == null || !material.isItem() || material.isAir()) material = fallback;
        }
        Optional<URI> texture = preferred == null ? texture(config.getString(key + "-texture", config.getString(skinKey + "-texture", ""))) : Optional.empty();
        ItemStack item = new ItemStack(texture.isPresent() ? Material.PLAYER_HEAD : material);
        var meta = item.getItemMeta();
        meta.setDisplayName(messages.menuLegacy(config.getString(key + "-name", defaultName), values));
        List<String> lore = config.isList(key + "-lore") ? config.getStringList(key + "-lore") : defaultLore;
        meta.setLore(lore.stream().map(line -> messages.menuLegacy(line, values)).toList());
        if (texture.isPresent() && meta instanceof SkullMeta skull) {
            URI uri = texture.get();
            var profile = Bukkit.createPlayerProfile(UUID.nameUUIDFromBytes(uri.toASCIIString().getBytes(StandardCharsets.UTF_8)));
            var textures = profile.getTextures();
            try { textures.setSkin(uri.toURL()); }
            catch (java.net.MalformedURLException impossible) { throw new IllegalArgumentException("Invalid texture URL", impossible); }
            profile.setTextures(textures);
            skull.setOwnerProfile(profile);
        }
        item.setItemMeta(meta);
        return item;
    }

    /** Only Mojang texture hashes/URLs; never arbitrary server-side request destinations. */
    static Optional<URI> texture(String value) {
        if (value == null || value.isBlank()) return Optional.empty();
        String text = value.trim();
        if (text.matches("[a-fA-F0-9]{32,64}")) return Optional.of(URI.create("https://textures.minecraft.net/texture/" + text));
        if (text.matches("https://textures\\.minecraft\\.net/texture/[a-fA-F0-9]{32,64}")) return Optional.of(URI.create(text));
        return Optional.empty();
    }
}
