package com.dravorax.essentialsdx.regional;

import java.util.*;
import org.bukkit.configuration.ConfigurationSection;

/** Fully immutable startup snapshot; worker identity/storage changes require restart. */
public record RegionalSettings(boolean enabled, String serverId, Set<String> servedRegions,
        Map<String, String> worlds, Map<String, Destination> destinations, int attempts,
        int timeoutSeconds, int cooldownSeconds, int delaySeconds, String display, boolean generate, boolean networkTravel) {
    public static final String FILE = "modules/multiregion/config.yml";
    public record Point(String worldId, double x, double y, double z, float yaw, float pitch) {
        public Point {
            slug(worldId, "logical world");
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z) || !Float.isFinite(yaw) || !Float.isFinite(pitch)
                    || Math.abs(x) > 32_000_000 || Math.abs(z) > 32_000_000 || y < -2048 || y > 4096 || Math.abs(yaw) > 360 || Math.abs(pitch) > 90) throw bad("location coordinates");
        }
    }
    public record Destination(String id, String region, String label, String material, String permission,
                              Point spawn, String world, int minX, int maxX, int minZ, int maxZ,
                              int minY, int maxY, boolean rtp) { }

    public static RegionalSettings parse(ConfigurationSection file) {
        if (file == null) throw new IllegalArgumentException("missing module file");
        if (!(file.get("enabled") instanceof Boolean)) throw new IllegalArgumentException("enabled must be true or false");
        boolean enabled = file.getBoolean("enabled");
        if (file.isSet("network-travel") && !file.isConfigurationSection("network-travel")) throw bad("network-travel");
        if (file.isSet("network-travel.enabled") && !(file.get("network-travel.enabled") instanceof Boolean)) {
            throw bad("network-travel.enabled");
        }
        if(file.isSet("features.shared-homes")&&!(file.get("features.shared-homes") instanceof Boolean))throw bad("features.shared-homes");
        if(file.isSet("features.shared-warps")&&!(file.get("features.shared-warps") instanceof Boolean))throw bad("features.shared-warps");
        if (file.isSet("features.shared-ip-bans") && !file.isBoolean("features.shared-ip-bans")) {
            throw bad("features.shared-ip-bans");
        }
        String server = file.getString("server-id", "");
        if (enabled) slug(server, "server-id");
        var served = new LinkedHashSet<String>();
        for (Object value : list(file, "served-regions")) { if (!(value instanceof String text)) throw bad("served-regions"); slug(text, "served-regions"); served.add(text); }
        var worlds = new LinkedHashMap<String, String>();
        var mapping = file.getConfigurationSection("worlds");
        if (mapping != null) for (String id : mapping.getKeys(false)) {
            slug(id, "worlds ID"); Object value = mapping.get(id);
            if (!(value instanceof String text) || text.isBlank() || text.length() > 128) throw bad("worlds." + id);
            worlds.put(id, text);
        }
        if (new HashSet<>(worlds.values()).size() != worlds.size()) throw bad("worlds: each local folder needs one logical ID");
        String host = file.getString("database.host", ""), database = file.getString("database.name", "");
        if (!host.matches("[a-zA-Z0-9.-]{1,253}") || !database.matches("[a-zA-Z0-9_]{1,63}")) throw bad("database.host/name");
        integer(file, "database.port", 1, 65535);
        if (!Set.of("verify-full", "disable").contains(file.getString("database.ssl-mode", ""))) throw bad("database.ssl-mode");
        if (file.getString("database.ssl-mode").equals("disable") && !Set.of("localhost", "127.0.0.1").contains(host)) throw bad("database.ssl-mode: disable is loopback-only");
        if (!file.getString("database.password-environment", "").matches("[A-Za-z_][A-Za-z0-9_]{0,127}")) throw bad("database.password-environment");
        if (file.isSet("database.password-file") && !(file.get("database.password-file") instanceof Boolean)) {
            throw bad("database.password-file");
        }
        var destinations = new LinkedHashMap<String, Destination>();
        var choices = file.getConfigurationSection("destinations");
        if (choices != null) for (String id : choices.getKeys(false)) {
            var choice = choices.getConfigurationSection(id); if (choice == null) throw bad("destinations." + id);
            if (!(choice.get("enabled") instanceof Boolean)) throw bad(id + ".enabled");
            if (!choice.getBoolean("enabled")) continue;
            slug(id, "destination ID"); String region = choice.getString("region", ""); slug(region, id + ".region");
            String world = choice.getString("world", ""); slug(world, id + ".world");
            var spawn = new Point(world, number(choice, "spawn.x"), number(choice, "spawn.y"),
                    number(choice, "spawn.z"), (float) number(choice, "spawn.yaw"), (float) number(choice, "spawn.pitch"));
            if (spawn.y() != Math.rint(spawn.y())) throw bad(id + ".spawn.y: this regional runtime requires a whole-number feet height");
            if (!(choice.get("rtp.enabled") instanceof Boolean)) throw bad(id + ".rtp.enabled");
            boolean rtp = choice.getBoolean("rtp.enabled");
            int minX = integer(choice, "rtp.min-x", -31_999_984, 31_999_984);
            int maxX = integer(choice, "rtp.max-x", minX, 31_999_984);
            int minZ = integer(choice, "rtp.min-z", -31_999_984, 31_999_984);
            int maxZ = integer(choice, "rtp.max-z", minZ, 31_999_984);
            int minY = integer(choice, "rtp.min-y", -2048, 4094);
            int maxY = integer(choice, "rtp.max-y", minY, 4094);
            String material = choice.getString("material", "ENDER_PEARL");
            var icon = org.bukkit.Material.matchMaterial(material);
            // Validation also runs before Bukkit registries exist in tooling.
            if (icon == null || icon == org.bukkit.Material.AIR || icon == org.bukkit.Material.CAVE_AIR || icon == org.bukkit.Material.VOID_AIR) throw bad(id + ".material");
            String label = choice.getString("label", id), permission = choice.getString("permission", "");
            if (label.isBlank() || label.length() > 80 || !permission.matches("[a-zA-Z0-9._*-]{0,160}")) throw bad(id + " label/permission");
            destinations.put(id, new Destination(id, region, label, material, permission, spawn, world, minX, maxX, minZ, maxZ, minY, maxY, rtp));
        }
        if (destinations.size() > 128) throw bad("at most 128 destinations");
        String display = file.getString("teleport.countdown-display", "TITLE");
        if (!Set.of("TITLE", "ACTION_BAR", "CHAT", "NONE").contains(display)) throw bad("teleport.countdown-display");
        if (!(file.get("rtp.generate-chunks") instanceof Boolean)) throw bad("rtp.generate-chunks");
        return new RegionalSettings(enabled, server, Set.copyOf(served), Map.copyOf(worlds), Collections.unmodifiableMap(destinations),
                integer(file, "rtp.maximum-attempts", 1, 64), integer(file, "rtp.timeout-seconds", 5, 90),
                integer(file, "rtp.cooldown-seconds", 0, 86400), integer(file, "teleport.delay-seconds", 0, 60),
                display, file.getBoolean("rtp.generate-chunks"), file.getBoolean("network-travel.enabled", false));
    }
    private static List<?> list(ConfigurationSection c, String key) { if (!(c.get(key) instanceof List<?> list)) throw bad(key); return list; }
    private static double number(ConfigurationSection c, String key) { Object raw = c.get(key); if (!(raw instanceof Number n) || !Double.isFinite(n.doubleValue())) throw bad(key); return n.doubleValue(); }
    private static int integer(ConfigurationSection c, String key, int min, int max) { double value = number(c, key); if (value != Math.rint(value) || value < min || value > max) throw bad(key); return (int) value; }
    private static void slug(String value, String key) { if (value == null || !value.matches("[a-z][a-z0-9._-]{0,63}")) throw bad(key); }
    private static IllegalArgumentException bad(String key) { return new IllegalArgumentException("invalid " + key); }
}
