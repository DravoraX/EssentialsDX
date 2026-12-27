package com.dravorax.essentialsdx.leaderboard;

import java.util.Arrays;
import java.util.Locale;
import org.bukkit.Material;
import org.bukkit.Statistic;

public enum LeaderboardMetric {
    KILLS("kills", "Pʟᴀʏᴇʀ Kɪʟʟs", Material.DIAMOND_SWORD, Statistic.PLAYER_KILLS),
    DEATHS("deaths", "Dᴇᴀᴛʜs", Material.SKELETON_SKULL, Statistic.DEATHS),
    MONEY("money", "Mᴏɴᴇʏ", Material.GOLD_INGOT, null),
    PLAYTIME("playtime", "Pʟᴀʏᴛɪᴍᴇ", Material.CLOCK, null),
    MOB_KILLS("mob-kills", "Mᴏʙ Kɪʟʟs", Material.BOW, Statistic.MOB_KILLS),
    FISH_CAUGHT("fish-caught", "Fɪsʜ Cᴀᴜɢʜᴛ", Material.FISHING_ROD, Statistic.FISH_CAUGHT),
    ANIMALS_BRED("animals-bred", "Aɴɪᴍᴀʟs Bʀᴇᴅ", Material.WHEAT, Statistic.ANIMALS_BRED);

    private static final java.util.Map<Statistic, LeaderboardMetric> STATISTICS;
    static {
        var map = new java.util.EnumMap<Statistic, LeaderboardMetric>(Statistic.class);
        for (var metric : values()) if (metric.statistic != null) map.put(metric.statistic, metric);
        STATISTICS = java.util.Map.copyOf(map);
    }
    private final String key;
    private final String label;
    private final Material icon;
    private final Statistic statistic;

    LeaderboardMetric(String key, String label, Material icon, Statistic statistic) {
        this.key = key;
        this.label = label;
        this.icon = icon;
        this.statistic = statistic;
    }

    public String key() { return key; }
    public String label() { return label; }
    public Material icon() { return icon; }
    public boolean tracked() { return statistic != null; }

    public static LeaderboardMetric named(String key) {
        String normalized = key.toLowerCase(Locale.ROOT);
        return Arrays.stream(values()).filter(metric -> metric.key.equals(normalized)).findFirst().orElse(null);
    }

    public static LeaderboardMetric tracked(Statistic statistic) {
        return STATISTICS.get(statistic);
    }
}
