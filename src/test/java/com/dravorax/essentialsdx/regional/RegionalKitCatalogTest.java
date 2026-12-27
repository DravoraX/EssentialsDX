package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.kits.KitCatalog;
import com.dravorax.essentialsdx.kits.KitCommandRewards;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class RegionalKitCatalogTest {
    @Test void fingerprintsRulesAndMinecraftItemCodecAcrossWorkerVariants() {
        var configs = mock(ConfigurationManager.class);
        var region = new YamlConfiguration();
        var definitions = new YamlConfiguration();
        var economy = new YamlConfiguration();
        when(configs.file(RegionalSettings.FILE)).thenReturn(region);
        when(configs.file(KitCatalog.CONFIG)).thenReturn(new YamlConfiguration());
        when(configs.file(KitCatalog.DEFINITIONS)).thenReturn(definitions);
        when(configs.file(KitCommandRewards.FILE)).thenReturn(new YamlConfiguration());
        when(configs.file(RegionalEconomy.FILE)).thenReturn(economy);

        var first = RegionalKitCatalog.identity(configs, "1.21.11-R0.1-SNAPSHOT");
        assertEquals(first, RegionalKitCatalog.identity(configs, "1.21.11-other-build"));
        assertNotEquals(first.digest(), RegionalKitCatalog.identity(configs, "26.2-R0.1-SNAPSHOT").digest());

        economy.set("decimal-places", 4);
        var morePrecision = RegionalKitCatalog.identity(configs, "1.21.11-R0.1-SNAPSHOT");
        assertNotEquals(first.digest(), morePrecision.digest());
        definitions.set("kits.starter.claim-money", "100.00");
        var newKit = RegionalKitCatalog.identity(configs, "1.21.11-R0.1-SNAPSHOT");
        assertNotEquals(morePrecision.digest(), newKit.digest());
        region.set("features.kit-catalog-epoch", 2);
        var nextEpoch = RegionalKitCatalog.identity(configs, "1.21.11-R0.1-SNAPSHOT");
        assertEquals(newKit.digest(), nextEpoch.digest());
        assertEquals(2, nextEpoch.epoch());
        region.set("features.kit-catalog-epoch", -1);
        assertThrows(IllegalArgumentException.class, () -> RegionalKitCatalog.identity(configs, "1.21.11"));
    }
}
