package com.dravorax.essentialsdx.economy;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.storage.AtomicYamlStore;
import java.math.BigDecimal;
import java.nio.file.*;
import java.util.*;
import org.bukkit.plugin.java.JavaPlugin;

/** Startup-only connection and explicit, empty-target migration. Source files are never deleted. */
public final class EconomyStorageFactory {
    private EconomyStorageFactory() { }
    public static SqlEconomyLedger open(JavaPlugin plugin, ConfigurationManager configs) {
        final var storage = configs.file("storage.yml");
        final String backend = storage.getString("economy.backend", "YAML").toUpperCase(Locale.ROOT);
        // Legacy YAML is now a migration source, not a success-before-save runtime.
        // Give it a distinct SQLite target so it cannot accidentally overwrite an explicitly selected SQL economy.
        final boolean legacy = backend.equals("YAML");
        final boolean local = legacy || backend.equals("SQLITE");
        final Path root = plugin.getDataFolder().toPath().toAbsolutePath().normalize();
        final String url;
        try {
            if (local) {
                String configured = legacy ? storage.getString("storage.economy-file", "data/economy.yml") + ".sqlite"
                        : storage.getString("economy.sqlite-file", "data/economy.sqlite");
                Path file = root.resolve(configured).normalize();
                if (!file.startsWith(root) || file.equals(root)) throw new IllegalArgumentException("SQLite path must stay inside plugin data");
                Files.createDirectories(file.getParent());
                url = "jdbc:sqlite:" + file;
            } else {
                String host = storage.getString("economy.postgresql.host", "localhost");
                String database = storage.getString("economy.postgresql.database", "essentialsdx");
                String ssl = storage.getString("economy.postgresql.ssl-mode", "verify-full");
                url = "jdbc:postgresql://" + host + ":" + storage.getInt("economy.postgresql.port", 5432)
                        + "/" + database + "?sslmode=" + ssl;
            }
            String user = storage.getString("economy.postgresql.username", "essentialsdx");
            String env = storage.getString("economy.postgresql.password-environment", "ESSENTIALSDX_SQL_PASSWORD");
            String password = local ? "" : System.getenv(env);
            if (!local && password == null)
                throw new IllegalStateException("Missing PostgreSQL password environment variable: " + env);
            final var ledger = new SqlEconomyLedger(url, user, password, storage.getInt("economy.pool-size", 4));
            try {
                Path source = root.resolve(storage.getString("storage.economy-file", "data/economy.yml")).normalize();
                if (!source.startsWith(root) || source.equals(root)) throw new IllegalArgumentException("YAML migration source must stay inside plugin data");
                if (!ledger.hasAccounts()) {
                    final var yaml = AtomicYamlStore.load(source);
                    final var accounts = yaml.getConfigurationSection("accounts");
                    if (accounts == null && yaml.contains("accounts")) throw new IllegalStateException("Malformed legacy economy accounts; source preserved");
                    if (accounts != null && !accounts.getKeys(false).isEmpty()) {
                        if (!legacy && !storage.getBoolean("economy.import-yaml-into-empty-database", false))
                            throw new IllegalStateException("Existing YAML balances found. Back them up, review storage.yml, and explicitly enable the empty-database import.");
                        final Map<UUID, EconomyService.BalanceEntry> values = new LinkedHashMap<>();
                        for (String id : accounts.getKeys(false)) {
                            UUID uuid = UUID.fromString(id);
                            values.put(uuid, new EconomyService.BalanceEntry(uuid, accounts.getString(id + ".name", id),
                                    new BigDecimal(accounts.getString(id + ".balance", ""))));
                        }
                        Path backup = root.resolve("backups/economy-migration/" + System.currentTimeMillis() + "-" + UUID.randomUUID() + ".yml");
                        Files.createDirectories(backup.getParent());
                        Files.copy(source, backup);
                        if (!Arrays.equals(Files.readAllBytes(source), Files.readAllBytes(backup)))
                            throw new IllegalStateException("YAML migration backup verification failed");
                        int count = ledger.importEmpty(values);
                        plugin.getLogger().info("Imported " + count + " balances atomically. Source and verified backup retained: " + backup);
                    }
                }
                if (legacy) plugin.getLogger().warning("Legacy economy.backend=YAML now uses a durable SQLite ledger at "
                        + storage.getString("storage.economy-file", "data/economy.yml") + ".sqlite. YAML is retained as an import/rollback reference, not a live balance file. Do not downgrade to old YAML-only builds.");
                return ledger;
            } catch (Exception failure) {
                ledger.close(); throw failure;
            }
        } catch (RuntimeException failure) { throw failure; }
        catch (Exception failure) { throw new IllegalStateException("Could not initialize economy storage", failure); }
    }
}
