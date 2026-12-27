package com.dravorax.essentialsdx.rtp;

import java.util.ArrayList;
import java.util.List;
import org.bukkit.configuration.file.YamlConfiguration;

/** Metadata-only diagnostics: no chunk generation, terrain scanning, player data or teleport. */
public final class RtpDiagnostics {
    private RtpDiagnostics() { }
    public record WorldInfo(int minimumY, int maximumY, double borderSize, double centerX, double centerZ, String environment) { }
    public record Finding(String status, String problem, String remedy) { }

    public static List<Finding> inspect(YamlConfiguration config, YamlConfiguration worlds, String id, WorldInfo world) {
        var findings = new ArrayList<Finding>();
        String key = "destinations." + id;
        String file = "modules/rtp/worlds.yml -> " + key + ".";
        if (!config.getBoolean("enabled", true)) findings.add(new Finding("BLOCKED", "The RTP module is disabled.", "modules/rtp/config.yml -> enabled: true"));
        if (!config.getBoolean("commands.rtp", true)) findings.add(new Finding("BLOCKED", "The RTP command is disabled.", "modules/rtp/config.yml -> commands.rtp: true"));
        if (!worlds.isConfigurationSection(key)) {
            findings.add(new Finding("BLOCKED", "This destination is not configured.", "Add a profile under modules/rtp/worlds.yml -> destinations, then preview and confirm /edx reload."));
            return List.copyOf(findings);
        }
        if (!worlds.getBoolean(key + ".enabled", true)) findings.add(new Finding("BLOCKED", "This destination is disabled.", file + "enabled: true"));
        if (world == null) {
            findings.add(new Finding("BLOCKED", "The destination world is not loaded.", file + "world: use the exact loaded world name; enable that dimension in the server first."));
            return List.copyOf(findings);
        }
        int min = worlds.getInt(key + ".minimum-radius", config.getInt("minimum-radius", 500));
        int max = worlds.getInt(key + ".maximum-radius", config.getInt("maximum-radius", 5000));
        var area = RtpArea.create(world.centerX(), world.centerZ(), world.borderSize(), min, max);
        if (area.isEmpty()) findings.add(new Finding("BLOCKED", "The radius does not fit inside the world border with the 16-block safety margin.",
                file + "minimum-radius / maximum-radius: lower the minimum or enlarge the world border; maximum must exceed minimum."));
        else findings.add(new Finding("PASS", "Usable search radius: " + min + " to " + (int) area.get().maximum() + " blocks from the world-border center.", file + "minimum-radius / maximum-radius"));
        int low = worlds.getInt(key + ".minimum-y", world.minimumY() + 1);
        int high = worlds.getInt(key + ".maximum-y", world.maximumY() - 2);
        int effectiveLow = Math.max(world.minimumY() + 1, Math.min(world.maximumY() - 2, low));
        int effectiveHigh = Math.max(world.minimumY() + 1, Math.min(world.maximumY() - 2, high));
        if (effectiveLow > effectiveHigh)
            findings.add(new Finding("BLOCKED", "The vertical range misses usable world heights.", file + "minimum-y / maximum-y: choose a range within " + (world.minimumY() + 1) + ".." + (world.maximumY() - 2) + "."));
        else if (effectiveLow != low || effectiveHigh != high)
            findings.add(new Finding("REVIEW", "The height range is outside world bounds; runtime clamps it to " + effectiveLow + ".." + effectiveHigh + ".", file + "minimum-y / maximum-y: choose heights inside this dimension, leaving room for the player."));
        else findings.add(new Finding("PASS", "Search heights overlap this world: " + effectiveLow + ".." + effectiveHigh + ".", file + "minimum-y / maximum-y"));
        if (world.environment().equals("NETHER") && high >= 127)
            findings.add(new Finding("REVIEW", "The Nether range includes the bedrock roof.", file + "maximum-y: use 120 to search below the roof."));
        String permission = worlds.getString(key + ".permission", "");
        if (!permission.isBlank()) findings.add(new Finding("INFO", "Players also need " + permission + ".", file + "permission; /edx permissions checks base access only."));
        findings.add(new Finding("INFO", "Terrain safety is not proved by this metadata check.", "If search still fails, temporarily enable modules/rtp/config.yml -> search.log-diagnostics, retry once, then inspect the counts. Never disable safety checks."));
        return List.copyOf(findings);
    }
}
