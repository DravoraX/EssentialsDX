package com.dravorax.essentialsdx.config;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class ConfigurationDefaultsTest {
    @Test
    void bundledDefaultsSupplyNewKeysWithoutReplacingUserValues() {
        final YamlConfiguration user = new YamlConfiguration();
        user.set("prefix", "custom");

        final YamlConfiguration bundled = new YamlConfiguration();
        bundled.set("prefix", "default");
        bundled.set("admin.doctor-title", "doctor");
        user.setDefaults(bundled);

        assertEquals("custom", user.getString("prefix"));
        assertEquals("doctor", user.getString("admin.doctor-title"));
    }
}
