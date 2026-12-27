package com.dravorax.essentialsdx.home;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;

/** Home icons store a material ID alone. Custom item data and inventory contents stay private. */
public final class HomeIcons {
    public static final String PERMISSION = "essentialsdx.homes.icon";
    private static final int MAX_CHOICES = 28;
    public static final int MAX_QUERY_LENGTH = 80;
    private static final Pattern QUERY = Pattern.compile("[a-z0-9_ -]+");
    private static final List<Material> DEFAULTS = List.of(Material.CYAN_BED, Material.GRASS_BLOCK,
            Material.OAK_SAPLING, Material.BARREL, Material.COMPASS, Material.CAMPFIRE,
            Material.AMETHYST_SHARD, Material.SEA_LANTERN, Material.COPPER_INGOT, Material.EMERALD);

    private HomeIcons() { }

    public static boolean canChange(ConfigurationSection menu, Player player) {
        return menu.getBoolean("home-icons.enabled", true) && player.hasPermission(PERMISSION);
    }

    public static boolean anyItem(ConfigurationSection menu) {
        return menu.getBoolean("home-icons.allow-any-item", true);
    }

    public static List<Material> choices(ConfigurationSection menu) {
        if (!menu.getBoolean("home-icons.enabled", true)) return List.of();
        if (!menu.isSet("home-icons.choices")) return DEFAULTS;
        var choices = new LinkedHashSet<Material>();
        for (String configured : menu.getStringList("home-icons.choices")) {
            Material material = item(configured);
            if (material != null) choices.add(material);
            if (choices.size() >= MAX_CHOICES) break;
        }
        return List.copyOf(choices);
    }

    public static boolean allowed(ConfigurationSection menu, Material selected) {
        return menu.getBoolean("home-icons.enabled", true) && isDisplayItem(selected)
                && (anyItem(menu) || choices(menu).contains(selected));
    }

    public static Material displayed(ConfigurationSection menu, String saved) {
        if (saved == null || !menu.getBoolean("home-icons.enabled", true)) return null;
        if (anyItem(menu)) return item(saved);
        return choices(menu).stream().filter(material -> material.name().equals(saved)).findFirst().orElse(null);
    }

    public record Search(List<Material> choices, int page, int pages, int total) { }

    private static final class Catalog {
        private static final List<Material> ITEMS = java.util.Arrays.stream(Material.values())
                .filter(HomeIcons::isDisplayItem).sorted(java.util.Comparator.comparing(Material::name)).toList();
    }

    public static Search search(ConfigurationSection menu, String query) {
        return search(menu, query, 0, MAX_CHOICES);
    }

    /** Browse every item, or return every matching prefix across bounded pages. */
    public static Search search(ConfigurationSection menu, String query, int requestedPage, int size) {
        return page(matching(menu, query), null, requestedPage, size);
    }

    /** All visible material IDs in catalog order, optionally filtered by name prefix. */
    public static List<Material> matching(ConfigurationSection menu, String query) {
        if (!menu.getBoolean("home-icons.enabled", true)) return List.of();
        String prefix = query == null || query.isBlank() ? null : token(query).toUpperCase(Locale.ROOT);
        if ("".equals(prefix)) return List.of();
        var items = anyItem(menu) ? Catalog.ITEMS : choices(menu);
        return matching(items, prefix);
    }

    static Search page(List<Material> available, String prefix, int requestedPage, int size) {
        var items = matching(available, prefix);
        int pageSize = Math.max(1, Math.min(MAX_CHOICES, size));
        int pages = Math.max(1, (items.size() + pageSize - 1) / pageSize);
        int page = Math.max(0, Math.min(pages - 1, requestedPage));
        int start = page * pageSize;
        return new Search(items.subList(start, Math.min(start + pageSize, items.size())), page, pages, items.size());
    }

    private static List<Material> matching(List<Material> available, String prefix) {
        return prefix == null ? available : available.stream().filter(item -> item.name().startsWith(prefix)).toList();
    }

    static String token(String query) {
        if (query.length() > MAX_QUERY_LENGTH) return "";
        String lower = query.strip().toLowerCase(Locale.ROOT);
        if (lower.startsWith("minecraft:")) lower = lower.substring("minecraft:".length());
        return QUERY.matcher(lower).matches() ? lower.replaceAll("[ -]+", "_") : "";
    }

    public static int slot(int index) {
        return 10 + (index / 7) * 9 + index % 7;
    }

    public static String label(Material item) {
        String lower = item.name().toLowerCase(Locale.ROOT).replace('_', ' ');
        return Character.toUpperCase(lower.charAt(0)) + lower.substring(1);
    }

    private static Material item(String configured) {
        Material material = Material.matchMaterial(configured);
        return isDisplayItem(material) ? material : null;
    }

    private static boolean isDisplayItem(Material material) {
        return material != null && !material.isLegacy() && !material.isAir() && material.isItem();
    }
}
