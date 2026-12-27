package com.dravorax.essentialsdx.kits;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import java.math.BigDecimal;
import java.util.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

/** Configuration snapshots contain strings, not live mutable item stacks. */
public final class KitCatalog {
    public static final String CONFIG = "modules/kits/config.yml";
    public static final String DEFINITIONS = "modules/kits/definitions.yml";
    public static final String MENU = "modules/kits/menu.yml";
    public static final String EDITOR = "modules/kits/editor.yml";
    public static final String MESSAGES = "modules/kits/messages.yml";
    private final ConfigurationManager configs;
    private volatile List<Kit> cached = List.of();
    private volatile long cachedRevision = -1;
    public KitCatalog(ConfigurationManager configs) { this.configs = configs; }
    public record Tier(int number, BigDecimal upgradeMoney, int upgradeLevels, Map<Integer, String> items) { }
    public record Kit(String id, String name, String icon, boolean enabled, String permission,
                      long cooldownSeconds, BigDecimal price, Map<Integer, Tier> tiers, long revision, int claimLimit) {
        public Kit(String id, String name, String icon, boolean enabled, String permission, long cooldownSeconds,
                   BigDecimal price, Map<Integer, Tier> tiers, long revision) {
            this(id, name, icon, enabled, permission, cooldownSeconds, price, tiers, revision, 0);
        }
        public Tier tier(int number) { return tiers.get(Math.min(number, tiers.size())); }
    }
    public boolean enabled() { return configs.file(CONFIG).getBoolean("enabled", true); }
    public boolean commandEnabled(String command) { return enabled() && configs.file(CONFIG).getBoolean("commands." + command, true); }
    public static boolean validId(String id) { return id != null && id.matches("[a-z0-9][a-z0-9_-]{0,31}") && !Set.of("save","edit","claim","preview","upgrade","review").contains(id); }
    public synchronized List<Kit> all() {
        var snapshot = configs.fileSnapshot(DEFINITIONS);
        if (snapshot.revision() == cachedRevision) return cached;
        var section = snapshot.file().getConfigurationSection("kits");
        cached = section == null ? List.of() : section.getKeys(false).stream().sorted().limit(256)
                .map(id -> read(id, section.getConfigurationSection(id), snapshot.revision())).toList();
        cachedRevision = snapshot.revision();
        return cached;
    }
    public Optional<Kit> find(String id) { return all().stream().filter(kit -> kit.id.equals(id)).findFirst(); }
    public boolean allowed(Player player, Kit kit) {
        return enabled() && kit.enabled && player.hasPermission("essentialsdx.command.kit")
                && player.hasPermission(kit.permission.isBlank() ? "essentialsdx.kits." + kit.id : kit.permission);
    }
    private static Kit read(String id, ConfigurationSection section, long revision) {
        integer(section, "cooldown-seconds", 0, 31536000);
        integer(section, "claim-limit", 0, 1000000);
        var tiers = new TreeMap<Integer, Tier>();
        var tierSection = section.getConfigurationSection("tiers");
        for (String key : tierSection.getKeys(false)) {
            if (!Integer.toString(Integer.parseInt(key)).equals(key)) throw new IllegalArgumentException("Noncanonical tier number");
            var entry = tierSection.getConfigurationSection(key);
            integer(entry, "upgrade-levels", 0, 1000);
            var items = new TreeMap<Integer, String>();
            var itemSection = entry.getConfigurationSection("items");
            if (itemSection != null) for (String slot : itemSection.getKeys(false)) {
                if (!Integer.toString(Integer.parseInt(slot)).equals(slot) || !itemSection.isString(slot))
                    throw new IllegalArgumentException("Noncanonical item slot or non-text item");
                items.put(Integer.parseInt(slot), itemSection.getString(slot));
            }
            int number = Integer.parseInt(key);
            tiers.put(number, new Tier(number, money(entry, "upgrade-money"), entry.getInt("upgrade-levels", 0), Collections.unmodifiableMap(items)));
        }
        return new Kit(id, section.getString("name", id), section.getString("icon", "CHEST"), section.getBoolean("enabled", true),
                section.getString("permission", "essentialsdx.kits." + id), section.getLong("cooldown-seconds", 86400),
                money(section, "claim-money"), Collections.unmodifiableMap(tiers), revision, section.getInt("claim-limit", 0));
    }
    private static void integer(ConfigurationSection section, String path, long min, long max) {
        Object value = section.get(path);
        if (value == null) return; // The documented default applies only to an absent field.
        if (!(value instanceof Byte || value instanceof Short || value instanceof Integer || value instanceof Long)
                || ((Number) value).longValue() < min || ((Number) value).longValue() > max)
            throw new IllegalArgumentException(path + " must be a whole number in " + min + ".." + max);
    }
    private static BigDecimal money(ConfigurationSection section, String path) {
        String raw = section.getString(path, "0");
        if (raw.length() > 128) throw new IllegalArgumentException("Money text too long");
        BigDecimal money = new BigDecimal(raw);
        if (money.scale() < -8 || money.scale() > 8 || money.precision() > 18) throw new IllegalArgumentException("Money precision out of bounds");
        return money;
    }

    /** Runs before a reload is published. Deliberately does not deserialize native Bukkit items off-thread. */
    public static List<String> validate(YamlConfiguration config, YamlConfiguration definitions) {
        var errors = new ArrayList<String>();
        int cap = config.getInt("overflow.max-stacks", 216);
        if (cap < 41 || cap > 2000) errors.add(CONFIG + ": overflow.max-stacks must be 41..2000");
        var section = definitions.getConfigurationSection("kits");
        if (section == null) { errors.add(DEFINITIONS + ": kits must be a mapping (use kits: {} for no kits)"); return errors; }
        if (section.getKeys(false).size() > 256) errors.add(DEFINITIONS + ": maximum 256 kits");
        for (String id : section.getKeys(false)) {
            try {
                if (!validId(id)) throw new IllegalArgumentException("use lowercase letters, digits, hyphens or underscores, max 32");
                var settings = section.getConfigurationSection(id);
                if (settings == null || settings.contains("enabled") && !settings.isBoolean("enabled"))
                    throw new IllegalArgumentException("enabled must be true/false");
                for (String field : List.of("name", "icon", "permission"))
                    if (settings.contains(field) && !settings.isString(field)) throw new IllegalArgumentException("Expected text for " + field);
                Kit kit = read(id, section.getConfigurationSection(id), 0);
                if (kit.cooldownSeconds < 0 || kit.cooldownSeconds > 31536000) throw new IllegalArgumentException("cooldown-seconds must be 0..31536000");
                if (kit.price.signum() < 0 || kit.price.compareTo(new BigDecimal("1000000000")) > 0 || kit.price.scale() > 8) throw new IllegalArgumentException("invalid claim-money");
                if (kit.tiers.isEmpty() || kit.tiers.size() > 5) throw new IllegalArgumentException("provide 1..5 consecutive tiers starting at 1");
                long totalBytes = 0;
                for (int n = 1; n <= kit.tiers.size(); n++) {
                    Tier tier = kit.tiers.get(n);
                    if (tier == null || tier.items.isEmpty() || tier.items.size() > 41) throw new IllegalArgumentException("tiers must be consecutive with 1..41 stacks each");
                    if (tier.upgradeMoney.signum() < 0 || tier.upgradeMoney.compareTo(new BigDecimal("1000000000")) > 0 || tier.upgradeMoney.scale() > 8
                            || tier.upgradeLevels < 0 || tier.upgradeLevels > 1000) throw new IllegalArgumentException("invalid upgrade-money or upgrade-levels");
                    if (tier.upgradeMoney.signum() > 0 && tier.upgradeLevels > 0) throw new IllegalArgumentException("Choose money OR XP levels, not both");
                    for (var item : tier.items.entrySet()) {
                        if (item.getKey() < 0 || item.getKey() > 40 || item.getValue() == null || item.getValue().length() > KitItems.MAX_BYTES * 4 / 3 + 4)
                            throw new IllegalArgumentException("invalid item slot or metadata size");
                        if (item.getValue().startsWith("material:")) KitItems.validateStarter(item.getValue());
                        else {
                            int bytes = Base64.getDecoder().decode(item.getValue()).length;
                            if (bytes == 0 || bytes > KitItems.MAX_BYTES) throw new IllegalArgumentException("Invalid item metadata size");
                        }
                        totalBytes += item.getValue().length();
                    }
                }
                if (totalBytes > 5_592_408L) throw new IllegalArgumentException("Kit metadata too large; use at most 4 MiB decoded across tiers");
            } catch (RuntimeException invalid) { errors.add(DEFINITIONS + ": kits." + id + " invalid kit structure/items/cost; use the editor or check the documented limits"); }
        }
        return errors;
    }
}
