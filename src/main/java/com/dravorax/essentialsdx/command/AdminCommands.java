package com.dravorax.essentialsdx.command;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.migration.EssentialsXMigrationService;
import com.dravorax.essentialsdx.migration.EssentialsXMigrationService.Result;
import com.dravorax.essentialsdx.menu.AdminMenuController;
import com.dravorax.essentialsdx.module.ModuleManager;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.region.RegionProviderRegistry;
import com.dravorax.essentialsdx.storage.LocationRepository;
import com.dravorax.essentialsdx.teleport.CooldownService;
import com.dravorax.essentialsdx.teleport.TeleportCoordinator;
import com.dravorax.essentialsdx.tpa.DefaultTpaService;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

public final class AdminCommands {
    private static final String[] SUBCOMMANDS = {
            "help", "admin", "setup", "storage", "info", "doctor", "permissions", "performance", "debug", "modules", "reload", "integrations", "regions", "migrate"
    };
    private final JavaPlugin plugin;
    private final ConfigurationManager configurations;
    private final ModuleManager modules;
    private final PlatformScheduler scheduler;
    private final RegionProviderRegistry regions;
    private final TeleportCoordinator teleports;
    private final DefaultTpaService tpa;
    private final CooldownService cooldowns;
    private final LocationRepository locations;
    private final MessageService messages;
    private final EssentialsXMigrationService migrations;
    private final AdminMenuController adminMenu;
    private final com.dravorax.essentialsdx.menu.SetupMenuController setupMenu;
    private final com.dravorax.essentialsdx.economy.SqlEconomyLedger sqlEconomy;
    private final com.dravorax.essentialsdx.menu.ReloadMenuController reloadMenu;
    public com.dravorax.essentialsdx.menu.ReloadMenuController reloadMenu() { return reloadMenu; }
    private CommandRegistry registry;
    public void registry(CommandRegistry value) { registry = java.util.Objects.requireNonNull(value); }
    private record RecoveryReview(java.util.UUID saleId, String action, long expiresAt) { }
    private final java.util.concurrent.ConcurrentHashMap<java.util.UUID, RecoveryReview> recoveryReviews
            = new java.util.concurrent.ConcurrentHashMap<>();
    private final StorageActionAdmission storageAdmission = new StorageActionAdmission();
    private record ReloadReview(long token, long expiresAt) { }
    private final java.util.concurrent.ConcurrentHashMap<java.util.UUID, ReloadReview> reloadReviews
            = new java.util.concurrent.ConcurrentHashMap<>();

    public AdminCommands(final JavaPlugin plugin, final ConfigurationManager configurations,
                         final ModuleManager modules, final PlatformScheduler scheduler,
                         final RegionProviderRegistry regions, final TeleportCoordinator teleports,
                         final DefaultTpaService tpa, final CooldownService cooldowns,
                         final LocationRepository locations, final MessageService messages,
                         final EssentialsXMigrationService migrations, final AdminMenuController adminMenu,
                         final com.dravorax.essentialsdx.menu.SetupMenuController setupMenu,
                         final com.dravorax.essentialsdx.economy.SqlEconomyLedger sqlEconomy) {
        this.plugin = plugin;
        this.configurations = configurations;
        this.modules = modules;
        this.scheduler = scheduler;
        this.regions = regions;
        this.teleports = teleports;
        this.tpa = tpa;
        this.cooldowns = cooldowns;
        this.locations = locations;
        this.messages = messages;
        this.migrations = migrations;
        this.adminMenu = adminMenu;
        this.setupMenu = setupMenu;
        this.sqlEconomy = sqlEconomy;
        this.reloadMenu = new com.dravorax.essentialsdx.menu.ReloadMenuController(configurations, modules, scheduler, messages, plugin.getLogger());
    }

    public boolean execute(final CommandContext context) {
        final String subcommand = context.arguments().length == 0 ? "help" : context.lowerArgument(0);
        if (!Arrays.asList(SUBCOMMANDS).contains(subcommand)) {
            messages.send(context.sender(), "error.invalid-arguments",
                    Map.of("usage", "/essentialsdx <" + String.join("|", SUBCOMMANDS) + ">"));
            return true;
        }
        if (!subcommand.equals("help") && !permitted(context.sender(),
                subcommand.equals("debug") ? "performance" : subcommand)) {
            return true;
        }
        switch (subcommand) {
            case "help" -> help(context.sender());
            case "admin" -> context.player().ifPresent(adminMenu::open);
            case "setup" -> context.player().ifPresent(setupMenu::open);
            case "storage" -> storage(context);
            case "info" -> info(context.sender());
            case "doctor" -> doctor(context);
            case "permissions" -> permissions(context);
            case "performance" -> performance(context.sender());
            case "debug" -> performance(context.sender());
            case "modules" -> moduleStatus(context.sender());
            case "reload" -> reload(context);
            case "integrations" -> integrations(context.sender());
            case "regions" -> regionStatus(context.sender());
            case "migrate" -> migrate(context);
            default -> throw new IllegalStateException("Unhandled subcommand: " + subcommand);
        }
        return true;
    }

    public java.util.List<String> suggestions(final CommandContext context) {
        return context.arguments().length <= 1 ? Arrays.stream(SUBCOMMANDS)
                .filter(subcommand -> subcommand.equals("help") || context.sender().hasPermission(
                        "essentialsdx.admin." + (subcommand.equals("debug") ? "performance" : subcommand)))
                .toList() : java.util.List.of();
    }

    private boolean permitted(final CommandSender sender, final String subcommand) {
        if (!sender.hasPermission("essentialsdx.admin." + subcommand)) {
            messages.send(sender, "error.no-permission");
            return false;
        }
        return true;
    }

    private void permissions(CommandContext context) {
        if (!context.argument(1).equalsIgnoreCase("check") || context.arguments().length < 4
                || context.arguments().length > 5 || (!context.argument(4).isEmpty()
                && !java.util.Set.of("self", "others").contains(context.lowerArgument(4)))) {
            messages.send(context.sender(), "error.invalid-arguments", Map.of("usage", "/edx permissions check <online-player> <command> [self|others]"));
            return;
        }
        Player inspected = Bukkit.getPlayerExact(context.argument(2));
        if (inspected == null) {
            messages.sendRaw(context.sender(), "<orange>Player must be online.</orange> <gray>This checks their live world-specific permissions without changing them.</gray>");
            return;
        }
        var access = registry == null ? java.util.Optional.<CommandRegistry.CommandAccess>empty() : registry.access(context.argument(3));
        if (access.isEmpty()) {
            messages.sendRaw(context.sender(), "<orange>Unknown EssentialsDX command.</orange> <gray>Use the command name or an EssentialsDX alias, without arguments.</gray>");
            return;
        }
        var nodes = plugin.getDescription().getPermissions().stream().map(org.bukkit.permissions.Permission::getName)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        boolean others = context.argument(4).equalsIgnoreCase("others");
        scheduler.runEntity(inspected, () -> {
            if (!inspected.isOnline()) return;
            var findings = new java.util.ArrayList<>(PermissionInspector.inspect(access.get(), inspected::hasPermission, nodes, others, scheduler.isFolia()));
            if (java.util.Set.of("speed", "walkspeed", "flyspeed").contains(access.get().command())) {
                findings.add(new PermissionInspector.Finding(configurations.file("modules/utility/speeds.yml")
                        .getBoolean("enabled", true), "Speed feature enabled", "modules/utility/speeds.yml -> enabled"));
            }
            String playerName = inspected.getName();
            Runnable reply = () -> {
                if (!context.sender().hasPermission("essentialsdx.admin.permissions")
                        || !context.sender().hasPermission("essentialsdx.command.essentialsdx")) return;
                messages.sendRaw(context.sender(), "<orange><bold>Pᴇʀᴍɪssɪᴏɴ ɪɴsᴘᴇᴄᴛᴏʀ</bold></orange> <gray>· <player> · /<command></gray>",
                        Map.of("player", playerName, "command", access.get().command()));
                for (var finding : findings) messages.sendRaw(context.sender(),
                        (finding.passed() ? "<lime>PASS</lime>" : "<red>BLOCKED</red>") + " <white><label></white><newline><gray>  <detail></gray>",
                        Map.of("label", finding.label(), "detail", finding.explanation()));
                messages.sendRaw(context.sender(), "<gray><hint></gray>", Map.of("hint", PermissionInspector.conditionalHint(access.get().command())));
            };
            if (context.sender() instanceof Player viewer) scheduler.runEntity(viewer, reply, () -> { });
            else scheduler.runGlobal(reply);
        }, () -> { });
    }

    private void help(final CommandSender sender) {
        for (final String key : new String[]{"help-title", "help-info", "help-doctor", "help-performance",
                "help-admin", "help-setup", "help-storage", "help-permissions", "help-modules", "help-reload", "help-migrate"}) {
            if (key.equals("help-title") || sender.hasPermission("essentialsdx.admin." + key.substring(5))) {
                messages.sendUnprefixed(sender, "admin." + key);
            }
        }
    }

    private void info(final CommandSender sender) {
        messages.sendUnprefixed(sender, "admin.info-title");
        line(sender, "Version", plugin.getDescription().getVersion());
        line(sender, "Network", configurations.file("config.yml").getString("branding.server-name", "Your Network"));
        line(sender, "Platform", Bukkit.getName() + " " + Bukkit.getBukkitVersion());
        line(sender, "Java", System.getProperty("java.version"));
        line(sender, "Scheduler", scheduler.isFolia() ? "Folia regionized" : "Bukkit/Paper main-thread");
        line(sender, "Region provider", regions.active().id());
    }

    private void doctor(CommandContext context) {
        if (context.argument(1).equalsIgnoreCase("rtp") && context.arguments().length == 3) {
            String id = context.lowerArgument(2);
            if (!id.matches("[a-z0-9_-]{1,64}")) {
                messages.sendRaw(context.sender(), "<orange>Use the destination key from modules/rtp/worlds.yml, for example nether.</orange>");
                return;
            }
            var config = configurations.file("modules/rtp/config.yml");
            var worlds = configurations.file("modules/rtp/worlds.yml");
            scheduler.runGlobal(() -> {
                var world = Bukkit.getWorld(worlds.getString("destinations." + id + ".world", ""));
                com.dravorax.essentialsdx.rtp.RtpDiagnostics.WorldInfo snapshot = null;
                if (world != null) {
                    var border = world.getWorldBorder(); var center = border.getCenter();
                    snapshot = new com.dravorax.essentialsdx.rtp.RtpDiagnostics.WorldInfo(world.getMinHeight(), world.getMaxHeight(),
                            border.getSize(), center.getX(), center.getZ(), world.getEnvironment().name());
                }
                var findings = com.dravorax.essentialsdx.rtp.RtpDiagnostics.inspect(config, worlds, id, snapshot);
                respond(context.sender(), () -> {
                    if (!context.sender().hasPermission("essentialsdx.admin.doctor")) return;
                    messages.sendRaw(context.sender(), "<orange><bold>RTP ᴅᴏᴄᴛᴏʀ</bold></orange> <gray>· <destination></gray>", Map.of("destination", id));
                    for (var finding : findings) {
                        String color = finding.status().equals("BLOCKED") ? "red" : finding.status().equals("PASS") ? "lime" : "orange";
                        messages.sendRaw(context.sender(), "<" + color + "><status></" + color + "> <white><problem></white><newline><gray>  <remedy></gray>",
                                Map.of("status", finding.status(), "problem", finding.problem(), "remedy", finding.remedy()));
                    }
                });
            });
        } else if (context.argument(1).equalsIgnoreCase("report") && context.arguments().length == 2) {
            supportReport(context.sender());
        } else if (context.arguments().length == 1) doctorOverview(context.sender());
        else messages.send(context.sender(), "error.invalid-arguments", Map.of("usage", "/edx doctor [rtp <destination>|report]"));
    }

    private void supportReport(CommandSender sender) {
        final String report = com.dravorax.essentialsdx.diagnostics.SupportReport.render(Map.of(
                "format", 1, "java-major", Runtime.version().feature(), "folia-scheduler", scheduler.isFolia(),
                "economy-backend", sqlEconomy == null ? 0 : 1,
                "enabled-modules", modules.states().values().stream().filter(Boolean::booleanValue).count(),
                "validation-warning-count", configurations.validationWarnings().size(),
                "file-recovery-paused", configurations.fileRecoveryPaused(),
                "pending-tasks", scheduler.pendingTasks(), "async-tasks", scheduler.activeAsyncTasks(), "retained-chunks", scheduler.retainedChunks()));
        // Deliberately chat/console only: no hidden export of private logs or configuration.
        for (String line : report.split("\n")) messages.sendRaw(sender, "<gray><line></gray>", Map.of("line", line));
        messages.sendRaw(sender, "<gray>Economy backend: 0 = legacy YAML, 1 = SQL. This summary has not been uploaded.</gray>");
    }

    private void respond(CommandSender sender, Runnable reply) {
        if (sender instanceof Player player) scheduler.runEntity(player, reply, () -> { });
        else scheduler.runGlobal(reply);
    }

    private void doctorOverview(final CommandSender sender) {
        final int enabledModules = (int) modules.states().values().stream().filter(Boolean::booleanValue).count();
        final int warnings = configurations.validationWarnings().size();
        messages.sendUnprefixed(sender, "admin.doctor-title");
        line(sender, "Platform", Bukkit.getName() + (scheduler.isFolia() ? " (Folia)" : ""));
        line(sender, "Java", System.getProperty("java.version"));
        line(sender, "Economy storage", sqlEconomy == null ? "YAML / coalesced snapshots" : "SQL / durable transactions");
        line(sender, "Other data", "Kits/moderation/speeds: local SQLite; profiles/locations: local YAML");
        final boolean speedsReady = !(plugin instanceof com.dravorax.essentialsdx.EssentialsDxPlugin core)
                || core.speedPreferencesReady();
        line(sender, "Speed preferences", speedsReady ? "Ready; cached reads and durable local commits"
                : "PAUSED: an uncertain save requires restart/review; preserve modules/utility/data/speeds.sqlite and sidecars");
        line(sender, "Region provider", regions.active().id() + (regions.active().available() ? " ✓" : " ✗"));
        line(sender, "Modules", enabledModules + "/" + modules.states().size() + " enabled");
        line(sender, "Configuration", warnings == 0 ? "Valid ✓" : warnings + " warning(s)");
        line(sender, "File recovery", configurations.fileRecoveryPaused()
                ? "PAUSED: stop, back up the plugin folder and restart; preserve recovery/file-transactions.sqlite"
                : "Ready; interrupted configuration/setup saves are recovered before startup loading");
        messages.sendUnprefixed(sender, warnings == 0 && !configurations.fileRecoveryPaused() && speedsReady ? "admin.healthy" : "admin.attention");
        configurations.validationWarnings().stream().limit(5)
                .forEach(warning -> messages.sendUnprefixed(sender, "admin.validation-warning",
                        Map.of("warning", warning)));
    }

    private void performance(final CommandSender sender) {
        messages.sendUnprefixed(sender, "admin.performance-title");
        line(sender, "Tasks", scheduler.pendingTasks() + scheduler.repeatingTasks());
        line(sender, "Async tasks", scheduler.activeAsyncTasks());
        line(sender, "Storage admin actions", storageAdmission.active() + "/" + StorageActionAdmission.LIMIT);
        line(sender, "Economy counters", sqlEconomy == null ? "YAML snapshots" : "SQL transaction counts and latency below");
        line(sender, "Storage model", (sqlEconomy == null ? "YAML balances" : "SQL balances")
                + "; local SQLite kits/moderation/speeds; cached YAML profiles/locations");
        line(sender, "Kit database counters", "Not instrumented; economy counters exclude the kit ledger");
        final Runtime runtime = Runtime.getRuntime();
        line(sender, "Whole-server JVM heap (not plugin-only)", (runtime.totalMemory() - runtime.freeMemory()) / 1_048_576L + " MB");
        line(sender, "Active teleports", teleports.activeOperations());
        line(sender, "Retained teleport chunks", scheduler.retainedChunks());
        line(sender, "Completed teleports", teleports.completedOperations());
        line(sender, "Cancelled teleports", teleports.cancelledOperations());
        line(sender, "Failed teleports", teleports.failedOperations());
        line(sender, "Pending TPA requests", tpa.activeCount());
        line(sender, "Active cooldowns", cooldowns.size());
        line(sender, "Stored warps", locations.warps().size());
        if (plugin instanceof com.dravorax.essentialsdx.EssentialsDxPlugin essentialsDx) {
            line(sender, "Outbound bridge", essentialsDx.discordDiagnostics());
        }
        for (var metric : com.dravorax.essentialsdx.diagnostics.OperationMetrics.snapshots()) {
            line(sender, metric.name(), String.format(java.util.Locale.ROOT,
                    "count=%d queued=%d last=%.2fms avg=%.2fms max=%.2fms slow(>=100ms)=%d failed=%d",
                    metric.count(), metric.queued(), metric.lastMs(), metric.averageMs(), metric.maximumMs(),
                    metric.slowOver100Ms(), metric.failures()));
        }
        line(sender, "Teleport timing", "End-to-end, includes configured warm-up and cancelled/failed operations");
    }

    private void moduleStatus(final CommandSender sender) {
        messages.sendUnprefixed(sender, "admin.modules-title");
        modules.states().forEach((module, enabled) -> messages.sendUnprefixed(sender,
                enabled ? "admin.module-enabled" : "admin.module-disabled",
                Map.of("module", module.name().toLowerCase(Locale.ROOT))));
    }

    private void reload(final CommandContext context) {
        final CommandSender sender = context.sender();
        final boolean confirm = context.argument(1).equalsIgnoreCase("confirm");
        if (!context.argument(1).isEmpty() && !confirm && !context.argument(1).equalsIgnoreCase("preview")) {
            messages.send(sender, "error.invalid-arguments", Map.of("usage", "/edx reload [preview|confirm]"));
            return;
        }
        if (sender instanceof Player player) { reloadMenu.open(player); return; }
        final java.util.UUID id = sender instanceof Player player ? player.getUniqueId() : new java.util.UUID(0, 0);
        reloadReviews.entrySet().removeIf(entry -> entry.getValue().expiresAt < System.nanoTime());
        final ReloadReview reviewed = confirm ? reloadReviews.remove(id) : null;
        if (confirm && reviewed == null) {
            messages.sendRaw(sender, "<orange>Preview first with /edx reload preview. Reviews expire after 60 seconds.</orange>");
            return;
        }
        messages.sendRaw(sender, "<gray>Validating configuration files…</gray>");
        scheduler.runAsync(() -> {
            try {
                if (!OwnerPermissions.check(scheduler, sender, "essentialsdx.admin.reload",
                        "essentialsdx.command.essentialsdx").join())
                    throw new com.dravorax.essentialsdx.config.ConfigurationException(java.util.List.of("Reload permission changed."));
                final var preview = confirm ? configurations.applyReload(reviewed.token) : configurations.prepareReload();
                if (confirm) modules.reload();
                else if (reloadReviews.size() < 1024) reloadReviews.put(id, new ReloadReview(preview.revision(),
                        System.nanoTime() + 60_000_000_000L));
                notifySender(sender, () -> {
                    if (confirm) messages.send(sender, "general.reload-complete");
                    else {
                        line(sender, "Changed settings", preview.changes().size());
                        preview.changes().stream().limit(20).forEach(change -> line(sender, "Change", change));
                        if (preview.changes().size() > 20) line(sender, "Additional changed keys", preview.changes().size() - 20);
                        messages.sendRaw(sender, "<lime>Review complete. Apply with /edx reload confirm within 60 seconds.</lime>");
                    }
                    preview.restartRequired().forEach(change -> line(sender, "Requires full restart (not applied live)", change));
                });
            } catch (com.dravorax.essentialsdx.config.ConfigurationException invalid) {
                invalid.problems().forEach(problem -> plugin.getLogger().warning("Reload rejected: " + problem));
                notifySender(sender, () -> {
                    messages.sendRaw(sender, "<red>Configuration rejected. The previous working configuration is still active.</red>");
                    invalid.problems().stream().limit(10).forEach(problem -> line(sender, "Problem", problem));
                });
            } catch (RuntimeException failure) {
                plugin.getLogger().log(java.util.logging.Level.WARNING, "Configuration reload failed", failure);
                notifySender(sender, () -> messages.sendRaw(sender, "<red>Reload could not complete. See the console for the cause.</red>"));
            }
        });
    }

    private void storage(final CommandContext context) {
        if (sqlEconomy == null) {
            messages.sendRaw(context.sender(), "<gray>Economy uses YAML snapshots. Configure economy.backend in storage.yml and restart to use SQL.</gray>");
            return;
        }
        final String action = context.lowerArgument(1);
        final int arguments = context.arguments().length;
        final boolean valid = switch (action) {
            case "", "pending" -> arguments <= 3;
            case "backup" -> arguments == 2;
            case "transaction", "audit" -> arguments == 3;
            case "recover", "cancel" -> arguments == 3 || arguments == 4
                    && context.argument(3).equalsIgnoreCase("confirm");
            default -> false;
        };
        if (!valid) {
            messages.sendRaw(context.sender(), "<gray>/edx storage backup | pending [page] | transaction <UUID> | recover <UUID> [confirm] | cancel <UUID> [confirm] | audit <UUID></gray>");
            return;
        }
        if (action.equals("cancel") && !permitted(context.sender(), "storage.cancel")) return;
        final int pendingPage;
        try {
            pendingPage = context.argument(2).isEmpty() ? 1 : action.equals("pending")
                    ? Integer.parseInt(context.argument(2)) : 1;
            if (pendingPage < 1) throw new NumberFormatException("Page must be positive");
        } catch (NumberFormatException invalidPage) {
            messages.sendRaw(context.sender(), "<orange>Pending-sale page must be a positive whole number.</orange>");
            return;
        }
        final java.util.UUID actor = context.sender() instanceof Player player ? player.getUniqueId() : new java.util.UUID(0, 0);
        final String actorName = context.sender().getName();
        recoveryReviews.entrySet().removeIf(entry -> entry.getValue().expiresAt < System.nanoTime());
        final var admission = storageAdmission.tryAcquire(actor);
        if (admission == null) {
            messages.sendRaw(context.sender(), "<orange>Another storage action is still running for you, or the server storage budget is full. Wait for it to finish before retrying. No new action started.</orange>");
            return;
        }
        try {
            scheduler.runAsync(() -> {
                try {
                    if (!OwnerPermissions.check(scheduler, context.sender(), "essentialsdx.admin.storage",
                            "essentialsdx.command.essentialsdx").join())
                        throw new IllegalStateException("Storage administration permission changed.");
                    if (action.equals("cancel") && !OwnerPermissions.check(scheduler, context.sender(),
                            "essentialsdx.admin.storage.cancel").join())
                        throw new IllegalStateException("Sale cancellation permission changed.");
                    if (action.equals("backup")) {
                        final var directory = plugin.getDataFolder().toPath().resolve("backups/sqlite");
                        final var backup = sqlEconomy.backupSqlite(directory.resolve("economy-" + System.currentTimeMillis()
                                + "-" + java.util.UUID.randomUUID() + ".sqlite"));
                        notifySender(context.sender(), () -> line(context.sender(), "Verified SQLite backup", backup));
                    } else if (action.equals("transaction")) {
                        var result = sqlEconomy.find(java.util.UUID.fromString(context.argument(2)));
                        notifySender(context.sender(), () -> line(context.sender(), "Transaction", result
                                .map(value -> "successful=" + value.successful() + ", amount=" + value.amount()
                                        + ", resulting balance=" + value.balance() + ", error=" + value.error())
                                .orElse("Not recorded. An unknown outcome is not proof that inventory is intact.")));
                    } else if (action.equals("cancel")) {
                        final java.util.UUID id = java.util.UUID.fromString(context.argument(2));
                        final var sale = sqlEconomy.findSale(id).orElseThrow(() -> new IllegalStateException("Unknown sale reference"));
                        if (!sale.state().equals("PREPARED"))
                            throw new IllegalStateException("Only PREPARED sales can be cancelled. " + sale.state()
                                    + " requires inventory/transaction review. Nothing changed.");
                        if (!context.argument(3).equalsIgnoreCase("confirm")) {
                            offerRecoveryReview(actor, id, action);
                            notifySender(context.sender(), () -> {
                                line(context.sender(), "Unstarted sale player", sale.playerName());
                                line(context.sender(), "Unstarted sale amount", sale.amount());
                                messages.sendRaw(context.sender(), "<orange>This cancels ONLY an unstarted reservation. No money or items will be granted, removed or returned. The original record and staff audit are retained.</orange>");
                                messages.sendRaw(context.sender(), "<lime>Confirm within 60 seconds: /edx storage cancel <id> confirm</lime>", Map.of("id", id.toString()));
                            });
                            return;
                        }
                        final var reviewed = recoveryReviews.remove(actor);
                        if (reviewed == null || !reviewed.saleId.equals(id) || !reviewed.action.equals(action)
                                || reviewed.expiresAt < System.nanoTime())
                            throw new IllegalStateException("Run /edx storage cancel <id> first to review this exact unstarted sale.");
                        if (!OwnerPermissions.check(scheduler, context.sender(), "essentialsdx.admin.storage",
                                "essentialsdx.admin.storage.cancel", "essentialsdx.command.essentialsdx").join())
                            throw new IllegalStateException("Storage administration permission changed before cancellation.");
                        final boolean cancelled = sqlEconomy.cancelPreparedSale(id,
                                new com.dravorax.essentialsdx.economy.SqlEconomyLedger.RecoveryActor(actor, actorName));
                        plugin.getLogger().info("Unstarted sale cancellation " + id + " confirmed by " + actorName);
                        notifySender(context.sender(), () -> line(context.sender(),
                                cancelled ? "Unstarted sale cancelled and audited; no items or money changed"
                                        : "Sale already cancelled; nothing changed", id));
                    } else if (action.equals("recover")) {
                        final java.util.UUID id = java.util.UUID.fromString(context.argument(2));
                        final var sale = sqlEconomy.findSale(id).orElseThrow(() -> new IllegalStateException("Unknown sale reference"));
                        if (!sale.state().equals("ITEMS_SAVED"))
                            throw new IllegalStateException("Only ITEMS_SAVED can be credited automatically. " + sale.state()
                                    + " requires manual inventory/transaction review. This command changed nothing;"
                                    + " the original sale may already have removed items.");
                        if (!context.argument(3).equalsIgnoreCase("confirm")) {
                            offerRecoveryReview(actor, id, action);
                            notifySender(context.sender(), () -> {
                                line(context.sender(), "Recovery player", sale.playerName());
                                line(context.sender(), "Recovery amount", sale.amount());
                                messages.sendRaw(context.sender(), "<orange>Inventory checkpoint exists. This will replay ONLY the missing credit using its original transaction ID.</orange>");
                                messages.sendRaw(context.sender(), "<lime>Confirm within 60 seconds: /edx storage recover <id> confirm</lime>", Map.of("id", id.toString()));
                            });
                            return;
                        }
                        final var reviewed = recoveryReviews.remove(actor);
                        if (reviewed == null || !reviewed.saleId.equals(id) || !reviewed.action.equals(action)
                                || reviewed.expiresAt < System.nanoTime())
                            throw new IllegalStateException("Run /edx storage recover <id> first to review this exact sale.");
                        final var config = configurations.file("modules/economy/config.yml");
                        if (!OwnerPermissions.check(scheduler, context.sender(), "essentialsdx.admin.storage",
                                "essentialsdx.command.essentialsdx").join())
                            throw new IllegalStateException("Storage administration permission changed before credit.");
                        final var outcome = sqlEconomy.completeSale(id,
                                new java.math.BigDecimal(config.getString("starting-balance", "0")),
                                new java.math.BigDecimal(config.getString("maximum-balance", "1000000000000")),
                                new com.dravorax.essentialsdx.economy.SqlEconomyLedger.RecoveryActor(actor, actorName));
                        plugin.getLogger().info("Sale recovery " + id + " / " + outcome.action() + " confirmed by " + actorName);
                        if (!outcome.transaction().successful()) {
                            notifySender(context.sender(), () -> line(context.sender(),
                                    "Recovery credit rejected; sale is in audited manual review",
                                    id + " / " + outcome.transaction().error()));
                            return;
                        }
                        notifySender(context.sender(), () -> line(context.sender(),
                                outcome.action() == com.dravorax.essentialsdx.economy.SqlEconomyLedger.RecoveryAction.ALREADY_COMPLETE
                                        ? "Sale already complete; no second credit" : "Recovery credited", id));
                    } else if (action.equals("audit")) {
                        final java.util.UUID id = java.util.UUID.fromString(context.argument(2));
                        final var audits = sqlEconomy.recoveryAudits(id, 20);
                        notifySender(context.sender(), () -> {
                            line(context.sender(), "Recovery actions for sale " + id, audits.size());
                            audits.forEach(audit -> line(context.sender(), audit.action().name(),
                                    audit.actorName() + " / " + audit.actorId() + " / "
                                            + java.time.Instant.ofEpochMilli(audit.createdAt()) + " / " + audit.id()));
                        });
                    } else if (action.equals("pending") || action.isEmpty()) {
                        final int page = pendingPage;
                        final var pending = sqlEconomy.pendingSalePage(page, 20);
                        final long pages = Math.max(1L, pending.total() / 20 + (pending.total() % 20 == 0 ? 0 : 1));
                        notifySender(context.sender(), () -> {
                            line(context.sender(), "Pending sales (page " + page + "/" + pages + ")", pending.total());
                            pending.records().forEach(sale -> line(context.sender(), sale.id().toString(),
                                    sale.playerName() + " / " + sale.state() + " / " + sale.amount()));
                            messages.sendRaw(context.sender(), "<gray>/edx storage backup | pending [page] | transaction <UUID> | recover <UUID> [confirm] | cancel <UUID> [confirm] | audit <UUID></gray>");
                        });
                    } else {
                        throw new IllegalArgumentException("Use /edx storage backup | pending [page] | transaction <UUID> | recover <UUID> [confirm] | cancel <UUID> [confirm] | audit <UUID>");
                    }
                } catch (RuntimeException failure) {
                    notifySender(context.sender(), () -> line(context.sender(), "Storage action not completed", failure.getMessage()));
                } finally {
                    admission.close();
                }
            }, () -> {
                admission.close();
                notifySender(context.sender(), () -> messages.sendRaw(context.sender(),
                        "<orange>Storage action did not start because the plugin is shutting down. Nothing changed.</orange>"));
            });
        } catch (RuntimeException failure) {
            admission.close();
            throw failure;
        }
    }

    private void offerRecoveryReview(java.util.UUID actor, java.util.UUID saleId, String action) {
        synchronized (recoveryReviews) {
            if (recoveryReviews.size() >= 1024 && !recoveryReviews.containsKey(actor))
                throw new IllegalStateException("Too many pending recovery reviews; try again shortly.");
            recoveryReviews.put(actor, new RecoveryReview(saleId, action, System.nanoTime() + 60_000_000_000L));
        }
    }

    private void integrations(final CommandSender sender) {
        messages.sendUnprefixed(sender, "admin.integrations-title");
        for (final String name : new String[]{"MultiRegionDX", "PlaceholderAPI", "Vault", "LuckPerms"}) {
            final boolean installed = Bukkit.getPluginManager().getPlugin(name) != null;
            line(sender, name, installed ? "Detected" : "Not installed");
        }
        if (Bukkit.getPluginManager().getPlugin("MultiRegionDX") != null
                && regions.active().id().equals("standalone")) {
            messages.sendUnprefixed(sender, "admin.provider-missing");
        }
    }

    private void regionStatus(final CommandSender sender) {
        messages.sendUnprefixed(sender, "admin.regions-title");
        line(sender, "Provider", regions.active().id());
        line(sender, "Available", String.join(", ", regions.active().availableRegions()));
    }

    private void migrate(final CommandContext context) {
        if (!context.argument(1).equalsIgnoreCase("essentialsx")) {
            messages.send(context.sender(), "error.invalid-arguments",
                    Map.of("usage", "/edx migrate essentialsx [confirm]"));
            return;
        }
        if (Bukkit.getPluginManager().isPluginEnabled("Essentials")) {
            messages.sendUnprefixed(context.sender(), "admin.migration-disable-source");
            return;
        }
        final boolean apply = context.argument(2).equalsIgnoreCase("confirm");
        messages.sendUnprefixed(context.sender(), apply
                ? "admin.migration-importing" : "admin.migration-scanning");
        migrations.run(apply).whenComplete((result, failure) -> notifySender(context.sender(), () -> {
            if (failure != null) {
                messages.sendUnprefixed(context.sender(), "admin.migration-failed",
                        Map.of("reason", failure.getMessage()));
                return;
            }
            showMigrationResult(context.sender(), result);
        }));
    }

    private void showMigrationResult(final CommandSender sender, final Result result) {
        if (result.busy()) {
            messages.sendUnprefixed(sender, "admin.migration-busy");
            return;
        }
        if (result.error() != null) {
            messages.sendUnprefixed(sender, "admin.migration-unavailable",
                    Map.of("reason", result.error()));
            return;
        }
        messages.sendUnprefixed(sender, result.applied()
                ? "admin.migration-complete-title" : "admin.migration-preview-title");
        line(sender, "Users scanned", result.users());
        line(sender, result.applied() ? "Homes imported" : "Homes available", result.homes());
        line(sender, result.applied() ? "Warps imported" : "Warps available", result.warps());
        line(sender, result.applied() ? "Spawn imported" : "Spawn available", result.spawn() ? "yes" : "no");
        line(sender, "Invalid records skipped", result.skipped());
        if (result.applied()) {
            line(sender, "Backup/report", result.backup());
        } else {
            messages.sendUnprefixed(sender, "admin.migration-review");
        }
    }

    private void notifySender(final CommandSender sender, final Runnable task) {
        if (sender instanceof Player player) {
            scheduler.runEntity(player, task, () -> { });
        } else {
            scheduler.runGlobal(task);
        }
    }

    private void line(final CommandSender sender, final String label, final Object value) {
        messages.sendUnprefixed(sender, "admin.line",
                Map.of("label", label, "value", value));
    }
}
