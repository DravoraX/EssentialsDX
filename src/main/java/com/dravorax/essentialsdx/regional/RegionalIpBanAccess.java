package com.dravorax.essentialsdx.regional;

import com.dravorax.essentialsdx.access.AddressFingerprint;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Server;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;

/** The worker needs the client address from authenticated Velocity forwarding. */
@SuppressWarnings("deprecation")
final class RegionalIpBanAccess {
    static final String FILE = "modules/ipbans/config.yml";
    private static final String DEFAULT_MESSAGE = "<aqua><bold>Connection blocked</bold></aqua><newline>"
            + "<muted>Appeal reference: <reference></muted>";

    private final Method rawAddress;
    private final RegionalIpBanStore store;

    RegionalIpBanAccess(Server server, RegionalIpBanStore store) {
        this.store = store;
        try {
            rawAddress = AsyncPlayerPreLoginEvent.class.getMethod("getRawAddress");
            var config = Server.Spigot.class.getMethod("getPaperConfig").invoke(server.spigot());
            if (!(config instanceof YamlConfiguration yaml) || !yaml.getBoolean("proxies.velocity.enabled")
                    || yaml.getString("proxies.velocity.secret", "").isBlank() || server.getOnlineMode()
                    || server.spigot().getConfig().getBoolean("settings.bungeecord")) throw new Unavailable();
        } catch (ReflectiveOperationException | LinkageError | UnsupportedOperationException unavailable) {
            throw new Unavailable();
        }
    }

    static boolean enabled(ConfigurationManager configs) {
        var regional = configs.file(RegionalSettings.FILE);
        var module = configs.file(FILE);
        return regional != null && regional.getBoolean("features.shared-ip-bans", false)
                && module != null && module.getBoolean("enabled", true);
    }

    String address(AsyncPlayerPreLoginEvent event) {
        try { return address(event.getAddress(), (InetAddress) rawAddress.invoke(event)); }
        catch (ReflectiveOperationException | LinkageError unavailable) { throw new Unavailable(); }
    }

    /** Called only by the owning region. The fingerprint can safely cross threads. */
    String address(Player player) {
        InetSocketAddress forwarded = player.getAddress();
        InetSocketAddress raw = player.spigot().getRawAddress();
        return address(forwarded == null ? null : forwarded.getAddress(), raw == null ? null : raw.getAddress());
    }

    private String address(InetAddress forwarded, InetAddress raw) {
        return distinctAddress(forwarded, raw) ? store.fingerprint(forwarded.getAddress()) : null;
    }

    static boolean distinctAddress(InetAddress forwarded, InetAddress raw) {
        return forwarded != null && raw != null && !forwarded.isAnyLocalAddress() && !forwarded.isMulticastAddress()
                && !AddressFingerprint.same(forwarded.getAddress(), raw.getAddress());
    }

    RegionalIpBanStore store() { return store; }

    static String denialMessage(ConfigurationManager configs, MessageService messages, UUID reference) {
        return messages.legacy(configs.file(FILE).getString("login-message", DEFAULT_MESSAGE), Map.of("reference", reference));
    }

    static final class Unavailable extends IllegalStateException {
        @java.io.Serial private static final long serialVersionUID = 1L;

        Unavailable() {
            super("Regional IP bans require Velocity modern forwarding on the worker and a verifiable forwarded client address. "
                    + "Review proxies.velocity.enabled in Paper and features.shared-ip-bans in modules/multiregion/config.yml.");
        }
    }
}
