package com.dravorax.essentialsdx.regional;

import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.listener.VanishListener;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.user.UserStateService;
import com.dravorax.essentialsdx.user.VanishVisibility;
import java.util.UUID;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.plugin.java.JavaPlugin;

/** Applies visibility on each viewer's owner and publishes the worker presence marker. */
final class RegionalVanish implements AutoCloseable {
    static final String PERMISSION = "essentialsdx.command.vanish";
    static final String FEATURE = "features.worker-vanish";
    private static final String CONFIG = "modules/vanish/config.yml";
    private static final String METADATA = "vanished";

    private final JavaPlugin plugin;
    private final ConfigurationManager configs;
    private final MessageService messages;
    private final PlatformScheduler scheduler;
    private final UserStateService users;
    private final Predicate<Player> admitted;
    private final RegionalNetworkVanish network;
    private final VanishListener listener;
    private final Map<UUID, Player> connections = new ConcurrentHashMap<>();
    private volatile boolean closed;

    RegionalVanish(JavaPlugin plugin, ConfigurationManager configs, MessageService messages,
                   PlatformScheduler scheduler, UserStateService users, Predicate<Player> admitted,
                   RegionalNetworkVanish network) {
        this.plugin = plugin;
        this.configs = configs;
        this.messages = messages;
        this.scheduler = scheduler;
        this.users = users;
        this.admitted = admitted;
        this.network = network;
        listener = new VanishListener(users, configs, scheduler, messages, plugin);
        plugin.getServer().getPluginManager().registerEvents(listener, plugin);
    }

    boolean command(CommandContext context) {
        Player player = context.player().orElse(null);
        if (player == null) return true;
        var action = context.lowerArgument(0);
        if (context.arguments().length > 1
                || (!action.isEmpty() && !action.equals("on") && !action.equals("off"))) return false;
        if (closed || !admitted.test(player)) {
            messages.sendRaw(player, "<orange>Wait for your worker session before toggling vanish.</orange>");
            return true;
        }

        boolean hidden = action.isEmpty() ? !active(player.getUniqueId()) : action.equals("on");
        if (network != null) {
            network.change(player, hidden, () -> {
                if (hidden) apply(player, true);
            }, () -> {
                apply(player, hidden);
                feedback(player, hidden);
            });
        } else {
            apply(player, hidden);
            feedback(player, hidden);
        }
        return true;
    }

    private void apply(Player player, boolean hidden) {
        UUID id = player.getUniqueId();
        if (!hidden && connections.remove(id, player)) {
            player.removeMetadata(METADATA, plugin);
            discardState(id);
            refreshViewers(player, network != null);
        } else if (hidden && connections.put(id, player) != player) {
            player.setMetadata(METADATA, new FixedMetadataValue(plugin, true));
            if (!users.vanished(id)) users.toggleVanish(id);
            refreshViewers(player, false);
        }
    }

    private void feedback(Player player, boolean hidden) {
        messages.sendRaw(player, hidden
                ? "<aqua><bold>Vᴀɴɪsʜᴇᴅ</bold></aqua> <muted>" + (network == null
                    ? "Turn vanish off before switching workers." : "Worker transfers wait for proxy visibility to sync.") + "</muted>"
                : "<lime><bold>Vɪsɪʙʟᴇ</bold></lime> <muted>Vanish is off.</muted>");
    }

    boolean active(UUID player) {
        return !closed && connections.containsKey(player);
    }

    /** Called before the joining viewer's first regular tick, including before SQL admission. */
    void joined(Player viewer) {
        for (Player target : connections.values()) {
            if (target != viewer) {
                VanishVisibility.refresh(plugin, viewer, target, users, configs);
            }
        }
    }

    void restore(Player player) {
        if (network != null) apply(player, true);
    }

    void rebound(Player player) {
        if (connections.computeIfPresent(player.getUniqueId(), (id, previous) -> player) != null) {
            player.setMetadata(METADATA, new FixedMetadataValue(plugin, true));
            refreshViewers(player, false);
        }
    }

    void quit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        UUID id = player.getUniqueId();
        if (!connections.remove(id, player)) return;
        if (configs.file(CONFIG).getBoolean("hide-join-quit-messages", true)) event.setQuitMessage(null);
        player.removeMetadata(METADATA, plugin);
        discardState(id);
    }

    private void discardState(UUID id) {
        UUID retired = users.retireVanish(id);
        users.finishVanishRetirement(id, retired);
    }

    private void refreshViewers(Player target, boolean respawnVisibleTarget) {
        UUID id = target.getUniqueId();
        for (Player viewer : plugin.getServer().getOnlinePlayers()) {
            if (viewer == target) continue;
            scheduler.runEntity(viewer, () -> {
                if (!closed && plugin.getServer().getPlayer(id) == target) {
                    // A proxy may have suppressed the initial spawn for a viewer that Bukkit
                    // already tracks. Reset only our own visibility after the proxy reveal.
                    if (respawnVisibleTarget && !users.vanished(id) && viewer.canSee(target)) {
                        viewer.hidePlayer(plugin, target);
                    }
                    VanishVisibility.refresh(plugin, viewer, target, users, configs);
                }
            }, () -> { });
        }
    }

    @Override public void close() {
        closed = true;
        listener.close();
        connections.clear();
    }
}
