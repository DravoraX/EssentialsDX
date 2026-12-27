package com.dravorax.essentialsdx.config;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class StoragePathPolicyTest {
    @TempDir Path root;
    private YamlConfiguration config() {
        var config = new YamlConfiguration();
        config.set("storage.file", "data/locations.yml");
        config.set("storage.economy-file", "data/economy.yml");
        config.set("storage.moderation-file", "data/moderation.yml");
        config.set("storage.profiles-file", "data/profiles.yml");
        config.set("economy.sqlite-file", "data/economy.sqlite");
        return config;
    }
    private List<String> findings(YamlConfiguration config) {
        var errors = new ArrayList<String>();
        StoragePathPolicy.validate(root, config, List.of("storage.yml", "appearance.yml", "modules/spawn/config.yml"), errors);
        return errors;
    }
    @Test void defaultPathsAndIntentionalLegacyLedgerReuseAreValid() {
        var config = config(); assertEquals(List.of(), findings(config));
        config.set("economy.sqlite-file", "data/economy.yml.sqlite");
        assertEquals(List.of(), findings(config));
    }
    @Test void rejectsTraversalAbsoluteAndNonportablePaths() {
        for (String invalid : List.of("../outside.yml", "data/../file.yml", "/absolute.yml", "C:/absolute.yml", ".",
                "data\\locations.yml", "data//file.yml", "data/file. ", "data/CON.yml", "data/\nfile.yml")) {
            var config = config(); config.set("storage.file", invalid);
            assertFalse(findings(config).isEmpty(), invalid);
        }
    }
    @Test void rejectsMissingOrNonStringSqliteTargetEvenWhenCurrentlyUnused() {
        for (Object invalid : List.of(12, false, "")) {
            var config = config(); config.set("economy.sqlite-file", invalid);
            assertTrue(findings(config).stream().anyMatch(t -> t.contains("economy.sqlite-file")));
        }
    }
    @Test void reservedTreesAndManagedConfigurationAreProtectedCaseInsensitively() {
        for (String invalid : List.of("recovery/file-transactions.sqlite", "BACKUPS/foo.yml", "APPEARANCE.yml",
                "modules/spawn/config.yml", "storage.yml/nested.yml")) {
            var config = config(); config.set("storage.file", invalid);
            assertFalse(findings(config).isEmpty(), invalid);
        }
    }
    @Test void repositoriesBackupsAndSqliteSidecarsCannotAlias() {
        for (String invalid : List.of("data/profiles.yml", "data/profiles.yml.bak", "DATA/PROFILES.YML",
                "data/moderation.yml.sqlite", "data/moderation.yml.sqlite-wal", "data/economy.sqlite-shm",
                "modules/kits/data/kits.sqlite", "modules/kits/data/kits.sqlite-journal",
                "modules/utility/data/speeds.sqlite", "modules/utility/data/speeds.sqlite-wal",
                "modules/utility/data/speeds.sqlite.lock", "data")) {
            var config = config(); config.set("storage.file", invalid);
            assertFalse(findings(config).isEmpty(), invalid);
        }
    }
    @Test void existingHardlinkAliasIsRejected() throws Exception {
        assertEquals(List.of(), findings(config()), "initial validation must not cache missing files for later reviews");
        Files.createDirectories(root.resolve("data"));
        Files.writeString(root.resolve("data/profiles.yml"), "{}\n");
        Files.createLink(root.resolve("data/locations.yml"), root.resolve("data/profiles.yml"));
        assertTrue(findings(config()).stream().anyMatch(t -> t.contains("storage.file") && t.contains("storage.profiles-file")));
    }
    @Test void directoryTargetsAndFileParentsAreRejected() throws Exception {
        Files.createDirectories(root.resolve("data/locations.yml"));
        assertFalse(findings(config()).isEmpty());
        Files.writeString(root.resolve("parent-file"), "fixture");
        var config = config(); config.set("storage.file", "parent-file/child.yml");
        assertTrue(findings(config).stream().anyMatch(t -> t.contains("parent path")));
    }
    @Test void derivedSqliteSidecarDirectoryIsRejected() throws Exception {
        Files.createDirectories(root.resolve("data/moderation.yml.sqlite-wal"));
        assertTrue(findings(config()).stream().anyMatch(t -> t.contains("storage.moderation-file ledger-wal")));
    }
    @Test void unicodeSpacesAndCustomExtensionsRemainValid() {
        var config = config(); config.set("storage.file", "custom/maison été.saved");
        assertEquals(List.of(), findings(config));
    }
}
