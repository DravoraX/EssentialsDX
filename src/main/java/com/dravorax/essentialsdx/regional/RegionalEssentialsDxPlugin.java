package com.dravorax.essentialsdx.regional;

import com.dravora.multiregion.api.*;
import com.dravora.multiregion.api.player.PlayerArrivalKind;
import com.dravora.multiregion.api.player.PlayerDataRegistration;
import com.dravora.multiregion.api.provider.ProviderHealth;
import com.dravora.multiregion.api.provider.ProviderRegistration;
import com.dravora.multiregion.api.provider.ProviderDescriptor;
import com.dravora.multiregion.api.destination.DestinationCapabilities;
import com.dravorax.essentialsdx.command.*;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.module.ModuleManager;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.menu.SettingsMenuController;
import com.dravorax.essentialsdx.settings.PlayerPreferences;
import com.dravorax.essentialsdx.settings.SettingsEffects;
import com.dravorax.essentialsdx.user.PlayerSpeedRepository;
import com.zaxxer.hikari.HikariDataSource;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.*;
import org.bukkit.plugin.java.JavaPlugin;

/** Separate worker entry point. Does NOT instantiate standalone/local repositories. */
public final class RegionalEssentialsDxPlugin extends JavaPlugin implements Listener {
    private PlatformScheduler scheduler; private ConfigurationManager configs; private MessageService messages;
    private PlayerWriteQueue writes; private RegionalLedger ledger; private RegionalTerrainWorker terrain;
    private RegionalTravel travel; private RegionalTpa tpa; private PlayerDataRegistration contributor;
    private RegionalNetworkServices network;
    private RegionalNetworkTpa networkTpa;
    private RegionalNetworkConsent networkConsent;
    private RegionalNetworkVanish networkVanish;
    private RegionalVanishAdmission vanishAdmission;
    private RegionalHomes homes;
    private RegionalWarps warps;
    private RegionalSpawns spawns;
    private RegionalSpawnCommands spawnCommands;
    private RegionalPreferences sharedPreferences;
    private PlayerPreferences preferences;
    private SettingsEffects settingsEffects;
    private RegionalWorkerServices workerServices;
    private RegionalAdminCommands admin;
    private RegionalMaintenanceCommands maintenanceCommands;
    private RegionalMaintenanceLogin maintenanceLogin;
    private RegionalSaleAdminCommands saleAdmin;
    private RegionalKitRecoveryCommands kitRecovery;
    private HikariDataSource admissionReader;
    private RegionalBanSessions bans;
    private RegionalMovementSessions movementRestrictions;
    private RegionalProfiles profiles;
    private RegionalEconomy workerEconomy;
    private PlayerSpeedRepository speedPreferences;
    private SpeedCommands speeds;
    private final Map<UUID, Player> onlineSessions = new ConcurrentHashMap<>();
    private final Map<UUID, Player> suspendedSessions = new ConcurrentHashMap<>();
    private final List<ProviderRegistration> providers=new ArrayList<>();
    private ScheduledExecutorService timer;
    private com.dravorax.essentialsdx.listener.AntiAbuseListener commandProtection;
    private volatile boolean stopping;
    private volatile boolean healthy;
    private static final UUID HEALTH = new UUID(0, 1);

    @Override public void onEnable() {
        final var dependency = getServer().getPluginManager().getPlugin("MultiRegionDX");
        if (dependency == null || !dependency.isEnabled()) {
            getLogger().severe("Regional startup refused: MultiRegionDX must be enabled successfully on this worker. "
                    + "Check its earlier startup messages, supported server build and Java version.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        try {
            scheduler = new PlatformScheduler(this); configs = new ConfigurationManager(this); configs.initialize();
            var settings = RegionalSettings.parse(configs.file(RegionalSettings.FILE));
            if (!settings.enabled()) throw new IllegalStateException("Regional module is OFF. Configure modules/multiregion/config.yml and restart. Use the standalone JAR for ordinary servers.");
            var api = RegionalApiContract.require(getServer().getServicesManager().load(DravoraMultiRegionApi.class), settings.networkTravel());
            if (settings.networkTravel()) network = RegionalNetworkServices.require(api);
            var networkRtp = network == null ? null : network.rtpSearch(settings, configs.file(RegionalSettings.FILE));
            messages = new MessageService(this, configs); writes = new PlayerWriteQueue();
            var presentation = new com.dravorax.essentialsdx.menu.MenuPresentation(configs, scheduler, this);
            messages.menuPresentation(presentation);
            Bukkit.getPluginManager().registerEvents(presentation, this);
            ledger = openLedger(configs);
            sharedPreferences = new RegionalPreferences(api, settings.serverId(), configs, ledger, writes);
            var regionalConfig = configs.file(RegionalSettings.FILE);
            var vanishStore = new RegionalVanishStore(ledger);
            if (regionalConfig.getBoolean(RegionalNetworkVanish.ENABLED, false)) {
                var vanishConfig = configs.file("modules/vanish/config.yml");
                if (!vanishConfig.getBoolean("enabled", true)
                        || !vanishConfig.getBoolean("hide-from-tab-and-player-list", true)
                        || !vanishConfig.getBoolean("hide-join-quit-messages", true)) {
                    throw new RegionalApiContract.Unavailable("Network vanish requires the Vanish module, hidden tab and silent join/quit.");
                }
                var regionPlugin = getServer().getPluginManager().getPlugin("MultiRegionDX");
                if (regionPlugin == null || regionPlugin.getConfig().getBoolean("remote-players.enabled", true)) {
                    throw new RegionalApiContract.Unavailable("Set remote-players.enabled: false in MultiRegionDX before enabling network vanish.");
                }
                networkVanish = new RegionalNetworkVanish(vanishStore, sharedPreferences, writes, scheduler, messages,
                        regionalConfig.getStringList(RegionalNetworkVanish.PROXIES));
            }
            workerEconomy = new RegionalEconomy(api, settings.serverId(), configs, ledger, writes);
            var saleStore = workerEconomy.saleStore(ledger);
            var kitStore = new RegionalKitStore(ledger, settings.serverId());
            boolean sharedSales = configs.file(RegionalSettings.FILE).getBoolean("features.shared-sales", false);
            profiles = new RegionalProfiles(ledger, sharedPreferences, writes, scheduler, messages, getLogger(),
                    RegionalStarterSupplies.items(configs));
            var ipBans = RegionalIpBanAccess.enabled(configs)
                    ? new RegionalIpBanAccess(getServer(), new RegionalIpBanStore(ledger)) : null;
            bans = new RegionalBanSessions(configs, scheduler, messages, new RegionalBanStore(ledger),
                    new RegionalProfileStore(ledger), sharedPreferences, writes, getLogger(), ipBans);
            bans.install(this);
            speedPreferences = new PlayerSpeedRepository(scheduler, new RegionalSpeeds(sharedPreferences, configs, ledger, writes));
            speeds = new SpeedCommands(speedPreferences, configs, scheduler, messages,
                    id -> sharedPreferences.authority(id).orElse(null));
            preferences = new PlayerPreferences(configs, scheduler, sharedPreferences);
            messages.preferences(preferences);
            if (network != null) networkConsent = new RegionalNetworkConsent(api, ledger, writes);
            movementRestrictions = new RegionalMovementSessions(configs, scheduler, messages,
                    new RegionalFreezeStore(ledger), new RegionalJailStore(ledger), writes, sharedPreferences::authority,
                    player -> travel.cancelForRestriction(player), System::nanoTime, getLogger());
            travel = new RegionalTravel(api, settings, configs, scheduler, messages, ledger, writes,
                    networkRtp, movementRestrictions::blocksTravel);
            Bukkit.getPluginManager().registerEvents(movementRestrictions, this);
            spawns = new RegionalSpawns(api, settings, configs, scheduler, sharedPreferences,
                    id -> workerServices == null ? null : workerServices.activeSession(id), this::activateCurrentWorkerSession,
                    writes, new RegionalSpawnStore(ledger), travel);
            if (network == null) {
                tpa = new RegionalTpa(api, settings, scheduler, messages, configs, travel, writes);
                terrain = new RegionalTerrainWorker(settings, api, ledger, writes, scheduler);
            }
            var descriptor=new ProviderDescriptor("essentialsdx","essentialsdx","EssentialsDX",getDescription().getVersion(),
                    RegionalApiContract.minimum(settings.networkTravel()),100);
            if (movementRestrictions.guardsTravel()) {
                providers.add(api.providers().register(com.dravora.multiregion.api.teleport.TeleportCapabilities.POLICY, descriptor,
                        (id, teleport) -> CompletableFuture.completedFuture(movementRestrictions.teleportPolicy(id))));
            }
            if(configs.file(RegionalSettings.FILE).getBoolean("features.shared-homes",false)&&configs.file("modules/homes/config.yml").getBoolean("enabled",true)) {
                homes=new RegionalHomes(api,settings,configs,messages,scheduler,new RegionalHomeStore(ledger),writes,travel,this::storageFailed);
                providers.add(api.providers().register(DestinationCapabilities.HOMES,descriptor,homes));
                Bukkit.getPluginManager().registerEvents(homes,this);
            }
            if(configs.file(RegionalSettings.FILE).getBoolean("features.shared-warps",false)&&configs.file("modules/warps/config.yml").getBoolean("enabled",true)) {
                warps=new RegionalWarps(api,settings,configs,messages,scheduler,new RegionalWarpStore(ledger),writes,travel,this::storageFailed);
                providers.add(api.providers().register(DestinationCapabilities.WARPS,descriptor,warps));
                Bukkit.getPluginManager().registerEvents(warps,this);
            }
            contributor = api.playerData().register("essentialsdx", new RegionalContributor(writes, ledger, player->{
                if(tpa!=null)tpa.retire(player);
                if(homes!=null)homes.retire(player);
                if(warps!=null)warps.retire(player);
                if (spawnCommands != null) spawnCommands.retire(player);
                spawns.retire(player);
                preferences.retire(player);
                speedPreferences.retire(player);
                if (workerServices != null) workerServices.retire(player);
                bans.retire(player);
                movementRestrictions.retire(player);
                if (maintenanceCommands != null) maintenanceCommands.retire(player);
                if (kitRecovery != null) kitRecovery.retire(player);
                var session = onlineSessions.get(player);
                if (session != null) suspendedSessions.put(player, session);
                profiles.capture(player);
            }, this::storageFailed, player -> {
                if (workerServices != null && workerServices.cameraActive(player)) {
                    throw new RegionalContributor.TransferRestricted("Exit spectate before transferring to a different worker.");
                }
                boolean hidden = workerServices != null && workerServices.vanishActive(player);
                if (networkVanish != null) networkVanish.requireReady(player, hidden);
                else if (hidden) {
                    throw new RegionalContributor.TransferRestricted("Turn vanish off before transferring to a different worker.");
                }
                if (kitStore.blocksTransfer(player)) {
                    throw new RegionalContributor.TransferRestricted("An unresolved kit delivery blocks this transfer.");
                }
                return !saleStore.blocksTransfer(player) && bans.allowedToCapture(player) && movementRestrictions.allowedToCapture(player);
            }));
            var menus = new RegionalMenus(settings, configs, messages, scheduler, travel, spawns);
            commandProtection = new com.dravorax.essentialsdx.listener.AntiAbuseListener(configs, messages);
            Bukkit.getOnlinePlayers().forEach(commandProtection::beginSession);
            Bukkit.getPluginManager().registerEvents(menus, this); Bukkit.getPluginManager().registerEvents(this, this);
            var modules = new ModuleManager(configs); modules.reload();
            var commands = new CommandRegistry(this, messages, modules);
            workerServices = new RegionalWorkerServices();
            workerServices.install(this, configs, scheduler, messages, commands, sharedPreferences, workerEconomy, ledger, writes,
                    travel, bans, movementRestrictions, commandProtection, this::activateCurrentWorkerSession,
                    saleStore, sharedSales, kitStore, networkVanish, profiles);
            RegionalMuteSessions.registerPaperEvent(this, this, "com.destroystokyo.paper.event.player.PlayerPostRespawnEvent",
                    EventPriority.MONITOR, event -> rebindRespawn(event.getPlayer()));
            installAdmission(api, commands, ipBans, settings.serverId());
            if (networkVanish != null) {
                vanishAdmission = new RegionalVanishAdmission(admissionReader);
                Bukkit.getPluginManager().registerEvents(vanishAdmission, this);
            }
            CommandInstaller.installSpeeds(commands, speeds);
            profiles.install(commands);
            spawnCommands = new RegionalSpawnCommands(configs, scheduler, messages, settings, spawns);
            spawnCommands.install(commands);
            var hub = new RegionalHubCommands(settings, configs, scheduler, messages, travel, warps, spawns);
            commands.register("hub", "essentialsdx.command.hub", ModuleManager.Module.HUB, hub::command);
            var servers = new RegionalServerCommands(settings, configs, scheduler, messages, travel, spawns);
            commands.register("server", "essentialsdx.command.server", ModuleManager.Module.NETWORK, servers::command, servers::complete);
            saleAdmin = new RegionalSaleAdminCommands(this, scheduler, messages, saleStore, writes,
                    workerServices::activeSession, () -> !stopping,
                    id -> !onlineSessions.containsKey(id) && !workerServices.saleBusy(id)
                            && sharedPreferences.authority(id).isEmpty());
            kitRecovery = new RegionalKitRecoveryCommands(this, scheduler, messages, kitStore, writes,
                    workerServices::activeSession, () -> !stopping,
                    id -> !onlineSessions.containsKey(id) && !workerServices.kitBusy(id)
                            && sharedPreferences.authority(id).isEmpty(), settings.serverId());
            admin = new RegionalAdminCommands(this, configs, scheduler, messages, commands, settings, api.apiVersion().toString(), () -> healthy);
            admin.saleAdmin(saleAdmin);
            admin.kitRecovery(kitRecovery);
            admin.registerRestart();
            var movement = new RegionalMovementCommands(travel, scheduler, configs, messages);
            for (String name : List.of("top", "jump", "back")) {
                var module = name.equals("back") ? ModuleManager.Module.TELEPORT : ModuleManager.Module.UTILITY;
                commands.register(name, "essentialsdx.command." + name, module, context -> movement.command(name, context));
            }
            settingsEffects = new SettingsEffects(configs, scheduler, preferences, messages);
            var settingsMenu = new SettingsMenuController(configs, scheduler, preferences, settingsEffects, messages,
                    sharedPreferences::authoritative);
            CommandInstaller.installSettings(commands, settingsMenu);
            Bukkit.getPluginManager().registerEvents(settingsEffects, this);
            Bukkit.getPluginManager().registerEvents(settingsMenu, this);
            Bukkit.getOnlinePlayers().forEach(player -> scheduler.runEntity(player, () -> beginPlayer(player), () -> { }));
            CommandInstaller.installTime(commands, new TimeCommands(configs, scheduler, messages));
            for(String name:List.of("home","homes","sethome","delhome","renamehome"))commands.register(name,"essentialsdx.command."+(name.equals("homes")?"home":name),ModuleManager.Module.HOMES,context->{
                if(homes==null){messages.send(context.sender(),"general.feature-unavailable",Map.of("feature","Shared regional homes"));return true;}
                return homes.command(name,context);
            });
            for(String name:List.of("warp","warps","setwarp","delwarp"))commands.register(name,"essentialsdx.command."+(name.equals("warps")?"warp":name),ModuleManager.Module.WARPS,context->{
                if(warps==null){messages.send(context.sender(),"general.feature-unavailable",Map.of("feature","Shared regional warps"));return true;}
                return warps.command(name,context);
            },context->warps==null?List.of():warps.complete(name,context));
            for (String name : List.of("rtp", "spawn")) {
                String kind = name.toUpperCase(Locale.ROOT);
                commands.register(name, "essentialsdx.command." + name, name.equals("rtp") ? ModuleManager.Module.RTP : ModuleManager.Module.SPAWN, context -> {
                    context.player().ifPresent(player -> {
                        if (context.arguments().length == 0) menus.open(player, kind);
                        else if (context.arguments().length == 1) {
                            var choice = settings.destinations().get(context.argument(0));
                            if (choice == null || kind.equals("RTP") && !choice.rtp()) travel.say(player, "unknown", "<muted>Unknown destination. Use the region menu to choose one.</muted>");
                            else if (kind.equals("SPAWN")) spawns.go(player, "SPAWN", choice, () -> true);
                            else travel.choose(player, kind, choice);
                        } else messages.send(player, "error.invalid-arguments", Map.of("usage", "/" + name + " [destination]"));
                    }); return true;
                }, context -> context.arguments().length <= 1 ? settings.destinations().values().stream()
                        .filter(choice -> (!kind.equals("RTP") || choice.rtp()) && (choice.permission().isBlank() || context.sender().hasPermission(choice.permission())))
                        .map(RegionalSettings.Destination::id).toList() : List.of());
            }
            for (String name : List.of("tpa", "tpahere", "tpaccept", "tpdeny", "tpcancel")) commands.register(name, "essentialsdx.command.tpa", ModuleManager.Module.TELEPORT, context -> {
                context.player().ifPresent(player -> {
                    int arguments = context.arguments().length;
                    if (name.equals("tpcancel")) {
                        if (networkTpa != null) networkTpa.cancel(player);
                        else { travel.cancel(player); tpa.remove(player.getUniqueId()); }
                    } else if (name.equals("tpaccept") || name.equals("tpdeny")) {
                        if (arguments > 1) {
                            messages.send(player, "error.invalid-arguments", Map.of("usage", "/" + name + " [player]"));
                            return;
                        }
                        String sender = arguments == 0 ? null : context.argument(0);
                        boolean accept = name.equals("tpaccept");
                        if (networkTpa != null) networkTpa.respond(player, sender, accept);
                        else tpa.respond(player, sender, accept);
                    } else if (arguments == 1) {
                        boolean here = name.equals("tpahere");
                        if (networkTpa != null) networkTpa.request(player, context.argument(0), here);
                        else tpa.request(player, context.argument(0), here);
                    } else messages.send(player, "error.invalid-arguments", Map.of("usage", "/" + name + " <player>"));
                }); return true;
            });
            commands.register("tpaauto", "essentialsdx.command.tpaauto", ModuleManager.Module.TELEPORT, context -> {
                if (tpa != null) return tpa.automatic(context);
                messages.sendRaw(context.sender(),
                        "<orange>Automatic acceptance is unavailable in network TPA mode.</orange> <muted>Use /tpaccept to review a request.</muted>");
                return true;
            }, context -> tpa != null && context.arguments().length <= 1 ? List.of("on", "off") : List.of());
            commands.register("edx", "essentialsdx.regional.status", null, context -> {
                if (!admin.execute(context)) sendStatus(context.sender(), api.apiVersion(), settings, modules);
                return true;
            }, admin::suggestions);
            if (network != null) networkTpa = new RegionalNetworkTpa(api, settings, scheduler, messages, configs, travel,
                    networkConsent, java.time.Clock.systemUTC(), sharedPreferences::allowsRequests);
            healthy = true; contributor.reportHealth(ProviderHealth.ready());
            timer = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon(true).name("EssentialsDX-regional-poll").factory());
            timer.scheduleWithFixedDelay(() -> {
                if (stopping) return;
                try {
                    if (terrain != null) terrain.poll();
                    travel.poll();
                    if (tpa != null) tpa.expire();
                    if (networkTpa != null) networkTpa.expire();
                    if (warps != null) warps.poll();
                    resumeRolledBackSessions();
                    profiles.poll();
                    writes.submit(HEALTH, () -> {
                        ledger.barrier();
                        if (networkConsent != null) networkConsent.pruneExpired();
                        return null;
                    }).whenComplete((ignored, error) -> {
                        if (stopping) return;
                        healthy = error == null && !travel.stalled()
                                && (terrain == null || !terrain.stalled()) && (warps == null || !warps.unavailable());
                        reportHealth(healthy ? ProviderHealth.ready() : ProviderHealth.unavailable("EssentialsDX regional storage unavailable"));
                    });
                } catch (RuntimeException failure) {
                    healthy = false; reportHealth(ProviderHealth.unavailable("EssentialsDX regional worker paused"));
                }
            }, 1, 1, TimeUnit.SECONDS);
            getLogger().info("ESSENTIALSDX | LIME + AQUA | REGIONAL TRAVEL " + getDescription().getVersion());
            getLogger().info("Regional travel, shared player settings and worker services enabled.");
        } catch (RegionalDatabasePassword.Unavailable | RegionalApiContract.Unavailable | RegionalIpBanAccess.Unavailable failure) {
            getLogger().severe("Regional startup refused: " + failure.getMessage());
            Bukkit.getPluginManager().disablePlugin(this);
        } catch (RuntimeException | LinkageError | java.sql.SQLException failure) {
            // No JDBC URLs/passwords/driver exception details are printed.
            getLogger().severe("Regional startup refused: check the MultiRegionDX API, enabled module, worker identity and PostgreSQL configuration. Failure type: " + failure.getClass().getSimpleName());
            Bukkit.getPluginManager().disablePlugin(this);
        }
    }
    private void installAdmission(DravoraMultiRegionApi api, CommandRegistry commands, RegionalIpBanAccess ipBans, String worker) {
        var backend = new RegionalMaintenanceBackend(ledger, sharedPreferences, writes,
                workerServices::localSession, this::activateCurrentWorkerSession);
        maintenanceCommands = new RegionalMaintenanceCommands(configs, messages, scheduler, backend);
        maintenanceCommands.install(commands);
        var arrivals = Objects.requireNonNull(api.arrivals(), "Worker arrival classification is unavailable");
        var authority = api.authority();
        admissionReader = ledger.openAdmissionReader();
        // The supported worker prepares the current login in its LOWEST handler. Transfer
        // arrivals cannot hold a writable destination lease until its own restore commits.
        maintenanceLogin = new RegionalMaintenanceLogin(configs, messages,
                id -> arrivals.current(id) == PlayerArrivalKind.REGION_TRANSFER && authority.currentWrite(id).isEmpty(),
                true, ipBans, true, (id, name, checkBan, address, checkMaintenance) -> {
                    try (var connection = admissionReader.getConnection()) {
                        var ban = checkBan ? RegionalBanStore.read(connection, id).active() : null;
                        var ipBan = ban == null && address != null ? RegionalIpBanStore.active(connection, address) : null;
                        var maintenance = ban == null && ipBan == null && checkMaintenance
                                ? RegionalMaintenanceStore.readAdmission(connection, id, name) : null;
                        boolean unresolvedSale = ban == null && ipBan == null
                                && RegionalSaleStore.pending(connection, id).filter(sale -> !worker.equals(sale.worker())).isPresent();
                        boolean unresolvedKit = ban == null && ipBan == null && !unresolvedSale
                                && RegionalKitStore.pending(connection, id).filter(kit -> !worker.equals(kit.worker())).isPresent();
                        return new RegionalMaintenanceLogin.Decision(ban, ipBan, maintenance, unresolvedSale, unresolvedKit);
                    }
                }, getLogger());
        Bukkit.getPluginManager().registerEvents(maintenanceLogin, this);
    }

    private void sendStatus(CommandSender sender, ApiVersion runtimeApi, RegionalSettings settings, ModuleManager modules) {
        messages.sendRaw(sender, "<aqua><bold>EssentialsDX <version> · Regional travel</bold></aqua>",
                Map.of("version", getDescription().getVersion()));
        messages.sendRaw(sender, "<muted>Worker</muted> <body><worker></body> <muted>· Health</muted> <body><health></body>"
                        + " <muted>· Active travel</muted> <body><active></body>",
                Map.of("worker", settings.serverId(), "health", healthy ? "ready" : "unavailable", "active", travel.active()));
        messages.sendRaw(sender, "<muted>MultiRegionDX API</muted> <body><runtime></body>"
                        + " <muted>· Minimum required</muted> <body><minimum></body>",
                Map.of("runtime", runtimeApi.toString(), "minimum", RegionalApiContract.minimum(settings.networkTravel()).toString()));

        long rtpDestinations = settings.destinations().values().stream().filter(RegionalSettings.Destination::rtp).count();
        messages.sendRaw(sender, "<muted>Regional RTP destinations</muted> <body><rtp></body>"
                        + " <muted>· Regional spawn destinations</muted> <body><spawn></body>",
                Map.of("rtp", modules.commandEnabled(ModuleManager.Module.RTP, "rtp")
                                ? Long.toString(rtpDestinations) : "disabled by configuration",
                        "spawn", modules.commandEnabled(ModuleManager.Module.SPAWN, "spawn")
                                ? Integer.toString(settings.destinations().size()) : "disabled by configuration"));
        messages.sendRaw(sender, "<muted>Shared homes</muted> <body><homes></body>"
                        + " <muted>· Shared warps</muted> <body><warps></body>",
                Map.of("homes", homes == null ? "disabled" : homes.selected() ? "provider selected" : "standby",
                        "warps", warps == null ? "disabled" : warps.selected() ? "provider selected" : "standby"));
        messages.sendRaw(sender, "<muted>TPA routing</muted> <body><tpa></body>"
                        + " <muted>· RTP search</muted> <body><search></body>"
                        + " <muted>· Configuration changes require restart.</muted>",
                Map.of("tpa", network == null ? "same worker only" : network.tpaAvailable() ? "across workers" : "network unavailable",
                        "search", network == null ? "regional SQL queue" : network.rtpAvailable() ? "MultiRegionDX" : "network unavailable"));
    }

    private void storageFailed(){healthy=false;if(!stopping)reportHealth(ProviderHealth.unavailable("EssentialsDX regional storage unavailable"));}
    private synchronized void reportHealth(ProviderHealth health){if(stopping)return;if(contributor!=null)contributor.reportHealth(health);providers.forEach(provider->provider.reportHealth(health));}
    private RegionalLedger openLedger(ConfigurationManager configs) throws java.sql.SQLException {
        var file = configs.file(RegionalSettings.FILE); String root = "database.";
        String host = file.getString(root + "host", ""), db = file.getString(root + "name", ""), ssl = file.getString(root + "ssl-mode", "verify-full");
        if (!host.matches("[a-zA-Z0-9.-]{1,253}") || !db.matches("[a-zA-Z0-9_]{1,63}") || !Set.of("verify-full", "disable").contains(ssl)) throw new IllegalArgumentException("Invalid database endpoint");
        int port = file.getInt(root + "port", 5432); if (port < 1 || port > 65535) throw new IllegalArgumentException("Invalid database port");
        String environment = file.getString(root + "password-environment", "ESSENTIALSDX_REGION_SQL_PASSWORD");
        String password = RegionalDatabasePassword.resolve(getDataFolder().toPath(),
                file.getBoolean(root + "password-file", false), System.getenv(environment));
        return new RegionalLedger("jdbc:postgresql://" + host + ":" + port + "/" + db + "?sslmode=" + ssl,
                file.getString(root + "username", "essentialsdx"), password);
    }
    @EventHandler(priority = EventPriority.NORMAL) public void quit(PlayerQuitEvent event) {
        UUID player = event.getPlayer().getUniqueId();
        boolean ownedSession = onlineSessions.remove(player, event.getPlayer());
        if (ownedSession && profiles != null) profiles.quit(player);
        suspendedSessions.remove(player, event.getPlayer());
        if (commandProtection != null) commandProtection.onQuit(event);
        if(homes!=null)homes.retire(event.getPlayer().getUniqueId());
        if(warps!=null)warps.retire(event.getPlayer().getUniqueId());
        if (tpa != null) tpa.retire(player);
        if (spawnCommands != null) spawnCommands.retire(player);
        if (spawns != null) spawns.retire(player);
        if (travel != null) travel.retire(event.getPlayer().getUniqueId());
        if (preferences != null) preferences.retire(event.getPlayer().getUniqueId());
        if (speedPreferences != null) speedPreferences.retire(event.getPlayer().getUniqueId());
        if (bans != null) bans.retire(event.getPlayer());
        if (movementRestrictions != null) movementRestrictions.retire(event.getPlayer());
        if (workerServices != null) workerServices.quit(event.getPlayer(), ownedSession);
        if (maintenanceCommands != null) maintenanceCommands.retire(player);
        if (kitRecovery != null && ownedSession) kitRecovery.retire(player);
    }
    @EventHandler(priority = EventPriority.HIGHEST) public void quitPresence(PlayerQuitEvent event) {
        if (workerServices != null) workerServices.quitPresence(event);
    }
    @EventHandler(priority = EventPriority.NORMAL) public void joined(PlayerJoinEvent event) {
        var visibility = vanishAdmission == null ? RegionalVanishAdmission.Visibility.VISIBLE : vanishAdmission.applyJoin(event);
        if (visibility == RegionalVanishAdmission.Visibility.REFUSED) return;
        if (workerServices != null) workerServices.joinPresence(event.getPlayer(), visibility == RegionalVanishAdmission.Visibility.HIDDEN);
        if (commandProtection != null) commandProtection.onJoin(event);
        beginPlayer(event.getPlayer());
    }
    private void beginPlayer(Player player) {
        if (stopping || !player.isOnline()) return;
        UUID id = player.getUniqueId();
        onlineSessions.put(id, player);
        var lease = sharedPreferences == null ? null : sharedPreferences.authority(id).orElse(null);
        if (lease == null || !bans.admit(player, lease, () -> beginPlayer(player))) {
            suspendedSessions.put(id, player);
            return;
        }
        suspendedSessions.remove(id, player);
        movementRestrictions.begin(player, lease);
        if (workerServices != null && workerServices.activeSession(id) != null) return;
        if (profiles != null) profiles.begin(player, lease);
        if (workerServices != null) workerServices.join(player, lease);
        if (preferences != null) sharedPreferences.hydrate(player, preferences, scheduler, 4,
                () -> {
                    if (stopping) return;
                    if (speeds != null) speeds.restore(player);
                    if (settingsEffects != null) settingsEffects.refreshSidebar(player);
                });
    }

    private void rebindRespawn(Player player) {
        UUID id = player.getUniqueId();
        if (stopping || Bukkit.getPlayer(id) != player || !player.isOnline() || workerServices == null) return;
        var prior = onlineSessions.get(id);
        if (prior == null || prior == player) return;
        var lease = sharedPreferences.authority(id).orElse(null);
        if (lease == null || !onlineSessions.replace(id, prior, player)) return;
        // MultiRegionDX rebinds the current writable connection first, in its LOWEST listener.
        suspendedSessions.remove(id, prior);
        workerServices.rebindPresence(player);
        workerServices.bindMuteSession(player, lease);
        beginPlayer(player);
    }

    private void activateCurrentWorkerSession(Player player) {
        UUID id = player.getUniqueId();
        if (!stopping && onlineSessions.get(id) == player && sharedPreferences != null
                && sharedPreferences.authoritative(player)) beginPlayer(player);
    }

    private void resumeRolledBackSessions() {
        suspendedSessions.forEach((id, player) -> {
            if (onlineSessions.get(id) != player) {
                suspendedSessions.remove(id, player);
            } else if (sharedPreferences.authority(id).isPresent() && suspendedSessions.remove(id, player)) {
                scheduler.runEntity(player, () -> {
                    if (onlineSessions.get(id) == player) beginPlayer(player);
                }, () -> { });
            }
        });
    }
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true) public void commandRate(PlayerCommandPreprocessEvent event) {
        if (commandProtection != null) commandProtection.onCommand(event);
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true) public void moved(PlayerMoveEvent event) {
        if(travel!=null)travel.onMove(event.getPlayer(),event.getTo());
    }
    // No join/respawn movement: arrival placement remains exclusively with MultiRegionDX.
    // Only owner-thread command protection is reused; no async chat permission reads.
    @Override public void onDisable() {
        synchronized (this) {
            stopping = true;
            // A dependency that failed before registration may have an inaccessible
            // classloader. Avoid resolving its method references on this path.
            if (!providers.isEmpty()) providers.forEach(ProviderRegistration::close);
            if (contributor != null) contributor.close();
        }
        if (timer != null) timer.shutdownNow();
        if (profiles != null) profiles.stop();
        if (admin != null) admin.close();
        if (saleAdmin != null) saleAdmin.close();
        if (kitRecovery != null) kitRecovery.close();
        if (maintenanceCommands != null) maintenanceCommands.close();
        if (maintenanceLogin != null) maintenanceLogin.close();
        if (vanishAdmission != null) vanishAdmission.close();
        if (admissionReader != null) admissionReader.close();
        if (bans != null) bans.close();
        if (movementRestrictions != null) movementRestrictions.close();
        if (spawnCommands != null) spawnCommands.close();
        if (spawns != null) spawns.close();
        onlineSessions.clear();
        suspendedSessions.clear();
        if (networkTpa != null) networkTpa.close();
        if (terrain != null) terrain.close(); if (travel != null) travel.close(); if (tpa != null) tpa.clear();
        if(homes!=null)homes.close();
        if(warps!=null)warps.close();
        if (workerServices != null) workerServices.close();
        if (settingsEffects != null) settingsEffects.close();
        if (preferences != null) preferences.close();
        if (speedPreferences != null) speedPreferences.close();
        if (scheduler != null) scheduler.close();
        // Capture only this plugin's drivers now. The drain callback may outlive disable;
        // it must not deregister anything while accepted database work is still using it.
        final var drivers = java.sql.DriverManager.drivers()
                .filter(driver -> driver.getClass().getClassLoader() == getClass().getClassLoader()).toList();
        final Runnable cleanup = () -> {
            try {
                if (profiles != null) profiles.flush();
                if (workerEconomy != null) workerEconomy.close();
                if (ledger != null) ledger.close();
            }
            finally { drivers.forEach(driver -> {
                try { java.sql.DriverManager.deregisterDriver(driver); }
                catch (java.sql.SQLException ignored) { getLogger().warning("JDBC driver cleanup failed"); }
            }); }
        };
        if (writes != null) {
            final var drained = writes.closeAfterDrain(cleanup);
            drained.whenComplete((ignored, failure) -> {
                if (failure != null) getLogger().log(Level.SEVERE, "Regional database cleanup failed after drain", failure);
            });
            try { PlayerWriteQueue.awaitDrain(drained); }
            catch (RuntimeException failure) { getLogger().log(Level.SEVERE, "Regional database drain not confirmed; deferred cleanup remains scheduled", failure); }
        } else cleanup.run();
        if (messages != null) messages.close();
        commandProtection = null;
    }
}
