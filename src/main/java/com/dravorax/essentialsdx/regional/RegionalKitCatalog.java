package com.dravorax.essentialsdx.regional;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.kits.KitCatalog;
import com.dravorax.essentialsdx.kits.KitCommandRewards;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

final class RegionalKitCatalog {
    private RegionalKitCatalog() { }

    static RegionalKitStore.CatalogVersion identity(ConfigurationManager configs, String serverVersion) {
        long epoch = configs.file(RegionalSettings.FILE).getLong("features.kit-catalog-epoch", 1);
        if (epoch < 1 || epoch > Integer.MAX_VALUE) throw new IllegalArgumentException("Invalid features.kit-catalog-epoch");
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            add(digest, "essentialsdx-regional-kits-v1");
            add(digest, serverVersion.split("[-+]", 2)[0]);
            for (String file : List.of(KitCatalog.CONFIG, KitCatalog.DEFINITIONS, KitCommandRewards.FILE)) {
                add(digest, file);
                add(digest, configs.file(file).saveToString());
            }
            var economy = configs.file(RegionalEconomy.FILE);
            for (String setting : List.of("enabled", "decimal-places", "starting-balance", "maximum-balance")) {
                add(digest, economy.getString(setting, ""));
            }
            return new RegionalKitStore.CatalogVersion(epoch, HexFormat.of().formatHex(digest.digest()));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 unavailable", unavailable);
        }
    }

    private static void add(MessageDigest digest, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
        digest.update(bytes);
    }
}
