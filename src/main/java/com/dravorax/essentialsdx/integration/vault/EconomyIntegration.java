package com.dravorax.essentialsdx.integration.vault;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.economy.EconomyService;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Objects;
import java.util.logging.Level;
import org.bukkit.plugin.java.JavaPlugin;

public final class EconomyIntegration {
    private EconomyIntegration() { }

    public static Connection connect(final JavaPlugin plugin, final ConfigurationManager configurations,
                                     final EconomyService builtIn) {
        final String mode = configurations.file("modules/economy/config.yml").getString("mode", "AUTO");
        try {
            Class.forName("net.milkbowl.vault.economy.Economy", false, plugin.getClass().getClassLoader());
        } catch (final ClassNotFoundException ignored) {
            return new Connection(builtIn, builtIn.providerName(), () -> { });
        }
        try {
            final Class<?> bridge = Class.forName(
                    "com.dravorax.essentialsdx.integration.vault.VaultBridge", true,
                    plugin.getClass().getClassLoader());
            final Method connect = bridge.getMethod("connect", JavaPlugin.class, ConfigurationManager.class,
                    EconomyService.class, boolean.class);
            return (Connection) connect.invoke(null, plugin, configurations, builtIn,
                    !"BUILTIN".equalsIgnoreCase(mode));
        } catch (final ReflectiveOperationException exception) {
            final Throwable cause = exception instanceof InvocationTargetException && exception.getCause() != null
                    ? exception.getCause() : exception;
            plugin.getLogger().log(Level.WARNING,
                    "Vault economy integration could not initialize; the built-in economy remains active", cause);
            return new Connection(builtIn, builtIn.providerName(), () -> { });
        }
    }

    public record Connection(EconomyService service, String providerName, Runnable cleanup) {
        public Connection {
            Objects.requireNonNull(service, "service");
            Objects.requireNonNull(providerName, "providerName");
            Objects.requireNonNull(cleanup, "cleanup");
        }
    }
}
