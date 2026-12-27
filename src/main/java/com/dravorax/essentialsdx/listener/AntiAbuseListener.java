package com.dravorax.essentialsdx.listener;

import com.dravorax.essentialsdx.antiabuse.WindowRateLimiter;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerCommandSendEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.server.TabCompleteEvent;

@SuppressWarnings("deprecation")
public final class AntiAbuseListener implements Listener {
    private static final Pattern ADVERTISEMENT = Pattern.compile(
            "(?i)(?:https?://|discord\\.gg/|(?:[a-z0-9-]+\\.)+(?:com|net|org|gg|io|co)(?:\\b|/))");
    private final ConfigurationManager configurations;
    private final MessageService messages;
    private final WindowRateLimiter commands = new WindowRateLimiter();
    private final WindowRateLimiter msg = new WindowRateLimiter();
    // Async chat may finish after quit. Its counters belong to that exact login,
    // so a retired callback cannot recreate global entries or poison a reconnect.
    private final ConcurrentHashMap<UUID, ChatSession> chatSessions = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Long> joinedAt = new ConcurrentHashMap<>();

    private static final class ChatSession {
        final org.bukkit.entity.Player player;
        final WindowRateLimiter rate = new WindowRateLimiter();
        final ArrayDeque<String> repeats = new ArrayDeque<>();
        ChatSession(org.bukkit.entity.Player player) { this.player = player; }
    }

    public AntiAbuseListener(final ConfigurationManager configurations, final MessageService messages) {
        this.configurations = configurations;
        this.messages = messages;
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCommand(final PlayerCommandPreprocessEvent event) {
        if (!allowCommand(event.getPlayer(), event.getMessage())) event.setCancelled(true);
    }

    /** Check a typed or delegated command on that player's owning scheduler. */
    public boolean allowCommand(final org.bukkit.entity.Player player, final String command) {
        if (!enabled() || player.hasPermission("essentialsdx.antiabuse.bypass")) return true;
        final String normalized = normalizedCommand(command);
        if (blockedCommands().stream().map(AntiAbuseListener::normalizedCommand).anyMatch(normalized::startsWith)) {
            messages.send(player, "antiabuse.blocked-command");
            return false;
        }
        final UUID id = player.getUniqueId();
        if (loginProtected(id, normalized)) {
            messages.send(player, "antiabuse.login-grace");
            return false;
        }
        final long now = Instant.now().toEpochMilli();
        if (configuredLimiter("command-rate", commands, id, now)) {
            messages.send(player, "antiabuse.slow-down");
            return false;
        }
        final String root = normalized.split("\\s+", 2)[0].replaceFirst("^/", "");
        if ((root.equals("msg") || root.equals("tell") || root.equals("whisper") || root.equals("pm")
                || root.equals("reply") || root.equals("r"))
                && configuredLimiter("msg-rate", msg, id, now)) {
            messages.send(player, "antiabuse.msg-rate");
            return false;
        }
        return true;
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onChat(final AsyncPlayerChatEvent event) {
        final UUID id = event.getPlayer().getUniqueId();
        final ChatSession session = chatSessions.get(id);
        if (session == null || session.player != event.getPlayer()) return;
        if (!enabled() || event.getPlayer().hasPermission("essentialsdx.antiabuse.bypass")) {
            return;
        }
        final long now = Instant.now().toEpochMilli();
        if (configuredLimiter("chat-rate", session.rate, id, now)) {
            event.setCancelled(true);
            messages.send(event.getPlayer(), "antiabuse.slow-down");
            return;
        }
        if (configurations.file("modules/antiabuse/config.yml").getBoolean("advertising.enabled", true)
                && ADVERTISEMENT.matcher(event.getMessage()).find()
                && !event.getPlayer().hasPermission("essentialsdx.antiabuse.advertising.bypass")) {
            event.setCancelled(true);
            messages.send(event.getPlayer(), "antiabuse.advertising");
            return;
        }
        if (configurations.file("modules/antiabuse/config.yml").getBoolean("repeat-message.enabled", true)
                && repeated(session, event.getMessage())) {
            event.setCancelled(true);
            messages.send(event.getPlayer(), "antiabuse.repeated");
        }
    }

    @EventHandler
    public void onCommandList(final PlayerCommandSendEvent event) {
        if (!enabled() || event.getPlayer().hasPermission("essentialsdx.antiabuse.bypass")
                || !configurations.file("modules/antiabuse/config.yml")
                .getBoolean("tab-completion.hide-unauthorized", true)) {
            return;
        }
        final Set<String> roots = blockedCommands().stream()
                .map(value -> value.replaceFirst("^/", "").split("\\s+", 2)[0])
                .collect(Collectors.toSet());
        event.getCommands().removeIf(command -> command.contains(":") || roots.contains(command.toLowerCase(Locale.ROOT)));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onTabComplete(final TabCompleteEvent event) {
        if (enabled() && !event.getSender().hasPermission("essentialsdx.antiabuse.bypass")
                && blockedCommands().stream().map(AntiAbuseListener::normalizedCommand)
                .anyMatch(blocked -> normalizedCommand(event.getBuffer()).startsWith(blocked))) {
            event.getCompletions().clear();
        }
    }

    @EventHandler
    public void onJoin(final PlayerJoinEvent event) {
        beginSession(event.getPlayer());
    }

    /** Also initializes players already online when this plugin is enabled. */
    public void beginSession(final org.bukkit.entity.Player player) {
        final UUID id = player.getUniqueId();
        chatSessions.put(id, new ChatSession(player));
        joinedAt.put(id, System.currentTimeMillis());
    }

    @EventHandler
    public void onQuit(final PlayerQuitEvent event) {
        final UUID id = event.getPlayer().getUniqueId();
        commands.remove(id);
        msg.remove(id);
        chatSessions.computeIfPresent(id, (ignored, session) -> session.player == event.getPlayer() ? null : session);
        joinedAt.remove(id);
    }

    private boolean configuredLimiter(final String root, final WindowRateLimiter limiter,
                                      final UUID player, final long now) {
        if (!configurations.file("modules/antiabuse/config.yml").getBoolean(root + ".enabled", true)) {
            return false;
        }
        return limited(root, limiter, player, now);
    }

    private boolean limited(final String root, final WindowRateLimiter limiter,
                            final UUID player, final long now) {
        final long seconds = Math.max(1L, configurations.file("modules/antiabuse/config.yml")
                .getLong(root + ".window-seconds", 5L));
        final int maximum = Math.max(1, configurations.file("modules/antiabuse/config.yml")
                .getInt(root + ".maximum", 10));
        return !limiter.allow(player, now, seconds * 1000L, maximum);
    }

    private boolean repeated(final ChatSession session, final String raw) {
        final int maximum = Math.max(1, configurations.file("modules/antiabuse/config.yml")
                .getInt("repeat-message.maximum-repeats", 3));
        final String normalized = raw.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
        final ArrayDeque<String> recent = session.repeats;
        synchronized (recent) {
            if (!recent.isEmpty() && recent.stream().allMatch(normalized::equals)
                    && recent.size() >= maximum - 1) {
                return true;
            }
            if (!recent.isEmpty() && !recent.peekLast().equals(normalized)) {
                recent.clear();
            }
            recent.addLast(normalized);
            while (recent.size() > maximum) {
                recent.removeFirst();
            }
            return false;
        }
    }

    private boolean enabled() {
        return configurations.file("modules/antiabuse/config.yml").getBoolean("enabled", true);
    }

    private boolean loginProtected(final UUID player, final String command) {
        final String root = "login-command-protection";
        if (!configurations.file("modules/antiabuse/config.yml").getBoolean(root + ".enabled", true)) {
            return false;
        }
        final long joined = joinedAt.getOrDefault(player, 0L);
        final long grace = Math.max(0L, Math.min(30L, configurations.file("modules/antiabuse/config.yml")
                .getLong(root + ".grace-seconds", 3L))) * 1000L;
        if (joined == 0L || System.currentTimeMillis() - joined > grace) {
            return false;
        }
        return configurations.file("modules/antiabuse/config.yml")
                .getStringList(root + ".blocked-prefixes").stream()
                .map(value -> value.trim().toLowerCase(Locale.ROOT))
                .filter(value -> !value.isBlank())
                .map(AntiAbuseListener::normalizedCommand)
                .anyMatch(command::startsWith);
    }

    static String normalizedCommand(final String raw) {
        final String normalized = raw.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        final int end = normalized.indexOf(' ');
        final String root = end < 0 ? normalized : normalized.substring(0, end);
        final int namespace = root.lastIndexOf(':');
        return namespace < 0 ? normalized : "/" + root.substring(namespace + 1)
                + (end < 0 ? "" : normalized.substring(end));
    }

    private Set<String> blockedCommands() {
        return configurations.file("modules/antiabuse/config.yml").getStringList("blocked-commands").stream()
                .map(value -> value.trim().toLowerCase(Locale.ROOT))
                .filter(value -> !value.isBlank())
                .collect(Collectors.toUnmodifiableSet());
    }
}
