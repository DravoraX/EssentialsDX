package com.dravorax.essentialsdx.command;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.user.PlayerSpeedRepository;
import com.dravorax.essentialsdx.user.PlayerSpeedRepository.Mode;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/** Only owner callbacks touch players/providers; workers receive immutable UUID/level values. */
public final class SpeedCommands implements Listener {
    public static final String CONFIG = "modules/utility/speeds.yml";
    private final PlayerSpeedRepository speeds;
    private final ConfigurationManager configurations;
    private final PlatformScheduler scheduler;
    private final MessageService messages;
    private final Function<UUID, ?> authority;

    public SpeedCommands(PlayerSpeedRepository speeds, ConfigurationManager configurations,
                         PlatformScheduler scheduler, MessageService messages) {
        this(speeds, configurations, scheduler, messages, null);
    }

    /** Regional ownership returns the current lease identity, or null when this worker cannot write. */
    public SpeedCommands(PlayerSpeedRepository speeds, ConfigurationManager configurations,
                         PlatformScheduler scheduler, MessageService messages, Function<UUID, ?> authority) {
        this.speeds = speeds; this.configurations = configurations; this.scheduler = scheduler; this.messages = messages;
        this.authority = authority;
    }

    public boolean speed(CommandContext context) { return command(context, "speed", null); }
    public boolean walk(CommandContext context) { return command(context, "walkspeed", Mode.WALK); }
    public boolean fly(CommandContext context) { return command(context, "flyspeed", Mode.FLY); }

    private boolean command(CommandContext context, String command, Mode selected) {
        String usage = "/" + command + " <1-10|reset> [player]";
        if (context.arguments().length < 1 || context.arguments().length > 2) {
            messages.send(context.sender(), "error.invalid-arguments", Map.of("usage", usage)); return true;
        }
        final Integer level;
        try { level = context.argument(0).equalsIgnoreCase("reset") ? null : Integer.valueOf(context.argument(0)); }
        catch (NumberFormatException invalid) {
            messages.send(context.sender(), "error.invalid-arguments", Map.of("usage", usage)); return true;
        }
        if (level != null && (level < 1 || level > 10)) {
            messages.send(context.sender(), "error.invalid-arguments", Map.of("usage", usage)); return true;
        }
        final Player target = context.arguments().length == 2
                ? Bukkit.getPlayerExact(context.argument(1)) : context.player().orElse(null);
        if (target == null) {
            if (context.arguments().length == 2)
                messages.send(context.sender(), "error.player-not-found", Map.of("player", context.argument(1)));
            return true;
        }
        UUID actor = authority != null && context.sender() instanceof Player player ? player.getUniqueId() : null;
        Object actorLease = actor == null ? null : authority.apply(actor);
        BooleanSupplier accessible = () -> enabled(command) && (actor == null || stillOwns(actor, actorLease));
        AuthorizedTargetAction.dispatch(scheduler, context.sender(), target, command, accessible, () -> {
            UUID id = authority == null ? null : target.getUniqueId();
            Object lease = id == null ? null : authority.apply(id);
            if (id != null && lease == null) {
                respond(context, () -> messages.send(context.sender(), "utility.speed-save-failed")); return;
            }
            Mode mode = selected == null ? (target.isFlying() ? Mode.FLY : Mode.WALK) : selected;
            if (level != null && level > maximum(mode)) {
                respond(context, () -> messages.send(context.sender(), "utility.speed-limit",
                        Map.of("type", mode == Mode.WALK ? "Walk" : "Flight", "maximum", maximum(mode)))); return;
            }
            if (!configurations.file(CONFIG).getBoolean("persistence-enabled", true)) {
                apply(target, mode, level);
                success(context, target, mode, level);
                return;
            }
            UUID playerId = id == null ? target.getUniqueId() : id;
            speeds.change(playerId, mode, level).whenComplete((saved, failure) -> {
                if (failure != null) {
                    respond(context, () -> messages.send(context.sender(), "utility.speed-save-failed")); return;
                }
                // Re-authorize after I/O on the actor owner. Never read a remote permission provider here.
                AuthorizedTargetAction.dispatch(scheduler, context.sender(), target, command, accessible, () -> {
                    if (id != null && !stillOwns(id, lease)) {
                        respond(context, () -> messages.send(context.sender(), "utility.speed-saved-not-applied")); return;
                    }
                    var latest = speeds.find(playerId);
                    if ((id != null && latest.isEmpty()) || !Objects.equals(latest.map(current -> current.level(mode)).orElse(null), level)) {
                        respond(context, () -> messages.send(context.sender(), "utility.speed-superseded")); return;
                    }
                    apply(target, mode, level);
                    success(context, target, mode, level);
                }, () -> messages.send(context.sender(), "utility.speed-saved-not-applied"));
            });
        }, () -> messages.send(context.sender(), "error.no-permission"));
        return true;
    }

    private boolean stillOwns(UUID id, Object lease) {
        return lease != null && lease.equals(authority.apply(id));
    }

    private void apply(Player player, Mode mode, Integer level) {
        int bounded = Math.min(level == null ? (mode == Mode.WALK ? 2 : 1) : level, maximum(mode));
        if (mode == Mode.WALK) player.setWalkSpeed(bounded / 10.0f);
        else player.setFlySpeed(bounded / 10.0f);
    }
    private int maximum(Mode mode) {
        return configurations.file(CONFIG).getInt(mode == Mode.WALK ? "maximum-walk-level" : "maximum-fly-level", 10);
    }
    private boolean enabled(String command) {
        var utility = configurations.file("modules/utility/config.yml");
        return utility.getBoolean("enabled", true) && utility.getBoolean("commands." + command, true)
                && configurations.file(CONFIG).getBoolean("enabled", true);
    }
    private void success(CommandContext context, Player target, Mode mode, Integer level) {
        String name = target.getName();
        int actual = Math.min(level == null ? (mode == Mode.WALK ? 2 : 1) : level, maximum(mode));
        respond(context, () -> messages.send(context.sender(), "utility.speed", Map.of(
                "type", mode == Mode.WALK ? "Walk" : "Flight", "value", actual, "player", name)));
    }
    private void respond(CommandContext context, Runnable action) {
        if (context.sender() instanceof Player player) scheduler.runEntity(player, action, () -> { });
        else scheduler.runGlobal(action, () -> { });
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onJoin(PlayerJoinEvent event) { restore(event.getPlayer()); }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        if (authority != null) speeds.retire(event.getPlayer().getUniqueId());
    }

    /** Call on the player owner's thread again when a transferred player becomes authoritative. */
    public void restore(Player player) {
        if (!restoreEnabled()) return;
        UUID id = player.getUniqueId();
        if (authority == null) {
            restoreCached(player, id);
            return;
        }
        Object lease = authority.apply(id);
        if (!player.isOnline() || lease == null) return;
        speeds.refresh(id).whenComplete((saved, failure) -> {
            if (failure == null) scheduler.runEntity(player, () -> {
                if (player.isOnline() && restoreEnabled() && stillOwns(id, lease)) restoreCached(player, id);
            }, () -> { });
        });
    }

    private boolean restoreEnabled() {
        var config = configurations.file(CONFIG);
        return config.getBoolean("enabled", true) && config.getBoolean("persistence-enabled", true)
                && config.getBoolean("restore-on-join", true)
                && configurations.file("modules/utility/config.yml").getBoolean("enabled", true);
    }

    private void restoreCached(Player player, UUID id) {
        var config = configurations.file(CONFIG);
        speeds.find(id).ifPresent(saved -> {
            for (Mode mode : Mode.values()) {
                String command = mode == Mode.WALK ? "walkspeed" : "flyspeed";
                if (saved.level(mode) == null || !(enabled(command) || enabled("speed"))) continue;
                boolean permitted = !config.getBoolean("restore-requires-permission", true)
                        || enabled(command) && player.hasPermission("essentialsdx.command." + command)
                        || enabled("speed") && player.hasPermission("essentialsdx.command.speed");
                // Minecraft can restore native ability speeds from its own player save too.
                // Skipping our restore alone would not clear a previously saved unauthorized value.
                apply(player, mode, permitted ? saved.level(mode) : null);
            }
        });
    }
}
