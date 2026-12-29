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

    public boolean help(CommandContext context) {
        if (context.arguments().length > 1) {
            messages.send(context.sender(), "error.invalid-arguments", Map.of("usage", "/help [topic]"));
        } else {
            helpMenu.show(context.sender(), HelpMenuController.View.PLAYER, context.argument(0));
        }
        return true;
    }

    public List<String> helpSuggestions(CommandContext context) {
        return context.arguments().length <= 1 ? helpMenu.categories(context.sender(), HelpMenuController.View.PLAYER) : List.of();
    }

    public boolean adminHelp(CommandContext context) {
        if (context.arguments().length > 2 || context.arguments().length > 0 && !context.lowerArgument(0).equals("help")) {
            messages.send(context.sender(), "error.invalid-arguments", Map.of("usage", "/admin help [topic]"));
        } else {
            helpMenu.show(context.sender(), HelpMenuController.View.ADMIN, context.argument(1));
        }
        return true;
    }

    public List<String> adminHelpSuggestions(CommandContext context) {
        if (context.arguments().length <= 1) return List.of("help");
        if (context.arguments().length == 2 && context.lowerArgument(0).equals("help")) {
            return helpMenu.categories(context.sender(), HelpMenuController.View.ADMIN);
        }
        return List.of();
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
