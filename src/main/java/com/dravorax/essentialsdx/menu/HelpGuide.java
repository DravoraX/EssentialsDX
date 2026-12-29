package com.dravorax.essentialsdx.menu;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;

/** Resolves the same configured help entries for the inventory and text views. */
final class HelpGuide {
    private static final Pattern COMMAND = Pattern.compile(
            "(?<![a-zA-Z0-9_:/<])/(?<label>[a-zA-Z][a-zA-Z0-9_-]*(?::[a-zA-Z][a-zA-Z0-9_-]*)?)");

    private HelpGuide() { }

    static List<Topic> topics(ConfigurationSection config, CommandSender sender, Predicate<String> available) {
        var categories = config.getConfigurationSection("categories");
        if (categories == null) return List.of();
        var topics = new ArrayList<Topic>();
        for (String id : categories.getKeys(false)) {
            var topic = categories.getConfigurationSection(id);
            if (topic == null || !visible(topic, sender)) continue;
            var entries = entries(topic, sender, available);
            if (entries.isEmpty()) continue;
            topics.add(new Topic(id.toLowerCase(Locale.ROOT), topic.getString("name", readable(id)),
                    topic.getString("material", "BOOK"), topic.getInt("slot", -1),
                    topic.getStringList("lore"), entries));
        }
        return List.copyOf(topics);
    }

    private static List<Entry> entries(ConfigurationSection topic, CommandSender sender, Predicate<String> available) {
        var source = topic.getConfigurationSection("entries");
        if (source == null) return List.of();
        var entries = new ArrayList<Entry>();
        for (String id : source.getKeys(false)) {
            var entry = source.getConfigurationSection(id);
            if (entry == null || !visible(entry, sender)) continue;
            String command = entry.getString("command", "").strip();
            boolean external = entry.getBoolean("external", false);
            if (!command.isEmpty()) {
                if (!command.startsWith("/")) command = "/" + command;
                var matcher = COMMAND.matcher(command);
                if (!matcher.lookingAt() || command.codePoints().anyMatch(Character::isISOControl)
                        || (!external && !available.test(normalize(matcher.group("label"))))) {
                    continue;
                }
            }
            List<String> lore = entry.getStringList("lore");
            if (!external) {
                boolean mentionsCommands = lore.stream().anyMatch(line -> COMMAND.matcher(line).find());
                boolean hasVisibleCommand = lore.stream().anyMatch(line ->
                        COMMAND.matcher(line).results().anyMatch(match -> available.test(normalize(match.group(1)))));
                if (command.isEmpty() && mentionsCommands && !hasVisibleCommand) continue;
                lore = lore.stream().filter(line -> COMMAND.matcher(line).results()
                        .allMatch(match -> available.test(normalize(match.group(1))))).toList();
            }
            entries.add(new Entry(entry.getString("name", readable(id)), entry.getString("material", "PAPER"),
                    command, lore));
        }
        return List.copyOf(entries);
    }

    private static boolean visible(ConfigurationSection section, CommandSender sender) {
        String permission = section.getString("permission", "");
        return section.getBoolean("enabled", true) && (permission.isBlank() || sender.hasPermission(permission));
    }

    private static String normalize(String label) {
        return label.toLowerCase(Locale.ROOT);
    }

    private static String readable(String value) {
        String normalized = value.toLowerCase(Locale.ROOT).replace('-', ' ').replace('_', ' ').strip();
        return normalized.isEmpty() ? value : Character.toUpperCase(normalized.charAt(0)) + normalized.substring(1);
    }

    record Topic(String id, String title, String material, int slot, List<String> lore, List<Entry> entries) { }
    record Entry(String title, String material, String command, List<String> lore) {
        List<String> lines() {
            if (command.isBlank()) return lore;
            var lines = new ArrayList<String>(lore.size() + 1);
            lines.add("<aqua><command></aqua>");
            lines.addAll(lore);
            return List.copyOf(lines);
        }
    }
}
