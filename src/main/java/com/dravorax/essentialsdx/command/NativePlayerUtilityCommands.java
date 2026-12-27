package com.dravorax.essentialsdx.command;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.user.UserStateService;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.attribute.Attribute;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.potion.PotionEffect;

/** Player-local utilities that don't own a repository or need a movement provider. */
public class NativePlayerUtilityCommands implements Listener {
    private static final UUID CONSOLE_ID = new UUID(0L, 0L);
    private static final Object UNRESTRICTED = new Object();
    private static final String CONFIG = "modules/utility/config.yml";
    protected final ConfigurationManager configurations;
    protected final PlatformScheduler scheduler;
    protected final UserStateService users;
    protected final MessageService messages;
    private final Function<Player, ?> playerAuthority;
    private final ConcurrentHashMap<Confirmation, ClearReview> clearConfirmations = new ConcurrentHashMap<>();

    protected NativePlayerUtilityCommands(final ConfigurationManager configurations, final PlatformScheduler scheduler,
                                          final UserStateService users, final MessageService messages) {
        this(configurations, scheduler, users, messages, player -> UNRESTRICTED);
    }

    /** Authority is read by UUID on either participant's owner thread. Null denies access. */
    public NativePlayerUtilityCommands(final ConfigurationManager configurations, final PlatformScheduler scheduler,
                                       final UserStateService users, final MessageService messages,
                                       final Function<Player, ?> playerAuthority) {
        this.configurations = configurations;
        this.scheduler = scheduler;
        this.users = users;
        this.messages = messages;
        this.playerAuthority = Objects.requireNonNull(playerAuthority, "playerAuthority");
    }

    public boolean heal(final CommandContext context) {
        final Optional<Player> target = target(context, 0, "heal");
        target.ifPresent(player -> runAuthorized(context, player, "heal", () -> {
            final var maximumHealth = player.getAttribute(Attribute.MAX_HEALTH);
            player.setHealth(maximumHealth == null ? 20.0 : maximumHealth.getValue());
            player.setFireTicks(0);
            for (final PotionEffect effect : player.getActivePotionEffects()) {
                player.removePotionEffect(effect.getType());
            }
            final String playerName = player.getName();
            respond(context.sender(), () -> messages.send(context.sender(), "utility.healed",
                    Map.of("player", playerName)));
        }));
        return true;
    }

    public boolean feed(final CommandContext context) {
        final Optional<Player> target = target(context, 0, "feed");
        target.ifPresent(player -> runAuthorized(context, player, "feed", () -> {
            player.setFoodLevel(20);
            player.setSaturation(20.0f);
            player.setExhaustion(0.0f);
            final String playerName = player.getName();
            respond(context.sender(), () -> messages.send(context.sender(), "utility.fed",
                    Map.of("player", playerName)));
        }));
        return true;
    }

    public boolean fly(final CommandContext context) {
        final Optional<Player> target = target(context, 0, "fly");
        target.ifPresent(player -> runAuthorized(context, player, "fly", () -> {
            final boolean enabled = !player.getAllowFlight();
            player.setAllowFlight(enabled);
            if (!enabled && player.getGameMode() != GameMode.CREATIVE && player.getGameMode() != GameMode.SPECTATOR) {
                player.setFlying(false);
            }
            toggleResponse(context.sender(), "Flight", player, enabled);
        }));
        return true;
    }

    public boolean god(final CommandContext context) {
        final Optional<Player> target = target(context, 0, "god");
        target.ifPresent(player -> runAuthorized(context, player, "god", () -> {
            final boolean enabled = users.toggleGod(player.getUniqueId());
            toggleResponse(context.sender(), "God mode", player, enabled);
        }));
        return true;
    }

    public boolean ping(final CommandContext context) {
        final Optional<Player> target = target(context, 0, "ping");
        target.ifPresent(player -> runAuthorized(context, player, "ping", () -> {
            final String playerName = player.getName();
            final int ping = player.getPing();
            respond(context.sender(), () -> messages.send(context.sender(), "utility.ping",
                    Map.of("player", playerName, "ping", ping)));
        }));
        return true;
    }

    public boolean near(final CommandContext context) {
        final Optional<Player> player = context.player();
        if (player.isEmpty()) {
            return true;
        }
        if (playerAuthority.apply(player.get()) == null) {
            messages.send(context.sender(), "error.action-recheck");
            return true;
        }
        if (scheduler.isFolia()) {
            messages.send(context.sender(), "general.feature-unavailable",
                    Map.of("feature", "/near on Folia without cross-entity snapshots"));
            return true;
        }
        final double radius = Math.max(1.0, configurations.file("config.yml").getDouble("near.radius-blocks", 100.0));
        final List<Map.Entry<String, Double>> nearby = new ArrayList<>();
        for (final Player candidate : Bukkit.getOnlinePlayers()) {
            if (candidate.equals(player.get()) || !candidate.getWorld().equals(player.get().getWorld())
                    || !player.get().canSee(candidate) || playerAuthority.apply(candidate) == null) {
                continue;
            }
            final double distance = candidate.getLocation().distance(player.get().getLocation());
            if (distance <= radius) {
                nearby.add(Map.entry(candidate.getName(), distance));
            }
        }
        nearby.sort(Comparator.comparingDouble(Map.Entry::getValue));
        if (nearby.isEmpty()) {
            messages.send(context.sender(), "utility.nearby-none");
        } else {
            final String formatted = String.join(", ", nearby.stream()
                    .map(entry -> entry.getKey() + " (" + Math.round(entry.getValue()) + "m)").toList());
            messages.send(context.sender(), "utility.nearby", Map.of("players", formatted));
        }
        return true;
    }

    public boolean whoIs(final CommandContext context) {
        if (context.arguments().length != 1) {
            messages.send(context.sender(), "error.invalid-arguments", Map.of("usage", "/whois <player>"));
            return true;
        }
        final Player target = Bukkit.getPlayerExact(context.argument(0));
        if (target == null) {
            messages.send(context.sender(), "error.player-not-found", Map.of("player", context.argument(0)));
            return true;
        }
        final long revision = configurations.revision();
        final Authority expected = authority(context.sender(), target);
        if (expected == null) {
            messages.send(context.sender(), "error.action-recheck");
            return true;
        }
        AuthorizedTargetAction.dispatchWithPermission(scheduler, context.sender(), target, "essentialsdx.command.whois",
                () -> utilityEnabled("whois", revision) && expected.equals(authority(context.sender(), target)), () -> {
            final String playerName = target.getName();
            final UUID playerId = target.getUniqueId();
            final String location = target.getWorld().getName() + " @ " + target.getLocation().getBlockX() + ", "
                    + target.getLocation().getBlockY() + ", " + target.getLocation().getBlockZ();
            final GameMode gameMode = target.getGameMode();
            final int ping = target.getPing();
            respond(context.sender(), () -> {
                if (!utilityEnabled("whois", revision) || !context.sender().hasPermission("essentialsdx.command.whois")
                        || !expected.equals(authority(context.sender(), target))) {
                    messages.send(context.sender(), "error.action-recheck"); return;
                }
                messages.sendUnprefixed(context.sender(), "utility.whois-title",
                        Map.of("player", playerName));
                messages.sendUnprefixed(context.sender(), "utility.whois-uuid",
                        Map.of("uuid", playerId));
                messages.sendUnprefixed(context.sender(), "utility.whois-location",
                        Map.of("location", location));
                messages.sendUnprefixed(context.sender(), "utility.whois-mode",
                        Map.of("mode", gameMode));
                messages.sendUnprefixed(context.sender(), "utility.whois-latency",
                        Map.of("ping", ping));
            });
        }, () -> messages.send(context.sender(), "error.action-recheck"));
        return true;
    }

    public boolean clearInventory(final CommandContext context) {
        final Optional<Player> target = context.arguments().length == 0
                ? context.player() : target(context, 0, "clearinventory");
        if (target.isEmpty()) {
            return true;
        }
        final Authority expected = authority(context.sender(), target.get());
        if (expected == null) {
            messages.send(context.sender(), "error.action-recheck");
            return true;
        }
        final UUID senderId = context.sender() instanceof Player sender ? sender.getUniqueId() : CONSOLE_ID;
        final Confirmation key = new Confirmation(senderId, target.get().getUniqueId());
        final boolean confirmed = context.arguments().length > 0
                && context.argument(context.arguments().length - 1).equalsIgnoreCase("confirm");
        final long now = System.nanoTime();
        clearConfirmations.entrySet().removeIf(entry -> now - entry.getValue().expires() >= 0);
        final ClearReview reviewed = clearConfirmations.get(key);
        if (!confirmed || reviewed == null || !expected.equals(reviewed.authority())) {
            final int window = Math.max(1, Math.min(300, configurations.file(CONFIG)
                    .getInt("clear-confirmation-seconds", 15)));
            clearConfirmations.put(key, new ClearReview(expected, now + window * 1_000_000_000L));
            final String command = "/clearinventory " + target.get().getName() + " confirm";
            messages.send(context.sender(), "utility.inventory-confirm", Map.of("command", command));
            return true;
        }
        if (!clearConfirmations.remove(key, reviewed)) return true;
        runAuthorized(context, target.get(), "clearinventory", expected, () -> {
            target.get().getInventory().clear();
            final String playerName = target.get().getName();
            respond(context.sender(), () -> messages.send(context.sender(), "utility.inventory-cleared",
                    Map.of("player", playerName)));
        });
        return true;
    }

    public boolean suicide(final CommandContext context) {
        context.player().ifPresent(player -> {
            if (playerAuthority.apply(player) == null) {
                messages.send(player, "error.action-recheck");
                return;
            }
            player.setHealth(0.0);
            messages.send(player, "utility.suicide");
        });
        return true;
    }

    /** STARTUP: register only where a separate utility damage listener is absent. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDamage(final EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player && users.god(player.getUniqueId())
                && configurations.file(CONFIG).getBoolean("enabled", true)
                && playerAuthority.apply(player) != null) event.setCancelled(true);
    }

    public boolean gameModeCreative(final CommandContext context) {
        return gameMode(context, GameMode.CREATIVE, "/gmc [player]");
    }

    public boolean gameModeSurvival(final CommandContext context) {
        return gameMode(context, GameMode.SURVIVAL, "/gms [player]");
    }

    public boolean gameModeAdventure(final CommandContext context) {
        return gameMode(context, GameMode.ADVENTURE, "/gma [player]");
    }

    public boolean gameModeSpectator(final CommandContext context) {
        return gameMode(context, GameMode.SPECTATOR, "/gmsp [player]");
    }

    private boolean gameMode(final CommandContext context, final GameMode mode, final String usage) {
        final String command = switch (mode) {
            case CREATIVE -> "gmc";
            case SURVIVAL -> "gms";
            case ADVENTURE -> "gma";
            case SPECTATOR -> "gmsp";
        };
        final Optional<Player> target = target(context, 0, command);
        target.ifPresent(player -> runAuthorized(context, player, command, () -> {
            player.setGameMode(mode);
            final String playerName = player.getName();
            respond(context.sender(), () -> messages.send(context.sender(), "utility.gamemode", Map.of(
                    "player", playerName, "mode", mode.name().toLowerCase(java.util.Locale.ROOT))));
        }));
        return true;
    }

    private Optional<Player> target(final CommandContext context, final int argumentIndex, final String command) {
        if (context.arguments().length <= argumentIndex) {
            return context.player().filter(player -> authorized(context, player, command));
        }
        final Player target = Bukkit.getPlayerExact(context.argument(argumentIndex));
        if (target == null) {
            messages.send(context.sender(), "error.player-not-found", Map.of("player", context.argument(argumentIndex)));
            return Optional.empty();
        }
        return authorized(context, target, command) ? Optional.of(target) : Optional.empty();
    }

    private boolean authorized(final CommandContext context, final Player target, final String command) {
        if (!TargetPermissions.allowed(context.sender(), target, command)) {
            respond(context.sender(), () -> messages.send(context.sender(), "error.no-permission"));
            return false;
        }
        return !(context.sender() instanceof Player player) || player.isOnline();
    }

    private void runAuthorized(CommandContext context, Player target, String command, Runnable action) {
        runAuthorized(context, target, command, authority(context.sender(), target), action);
    }

    private void runAuthorized(CommandContext context, Player target, String command, Authority expected, Runnable action) {
        AuthorizedTargetAction.dispatch(scheduler, context.sender(), target, command, () -> {
            var config = configurations.file(CONFIG);
            return config.getBoolean("enabled", true) && config.getBoolean("commands." + command, true)
                    && expected != null && expected.equals(authority(context.sender(), target));
        }, action, () -> messages.sendRaw(context.sender(),
                "<red>Action not applied.</red> <gray>Permission, module state or authorization timing changed; check access and retry.</gray>"));
    }

    private boolean utilityEnabled(String command, long revision) {
        var config = configurations.file(CONFIG);
        return configurations.revision() == revision && config.getBoolean("enabled", true)
                && config.getBoolean("commands." + command, true);
    }

    protected final void toggleResponse(final CommandSender sender, final String feature, final Player target,
                                final boolean enabled) {
        final String targetName = target.getName();
        respond(sender, () -> messages.send(sender, enabled ? "utility.enabled" : "utility.disabled",
                Map.of("feature", feature, "player", targetName)));
    }

    private void respond(final CommandSender sender, final Runnable response) {
        if (sender instanceof Player player) {
            scheduler.runEntity(player, response, () -> { });
        } else {
            scheduler.runGlobal(response);
        }
    }

    private Authority authority(CommandSender sender, Player target) {
        final Object targetAuthority = playerAuthority.apply(target);
        final Object senderAuthority = sender == target ? targetAuthority
                : sender instanceof Player actor ? playerAuthority.apply(actor) : UNRESTRICTED;
        return targetAuthority == null || senderAuthority == null ? null : new Authority(senderAuthority, targetAuthority);
    }

    private record Authority(Object sender, Object target) { }
    private record Confirmation(UUID sender, UUID target) { }
    private record ClearReview(Authority authority, long expires) { }
}
