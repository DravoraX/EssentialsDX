package com.dravorax.essentialsdx.command;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Level;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/** One reviewed restart, one timer, and entity-owned feedback. Never starts a process itself. */
public final class RestartService implements AutoCloseable {
    private static final String FILE = "modules/utility/config.yml";
    private final JavaPlugin plugin;
    private final ConfigurationManager configs;
    private final PlatformScheduler scheduler;
    private final MessageService messages;
    private final ConcurrentHashMap<String, Long> confirmations = new ConcurrentHashMap<>();
    private final AtomicReference<Run> active = new AtomicReference<>();
    private final AtomicBoolean closed = new AtomicBoolean();

    public RestartService(JavaPlugin plugin, ConfigurationManager configs, PlatformScheduler scheduler, MessageService messages) {
        this.plugin = plugin; this.configs = configs; this.scheduler = scheduler; this.messages = messages;
    }

    public boolean command(CommandContext context) {
        CommandSender sender = context.sender();
        if (closed.get()) return true;
        if (!sender.hasPermission("essentialsdx.command.restart")) { messages.send(sender, "error.no-permission"); return true; }
        var config = configs.file(FILE);
        if (!config.getBoolean("enabled", true) || !config.getBoolean("commands.restart", true)) {
            messages.send(sender, "error.module-disabled", Map.of("module", "utility")); return true;
        }
        String action = context.lowerArgument(0);
        if (context.arguments().length > 1 || (!action.isEmpty() && !action.equals("confirm") && !action.equals("cancel"))) {
            messages.sendRaw(sender, "<gray>Usage: <white>/restart [confirm|cancel]</white></gray>"); return true;
        }
        if (action.equals("cancel")) {
            Run run = active.get();
            if (run != null && !run.phase.compareAndSet(Phase.WAITING, Phase.CANCELLED)) {
                messages.send(sender, "utility.restart-already-scheduled"); return true;
            }
            if (run != null && active.compareAndSet(run, null)) run.cancel();
            confirmations.clear();
            messages.send(sender, "utility.restart-cancelled"); return true;
        }
        if (active.get() != null) { messages.send(sender, "utility.restart-already-scheduled"); return true; }
        String key = sender instanceof Player player ? player.getUniqueId().toString()
                : sender.getClass().getName() + ':' + sender.getName();
        long now = System.nanoTime();
        confirmations.entrySet().removeIf(e -> now - e.getValue() >= 0);
        Long deadline = action.equals("confirm") ? confirmations.remove(key) : null;
        if (deadline == null || now - deadline >= 0) {
            confirmations.put(key, now + config.getInt("restart.confirmation-seconds", 15) * 1_000_000_000L);
            messages.send(sender, "utility.restart-confirm", Map.of("seconds", config.getInt("restart.confirmation-seconds", 15)));
            return true;
        }
        Run run = new Run(sender, config, plugin.getLogger());
        if (!active.compareAndSet(null, run)) { messages.send(sender, "utility.restart-already-scheduled"); return true; }
        messages.send(sender, "utility.restart-checking");
        scheduler.runGlobal(() -> prepare(run), () -> fail(run, "Global scheduler rejected the restart.", null));
        return true;
    }

    private boolean current(Run run) { return !closed.get() && active.get() == run && run.phase.get() != Phase.CANCELLED; }

    private void prepare(Run run) {
        if (!current(run)) return;
        try {
            String mode = run.config.getString("restart.mode", "NATIVE");
            if (mode.equalsIgnoreCase("EXTERNAL")) {
                if (!run.config.getBoolean("restart.external-restart-confirmed", false)) {
                    fail(run, "Set restart.external-restart-confirmed only after configuring your host to relaunch after shutdown.", null); return;
                }
                run.external = true; start(run); return;
            }
            if (!mode.equalsIgnoreCase("NATIVE")) { fail(run, "restart.mode must be NATIVE or EXTERNAL.", null); return; }
            if (scheduler.isFolia()) {
                fail(run, "Folia requires EXTERNAL mode with a configured auto-restarting host/start wrapper; native Spigot restart is not used on region threads.", null); return;
            }
            // Read the server's active settings (also respects a custom --spigot-settings path).
            String script = plugin.getServer().spigot().getConfig().getString("settings.restart-script", "./start.sh");
            scheduler.runAsync(() -> {
                if (!current(run)) return;
                try {
                    if (!scriptAvailable(script)) {
                        fail(run, "The active spigot.yml settings.restart-script is missing or unreadable. Configure it, or use a verified EXTERNAL restart host.", null); return;
                    }
                    scheduler.runGlobal(() -> start(run), () -> fail(run, "Countdown scheduler rejected the restart.", null));
                } catch (RuntimeException error) { fail(run, "Could not check the restart script; see console.", error); }
            }, () -> fail(run, "Restart setup check was rejected.", null));
        } catch (RuntimeException | LinkageError error) { fail(run, "The server restart API is unavailable; see console and the restart guide.", error); }
    }

    static boolean scriptAvailable(String script) {
        // Match Spigot's first-token path convention; do not interpret or execute shell syntax.
        if (script == null || script.isBlank()) return false;
        Path path = Path.of(script.split(" ", 2)[0]);
        return Files.isRegularFile(path) && Files.isReadable(path);
    }

    private void start(Run run) {
        if (!current(run)) return;
        if (run.sender instanceof Player player) {
            scheduler.runEntity(player, () -> {
                if (!current(run)) return;
                if (!player.isOnline() || !player.hasPermission("essentialsdx.command.restart")) {
                    fail(run, "Restart permission was revoked or the requesting player disconnected during setup.", null); return;
                }
                scheduler.runGlobal(() -> beginTimer(run), () -> fail(run, "Countdown was rejected.", null));
            }, () -> fail(run, "Requesting player disconnected during restart setup.", null));
        } else if (!run.sender.hasPermission("essentialsdx.command.restart")) {
            fail(run, "Restart permission was revoked during setup.", null);
        } else beginTimer(run);
    }

    private void beginTimer(Run run) {
        if (!current(run)) return;
        run.timer.set(scheduler.runGlobalAtFixedRate(() -> tick(run), 1L, 20L,
                () -> fail(run, "Countdown could not be scheduled; no restart was requested.", null)));
        if (!current(run)) run.cancel();
    }

    private void tick(Run run) {
        if (!current(run)) return;
        try {
            var live = configs.file(FILE);
            if (!live.getBoolean("enabled", true) || !live.getBoolean("commands.restart", true)) {
                fail(run, "Restart was cancelled because its module or command was disabled.", null); return;
            }
            int seconds = run.remaining--;
            if (seconds >= 0) { broadcast(run, seconds); return; }
            if (!run.phase.compareAndSet(Phase.WAITING, Phase.EXECUTING)) return;
            run.cancel();
            verifyAndRestart(run);
        } catch (RuntimeException | LinkageError error) { fail(run, "Server restart failed; see console. You may retry after fixing the setup.", error); }
    }

    private void verifyAndRestart(Run run) {
        if (run.sender instanceof Player player) {
            scheduler.runEntity(player, () -> {
                if (!current(run)) return;
                if (!player.isOnline() || !player.hasPermission("essentialsdx.command.restart")) {
                    fail(run, "Restart permission changed or the requesting player disconnected during the countdown.", null);
                    return;
                }
                scheduler.runGlobal(() -> executeRestart(run), () -> fail(run, "The server rejected the final restart task.", null));
            }, () -> fail(run, "The requesting player disconnected during the restart countdown.", null));
        } else if (run.sender.hasPermission("essentialsdx.command.restart")) {
            executeRestart(run);
        } else {
            fail(run, "Restart permission changed during the countdown.", null);
        }
    }

    private void executeRestart(Run run) {
        if (!current(run)) return;
        try {
            var live = configs.file(FILE);
            String expectedMode = run.external ? "EXTERNAL" : "NATIVE";
            if (!live.getBoolean("enabled", true) || !live.getBoolean("commands.restart", true)
                    || !expectedMode.equalsIgnoreCase(live.getString("restart.mode", "NATIVE"))
                    || run.external && !live.getBoolean("restart.external-restart-confirmed", false)) {
                fail(run, "Restart settings changed during the countdown. Review the setup before trying again.", null);
                return;
            }
            plugin.getLogger().info("Restart countdown completed; requesting " + (run.external ? "supervised shutdown" : "native restart"));
            if (run.external) plugin.getServer().shutdown();
            else plugin.getServer().spigot().restart();
        } catch (RuntimeException | LinkageError error) {
            fail(run, "Server restart failed; see console. You may retry after fixing the setup.", error);
        }
    }

    private void broadcast(Run run, int seconds) {
        run.advertisedSeconds = seconds;
        var values = Map.of("seconds", seconds);
        boolean chat = seconds == run.initial || seconds <= 5 || seconds % 10 == 0;
        if (chat) messages.sendRaw(plugin.getServer().getConsoleSender(), run.config.getString("restart.broadcast-message", "Restart in <seconds>s"), values);
        // Parse once per update, not twice per online player. Native player calls still run on their owners.
        String[] preparedTitle = null;
        if (run.config.getBoolean("restart.title.enabled", true)) {
            try {
                String title = run.config.getString(seconds == 0 ? "restart.title.final-title" : "restart.title.title", "<red><bold>Server restart</bold></red>");
                String subtitle = run.config.getString(seconds == 0 ? "restart.title.final-subtitle" : "restart.title.subtitle", "<white><seconds>s</white>");
                preparedTitle = new String[] {messages.legacy(title, values), messages.legacy(subtitle, values)};
            } catch (RuntimeException error) {
                if (run.feedbackFailed.compareAndSet(false, true)) plugin.getLogger().log(Level.WARNING, "Restart title format failed; countdown continues", error);
            }
        }
        final String[] title = preparedTitle;
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            scheduler.runEntity(player, () -> {
                if (!current(run) || run.advertisedSeconds != seconds || run.phase.get() != Phase.WAITING) return;
                try {
                    if (title != null) {
                        player.sendTitle(title[0], title[1], 0,
                                run.config.getInt("restart.title.stay-ticks", 30), run.config.getInt("restart.title.fade-out-ticks", 5));
                    }
                    if (chat && run.config.getBoolean("restart.chat-enabled", false)) messages.sendRaw(player, run.config.getString("restart.broadcast-message", "Restart in <seconds>s"), values);
                    if (run.config.getBoolean("restart.sound.enabled", true) && seconds <= 5 && seconds > 0)
                        messages.playSound(player, run.config.getString("restart.sound.name", "block.note_block.hat"), .45f, 1.2f);
                } catch (RuntimeException error) {
                    if (run.feedbackFailed.compareAndSet(false, true)) plugin.getLogger().log(Level.WARNING, "Restart player feedback failed; countdown continues", error);
                }
            }, () -> { });
        }
    }

    private void fail(Run run, String reason, Throwable error) {
        if (!active.compareAndSet(run, null)) return;
        run.phase.set(Phase.CANCELLED);
        run.cancel();
        plugin.getLogger().log(Level.WARNING, "Restart not completed: " + reason, error);
        Runnable notify = () -> messages.send(run.sender, "utility.restart-failed", Map.of("reason", reason));
        if (run.sender instanceof Player player) scheduler.runEntity(player, notify, () -> { });
        else notify.run();
    }

    @Override public void close() {
        closed.set(true); confirmations.clear(); Run run = active.getAndSet(null);
        if (run != null) { run.phase.compareAndSet(Phase.WAITING, Phase.CANCELLED); run.cancel(); }
    }

    private enum Phase { WAITING, EXECUTING, CANCELLED }
    private static final class Run {
        final CommandSender sender;
        final org.bukkit.configuration.file.YamlConfiguration config;
        final java.util.logging.Logger logger;
        final AtomicReference<Runnable> timer = new AtomicReference<>(() -> { });
        final AtomicReference<Phase> phase = new AtomicReference<>(Phase.WAITING);
        final AtomicBoolean feedbackFailed = new AtomicBoolean();
        final int initial;
        int remaining;
        volatile int advertisedSeconds = -1;
        boolean external;
        Run(CommandSender sender, org.bukkit.configuration.file.YamlConfiguration config, java.util.logging.Logger logger) {
            this.sender = sender; this.config = config; this.logger = logger;
            initial = Math.max(0, Math.min(60, config.getInt("restart.countdown-seconds", 10))); remaining = initial;
        }
        void cancel() {
            try { timer.getAndSet(() -> { }).run(); }
            catch (RuntimeException error) { logger.log(Level.WARNING, "Restart timer cancellation failed; stale callbacks remain guarded", error); }
        }
    }
}
