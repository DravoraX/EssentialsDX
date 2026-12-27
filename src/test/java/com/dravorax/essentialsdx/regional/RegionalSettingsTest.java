package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import java.util.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class RegionalSettingsTest {
    static YamlConfiguration defaults() throws Exception {
        var file = new YamlConfiguration(); file.loadFromString(Files.readString(Path.of("src/main/resources/modules/multiregion/config.yml"))); return file;
    }
    @Test void standaloneDefaultsOffAndExamplesDoNotCreateNetworkDestinations() throws Exception {
        var settings = RegionalSettings.parse(defaults()); assertFalse(settings.enabled()); assertTrue(settings.destinations().isEmpty());
        assertEquals(5, settings.delaySeconds()); assertEquals("TITLE", settings.display()); assertFalse(settings.generate());assertFalse(defaults().getBoolean("features.shared-homes"));assertFalse(defaults().getBoolean("features.shared-warps"));
    }
    @Test void passwordFileIsOptInAndRequiresABoolean() throws Exception {
        var file = defaults();
        assertFalse(file.getBoolean("database.password-file"));
        file.set("database.password-file", true);
        assertDoesNotThrow(() -> RegionalSettings.parse(file));
        file.set("database.password-file", "true");
        assertThrows(IllegalArgumentException.class, () -> RegionalSettings.parse(file));
        file.set("database.password-file", null);
        assertDoesNotThrow(() -> RegionalSettings.parse(file));
    }
    @Test void networkTravelIsOptInWithoutChangingOlderConfiguration() throws Exception {
        var file = defaults();
        assertFalse(RegionalSettings.parse(file).networkTravel());
        file.set("network-travel.enabled", true);
        assertTrue(RegionalSettings.parse(file).networkTravel());
        file.set("network-travel.enabled", "true");
        assertThrows(IllegalArgumentException.class, () -> RegionalSettings.parse(file));
        file.set("network-travel", false);
        assertThrows(IllegalArgumentException.class, () -> RegionalSettings.parse(file));
        file.set("network-travel", null);
        assertFalse(RegionalSettings.parse(file).networkTravel());
    }
    @Test void regionWorldAndIndependentPermissionsArePreservedImmutably() throws Exception {
        var file = defaults(); file.set("enabled", true); file.set("destinations.eu-overworld.enabled", true);
        file.set("destinations.eu-overworld.permission", "rank.eu"); var settings = RegionalSettings.parse(file);
        var choice = settings.destinations().get("eu-overworld"); assertEquals("eu", choice.region()); assertEquals("survival", choice.spawn().worldId());
        assertEquals("rank.eu", choice.permission()); assertThrows(UnsupportedOperationException.class, () -> settings.destinations().clear());
        file.set("destinations.eu-overworld.region", "sa"); assertEquals("eu", choice.region());
    }
    @Test void badTypesCoordinatesRangesAndIdentifiersAreRejected() throws Exception {
        for (var entry : Map.<String,Object>ofEntries(Map.entry("enabled", "yes"), Map.entry("server-id", "bad id"),
                Map.entry("rtp.maximum-attempts", 500), Map.entry("rtp.generate-chunks", "yes"), Map.entry("features.shared-homes", "yes"), Map.entry("features.shared-warps", "yes"), Map.entry("teleport.delay-seconds", -1),
                Map.entry("teleport.countdown-display", "INVALID"), Map.entry("served-regions", List.of(10)),
                Map.entry("destinations.eu-overworld.spawn.x", Double.NaN), Map.entry("destinations.eu-overworld.spawn.pitch", 100), Map.entry("destinations.eu-overworld.spawn.y", 64.5),
                Map.entry("destinations.eu-overworld.rtp.min-y", 5000), Map.entry("destinations.eu-overworld.rtp.max-x", -3000),
                Map.entry("destinations.eu-overworld.material", "INVALID")).entrySet()) {
            var file = defaults(); file.set("enabled", true); file.set("destinations.eu-overworld.enabled", true); file.set(entry.getKey(), entry.getValue());
            assertThrows(IllegalArgumentException.class, () -> RegionalSettings.parse(file), entry.getKey());
        }
    }
}
