package com.dravorax.essentialsdx.command;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.menu.HelpMenuController;
import com.dravorax.essentialsdx.user.PlayerProfileRepository;
import com.dravorax.essentialsdx.user.PlayerProfileRepository.Profile;
import com.dravorax.essentialsdx.user.UserStateService;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

public final class PlayerCommands {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm z")
            .withZone(ZoneId.systemDefault());
    private final PlayerProfileRepository profiles;
    private final UserStateService users;
    private final MessageService messages;
    private final PlayerInformationCommands information;

    public PlayerCommands(final PlayerProfileRepository profiles, final UserStateService users,
                          final ConfigurationManager configurations, final MessageService messages,
                          final HelpMenuController helpMenu) {
        this.profiles = profiles;
        this.users = users;
        this.messages = messages;
        this.information = new PlayerInformationCommands(users, configurations, messages, helpMenu);
    }

    public boolean seen(final CommandContext context) {
        return showTime(context, TimeKind.SEEN, "/seen <player>");
    }

    public boolean firstJoin(final CommandContext context) {
        return showTime(context, TimeKind.FIRST_JOIN, "/firstjoin [player]");
    }

    public boolean lastSeen(final CommandContext context) {
        return showTime(context, TimeKind.SEEN, "/lastseen [player]");
    }

    public boolean playtime(final CommandContext context) {
        final Optional<Profile> profile = resolveProfile(context, "/playtime [player]");
        if (profile.isEmpty()) {
            return true;
        }
        final long millis = profiles.playtimeMillis(profile.get().id(), Instant.now().toEpochMilli());
        messages.send(context.sender(), "player.playtime", Map.of(
                "player", profile.get().name(), "time", duration(millis)));
        return true;
    }

    public boolean list(final CommandContext context) {
        return information.list(context);
    }

    public boolean help(CommandContext context) {
        return information.help(context);
    }

    public List<String> helpSuggestions(CommandContext context) {
        return information.helpSuggestions(context);
    }

    public boolean adminHelp(CommandContext context) {
        return information.adminHelp(context);
    }

    public List<String> adminHelpSuggestions(CommandContext context) {
        return information.adminHelpSuggestions(context);
    }

    public boolean motd(final CommandContext context) {
        return information.motd(context);
    }

    private boolean showTime(final CommandContext context, final TimeKind kind, final String usage) {
        final Optional<Profile> profile = resolveProfile(context, usage);
        if (profile.isEmpty()) {
            return true;
        }
        if (kind == TimeKind.SEEN && Bukkit.getPlayer(profile.get().id()) != null
                && (!users.vanished(profile.get().id())
                || context.sender().hasPermission("essentialsdx.vanish.see")
                || context.sender() instanceof Player self && self.getUniqueId().equals(profile.get().id()))) {
            messages.send(context.sender(), "player.seen-online", Map.of("player", profile.get().name()));
            return true;
        }
        final long timestamp = kind == TimeKind.FIRST_JOIN ? profile.get().firstJoin() : profile.get().lastSeen();
        messages.send(context.sender(), kind == TimeKind.FIRST_JOIN ? "player.first-join" : "player.last-seen",
                Map.of("player", profile.get().name(), "date", DATE.format(Instant.ofEpochMilli(timestamp))));
        return true;
    }

    private Optional<Profile> resolveProfile(final CommandContext context, final String usage) {
        if (context.arguments().length == 0) {
            if (context.player().isEmpty()) {
                messages.send(context.sender(), "error.invalid-arguments", Map.of("usage", usage));
                return Optional.empty();
            }
            return profiles.find(context.player().get().getUniqueId());
        }
        final Optional<Profile> profile = profiles.findByName(context.argument(0));
        if (profile.isEmpty()) {
            messages.send(context.sender(), "error.player-never-seen", Map.of("player", context.argument(0)));
        }
        return profile;
    }

    private static String duration(final long millis) {
        final Duration value = Duration.ofMillis(Math.max(0L, millis));
        final long days = value.toDays();
        final long hours = value.minusDays(days).toHours();
        final long minutes = value.minusDays(days).minusHours(hours).toMinutes();
        return days > 0 ? days + "d " + hours + "h " + minutes + "m"
                : hours > 0 ? hours + "h " + minutes + "m" : minutes + "m";
    }

    private enum TimeKind { SEEN, FIRST_JOIN }
}
