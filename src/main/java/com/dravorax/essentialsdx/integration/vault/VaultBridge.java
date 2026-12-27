package com.dravorax.essentialsdx.integration.vault;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.economy.EconomyService;
import net.milkbowl.vault.economy.Economy;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

@SuppressWarnings("deprecation") // VaultUnlocked deliberately retains the classic Vault contract.
public final class VaultBridge {
    private VaultBridge() { }

    public static EconomyIntegration.Connection connect(
            final JavaPlugin plugin, final ConfigurationManager configurations,
            final EconomyService builtIn, final boolean preferExternal) {
        final RegisteredServiceProvider<Economy> registration = plugin.getServer().getServicesManager()
                .getRegistration(Economy.class);
        if (preferExternal && registration != null) {
            final Economy provider = registration.getProvider();
            return new EconomyIntegration.Connection(
                    new VaultBackedEconomyService(provider, plugin.getLogger()), provider.getName(), () -> { });
        }

        final EssentialsDxVaultProvider provider = new EssentialsDxVaultProvider(builtIn, configurations);
        plugin.getServer().getServicesManager().register(Economy.class, provider, plugin,
                preferExternal ? ServicePriority.Low : ServicePriority.Highest);
        return new EconomyIntegration.Connection(builtIn, provider.getName(),
                () -> plugin.getServer().getServicesManager().unregister(Economy.class, provider));
    }
}
