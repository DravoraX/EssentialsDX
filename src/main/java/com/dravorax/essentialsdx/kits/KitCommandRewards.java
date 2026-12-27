package com.dravorax.essentialsdx.kits;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.kits.storage.KitLedger;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.PlayerJoinEvent;

/** Durable at-most-one dispatch attempt. External command side effects are never exactly-once SQL work. */
public final class KitCommandRewards implements Listener, AutoCloseable {
    public static final String FILE = "modules/kits/rewards.yml";
    private final KitLedger ledger;
    private final KitCatalog catalog;
    private final ConfigurationManager configs;
    private final PlatformScheduler scheduler;
    private final Logger logger;
    private final AtomicBoolean closed = new AtomicBoolean();
    private final Set<UUID> busy = ConcurrentHashMap.newKeySet();
    private final Semaphore capacity = new Semaphore(64);
    public KitCommandRewards(KitLedger ledger, KitCatalog catalog, ConfigurationManager configs, PlatformScheduler scheduler, Logger logger) {
        this.ledger = ledger; this.catalog = catalog; this.configs = configs; this.scheduler = scheduler; this.logger = logger;
    }
    public List<KitLedger.CommandReward> capture(Player player, String kit, int tier) {
        var file = configs.file(FILE);
        if (!file.getBoolean("enabled", false)) return List.of();
        var entries = file.getMapList("kits." + kit + ".commands");
        if (entries.isEmpty()) return List.of();
        if (!player.getName().matches("[A-Za-z0-9_.-]{1,32}")) throw new IllegalArgumentException("Player name cannot safely enter a command argument");
        List<KitLedger.CommandReward> result = new ArrayList<>();
        for (var entry : entries) {
            String mode = Objects.toString(entry.get("mode"), "PLAYER");
            // A queued reward may survive an account rename. Bind UUID/tier now,
            // but resolve the current account name only on its owner at dispatch.
            String command = Objects.toString(entry.get("command"), "")
                    .replace("%uuid%", player.getUniqueId().toString()).replace("%tier%", Integer.toString(tier));
            if (!trusted(file, mode, command)) throw new IllegalArgumentException("Command not in owner allowlist");
            result.add(new KitLedger.CommandReward(mode, command));
        }
        if (!result.isEmpty() && !player.hasPermission("essentialsdx.kits.command-rewards.receive"))
            throw new IllegalArgumentException("Missing essentialsdx.kits.command-rewards.receive");
        if (result.size() > 16) throw new IllegalArgumentException("Maximum 16 command rewards");
        return List.copyOf(result);
    }
    static boolean trusted(org.bukkit.configuration.file.YamlConfiguration file, String mode, String command) {
        if (!Set.of("PLAYER", "CONSOLE").contains(mode) || command == null || command.isBlank() || command.length() > 1000
                || command.startsWith("/") || command.chars().anyMatch(Character::isISOControl)) return false;
        String root = command.split(" ", 2)[0];
        return root.matches("[a-z][a-z0-9_:-]{0,63}") && file.getStringList(mode.equals("CONSOLE")
                ? "allowed-console-commands" : "allowed-player-commands").contains(root);
    }
    public static List<String> validate(org.bukkit.configuration.file.YamlConfiguration file) {
        var errors = new ArrayList<String>();
        if (file == null) { errors.add(FILE + ": missing configuration"); return errors; }
        if (file.contains("enabled") && !file.isBoolean("enabled")) errors.add(FILE + ": enabled must be true/false");
        for (String key : List.of("allowed-console-commands", "allowed-player-commands")) {
            if (!file.isList(key)) errors.add(FILE + ": " + key + " must be a list (use [])");
            for (String root : file.getStringList(key)) if (!root.matches("[a-z][a-z0-9_:-]{0,63}")) errors.add(FILE + ": invalid root in " + key);
        }
        var kits = file.getConfigurationSection("kits");
        if (kits == null) { errors.add(FILE + ": kits must be a mapping (use {})"); return errors; }
        for (String kit : kits.getKeys(false)) {
            if (!KitCatalog.validId(kit) || !kits.isList(kit + ".commands")) { errors.add(FILE + ": invalid kit/commands at " + kit); continue; }
            var entries = kits.getList(kit + ".commands", List.of());
            if (entries.size() > 16) errors.add(FILE + ": maximum 16 commands per kit");
            for (Object raw : entries) {
                if (!(raw instanceof Map<?, ?> entry) || !trusted(file, Objects.toString(entry.get("mode"), "PLAYER"), Objects.toString(entry.get("command"), ""))) {
                    errors.add(FILE + ": kits." + kit + ".commands needs owner-allowlisted mode/command mappings"); continue;
                }
                String remainder = Objects.toString(entry.get("command"), "").replace("%player%", "Player")
                        .replace("%uuid%", "UUID").replace("%tier%", "1").replace("%operation%", "Reference");
                if (remainder.contains("%")) errors.add(FILE + ": only player/uuid/tier/operation percent placeholders are supported");
            }
        }
        return errors;
    }
    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) { resume(event.getPlayer()); }
    public void resume(Player player) {
        UUID id = player.getUniqueId();
        if (closed.get() || !configs.file(FILE).getBoolean("enabled", false) || !capacity.tryAcquire()) return;
        if (!busy.add(id)) { capacity.release(); return; }
        scheduler.runAsync(() -> {
            try { process(player, id, ledger.commandRewards(id, "PENDING"), 0); }
            catch (Exception failure) { end(id); logger.warning("Kit rewards retained after read failure"); }
        }, () -> end(id));
    }
    private void end(UUID id) { if (busy.remove(id)) capacity.release(); }
    private boolean globallyAllowed(Player player) {
        return !closed.get() && player.isOnline() && player.hasPermission("essentialsdx.kits.command-rewards.receive")
                && configs.file(FILE).getBoolean("enabled", false) && catalog.commandEnabled("kit");
    }
    private boolean allowed(Player player, KitLedger.PendingCommand reward) {
        return globallyAllowed(player) && catalog.find(reward.kit()).filter(kit -> catalog.allowed(player, kit)).isPresent()
                && trusted(configs.file(FILE), reward.mode(), reward.command());
    }
    private void process(Player player, UUID id, List<KitLedger.PendingCommand> entries, int offset) {
        if (closed.get() || offset >= entries.size()) { end(id); return; }
        var reward = entries.get(offset);
        scheduler.runEntity(player, () -> {
            if (!globallyAllowed(player)) { end(id); return; }
            // The ledger bounds the pending list to 64. An unavailable kit stays pending,
            // without reserving its dispatch, and cannot starve another eligible kit.
            if (!allowed(player, reward)) { process(player, id, entries, offset + 1); return; }
            long revision = configs.revision(); long expires = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(2);
            scheduler.runAsync(() -> {
                try {
                    if (closed.get() || !ledger.reserveCommand(reward.id())) { end(id); return; }
                    scheduler.runEntity(player, () -> {
                        if (!allowed(player, reward) || configs.revision() != revision || System.nanoTime() > expires) {
                            complete(player, id, entries, offset, false, "Permission/configuration/admission changed before dispatch"); return;
                        }
                        final String command;
                        try { command = resolveCommand(reward.command(), player.getName(), reward.operation()); }
                        catch (IllegalArgumentException invalid) {
                            complete(player, id, entries, offset, false, "Account name cannot safely enter a reward command"); return;
                        }
                        Runnable dispatch = () -> {
                            boolean success = false; String reason = "Command dispatch not confirmed; inspect before compensating";
                            try {
                                if (!closed.get() && configs.revision() == revision && System.nanoTime() <= expires) {
                                    success = reward.mode().equals("CONSOLE") ? Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command) : player.performCommand(command);
                                    reason = success ? "Dispatch returned true; downstream side effects are not certified" : "Dispatch returned false; do not auto-retry";
                                }
                            } catch (RuntimeException failure) { reason = "Dispatch threw " + failure.getClass().getSimpleName() + "; inspect external effects"; }
                            complete(player, id, entries, offset, success, reason);
                        };
                        if (reward.mode().equals("CONSOLE")) scheduler.runGlobal(dispatch,
                                () -> complete(player, id, entries, offset, false, "Global dispatch unavailable; inspect before compensating"));
                        else dispatch.run();
                    }, () -> complete(player, id, entries, offset, false, "Player session retired before dispatch; inspect before compensating"));
                } catch (Exception failure) { end(id); logger.warning("Kit command " + reward.id() + " retained; inspect durable state"); }
            }, () -> end(id));
        }, () -> end(id));
    }
    static String resolveCommand(String template, String playerName, String operation) {
        if (template.contains("%player%") && (playerName == null || !playerName.matches("[A-Za-z0-9_.-]{1,32}")))
            throw new IllegalArgumentException("Invalid current account name");
        return template.replace("%player%", playerName == null ? "" : playerName).replace("%operation%", operation);
    }
    private void complete(Player player, UUID id, List<KitLedger.PendingCommand> entries, int offset, boolean success, String reason) {
        scheduler.runAsync(() -> {
            try { ledger.finishCommand(entries.get(offset).id(), success, reason); }
            catch (Exception failure) { logger.warning("Kit command result uncertain: " + entries.get(offset).id()); end(id); return; }
            if (success) process(player, id, entries, offset + 1); else end(id);
        }, () -> end(id));
    }
    @Override public void close() { closed.set(true); List.copyOf(busy).forEach(this::end); }
}
