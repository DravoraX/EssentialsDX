package com.dravorax.essentialsdx.command;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

/** A presentation-only countdown. Never executes commands or restarts the server. */
@SuppressWarnings("deprecation")
public final class CountdownService implements AutoCloseable {
    private static final String FILE = "modules/countdown/config.yml";
    private final ConfigurationManager configurations;
    private final PlatformScheduler scheduler;
    private final MessageService messages;
    private final LongSupplier clock;
    private final AtomicReference<Run> active = new AtomicReference<>();
    private final Runnable cancelTimer;
    private volatile boolean closed;

    public CountdownService(ConfigurationManager configurations, PlatformScheduler scheduler, MessageService messages) {
        this(configurations, scheduler, messages, System::nanoTime);
    }
    CountdownService(ConfigurationManager configurations, PlatformScheduler scheduler, MessageService messages, LongSupplier clock) {
        this.configurations = configurations; this.scheduler = scheduler; this.messages = messages; this.clock = clock;
        cancelTimer = scheduler.runGlobalAtFixedRate(this::tick, 20, 20);
    }

    public boolean command(CommandContext context) {
        if (closed || !context.sender().hasPermission("essentialsdx.command.countdown")) {
            messages.send(context.sender(), "error.no-permission"); return true;
        }
        final var snapshot = configurations.fileSnapshot(FILE);
        final var file = snapshot.file();
        if (!file.getBoolean("enabled", true) || !file.getBoolean("commands.countdown", true)) {
            messages.send(context.sender(), "error.module-disabled", Map.of("module", "countdown")); return true;
        }
        if (context.arguments().length == 1 && context.argument(0).equalsIgnoreCase("cancel")) {
            active.set(null);
            messages.sendRaw(context.sender(), file.getString("cancelled-message", "<orange>Countdown cancelled.</orange>"), Map.of());
            return true;
        }
        int seconds;
        try {
            if (context.arguments().length > 1) throw new NumberFormatException();
            seconds = context.arguments().length == 0 ? file.getInt("default-seconds", 20) : Integer.parseInt(context.argument(0));
            if (seconds < 0 || seconds > Math.min(3600, file.getInt("maximum-seconds", 300))) throw new NumberFormatException();
        } catch (NumberFormatException invalid) {
            messages.send(context.sender(), "error.invalid-arguments", Map.of("usage", "/countdown [seconds|cancel] (0.." + file.getInt("maximum-seconds", 300) + ")"));
            return true;
        }
        if (file.getString("audience", "ALL").equalsIgnoreCase("SELF") && !(context.sender() instanceof Player)) {
            messages.send(context.sender(), "error.players-only"); return true;
        }
        final Run run = new Run(context.sender(), file, snapshot.revision(), clock.getAsLong(), seconds);
        if (!active.compareAndSet(null, run)) {
            messages.sendRaw(context.sender(), file.getString("busy-message", "<orange>A countdown is already running. Use /countdown cancel first.</orange>"), Map.of());
            return true;
        }
        scheduler.runGlobal(this::tick, () -> active.compareAndSet(run, null));
        return true;
    }

    void tick() {
        final Run run = active.get();
        if (run == null) return;
        if (!current(run) || run.shown.get() == 0) { active.compareAndSet(run, null); return; }
        final int remaining = remaining(run.initial, run.started, clock.getAsLong());
        if (run.shown.getAndSet(remaining) == remaining) return;
        final Runnable authorized = () -> {
            if (!current(run) || run.shown.get() != remaining) return;
            if (!run.sender.hasPermission("essentialsdx.command.countdown")
                    || run.sender instanceof Player player && !player.isOnline()) {
                active.compareAndSet(run, null); return;
            }
            if (run.file.getString("audience", "ALL").equalsIgnoreCase("SELF") && run.sender instanceof Player self) deliver(run, self, remaining);
            else for (Player player : Bukkit.getOnlinePlayers()) deliver(run, player, remaining);
        };
        if (run.sender instanceof Player player) scheduler.runEntity(player, authorized, () -> active.compareAndSet(run, null));
        else authorized.run();
    }

    static int remaining(int initial, long started, long now) {
        return (int) Math.max(0, initial - Math.max(0, (now - started) / 1_000_000_000L));
    }

    private void deliver(Run run, Player player, int seconds) {
        scheduler.runEntity(player, () -> {
            if (!current(run) || run.shown.get() != seconds || !player.isOnline()) return;
            final String permission = run.file.getString("audience-permission", "");
            if (!permission.isBlank() && !player.hasPermission(permission)) return;
            final Map<String, Object> values = Map.of("seconds", seconds);
            player.sendTitle(messages.legacy(run.file.getString(seconds == 0 ? "complete-title" : "title", "<lime><seconds></lime>"), values),
                    messages.legacy(run.file.getString("subtitle", "<gray>Gᴇᴛ Rᴇᴀᴅʏ</gray>"), values),
                    0, Math.max(20, Math.min(100, run.file.getInt("stay-ticks", 25))), Math.max(0, Math.min(40, run.file.getInt("fade-out-ticks", 5))));
            String sound = run.file.getString(seconds == 0 ? "complete-sound" : "sound", "NONE");
            if (!sound.isBlank() && !sound.equalsIgnoreCase("NONE") && seconds <= run.file.getInt("sound-final-seconds", 5))
                messages.playSound(player, sound, (float) run.file.getDouble("volume", 0.4), (float) run.file.getDouble("pitch", 1.2));
        }, () -> { });
    }
    private boolean current(Run run) { return !closed && active.get() == run && configurations.revision() == run.revision; }
    @Override public void close() { closed = true; active.set(null); cancelTimer.run(); }
    private static final class Run {
        final CommandSender sender; final YamlConfiguration file; final long revision, started; final int initial;
        final AtomicInteger shown = new AtomicInteger(-1);
        Run(CommandSender sender, YamlConfiguration file, long revision, long started, int initial) {
            this.sender = sender; this.file = file; this.revision = revision; this.started = started; this.initial = initial;
        }
    }
}
