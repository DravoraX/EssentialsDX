package com.dravorax.essentialsdx.command;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.Map;
import java.util.function.LongSupplier;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/** World daylight belongs to Folia's global region, not the invoking player's region. */
public final class TimeCommands {
    public static final String FILE = "modules/time/config.yml";
    private final ConfigurationManager configs;
    private final PlatformScheduler scheduler;
    private final MessageService messages;
    private final LongSupplier clock;

    public TimeCommands(ConfigurationManager configs, PlatformScheduler scheduler, MessageService messages) {
        this(configs, scheduler, messages, System::nanoTime);
    }

    TimeCommands(ConfigurationManager configs, PlatformScheduler scheduler, MessageService messages, LongSupplier clock) {
        this.configs = configs; this.scheduler = scheduler; this.messages = messages; this.clock = clock;
    }

    public boolean day(CommandContext context) { return set(context, "day", 1000); }
    public boolean night(CommandContext context) { return set(context, "night", 13000); }
    public boolean afternoon(CommandContext context) { return set(context, "afternoon", 9000); }

    private boolean set(CommandContext context, String command, int fallback) {
        CommandSender sender = context.sender();
        if (context.arguments().length > 1 || (!(sender instanceof Player) && context.arguments().length != 1)) {
            messages.send(sender, "error.invalid-arguments", Map.of("usage", "/" + command + " [world] (console: world required)"));
            return true;
        }
        boolean explicit = context.arguments().length == 1;
        String name = explicit ? context.argument(0) : ((Player) sender).getWorld().getName();
        long revision = configs.revision();
        if (!enabled(command, revision) || !authorized(sender, command, name)) {
            messages.send(sender, "error.action-recheck"); return true;
        }
        var settings = configs.file(FILE);
        var allowed = settings.getStringList("allowed-worlds");
        if (!allowed.isEmpty() && !allowed.contains(name)) {
            messages.send(sender, "time.world-disabled", Map.of("world", name)); return true;
        }
        int ticks = settings.getInt("presets." + command, fallback);
        scheduler.runGlobal(() -> {
            var world = Bukkit.getWorld(name);
            if (world == null) { respond(sender, () -> messages.send(sender, "time.world-missing", Map.of("world", name))); return; }
            // Recheck permissions on the actor after the global lookup. Never query a
            // player permission provider from Folia's global thread.
            respond(sender, () -> {
                if (!enabled(command, revision) || !authorized(sender, command, name)
                        || sender instanceof Player actor && (!actor.isOnline()
                        || !explicit && !actor.getWorld().getName().equals(name))) {
                    messages.send(sender, "error.action-recheck"); return;
                }
                final long expires = clock.getAsLong() + 1_000_000_000L;
                scheduler.runGlobal(() -> {
                    if (clock.getAsLong() - expires >= 0 || !enabled(command, revision) || Bukkit.getWorld(name) != world) {
                        respond(sender, () -> messages.send(sender, "error.action-recheck")); return;
                    }
                    try {
                        world.setTime(ticks);
                        var values = Map.<String, Object>of("preset", command, "world", world.getName(), "ticks", ticks);
                        respond(sender, () -> messages.send(sender, "time.changed", values));
                    } catch (RuntimeException failure) {
                        java.util.logging.Logger.getLogger("EssentialsDX").log(Level.WARNING, "World time change failed", failure);
                        respond(sender, () -> messages.send(sender, "time.failed"));
                    }
                }, () -> { });
            });
        }, () -> { });
        return true;
    }

    private boolean enabled(String command, long revision) {
        var file = configs.file(FILE);
        return configs.revision() == revision && file.getBoolean("enabled", true)
                && file.getBoolean("commands." + command, true);
    }

    private boolean authorized(CommandSender sender, String command, String world) {
        return sender.hasPermission("essentialsdx.command." + command)
                && (!(sender instanceof Player actor) || actor.getWorld().getName().equals(world)
                || sender.hasPermission("essentialsdx.time.worlds"));
    }

    private void respond(CommandSender sender, Runnable action) {
        if (sender instanceof Player actor) scheduler.runEntity(actor, action, () -> { });
        else scheduler.runGlobal(action, () -> { });
    }
}
