package com.dravorax.essentialsdx.announcement;

import com.dravorax.essentialsdx.settings.PlayerPreferences;
import com.dravorax.essentialsdx.settings.Preference;
import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.LongSupplier;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

/** One global clock, independent group deadlines, and owner-region presentation. */
@SuppressWarnings("deprecation")
public final class AnnouncementManager implements AutoCloseable {
    private static final String CONFIG = "modules/announcements/config.yml";
    private static final String CONTENT = "modules/announcements/content.yml";
    private static final String MANUAL = "modules/announcements/broadcast.yml";
    private final ConfigurationManager configurations;
    private final PlatformScheduler scheduler;
    private final MessageService messages;
    private final LongSupplier clock;
    private final Map<String, GroupState> groups = new HashMap<>();
    private final Runnable cancel;
    private volatile boolean closed;
    private long revision = Long.MIN_VALUE;

    public AnnouncementManager(ConfigurationManager configurations, PlatformScheduler scheduler, MessageService messages) {
        this(configurations, scheduler, messages, System::nanoTime);
    }

    AnnouncementManager(ConfigurationManager configurations, PlatformScheduler scheduler, MessageService messages, LongSupplier clock) {
        this.configurations = configurations; this.scheduler = scheduler; this.messages = messages; this.clock = clock;
        this.cancel = scheduler.runGlobalAtFixedRate(this::tick, 20L, 20L);
    }

    synchronized void tick() {
        if (closed) return;
        final long current = configurations.revision();
        final var config = configurations.file(CONFIG);
        final var content = configurations.file(CONTENT);
        if (current != configurations.revision()) return;
        if (revision != current) { groups.clear(); revision = current; }
        if (!config.getBoolean("enabled", false) || !config.getBoolean("automatic-enabled", true)) { groups.clear(); return; }
        final var definitions = content.getConfigurationSection("groups");
        if (definitions == null) { groups.clear(); return; }
        final long now = clock.getAsLong();
        groups.keySet().retainAll(definitions.getKeys(false));
        for (String group : definitions.getKeys(false)) {
            if (!definitions.getBoolean(group + ".enabled", true)) { groups.remove(group); continue; }
            final var entries = definitions.getConfigurationSection(group + ".announcements");
            if (entries == null) continue;
            final List<String> enabled = entries.getKeys(false).stream().filter(id -> entries.getBoolean(id + ".enabled", true)).sorted().toList();
            if (enabled.isEmpty()) continue;
            final long interval = Math.max(15, Math.min(86_400, definitions.getLong(group + ".interval-seconds", config.getLong("interval-seconds", 300)))) * 1_000_000_000L;
            final GroupState state = groups.computeIfAbsent(group, ignored -> new GroupState(now + interval));
            if (now - state.next < 0) continue;
            state.next = now + interval; // Never replay a burst of missed announcements after lag.
            final int index = definitions.getBoolean(group + ".random-order", false)
                    ? ThreadLocalRandom.current().nextInt(enabled.size()) : Math.floorMod(state.cursor++, enabled.size());
            final String id = enabled.get(index);
            final String groupPermission = definitions.getString(group + ".permission", "");
            final String entryPermission = entries.getString(id + ".permission", "");
            for (Player player : Bukkit.getOnlinePlayers()) {
                scheduler.runEntity(player, () -> {
                    if (closed || configurations.revision() != current || !player.isOnline()
                            || !allowed(player, groupPermission) || !allowed(player, entryPermission)
                            || !PlayerPreferences.permits(messages, player.getUniqueId(), Preference.ANNOUNCEMENTS)) return;
                    present(player, content, entries, id);
                }, () -> { });
            }
        }
    }

    private void present(Player player, YamlConfiguration content, ConfigurationSection entries, String id) {
        final String root = id + '.';
        final String mode = entries.getString(root + "mode", content.getString("defaults.mode", "CHAT")).toUpperCase(Locale.ROOT);
        final Map<String, Object> values = Map.of("player", player.getName());
        if (mode.equals("TITLE")) {
            player.sendTitle(messages.legacy(entries.getString(root + "title", ""), values),
                    messages.legacy(entries.getString(root + "subtitle", ""), values),
                    time(entries.getInt(root + "title-times.fade-in", content.getInt("defaults.title-times.fade-in", 10))),
                    time(entries.getInt(root + "title-times.stay", content.getInt("defaults.title-times.stay", 60))),
                    time(entries.getInt(root + "title-times.fade-out", content.getInt("defaults.title-times.fade-out", 10))));
        } else if (mode.equals("ACTION_BAR")) messages.actionBar(player, entries.getString(root + "text", ""), values);
        else {
            final List<String> lines = entries.getStringList(root + "lines");
            if (lines.isEmpty()) messages.sendRaw(player, entries.getString(root + "text", ""), values);
            else lines.forEach(line -> messages.sendRaw(player, line, values));
        }
        sound(player, entries.getString(root + "sound", content.getString("defaults.sound", "NONE")),
                entries.getDouble(root + "sound-volume", content.getDouble("defaults.sound-volume", 0.55)),
                entries.getDouble(root + "sound-pitch", content.getDouble("defaults.sound-pitch", 1.1)));
    }

    public boolean command(CommandContext context) {
        if (closed || !context.sender().hasPermission("essentialsdx.command.announcement")) {
            messages.send(context.sender(), "error.no-permission"); return true;
        }
        final long stamp = configurations.revision();
        final var config = configurations.file(CONFIG);
        final var file = configurations.file(MANUAL);
        if (!config.getBoolean("enabled", false) || !config.getBoolean("commands.announcement", true)) {
            messages.send(context.sender(), "error.module-disabled", Map.of("module", "announcements")); return true;
        }
        final String[] input = splitInput(context.joinedFrom(0));
        if (input == null) {
            messages.send(context.sender(), "error.invalid-arguments", Map.of("usage", "/announcement <title> [| subtitle] (1..256 characters each)")); return true;
        }
        final Map<String, Object> values = Map.of("text", input[0], "subtext", input[1]);
        final String title = messages.legacy(file.getString("title", "<orange><bold><text></bold></orange>"), values);
        final String subtitle = messages.legacy(file.getString("subtitle", "<lime><subtext></lime>"), values);
        for (Player player : Bukkit.getOnlinePlayers()) {
            scheduler.runEntity(player, () -> {
                if (closed || configurations.revision() != stamp || !player.isOnline()
                        || !allowed(player, file.getString("audience-permission", ""))
                        || !PlayerPreferences.permits(messages, player.getUniqueId(), Preference.ANNOUNCEMENTS)) return;
                player.sendTitle(title, subtitle, time(file.getInt("fade-in", 10)), time(file.getInt("stay", 60)), time(file.getInt("fade-out", 15)));
                sound(player, file.getString("sound", "NONE"), file.getDouble("volume", 0.5), file.getDouble("pitch", 1.1));
            }, () -> { });
        }
        messages.sendRaw(context.sender(), file.getString("sent-message", "<green>Announcement queued.</green>"), Map.of());
        return true;
    }

    static String[] splitInput(String raw) {
        if (raw == null || raw.length() > 515 || raw.chars().anyMatch(Character::isISOControl)) return null;
        final String[] parts = raw.split("\\|", -1);
        if (parts.length > 2) return null;
        String title = parts[0].trim(), subtitle = parts.length == 2 ? parts[1].trim() : "";
        return title.isEmpty() || title.length() > 256 || subtitle.length() > 256 ? null : new String[]{title, subtitle};
    }

    private void sound(Player player, String sound, double volume, double pitch) {
        if (sound != null && !sound.isBlank() && !sound.equalsIgnoreCase("NONE"))
            messages.playSound(player, sound, (float) Math.max(0, Math.min(2, volume)), (float) Math.max(0.5, Math.min(2, pitch)));
    }
    private static int time(int ticks) { return Math.max(0, Math.min(1200, ticks)); }
    private static boolean allowed(Player player, String permission) { return permission == null || permission.isBlank() || player.hasPermission(permission); }
    @Override public synchronized void close() { closed = true; cancel.run(); groups.clear(); }
    private static final class GroupState {
        long next; int cursor;
        GroupState(long next) { this.next = next; }
    }
}
