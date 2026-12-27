package com.dravorax.essentialsdx.discord;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.user.UserStateService;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;

/** Explicitly opt-in, outbound-only public notifications. No remote command execution or bot login. */
@SuppressWarnings("deprecation")
public final class DiscordBridge implements Listener, AutoCloseable {
    interface QueueFactory {
        DiscordDeliveryQueue create(DiscordSettings settings, BooleanSupplier active, Consumer<String> warning);
    }
    private record State(FileConfiguration source, DiscordSettings settings, DiscordDeliveryQueue queue) { }
    private final Plugin plugin;
    private final ConfigurationManager configurations;
    private final PlatformScheduler scheduler;
    private final UserStateService users;
    private final QueueFactory queueFactory;
    private final Set<Player> pendingSnapshots = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean closed = new AtomicBoolean();
    private State current;

    public DiscordBridge(final Plugin plugin, final ConfigurationManager configurations,
                         final PlatformScheduler scheduler, final UserStateService users) {
        this(plugin, configurations, scheduler, users, DiscordDeliveryQueue::new);
    }

    DiscordBridge(final Plugin plugin, final ConfigurationManager configurations,
                  final PlatformScheduler scheduler, final UserStateService users, final QueueFactory queueFactory) {
        this.plugin = plugin;
        this.configurations = configurations;
        this.scheduler = scheduler;
        this.users = users;
        this.queueFactory = queueFactory;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onChat(final AsyncPlayerChatEvent event) {
        if (event.isCancelled() || closed.get()) return;
        final State state = state();
        if (state.queue() == null || !state.settings().chat()) return;
        final Player player = event.getPlayer();
        // Bound native snapshot tasks separately from the HTTP queue. Coalesce rapid chat per player.
        synchronized (pendingSnapshots) {
            if (pendingSnapshots.size() >= state.settings().queueCapacity() || !pendingSnapshots.add(player)) return;
        }
        final String message = DiscordText.truncate(event.getMessage(), 1024);
        scheduler.runEntity(player, () -> {
            try {
                final State latest = state();
                if (latest != state || closed.get() || !player.hasPermission(DiscordSettings.RELAY_PERMISSION)
                        || hidden(player) || users.staffChat(player.getUniqueId())) return;
                state.queue().offer(DiscordText.format(state.settings().chatFormat(), state.settings().serverName(),
                        player.getName(), message));
            } finally { pendingSnapshots.remove(player); }
        }, () -> pendingSnapshots.remove(player));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(final PlayerJoinEvent event) {
        // Join/quit events already run on the player's owning thread. Do not retain Player in the queue.
        if (event.getJoinMessage() == null || closed.get()) return;
        final State state = state();
        if (state.queue() != null && state.settings().join() && !hidden(event.getPlayer()))
            state.queue().offer(DiscordText.format(state.settings().joinFormat(), state.settings().serverName(),
                    event.getPlayer().getName(), ""));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(final PlayerQuitEvent event) {
        pendingSnapshots.remove(event.getPlayer());
        if (event.getQuitMessage() == null || closed.get()) return;
        final State state = state();
        if (state.queue() != null && state.settings().quit() && !hidden(event.getPlayer()))
            state.queue().offer(DiscordText.format(state.settings().quitFormat(), state.settings().serverName(),
                    event.getPlayer().getName(), ""));
    }

    private boolean hidden(final Player player) {
        return users.vanished(player.getUniqueId()) || player.hasPermission(configurations
                .file("modules/joinquit/config.yml").getString("silent-permission", "essentialsdx.joinquit.silent"));
    }

    private synchronized State state() {
        final FileConfiguration source = configurations.file(DiscordSettings.FILE);
        if (current != null && current.source() == source) return current;
        if (current != null && current.queue() != null) current.queue().close();
        DiscordSettings settings = null;
        DiscordDeliveryQueue queue = null;
        if (!closed.get()) {
            try {
                settings = DiscordSettings.read(source);
                if (settings.enabled()) queue = queueFactory.create(settings,
                        () -> !closed.get() && configurations.file(DiscordSettings.FILE) == source,
                        text -> plugin.getLogger().warning(text));
            } catch (final IllegalArgumentException invalid) {
                plugin.getLogger().warning("Discord bridge is inactive: check " + DiscordSettings.FILE
                        + ". No webhook value or exception details are logged.");
            }
        }
        current = new State(source, settings, queue);
        return current;
    }

    /** Safe aggregate diagnostics; never include webhook URL, content, or player names. */
    public synchronized String diagnostics() {
        if (current == null || current.queue() == null) return "Discord: inactive (outbound-only)";
        final DiscordDeliveryQueue.Statistics stats = current.queue().statistics();
        return "Discord: queued=" + stats.queued() + ", delivered=" + stats.delivered()
                + ", discarded=" + stats.dropped() + ", rate-limited=" + stats.rateLimited();
    }

    @Override public synchronized void close() {
        if (!closed.compareAndSet(false, true)) return;
        pendingSnapshots.clear();
        if (current != null && current.queue() != null) current.queue().close();
        current = null;
    }
}
