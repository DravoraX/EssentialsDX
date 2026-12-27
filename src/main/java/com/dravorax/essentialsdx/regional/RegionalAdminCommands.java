package com.dravorax.essentialsdx.regional;

import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.command.CommandRegistry;
import com.dravorax.essentialsdx.command.PermissionInspector;
import com.dravorax.essentialsdx.command.RestartService;
import com.dravorax.essentialsdx.config.ConfigurationException;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.diagnostics.OperationMetrics;
import com.dravorax.essentialsdx.diagnostics.SupportReport;
import com.dravorax.essentialsdx.listener.RestartCommandRoutingListener;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.module.ModuleManager.Module;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.permissions.Permission;
import org.bukkit.plugin.java.JavaPlugin;

final class RegionalAdminCommands implements AutoCloseable {
    private static final String STATUS = "essentialsdx.regional.status";
    private static final String PERFORMANCE = "essentialsdx.admin.performance";
    private static final String PERMISSIONS = "essentialsdx.admin.permissions";
    private static final String RELOAD = "essentialsdx.admin.reload";
    private static final String PERMISSIONS_USAGE = "/edx permissions check <online-player> <command> [self|others]";
    private static final int MAX_PREVIEW_LINES = 20;
    private static final List<String> READ_ONLY = List.of("info", "doctor", "modules", "integrations", "regions");

    private final JavaPlugin plugin;
    private final ConfigurationManager configs;
    private final PlatformScheduler scheduler;
    private final MessageService messages;
    private final CommandRegistry commands;
    private final RegionalSettings settings;
    private final String apiVersion;
    private final BooleanSupplier healthy;
    private final RestartService restart;
    private final Set<String> declaredNodes;
    private final AtomicBoolean previewPending = new AtomicBoolean();
    private RegionalSaleAdminCommands sales;
    private RegionalKitRecoveryCommands kitRecovery;
    private volatile boolean closed;

    RegionalAdminCommands(JavaPlugin plugin, ConfigurationManager configs, PlatformScheduler scheduler,
                          MessageService messages, CommandRegistry commands, RegionalSettings settings,
                          String apiVersion, BooleanSupplier healthy) {
        this.plugin = plugin;
        this.configs = configs;
        this.scheduler = scheduler;
        this.messages = messages;
        this.commands = commands;
        this.settings = settings;
        this.apiVersion = apiVersion;
        this.healthy = healthy;
        this.restart = new RestartService(plugin, configs, scheduler, messages);
        this.declaredNodes = plugin.getDescription().getPermissions().stream()
                .map(Permission::getName).collect(Collectors.toUnmodifiableSet());
    }

    void saleAdmin(RegionalSaleAdminCommands sales) { this.sales = sales; }
    void kitRecovery(RegionalKitRecoveryCommands kits) { this.kitRecovery = kits; }

    void registerRestart() {
        commands.register("restart", "essentialsdx.command.restart", Module.UTILITY, restart::command,
                context -> context.arguments().length <= 1 ? List.of("confirm", "cancel") : List.of());
        plugin.getServer().getPluginManager().registerEvents(new RestartCommandRoutingListener(), plugin);
    }

    /** False leaves the pre-existing worker status response with the bootstrap. */
    boolean execute(CommandContext context) {
        if (closed) return true;
        if (context.arguments().length == 0 || (context.arguments().length == 1 && context.lowerArgument(0).equals("status")))
            return false;
        switch (context.lowerArgument(0)) {
            case "help" -> help(context);
            case "debug", "performance" -> {
                if (permitted(context.sender(), PERFORMANCE)) {
                    if (context.arguments().length == 1) performance(context.sender());
                    else usage(context.sender(), "/edx debug");
                }
            }
            case "storage" -> {
                if (sales != null) sales.execute(context);
                else usage(context.sender(), "/edx help");
            }
            case "kit-storage" -> {
                if (kitRecovery != null) kitRecovery.execute(context);
                else usage(context.sender(), "/edx help");
            }
            case "permissions" -> {
                if (permitted(context.sender(), PERMISSIONS)) permissions(context);
            }
            case "reload" -> {
                if (permitted(context.sender(), RELOAD)) preview(context);
            }
            case "info", "doctor", "modules", "integrations", "regions" -> readOnlyCommand(context);
            default -> usage(context.sender(), "/edx help");
        }
        return true;
    }

    List<String> suggestions(CommandContext context) {
        CommandSender sender = context.sender();
        if (closed || !sender.hasPermission(STATUS)) return List.of();
        if (context.arguments().length <= 1) {
            var actions = new ArrayList<>(List.of("status", "help"));
            if (sender.hasPermission(PERFORMANCE)) actions.addAll(List.of("debug", "performance"));
            if (sender.hasPermission(PERMISSIONS)) actions.add("permissions");
            if (sender.hasPermission(RELOAD)) actions.add("reload");
            if (sales != null && sender.hasPermission("essentialsdx.admin.storage")) actions.add("storage");
            if (kitRecovery != null && sender.hasPermission("essentialsdx.kits.review")) actions.add("kit-storage");
            READ_ONLY.stream().filter(action -> sender.hasPermission(adminPermission(action))).forEach(actions::add);
            return List.copyOf(actions);
        }
        String action = context.lowerArgument(0);
        if (action.equals("storage") && sales != null) return sales.suggestions(context);
        if (action.equals("kit-storage") && kitRecovery != null) return kitRecovery.suggestions(context);
        if (action.equals("doctor") && sender.hasPermission(adminPermission("doctor"))) {
            if (context.arguments().length == 2) return List.of("rtp", "report");
            if (context.arguments().length == 3 && context.lowerArgument(1).equals("rtp")) {
                return settings.destinations().values().stream().filter(RegionalSettings.Destination::rtp)
                        .map(RegionalSettings.Destination::id).sorted().toList();
            }
        }
        if (action.equals("reload") && context.arguments().length == 2 && sender.hasPermission(RELOAD))
            return List.of("preview");
        if (action.equals("permissions") && sender.hasPermission(PERMISSIONS)) {
            if (context.arguments().length == 2) return List.of("check");
            if (context.arguments().length == 5 && context.lowerArgument(1).equals("check"))
                return List.of("self", "others");
        }
        return List.of();
    }

    private boolean permitted(CommandSender sender, String permission) {
        if (sender.hasPermission(STATUS) && sender.hasPermission(permission)) return true;
        messages.send(sender, "error.no-permission");
        return false;
    }

    private void help(CommandContext context) {
        CommandSender sender = context.sender();
        if (context.arguments().length != 1) {
            usage(sender, "/edx help");
            return;
        }
        messages.sendRaw(sender, "<aqua><bold>Rᴇɢɪᴏɴᴀʟ ᴡᴏʀᴋᴇʀ</bold></aqua>");
        line(sender, "/edx status", "Worker health and regional services");
        if (sender.hasPermission(PERFORMANCE)) line(sender, "/edx debug", "Scheduler and operation diagnostics");
        if (sender.hasPermission(PERMISSIONS)) line(sender, PERMISSIONS_USAGE, "Live command permissions");
        if (sender.hasPermission(RELOAD)) line(sender, "/edx reload preview", "Validate config edits before a worker restart");
        if (sales != null && sender.hasPermission("essentialsdx.admin.storage"))
            line(sender, "/edx storage pending", "Review unresolved sales and their audit");
        if (kitRecovery != null && sender.hasPermission("essentialsdx.kits.review"))
            line(sender, "/edx kit-storage pending <player-uuid>", "Review an unresolved kit delivery");
        if (sender.hasPermission(adminPermission("info"))) line(sender, "/edx info", "Worker version and platform");
        if (sender.hasPermission(adminPermission("doctor"))) line(sender, "/edx doctor [rtp <destination>|report]", "Health checks and private-data-free support summary");
        if (sender.hasPermission(adminPermission("modules"))) line(sender, "/edx modules", "Worker module and command availability");
        if (sender.hasPermission(adminPermission("integrations"))) line(sender, "/edx integrations", "Detected companion plugins");
        if (sender.hasPermission(adminPermission("regions"))) line(sender, "/edx regions", "This worker’s region assignments");
    }

    private void permissions(CommandContext context) {
        String scope = context.lowerArgument(4);
        if (context.arguments().length < 4 || context.arguments().length > 5 || !context.lowerArgument(1).equals("check")
                || (context.arguments().length == 5 && !Set.of("self", "others").contains(scope))) {
            usage(context.sender(), PERMISSIONS_USAGE);
            return;
        }
        if (commands.access(context.argument(3)).isEmpty()) {
            messages.sendRaw(context.sender(), "<orange>Unknown command on this worker.</orange> <gray>Use a command name or alias without arguments.</gray>");
            return;
        }
        Player target = plugin.getServer().getPlayerExact(context.argument(2));
        if (target == null) {
            messages.sendRaw(context.sender(), "<orange>The player must be online on this worker.</orange>");
            return;
        }

        CommandSender sender = context.sender();
        Runnable unavailable = () -> reply(sender, PERMISSIONS,
                () -> messages.sendRaw(sender, "<orange>The player left this worker before the permission check.</orange>"));
        scheduler.runEntity(target, () -> {
            if (closed) return;
            if (!target.isOnline()) {
                unavailable.run();
                return;
            }
            var access = commands.access(context.argument(3)).orElseThrow();
            var findings = new ArrayList<>(PermissionInspector.inspect(access, target::hasPermission, declaredNodes,
                    scope.equals("others"), scheduler.isFolia()));
            if (Set.of("speed", "walkspeed", "flyspeed").contains(access.command())) {
                findings.add(new PermissionInspector.Finding(configs.file("modules/utility/speeds.yml")
                        .getBoolean("enabled", true), "Speed feature enabled", "modules/utility/speeds.yml → enabled"));
            }
            String movementAction = switch (access.command()) {
                case "freeze", "jail" -> access.command();
                case "unfreeze", "unjail" -> "revoke";
                default -> "";
            };
            if (!movementAction.isEmpty()) {
                String permission = "essentialsdx.punish.action." + movementAction;
                findings.add(new PermissionInspector.Finding(target.hasPermission(permission), "Moderation action", permission));
            }
            if (access.module() == Module.IP_BANS) {
                findings.add(new PermissionInspector.Finding(RegionalIpBanAccess.enabled(configs),
                        "Shared IP bans enabled", "modules/multiregion/config.yml -> features.shared-ip-bans"));
                if (access.command().equals("unbanip")) {
                    String revoke = "essentialsdx.punish.action.revoke";
                    findings.add(new PermissionInspector.Finding(target.hasPermission(revoke), "Revocation action", revoke));
                    findings.add(new PermissionInspector.Finding(false, "Worker console required",
                            "Run /unbanip from console using the IP ban reference and audit reason."));
                }
            }
            String playerName = target.getName();
            reply(sender, PERMISSIONS, () -> {
                messages.sendRaw(sender, "<aqua><bold>Pᴇʀᴍɪssɪᴏɴ ɪɴsᴘᴇᴄᴛᴏʀ</bold></aqua> <gray>· <player> · /<command></gray>",
                        Map.of("player", playerName, "command", access.command()));
                findings.forEach(finding -> messages.sendRaw(sender,
                        (finding.passed() ? "<lime>PASS</lime>" : "<red>BLOCKED</red>")
                                + " <white><label></white><newline><gray>  <detail></gray>",
                        Map.of("label", finding.label(), "detail", finding.explanation())));
                String hint = switch (access.command()) {
                    case "edx" -> "Worker administration also checks the permission for each subcommand.";
                    case "sudo" -> "Choose an approved EssentialsDX command and a lower-ranked player on this worker. The target must also have the command permission.";
                    case "rtp" -> "RTP also checks destination permissions, world and region rules, and available search capacity. Try /edx doctor rtp <destination>.";
                    default -> PermissionInspector.conditionalHint(access.command());
                };
                messages.sendRaw(sender, "<gray><hint></gray>", Map.of("hint", hint));
            });
        }, unavailable);
    }

    private void preview(CommandContext context) {
        CommandSender sender = context.sender();
        String action = context.lowerArgument(1);
        if (context.arguments().length == 2 && action.equals("confirm")) {
            messages.sendRaw(sender, "<orange>Restart this worker to apply its configuration.</orange> <gray>Use /edx reload preview to validate changes first.</gray>");
            return;
        }
        if (context.arguments().length > 2 || (context.arguments().length == 2 && !action.equals("preview"))) {
            usage(sender, "/edx reload preview");
            return;
        }
        if (!previewPending.compareAndSet(false, true)) {
            messages.sendRaw(sender, "<gray>A worker configuration preview is already in progress.</gray>");
            return;
        }
        messages.sendRaw(sender, "<gray>Checking worker configuration…</gray>");
        scheduler.runAsync(() -> {
            try {
                if (closed) return;
                var review = configs.prepareReview();
                reply(sender, RELOAD, () -> sendPreview(sender, review.changes()));
            } catch (ConfigurationException rejected) {
                reply(sender, RELOAD, () -> {
                    messages.sendRaw(sender, "<red>Worker configuration has errors.</red>");
                    sendPreviewLines(sender, rejected.problems());
                });
            } catch (RuntimeException failure) {
                plugin.getLogger().warning("Regional configuration preview failed: " + failure.getClass().getSimpleName());
                reply(sender, RELOAD, () -> messages.sendRaw(sender, "<red>Could not preview worker configuration. Check the server console.</red>"));
            } finally {
                previewPending.set(false);
            }
        }, () -> {
            previewPending.set(false);
            reply(sender, RELOAD, () -> messages.sendRaw(sender, "<red>The worker could not schedule a configuration preview.</red>"));
        });
    }

    private void sendPreview(CommandSender sender, List<String> changes) {
        if (changes.isEmpty()) {
            messages.sendRaw(sender, "<lime>Configuration passed validation.</lime> <gray>There are no changes to apply.</gray>");
            return;
        }
        messages.sendRaw(sender, "<aqua><bold>Wᴏʀᴋᴇʀ ᴄᴏɴꜰɪɢᴜʀᴀᴛɪᴏɴ</bold></aqua> <gray>· <amount> changed settings</gray>",
                Map.of("amount", changes.size()));
        sendPreviewLines(sender, changes);
        messages.sendRaw(sender, "<orange>Restart this worker to apply these settings.</orange> <gray>Coordinate network-wide edits across your affected workers.</gray>");
    }

    private void sendPreviewLines(CommandSender sender, List<String> lines) {
        lines.stream().limit(MAX_PREVIEW_LINES).forEach(detail ->
                messages.sendRaw(sender, "<gray>• <detail></gray>", Map.of("detail", detail)));
        if (lines.size() > MAX_PREVIEW_LINES) {
            messages.sendRaw(sender, "<gray>… and <amount> more.</gray>", Map.of("amount", lines.size() - MAX_PREVIEW_LINES));
        }
    }

    private void reply(CommandSender sender, String permission, Runnable action) {
        if (closed) return;
        Runnable authorized = () -> {
            if (!closed && sender.hasPermission(STATUS) && sender.hasPermission(permission)) action.run();
        };
        if (sender instanceof Player player) {
            scheduler.runEntity(player, () -> {
                if (player.isOnline()) authorized.run();
            }, () -> { });
        } else {
            scheduler.runGlobal(authorized);
        }
    }

    private void readOnlyCommand(CommandContext context) {
        String action = context.lowerArgument(0);
        CommandSender sender = context.sender();
        if (!permitted(sender, adminPermission(action))) return;
        if (action.equals("doctor")) {
            doctor(context);
            return;
        }
        if (context.arguments().length != 1) {
            usage(sender, "/edx " + action);
            return;
        }
        switch (action) {
            case "info" -> info(sender);
            case "modules" -> modules(sender);
            case "integrations" -> integrations(sender);
            case "regions" -> regions(sender);
            default -> throw new IllegalStateException("Unhandled read-only command " + action);
        }
    }

    private static String adminPermission(String action) {
        return "essentialsdx.admin." + action;
    }

    private void info(CommandSender sender) {
        messages.sendUnprefixed(sender, "admin.info-title");
        line(sender, "Version", plugin.getDescription().getVersion());
        line(sender, "Edition", "MultiRegionDX worker");
        line(sender, "Platform", plugin.getServer().getName() + " " + plugin.getServer().getBukkitVersion());
        line(sender, "Java", System.getProperty("java.version"));
        line(sender, "MultiRegionDX API", apiVersion);
        line(sender, "Worker health", healthy.getAsBoolean() ? "Ready" : "Unavailable");
    }

    private void modules(CommandSender sender) {
        var registered = new EnumMap<Module, Integer>(Module.class);
        var available = new EnumMap<Module, Integer>(Module.class);
        for (String label : plugin.getDescription().getCommands().keySet()) {
            commands.access(label).ifPresent(access -> {
                if (access.module() == null) return;
                registered.merge(access.module(), 1, Integer::sum);
                if (access.moduleEnabled() && access.commandEnabled()) available.merge(access.module(), 1, Integer::sum);
            });
        }
        messages.sendUnprefixed(sender, "admin.modules-title");
        for (Module module : Module.values()) {
            boolean enabled = configs.file(module.configurationFile()).getBoolean("enabled", true);
            int registeredCount = registered.getOrDefault(module, 0);
            String commandCount = registeredCount == 0 ? "no registered commands" : available.getOrDefault(module, 0) + "/" + registeredCount + " commands enabled";
            line(sender, module.name().toLowerCase(Locale.ROOT),
                    (enabled ? "Enabled in config" : "Disabled in config") + " · " + commandCount);
        }
    }

    private void integrations(CommandSender sender) {
        var permission = adminPermission("integrations");
        onGlobal(sender, permission, () -> {
            var manager = plugin.getServer().getPluginManager();
            var presence = new java.util.LinkedHashMap<String, String>();
            for (String name : List.of("MultiRegionDX", "LuckPerms", "PlaceholderAPI", "Vault", "VaultUnlocked", "DiscordSRV")) {
                var companion = manager.getPlugin(name);
                presence.put(name, companion == null ? "Missing" : companion.isEnabled() ? "Enabled on this server" : "Installed and disabled");
            }
            reply(sender, permission, () -> {
                messages.sendUnprefixed(sender, "admin.integrations-title");
                line(sender, "Active MultiRegionDX API", apiVersion);
                presence.forEach((name, state) -> line(sender, name, state));
                messages.sendRaw(sender, "<gray>These entries show plugin presence. Regional balances use the worker’s shared database.</gray>");
            });
        });
    }

    private void regions(CommandSender sender) {
        messages.sendUnprefixed(sender, "admin.regions-title");
        line(sender, "Worker", settings.serverId());
        line(sender, "Assigned regions", settings.servedRegions().size());
        settings.servedRegions().stream().sorted().limit(MAX_PREVIEW_LINES).forEach(region -> line(sender, "Region", region));
        if (settings.servedRegions().size() > MAX_PREVIEW_LINES)
            line(sender, "Full assignment list", RegionalSettings.FILE + " → served-regions");
        line(sender, "Enabled travel destinations", settings.destinations().size());
        line(sender, "Configured network travel", settings.networkTravel() ? "MultiRegionDX API" : "Regional SQL RTP queue and same-worker TPA");
    }

    private void doctor(CommandContext context) {
        CommandSender sender = context.sender();
        String action = context.lowerArgument(1);
        if (context.arguments().length == 1) {
            messages.sendUnprefixed(sender, "admin.doctor-title");
            line(sender, "Worker health", healthy.getAsBoolean() ? "Ready" : "Unavailable · inspect the server console and /edx status");
            line(sender, "Configuration warnings", configs.validationWarnings().size());
            line(sender, "Configuration recovery", configs.fileRecoveryPaused() ? "Paused · review the console before restarting" : "Ready");
            line(sender, "RTP destination check", "/edx doctor rtp <destination>");
            line(sender, "Shareable summary", "/edx doctor report");
        } else if (context.arguments().length == 2 && action.equals("report")) {
            supportReport(sender);
        } else if (context.arguments().length == 3 && action.equals("rtp")) {
            doctorRtp(sender, context.lowerArgument(2));
        } else {
            usage(sender, "/edx doctor [rtp <destination>|report]");
        }
    }

    private void supportReport(CommandSender sender) {
        long enabledModules = java.util.Arrays.stream(Module.values())
                .filter(module -> configs.file(module.configurationFile()).getBoolean("enabled", true)).count();
        var report = SupportReport.render(Map.of("format", 1, "java-major", Runtime.version().feature(),
                "folia-scheduler", scheduler.isFolia(), "economy-backend", 1, "enabled-modules", enabledModules,
                "validation-warning-count", configs.validationWarnings().size(), "file-recovery-paused", configs.fileRecoveryPaused(),
                "pending-tasks", scheduler.pendingTasks(), "async-tasks", scheduler.activeAsyncTasks(), "retained-chunks", scheduler.retainedChunks()));
        report.lines().forEach(detail -> messages.sendRaw(sender, "<gray><detail></gray>", Map.of("detail", detail)));
    }

    private void doctorRtp(CommandSender sender, String id) {
        if (!id.matches("[a-z][a-z0-9._-]{0,63}")) {
            usage(sender, "/edx doctor rtp <destination>");
            return;
        }
        var choice = settings.destinations().get(id);
        String key = RegionalSettings.FILE + " → destinations." + id;
        if (choice == null || !choice.rtp()) {
            line(sender, "Blocked", "Destination is missing or disabled for RTP. Check " + key + " → enabled and rtp.enabled.");
            return;
        }
        var access = commands.access("rtp");
        if (access.isEmpty() || !access.get().moduleEnabled() || !access.get().commandEnabled()) {
            line(sender, "Blocked", "RTP is disabled on this worker. Check modules/rtp/config.yml → enabled and commands.rtp.");
            return;
        }
        if (!choice.permission().isBlank()) line(sender, "Destination permission", choice.permission());
        if (!settings.servedRegions().contains(choice.region())) {
            line(sender, "Destination is served elsewhere", "Run this check on the worker assigned to region " + choice.region() + ".");
            return;
        }
        String permission = adminPermission("doctor");
        onGlobal(sender, permission, () -> {
            String folder = settings.worlds().get(choice.world());
            World world = folder == null ? null : plugin.getServer().getWorld(folder);
            var findings = worldFindings(choice, world, settings.networkTravel());
            reply(sender, permission, () -> {
                messages.sendRaw(sender, "<aqua><bold>Rᴛᴘ ᴅᴏᴄᴛᴏʀ</bold></aqua> <gray>· <destination></gray>", Map.of("destination", id));
                findings.forEach(finding -> line(sender, "RTP", finding));
            });
        });
    }

    private static List<String> worldFindings(RegionalSettings.Destination choice, World world, boolean networkTravel) {
        if (world == null) return List.of("Blocked · no loaded world for this logical world. Check "
                + RegionalSettings.FILE + " → worlds." + choice.world() + " and start the dimension on the worker.");
        var findings = new ArrayList<String>();
        String path = RegionalSettings.FILE + " → destinations." + choice.id() + ".rtp";
        int minimum = Math.max(choice.minY(), world.getMinHeight() + 1);
        int maximum = Math.min(choice.maxY(), world.getMaxHeight() - 2);
        if (minimum > maximum) findings.add("Blocked · the height range misses usable world heights. Check " + path + ".min-y / max-y.");
        else if (world.getEnvironment() == World.Environment.NETHER && maximum >= 127)
            findings.add("Review · the search range reaches the Nether roof. Lower " + path + ".max-y to search below bedrock.");
        else findings.add("Pass · the height range overlaps usable world heights.");

        var border = world.getWorldBorder();
        var center = border.getCenter();
        double radius = border.getSize() / 2.0;
        double left = Math.max(center.getX() - radius, choice.minX());
        double right = Math.min(center.getX() + radius, choice.maxX() + 1.0);
        double top = Math.max(center.getZ() - radius, choice.minZ());
        double bottom = Math.min(center.getZ() + radius, choice.maxZ() + 1.0);
        if (left >= right || top >= bottom)
            findings.add("Blocked · the search area is outside the world border. Check " + path + ".min-x / max-x and min-z / max-z.");
        else if (!networkTravel
                && (!hasChunkCenter(choice.minX(), choice.maxX(), left, right)
                || !hasChunkCenter(choice.minZ(), choice.maxZ(), top, bottom)))
            findings.add("Blocked · the SQL terrain search needs a chunk center inside the destination and border. Widen the X/Z search area.");
        else findings.add("Pass · the search area overlaps the world border.");
        findings.add("Terrain, access and region admission are checked when players request RTP.");
        return List.copyOf(findings);
    }

    private static boolean hasChunkCenter(int minimum, int maximum, double borderMin, double borderMax) {
        double first = 16.0 * Math.ceil(Math.max((minimum - 8.0) / 16.0, (borderMin - 8.5) / 16.0)) + 8.5;
        return first <= maximum + 0.5 && first < borderMax;
    }

    private void onGlobal(CommandSender sender, String permission, Runnable work) {
        scheduler.runGlobal(() -> {
            if (!closed) work.run();
        }, () -> reply(sender, permission,
                () -> messages.sendRaw(sender, "<red>The worker could not schedule this diagnostic.</red>")));
    }

    private void performance(CommandSender sender) {
        messages.sendUnprefixed(sender, "admin.performance-title");
        line(sender, "Scheduler", scheduler.isFolia() ? "Folia region and entity ownership" : "Bukkit main thread");
        line(sender, "Pending tasks", scheduler.pendingTasks());
        line(sender, "Repeating tasks", scheduler.repeatingTasks());
        line(sender, "Active async tasks", scheduler.activeAsyncTasks());
        line(sender, "Retained chunks", scheduler.retainedChunks());
        Runtime jvm = Runtime.getRuntime();
        line(sender, "Used server JVM heap", (jvm.totalMemory() - jvm.freeMemory()) / 1_048_576L + " MiB");
        for (var metric : OperationMetrics.snapshots()) {
            line(sender, metric.name(), String.format(Locale.ROOT,
                    "count=%d queued=%d last=%.2fms avg=%.2fms max=%.2fms slow(≥100ms)=%d failed=%d",
                    metric.count(), metric.queued(), metric.lastMs(), metric.averageMs(), metric.maximumMs(),
                    metric.slowOver100Ms(), metric.failures()));
        }
        line(sender, "Shared service health", "/edx status");
    }

    private void line(CommandSender sender, String label, Object value) {
        messages.sendRaw(sender, "<gray><label></gray> <white>· <value></white>",
                Map.of("label", label, "value", value));
    }

    private void usage(CommandSender sender, String usage) {
        messages.send(sender, "error.invalid-arguments", Map.of("usage", usage));
    }

    @Override
    public void close() {
        closed = true;
        restart.close();
    }
}
