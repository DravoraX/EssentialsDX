package com.dravorax.essentialsdx.config;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

/** Deliberately narrow: a visual reset must never become a gameplay/data reset. */
final class VisualPreset {
    private VisualPreset() { }

    static List<ConfigurationManager.Change> capture(Map<String, YamlConfiguration> bundled) {
        var result = new ArrayList<ConfigurationManager.Change>();
        bundled.forEach((file, yaml) -> yaml.getKeys(true).forEach(key -> {
            Object value = yaml.get(key);
            if (!(value instanceof ConfigurationSection) && allowed(file, key)) {
                result.add(new ConfigurationManager.Change(file, key, value instanceof List<?> list ? List.copyOf(list) : value));
            }
        }));
        return List.copyOf(result);
    }

    static boolean allowed(String file, String key) {
        if (file.equals("appearance.yml")) return key.startsWith("palette.");
        if (file.equals("messages.yml")) return key.equals("prefix"); // Preserve owners' custom messages/click commands.
        if (file.equals("modules/workstations/config.yml")) return key.matches("stations\\.[^.]+\\.title");
        if (file.endsWith("menu.yml") || file.equals("modules/kits/editor.yml") || file.equals("modules/core/setup.yml")) {
            if (key.equals("enabled") || key.endsWith(".enabled") || key.endsWith("permission")
                    || key.startsWith("permission-templates.") || key.startsWith("actions.")) return false;
            return key.startsWith("module-labels.") || key.startsWith("module-descriptions.")
                    || key.contains("title") || key.endsWith("name") || key.endsWith("lore")
                    || key.endsWith("material") || key.endsWith("texture") || key.endsWith("slot") || key.endsWith("slots")
                    || key.equals("size") || key.equals("fill-unused-slots") || key.equals("filler-enabled")
                    || key.equals("primary-action");
        }
        // Never create a world/kit, change its access/cost/cooldown or touch serialized items.
        if (file.equals("modules/rtp/worlds.yml")) return key.matches("destinations\\.[^.]+\\.(name|lore|material)");
        if (file.equals("modules/kits/definitions.yml")) return key.matches("kits\\.[^.]+\\.(name|icon)");
        return false;
    }
}
