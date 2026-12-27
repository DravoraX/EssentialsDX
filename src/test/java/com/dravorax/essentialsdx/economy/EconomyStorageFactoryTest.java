package com.dravorax.essentialsdx.economy;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EconomyStorageFactoryTest {
    @TempDir Path directory;
    @Test void missingLegacySourceWithBackupDoesNotStartAnEmptyEconomy() throws Exception {
        Path original = directory.resolve("data/economy.yml");
        Files.createDirectories(original.getParent());
        Path backup = original.resolveSibling("economy.yml.bak");
        String source = "accounts:\n  " + UUID.randomUUID() + ":\n    name: Test\n    balance: '12.50'\n";
        Files.writeString(backup, source);
        var plugin = mock(JavaPlugin.class); when(plugin.getDataFolder()).thenReturn(directory.toFile());
        when(plugin.getLogger()).thenReturn(java.util.logging.Logger.getAnonymousLogger());
        var configs = mock(ConfigurationManager.class); var storage = new YamlConfiguration();
        storage.set("economy.backend", "YAML"); when(configs.file("storage.yml")).thenReturn(storage);
        assertThrows(IllegalStateException.class, () -> EconomyStorageFactory.open(plugin, configs));
        assertFalse(Files.exists(original));
        assertEquals(source, Files.readString(backup));
        // Explicit owner recovery, not an automatic rollback; retry imports the reviewed source.
        Files.copy(backup, original);
        try (var ledger = EconomyStorageFactory.open(plugin, configs)) { assertTrue(ledger.hasAccounts()); }
    }
    @Test void legacyYamlMigratesOnceAndNeverReimportsStaleBalances() throws Exception {
        UUID id = UUID.randomUUID();
        Path original = directory.resolve("data/economy.yml"); Files.createDirectories(original.getParent());
        String source = "accounts:\n  " + id + ":\n    name: Test\n    balance: '12.50'\n";
        Files.writeString(original, source);
        var plugin = mock(JavaPlugin.class); when(plugin.getDataFolder()).thenReturn(directory.toFile());
        when(plugin.getLogger()).thenReturn(java.util.logging.Logger.getAnonymousLogger());
        var configs = mock(ConfigurationManager.class); var storage = new YamlConfiguration();
        storage.set("economy.backend", "YAML"); when(configs.file("storage.yml")).thenReturn(storage);
        try (var ledger = EconomyStorageFactory.open(plugin, configs)) {
            assertNotNull(ledger); assertTrue(ledger.hasAccounts());
        }
        assertEquals(source, Files.readString(original));
        assertTrue(Files.isRegularFile(directory.resolve("data/economy.yml.sqlite")));
        Files.writeString(original, "invalid: [this is no longer authoritative");
        try (var ledger = EconomyStorageFactory.open(plugin, configs)) { assertTrue(ledger.hasAccounts()); }
        try (var backups = Files.list(directory.resolve("backups/economy-migration"))) { assertEquals(1, backups.count()); }
    }
}
