package com.dravorax.essentialsdx.command;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.user.PlayerProfileRepository;
import com.dravorax.essentialsdx.user.UserStateService;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;

public final class NicknameCommands {
    private static final Pattern RGB_INPUT = Pattern.compile("(?:#[0-9a-f]{6}|[&§]x(?:[&§][0-9a-f]){6})", Pattern.CASE_INSENSITIVE);
    private final Store store;
    private final UserStateService users;
    private final ConfigurationManager configurations;
    private final PlatformScheduler scheduler;
    private final MessageService messages;
    private final java.util.function.BiFunction<Player, String, String> placeholderResolver;

    public NicknameCommands(final PlayerProfileRepository profiles, final UserStateService users,
                            final ConfigurationManager configurations,
                            final PlatformScheduler scheduler, final MessageService messages) {
        this(profiles, users, configurations, scheduler, messages, NicknameCommands::placeholders);
    }

    NicknameCommands(final PlayerProfileRepository profiles, final UserStateService users,
                     final ConfigurationManager configurations, final PlatformScheduler scheduler,
                     final MessageService messages, final java.util.function.BiFunction<Player, String, String> placeholderResolver) {
        this(new Store() {
            @Override public String nickname(UUID id) {
                return profiles.find(id).map(PlayerProfileRepository.Profile::nickname).orElse(null);
            }

            @Override public CompletableFuture<Void> change(UUID id, String name, String nickname,
                                                           Object session, BooleanSupplier valid) {
                return profiles.nicknameDurably(id, name, nickname);
            }
        }, users, configurations, scheduler, messages, placeholderResolver);
    }

    public NicknameCommands(Store store, UserStateService users, ConfigurationManager configurations,
                            PlatformScheduler scheduler, MessageService messages) {
        this(store, users, configurations, scheduler, messages, NicknameCommands::placeholders);
    }

    private NicknameCommands(Store store, UserStateService users, ConfigurationManager configurations,
                             PlatformScheduler scheduler, MessageService messages,
                             java.util.function.BiFunction<Player, String, String> placeholderResolver) {
        this.store = store;
        this.users = users;
        this.configurations = configurations;
        this.scheduler = scheduler;
        this.messages = messages;
        this.placeholderResolver = placeholderResolver;
    }

    public boolean nick(final CommandContext context) {
        final Optional<Player> sender = context.player();
        if (sender.isEmpty()) {
            return true;
        }
        if (context.arguments().length == 0) {
            messages.send(context.sender(), "error.invalid-arguments", Map.of("usage", "/nick <name|off>"));
            return true;
        }
        Player target = sender.get();
        int nicknameStart = 0;
        if (context.arguments().length >= 2 && context.sender().hasPermission("essentialsdx.command.nick.others")) {
            final Player candidate = Bukkit.getPlayerExact(context.argument(0));
            if (candidate != null) {
                target = candidate;
                nicknameStart = 1;
            }
        }
        String requested = context.joinedFrom(nicknameStart);
        if (requested.equalsIgnoreCase("off") || requested.equalsIgnoreCase("reset")) {
            apply(target, null, context, "nick.reset", Map.of("player", target.getName()));
            return true;
        }
        final Player selected = target;
        final String input = requested;
        var scope = scope(context, selected);
        AuthorizedTargetAction.dispatchPrepared(scheduler, context.sender(), selected, "nick",
                () -> allowed(scope, "nick"), () -> {
            final var file = configurations.file("modules/nicknames/config.yml");
            // Only this actor-owner stage queries the permission provider.
            final NickPolicy policy = new NickPolicy(
                    file.getBoolean("allow-minimessage", true) && context.sender().hasPermission("essentialsdx.format.nick"),
                    file.getBoolean("allow-rgb", true), file.getBoolean("allow-gradients", true),
                    file.getBoolean("allow-legacy-colors", true),
                    Math.max(3, Math.min(64, file.getInt("maximum-visible-length", 32))));
            final boolean expand = configurations.file("integrations.yml").getBoolean("placeholderapi.enabled", true)
                    && file.getBoolean("allow-placeholderapi", true)
                    && context.sender().hasPermission("essentialsdx.format.nick.placeholders");
            final String invalid = policy.problem(input);
            if (invalid != null) {
                messages.send(context.sender(), "general.feature-unavailable", Map.of("feature", invalid));
                return null;
            }
            return () -> {
                // Expansions may read live player state: they run on the selected player's owner.
                final String expanded = expand ? placeholderResolver.apply(selected, input) : input;
                final String expandedProblem = policy.problem(expanded);
                if (expandedProblem != null) {
                    respond(context, () -> messages.send(context.sender(), "general.feature-unavailable",
                            Map.of("feature", expandedProblem)));
                    return;
                }
                final String legacy = messages.legacyUserInput(expanded, policy.formatted());
                final String visible = ChatColor.stripColor(legacy);
                if (visible == null || visible.isBlank() || visible.length() > policy.maximum()
                        || visible.codePoints().anyMatch(Character::isISOControl)) {
                    respond(context, () -> messages.send(context.sender(), "nick.invalid", Map.of("maximum", policy.maximum())));
                    return;
                }
                saveNickname(selected, legacy, context, scope, "nick", "nick.changed", Map.of("player", selected.getName(), "nickname", visible));
            };
        }, () -> messages.send(context.sender(), "error.no-permission"));
        return true;
    }

    public boolean realName(final CommandContext context) {
        if (context.arguments().length == 0) {
            messages.send(context.sender(), "error.invalid-arguments", Map.of("usage", "/realname <nickname>"));
            return true;
        }
        final String searched = ChatColor.stripColor(context.joinedFrom(0));
        final Player viewer = context.sender() instanceof Player player ? player : null;
        final boolean seeVanished = context.sender().hasPermission("essentialsdx.vanish.see");
        final Player match = Bukkit.getOnlinePlayers().stream()
                .filter(player -> {
                    final boolean self = viewer != null && viewer.getUniqueId().equals(player.getUniqueId());
                    // The canonical state hides a pending vanish before native hidePlayer callbacks finish.
                    // Other plugins' visibility rules also apply; permission providers run only on the viewer.
                    if (!self && (users.vanished(player.getUniqueId()) && !seeVanished
                            || viewer != null && !viewer.canSee(player))) return false;
                    // Committed immutable profiles are safe across Folia regions. Never read another
                    // player's mutable displayName or fan out one region task per online player.
                    if (store.session(player.getUniqueId()) == null) return false;
                    final String nickname = Optional.ofNullable(store.nickname(player.getUniqueId())).orElse(player.getName());
                    final String visible = ChatColor.stripColor(nickname);
                    return visible != null && visible.equalsIgnoreCase(searched);
                }).findFirst().orElse(null);
        if (match == null) {
            messages.send(context.sender(), "nick.unknown", Map.of("nickname", searched));
        } else {
            messages.send(context.sender(), "nick.realname", Map.of(
                    "nickname", searched, "player", match.getName()));
        }
        return true;
    }

    public boolean nameColor(final CommandContext context) {
        final Optional<Player> player = context.player();
        if (player.isEmpty()) {
            return true;
        }
        if (context.arguments().length != 1) {
            messages.send(context.sender(), "error.invalid-arguments", Map.of("usage", "/namecolor <color|#hex>"));
            return true;
        }
        final String color = context.argument(0);
        if (color.equalsIgnoreCase("reset")) {
            final String current = Optional.ofNullable(ChatColor.stripColor(player.get().getDisplayName()))
                    .filter(value -> !value.isBlank()).orElse(player.get().getName());
            apply(player.get(), current.equals(player.get().getName()) ? null : current, context, "nick.color", Map.of("color", "reset"));
            return true;
        }
        final net.kyori.adventure.text.format.TextColor resolved = color.startsWith("#")
                ? (color.matches("#[0-9a-fA-F]{6}") ? net.kyori.adventure.text.format.TextColor.fromHexString(color) : null)
                : net.kyori.adventure.text.format.NamedTextColor.NAMES.value(color.toLowerCase(java.util.Locale.ROOT));
        if (resolved == null) {
            messages.send(context.sender(), "nick.invalid-color", Map.of("color", color));
            return true;
        }
        if (color.startsWith("#") && !configurations.file("modules/nicknames/config.yml")
                .getBoolean("allow-rgb", true)) {
            messages.send(context.sender(), "general.feature-unavailable", Map.of("feature", "RGB name colors"));
            return true;
        }
        try {
            final String current = Optional.ofNullable(ChatColor.stripColor(player.get().getDisplayName()))
                    .filter(value -> !value.isBlank()).orElse(player.get().getName());
            if (current.codePoints().anyMatch(Character::isISOControl)) {
                messages.send(context.sender(), "nick.invalid-color", Map.of("color", color)); return true;
            }
            // Color a text component, never interpret the existing visible name as new markup.
            final String colored = net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.builder()
                    .character('§').hexColors().useUnusualXRepeatedCharacterHexFormat().build()
                    .serialize(net.kyori.adventure.text.Component.text(current, resolved));
            apply(player.get(), colored, context, "nick.color", Map.of("color", color));
        } catch (final RuntimeException exception) {
            messages.send(context.sender(), "nick.invalid-color", Map.of("color", color));
        }
        return true;
    }

    public boolean glow(final CommandContext context) {
        if (context.arguments().length > 1) {
            messages.send(context.sender(), "error.invalid-arguments", Map.of("usage", "/glow [player]"));
            return true;
        }
        final Player target;
        if (context.arguments().length == 0) {
            target = context.player().orElse(null);
        } else {
            target = Bukkit.getPlayerExact(context.argument(0));
        }
        if (target == null) {
            messages.send(context.sender(), "error.player-not-found", Map.of("player", context.argument(0)));
            return true;
        }
        var scope = scope(context, target);
        AuthorizedTargetAction.dispatch(scheduler, context.sender(), target, "glow",
                () -> allowed(scope, "glow"), () -> {
            final boolean glowing = !target.isGlowing();
            target.setGlowing(glowing);
            final String targetName = target.getName();
            Runnable reply = () -> {
                if (owns(scope.actor(), scope.actorSession())) {
                    messages.send(context.sender(), glowing ? "nick.glow-on" : "nick.glow-off", Map.of("player", targetName));
                }
            };
            if (context.sender() instanceof Player actor) scheduler.runEntity(actor, reply, () -> { });
            else scheduler.runGlobal(reply, () -> { });
        }, () -> messages.send(context.sender(), "error.action-recheck"));
        return true;
    }

    public void applySaved(final Player player) {
        if (!configurations.file("modules/nicknames/config.yml").getBoolean("enabled", true)) return;
        if (store.session(player.getUniqueId()) == null) return;
        String nickname = store.nickname(player.getUniqueId());
        if (nickname != null) applyVisual(player, nickname);
    }

    private void apply(final Player target, final String nickname, CommandContext context, String key, Map<String, ?> values) {
        final String command = key.equals("nick.color") ? "namecolor" : "nick";
        var scope = scope(context, target);
        AuthorizedTargetAction.dispatch(scheduler, context.sender(), target, command,
                () -> allowed(scope, command), () -> {
            saveNickname(target, nickname, context, scope, command, key, values);
        }, () -> messages.send(context.sender(), "error.no-permission"));
    }

    private void saveNickname(final Player target, final String nickname, final CommandContext context,
                              Scope scope, String command, final String key, final Map<String, ?> values) {
        store.change(scope.target(), target.getName(), nickname, scope.targetSession(), () -> allowed(scope, command))
                .whenComplete((ignored, failure) -> {
                // A later committed nickname may overtake this callback. Always render the latest cache.
                if (failure == null) scheduler.runEntity(target, () -> {
                    if (owns(scope.target(), scope.targetSession())
                            && configurations.file("modules/nicknames/config.yml").getBoolean("enabled", true))
                        applyVisual(target, store.nickname(scope.target()));
                }, () -> { });
                Runnable response = () -> {
                    if (!owns(scope.actor(), scope.actorSession())) return;
                    if (failure == null) messages.send(context.sender(), key, values);
                    else messages.sendRaw(context.sender(), "<red>Nickname save was not confirmed. Check storage before retrying.</red>");
                };
                if (context.sender() instanceof Player actor) scheduler.runEntity(actor, response, () -> { });
                else scheduler.runGlobal(response);
            });
    }

    private Scope scope(CommandContext context, Player target) {
        UUID actor = context.player().map(Player::getUniqueId).orElse(null);
        UUID targetId = target.getUniqueId();
        return new Scope(actor, actor == null ? null : store.session(actor), targetId,
                store.session(targetId), configurations.revision());
    }

    private boolean allowed(Scope scope, String command) {
        if (configurations.revision() != scope.revision() || !owns(scope.actor(), scope.actorSession())
                || !owns(scope.target(), scope.targetSession())) return false;
        var config = configurations.file("modules/nicknames/config.yml");
        return config.getBoolean("enabled", true) && config.getBoolean("commands." + command, true);
    }

    private boolean owns(UUID player, Object session) {
        return player == null || session != null && session.equals(store.session(player));
    }

    private record Scope(UUID actor, Object actorSession, UUID target, Object targetSession, long revision) { }

    public interface Store {
        /** An immutable worker session marker used by deferred command callbacks. */
        default Object session(UUID player) { return Boolean.TRUE; }
        String nickname(UUID player);
        CompletableFuture<Void> change(UUID player, String name, String nickname, Object session, BooleanSupplier valid);
    }

    private void respond(final CommandContext context, final Runnable action) {
        if (context.sender() instanceof Player actor) scheduler.runEntity(actor, action, () -> { });
        else scheduler.runGlobal(action);
    }

    record NickPolicy(boolean formatted, boolean rgb, boolean gradients, boolean legacy, int maximum) {
        private static final Pattern LEGACY = Pattern.compile("[&\u00a7][0-9a-fk-orx]", Pattern.CASE_INSENSITIVE);
        private static final Pattern GRADIENT = Pattern.compile("<(?:gradient|rainbow|transition)(?=[:>])", Pattern.CASE_INSENSITIVE);
        String problem(final String input) {
            if (!formatted) return null;
            if (!rgb && RGB_INPUT.matcher(input).find()) return "RGB nicknames";
            if (!gradients && GRADIENT.matcher(input).find()) return "Gradient nicknames";
            if (!legacy && LEGACY.matcher(input).find()) return "Legacy nickname colors";
            return null;
        }
    }

    private static void applyVisual(final Player target, final String nickname) {
        final String visible = nickname == null ? target.getName() : nickname;
        target.setDisplayName(visible);
        target.setPlayerListName(visible);
    }

    private static String placeholders(final Player player, final String input) {
        if (!Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            return input;
        }
        try {
            final Class<?> api = Class.forName("me.clip.placeholderapi.PlaceholderAPI");
            final Object parsed = api.getMethod("setPlaceholders", org.bukkit.OfflinePlayer.class, String.class)
                    .invoke(null, player, input);
            return parsed instanceof String value ? value : input;
        } catch (final ReflectiveOperationException ignored) {
            return input;
        }
    }
}
