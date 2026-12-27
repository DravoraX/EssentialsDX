package com.dravorax.essentialsdx.settings;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.entity.SpawnCategory;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scoreboard.Criteria;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Scoreboard;

public final class SettingsEffects implements Listener, AutoCloseable {
    public static final String MOB_PERMISSION = "essentialsdx.settings.mob-spawns";
    private final ConfigurationManager configs;
    private final PlatformScheduler scheduler;
    private final PlayerPreferences preferences;
    private final MessageService messages;
    // Sidebar API is only used on Bukkit's primary thread.
    private final Map<UUID, Scoreboard> sidebars = new HashMap<>();
    private final Runnable removeReloadListener;

    public SettingsEffects(ConfigurationManager configs, PlatformScheduler scheduler,
                           PlayerPreferences preferences, MessageService messages) {
        this.configs = configs;
        this.scheduler = scheduler;
        this.preferences = preferences;
        this.messages = messages;
        removeReloadListener = configs.onReload(() -> {
            if (!scheduler.isFolia()) scheduler.runGlobal(() -> Bukkit.getOnlinePlayers().forEach(this::refreshSidebar));
        });
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void filterChat(AsyncPlayerChatEvent event) {
        if (!preferences.available(Preference.CHAT) || !preferences.hasOptOut(Preference.CHAT)) return;
        UUID sender = event.getPlayer().getUniqueId();
        event.getRecipients().removeIf(viewer -> !viewer.getUniqueId().equals(sender)
                && !preferences.on(viewer.getUniqueId(), Preference.CHAT));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void filterSpawn(CreatureSpawnEvent event) {
        if (!preferences.available(Preference.MOB_SPAWNS) || !preferences.hasOptOut(Preference.MOB_SPAWNS) || event.getSpawnReason() != CreatureSpawnEvent.SpawnReason.NATURAL
                || event.getEntity().getSpawnCategory() != SpawnCategory.MONSTER) return;
        int radius = Math.clamp(configs.file(PlayerPreferences.CONFIG).getInt("mob-spawn-radius", 64), 24, 96);
        Location spawn = event.getLocation();
        if (scheduler.isFolia() && !ownsSearchArea(spawn, radius)) return;
        var nearby = spawn.getWorld().getNearbyEntities(spawn, radius, radius, radius,
                entity -> entity instanceof Player);
        boolean veto = false;
        for (var entity : nearby) {
            var player = (Player) entity;
            if (player.getGameMode() == GameMode.SPECTATOR || player.getLocation().distanceSquared(spawn) > radius * radius) continue;
            if (!player.hasPermission(MOB_PERMISSION) || preferences.on(player.getUniqueId(), Preference.MOB_SPAWNS)) return;
            veto = true;
        }
        if (veto) event.setCancelled(true);
    }

    private boolean ownsSearchArea(Location spawn, int radius) {
        // Include the neighbouring chunk the world lookup may touch at the bounds.
        int minX = (spawn.getBlockX() - radius - 1) >> 4, maxX = (spawn.getBlockX() + radius + 1) >> 4;
        int minZ = (spawn.getBlockZ() - radius - 1) >> 4, maxZ = (spawn.getBlockZ() + radius + 1) >> 4;
        for (int x = minX; x <= maxX; x++)
            for (int z = minZ; z <= maxZ; z++)
                if (!scheduler.ownsChunk(spawn.getWorld(), x, z)) return false;
        return true;
    }

    public boolean sidebarAvailable(Player player) {
        if (scheduler.isFolia()) return false;
        var manager = Bukkit.getScoreboardManager();
        if (manager == null) return false;
        var current = player.getScoreboard();
        var owned = sidebars.get(player.getUniqueId());
        if (owned != null && current == owned) return true;
        var main = manager.getMainScoreboard();
        // Switching scoreboards also removes teams and other objective slots from this client.
        return current == main && main.getObjectives().isEmpty() && main.getTeams().isEmpty();
    }

    public void refreshSidebar(Player player) {
        if (scheduler.isFolia()) return;
        var manager = Bukkit.getScoreboardManager();
        if (manager == null) return;
        UUID id = player.getUniqueId();
        var existing = sidebars.get(id);
        if (!preferences.available(Preference.SCOREBOARD) || !preferences.on(id, Preference.SCOREBOARD)) {
            if (existing != null && player.getScoreboard() == existing) player.setScoreboard(manager.getMainScoreboard());
            sidebars.remove(id);
            return;
        }
        if (!sidebarAvailable(player)) {
            sidebars.remove(id);
            return;
        }
        var config = configs.file(PlayerPreferences.CONFIG);
        var board = manager.getNewScoreboard();
        var objective = board.registerNewObjective("edx_settings", Criteria.DUMMY,
                messages.legacy(config.getString("sidebar.title", "<title>EssentialsDX</title>"), Map.of()));
        objective.setDisplaySlot(DisplaySlot.SIDEBAR);
        var lines = config.getStringList("sidebar.lines");
        var values = Map.of("player", player.getName(), "world", player.getWorld().getName());
        for (int index = 0; index < Math.min(lines.size(), 15); index++) {
            var text = messages.legacy(lines.get(index), values);
            String unique = "§" + Integer.toHexString(index) + "§r";
            objective.getScore(unique + text).setScore(lines.size() - index);
        }
        sidebars.put(id, board);
        player.setScoreboard(board);
    }

    @EventHandler public void joined(PlayerJoinEvent event) { refreshSidebar(event.getPlayer()); }
    @EventHandler public void changedWorld(org.bukkit.event.player.PlayerChangedWorldEvent event) { refreshSidebar(event.getPlayer()); }
    @EventHandler public void quit(PlayerQuitEvent event) { if (!scheduler.isFolia()) sidebars.remove(event.getPlayer().getUniqueId()); }

    @Override public void close() {
        removeReloadListener.run();
        if (!scheduler.isFolia() && !sidebars.isEmpty()) {
            var manager = Bukkit.getScoreboardManager();
            if (manager != null) sidebars.forEach((id, board) -> {
                var player = Bukkit.getPlayer(id);
                if (player != null && player.getScoreboard() == board) player.setScoreboard(manager.getMainScoreboard());
            });
        }
        sidebars.clear();
    }
}
