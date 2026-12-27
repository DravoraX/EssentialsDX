package com.dravorax.essentialsdx.command;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.menu.HelpMenuController;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.user.UserStateService;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

public final class PlayerInformationCommands {
    private final UserStateService users;
    private final ConfigurationManager configurations;
    private final MessageService messages;
    private final HelpMenuController helpMenu;

    public PlayerInformationCommands(UserStateService users, ConfigurationManager configurations,
                                     MessageService messages, HelpMenuController helpMenu) {
        this.users = users;
        this.configurations = configurations;
        this.messages = messages;
        this.helpMenu = helpMenu;
    }

    public boolean list(final CommandContext context) {
        final boolean seeVanished = context.sender().hasPermission("essentialsdx.vanish.see")
                && configurations.file("modules/player/config.yml")
                .getBoolean("list-show-vanished-to-staff", true);
        final List<String> visible = new ArrayList<>();
        for (final Player player : Bukkit.getOnlinePlayers()) {
            if (context.sender() instanceof Player viewer && !viewer.getUniqueId().equals(player.getUniqueId())
                    && !viewer.canSee(player)) continue;
            if (!users.vanished(player.getUniqueId()) || seeVanished) {
                visible.add(player.getName() + (users.afk(player.getUniqueId()) ? " (AFK)" : ""));
            }
        }
        visible.sort(String.CASE_INSENSITIVE_ORDER);
        messages.send(context.sender(), "player.list", Map.of(
                "count", visible.size(), "players", String.join(", ", visible)));
        return true;
    }

    public boolean help(final CommandContext context) {
        if (context.sender() instanceof Player player
                && configurations.file("modules/player/config.yml").getBoolean("help-gui", true)) {
            if (context.arguments().length == 0) {
                helpMenu.open(player);
            } else {
                helpMenu.openCategory(player, context.argument(0));
            }
            return true;
        }
        messages.sendUnprefixed(context.sender(), "player.help-title");
        for (final String line : configurations.file("modules/player/config.yml")
                .getStringList("help-lines")) {
            if (helpMenu.showsOnlyRegisteredCommands(line)) messages.sendRaw(context.sender(), line);
        }
        return true;
    }

    public List<String> helpSuggestions(final CommandContext context) {
        return context.player().map(helpMenu::categories).orElse(List.of());
    }

    public boolean motd(final CommandContext context) {
        final String server = configurations.file("config.yml")
                .getString("branding.server-name", "Your Network");
        configurations.file("modules/player/config.yml").getStringList("motd-lines")
                .forEach(line -> messages.sendRaw(context.sender(), line, Map.of("server", server)));
        return true;
    }

    public static boolean rules(final CommandContext context, ConfigurationManager configurations, MessageService messages) {
        messages.sendRaw(context.sender(), configurations.file("modules/player/rules.yml")
                .getString("title", "<bold>Rules</bold>"));
        configurations.file("modules/player/rules.yml").getStringList("lines")
                .forEach(line -> messages.sendRaw(context.sender(), line));
        return true;
    }
}
