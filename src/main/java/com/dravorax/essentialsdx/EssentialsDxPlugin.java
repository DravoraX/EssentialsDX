package com.dravorax.essentialsdx;

import com.dravorax.essentialsdx.api.DefaultEssentialsDxApi;
import com.dravorax.essentialsdx.api.EssentialsDxApi;
import com.dravorax.essentialsdx.afk.AfkManager;
import com.dravorax.essentialsdx.announcement.AnnouncementManager;
import com.dravorax.essentialsdx.command.AdminCommands;
import com.dravorax.essentialsdx.command.CommandInstaller;
import com.dravorax.essentialsdx.command.CommandRegistry;
import com.dravorax.essentialsdx.command.DestinationCommands;
import com.dravorax.essentialsdx.command.EconomyCommands;
import com.dravorax.essentialsdx.command.ItemCommands;
import com.dravorax.essentialsdx.command.HubCommands;
import com.dravorax.essentialsdx.command.MessagingCommands;
import com.dravorax.essentialsdx.command.ModerationCommands;
import com.dravorax.essentialsdx.command.NicknameCommands;
import com.dravorax.essentialsdx.command.NetworkCommands;
import com.dravorax.essentialsdx.command.PlayerCommands;
import com.dravorax.essentialsdx.command.StaffCommands;
import com.dravorax.essentialsdx.command.TpaCommands;
import com.dravorax.essentialsdx.command.UtilityCommands;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.economy.BuiltInEconomyService;
import com.dravorax.essentialsdx.economy.EconomyRepository;
import com.dravorax.essentialsdx.economy.SellService;
import com.dravorax.essentialsdx.integration.vault.EconomyIntegration;
import com.dravorax.essentialsdx.home.DefaultHomeService;
import com.dravorax.essentialsdx.integration.placeholder.PlaceholderIntegration;
import com.dravorax.essentialsdx.listener.CoreListener;
import com.dravorax.essentialsdx.listener.AntiAbuseListener;
import com.dravorax.essentialsdx.listener.ModerationListener;
import com.dravorax.essentialsdx.listener.PlayerLifecycleListener;
import com.dravorax.essentialsdx.listener.RestartCommandRoutingListener;
import com.dravorax.essentialsdx.listener.StaffListener;
import com.dravorax.essentialsdx.listener.VanishListener;
import com.dravorax.essentialsdx.menu.AdminMenuController;
import com.dravorax.essentialsdx.menu.HistoryMenuController;
import com.dravorax.essentialsdx.menu.HelpMenuController;
import com.dravorax.essentialsdx.menu.MenuController;
import com.dravorax.essentialsdx.menu.PunishMenuController;
import com.dravorax.essentialsdx.menu.SellMenuController;
import com.dravorax.essentialsdx.menu.WelcomeMenuController;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.migration.EssentialsXMigrationService;
import com.dravorax.essentialsdx.module.ModuleManager;
import com.dravorax.essentialsdx.moderation.ModerationRepository;
import com.dravorax.essentialsdx.moderation.PunishmentService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.region.RegionProviderRegistry;
import com.dravorax.essentialsdx.rtp.DefaultRtpService;
import com.dravorax.essentialsdx.storage.LocationRepository;
import com.dravorax.essentialsdx.teleport.CooldownService;
import com.dravorax.essentialsdx.teleport.TeleportCoordinator;
import com.dravorax.essentialsdx.tpa.DefaultTpaService;
import com.dravorax.essentialsdx.user.UserStateService;
import com.dravorax.essentialsdx.user.PlayerProfileRepository;
import com.dravorax.essentialsdx.warp.DefaultWarpService;
import java.time.Duration;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

public final class EssentialsDxPlugin extends JavaPlugin {
    private com.dravorax.essentialsdx.access.AccessRepository accessRepository;
    private com.dravorax.essentialsdx.kits.storage.KitLedger kitLedger;
    private com.dravorax.essentialsdx.kits.KitService kitService;
    private com.dravorax.essentialsdx.signs.SignsListener signs;
    private com.dravorax.essentialsdx.discord.DiscordBridge discord;
    private com.dravorax.essentialsdx.discord.ModerationNoticeDispatcher moderationDiscord;
    public String discordDiagnostics() {
        return (discord == null ? "not initialized" : discord.diagnostics())
                + (moderationDiscord == null ? "" : " | " + moderationDiscord.diagnostics());
    }
    private PlatformScheduler scheduler;
    private ConfigurationManager configurations;
    private ModuleManager modules;
    private MessageService messages;
    private LocationRepository locations;
    private EconomyRepository economyRepository;
    private com.dravorax.essentialsdx.economy.SqlEconomyLedger sqlEconomy;
    private ModerationRepository moderationRepository;
    private PlayerProfileRepository profiles;
    private com.dravorax.essentialsdx.settings.PlayerPreferences preferences;
    private com.dravorax.essentialsdx.settings.SettingsEffects settingsEffects;
    private com.dravorax.essentialsdx.user.PlayerSpeedRepository speedPreferences;
    public boolean speedPreferencesReady() { return speedPreferences != null && speedPreferences.available(); }
    private com.dravorax.essentialsdx.command.RestartService restarts;
    private RegionProviderRegistry regions;
    private Runnable placeholderCleanup = () -> { };
    private Runnable economyCleanup = () -> { };
    private com.dravorax.essentialsdx.inventory.InventoryModules inventoryModules;
    private Runnable worthCleanup = () -> { };
    private Runnable featureCleanup = () -> { };
    private Runnable teleportCleanup = () -> { };

    @Override
    public void onEnable() {
        final long startedAt = System.nanoTime();
        try {
            scheduler = new PlatformScheduler(this);
            configurations = new ConfigurationManager(this);
            configurations.initialize();
            if (Bukkit.getPluginManager().getPlugin("MultiRegionDX") != null
                    || configurations.file("modules/multiregion/config.yml").getBoolean("enabled", false)) {
                throw new IllegalStateException("Use the regional EssentialsDX JAR on MultiRegionDX workers. The standalone JAR cannot safely open local player stores there.");
            }
            modules = new ModuleManager(configurations);
            modules.reload();
            messages = new MessageService(this, configurations);
            final var presentation = new com.dravorax.essentialsdx.menu.MenuPresentation(configurations, scheduler, this);
            messages.menuPresentation(presentation);
            Bukkit.getPluginManager().registerEvents(presentation, this);
            final String regionMode = configurations.file("integrations.yml")
                    .getString("multiregiondx.mode", "AUTO");
            regions = new RegionProviderRegistry(!"STANDALONE".equalsIgnoreCase(regionMode));

            final String storageFile = configurations.file("storage.yml")
                    .getString("storage.file", "data/locations.yml");
            locations = new LocationRepository(this, scheduler, storageFile);
            locations.load();

            final String economyFile = configurations.file("storage.yml")
                    .getString("storage.economy-file", "data/economy.yml");
            sqlEconomy = com.dravorax.essentialsdx.economy.EconomyStorageFactory.open(this, configurations);
            final com.dravorax.essentialsdx.economy.EconomyService builtInEconomy;
            if (sqlEconomy == null) {
                economyRepository = new EconomyRepository(this, scheduler, economyFile);
                economyRepository.load();
                builtInEconomy = new BuiltInEconomyService(economyRepository, configurations);
            } else {
                builtInEconomy = new com.dravorax.essentialsdx.economy.SqlEconomyService(sqlEconomy, configurations);
                getLogger().info("Transactional SQL economy enabled. Third-party Vault calls remain synchronous by API contract.");
                final long recovery = sqlEconomy.pendingSalePage(1, 1).total();
                if (recovery > 0) getLogger().warning(recovery + " sale records need recovery review. Use /edx storage pending.");
            }
            final EconomyIntegration.Connection economyConnection = EconomyIntegration.connect(
                    this, configurations, builtInEconomy);
            economyCleanup = economyConnection.cleanup();

            final String moderationFile = configurations.file("storage.yml")
                    .getString("storage.moderation-file", "data/moderation.yml");
            moderationRepository = new ModerationRepository(this, scheduler, moderationFile);
            moderationRepository.load();

            final String profilesFile = configurations.file("storage.yml")
                    .getString("storage.profiles-file", "data/profiles.yml");
            profiles = new PlayerProfileRepository(this, scheduler, profilesFile);
            profiles.load();
            profiles.startCheckpoints(configurations.file("storage.yml")
                    .getInt("profiles.checkpoint-seconds", 60));
            try {
                speedPreferences = new com.dravorax.essentialsdx.user.PlayerSpeedRepository(
                        getDataFolder().toPath().resolve(com.dravorax.essentialsdx.user.PlayerSpeedRepository.FILE), scheduler);
            } catch (java.sql.SQLException failure) {
                throw new IllegalStateException("Speed preferences could not open safely", failure);
            }

            final UserStateService users = new UserStateService();
            Bukkit.getOnlinePlayers().forEach(player -> users.beginSession(player.getUniqueId()));
            try {
                kitLedger = new com.dravorax.essentialsdx.kits.storage.KitLedger(
                        getDataFolder().toPath().resolve("modules/kits/data/kits.sqlite"));
            } catch (java.sql.SQLException failure) { throw new IllegalStateException("Unable to safely open kit storage", failure); }
            final var playerCheckpoint = com.dravorax.essentialsdx.storage.PlayerDataCheckpoint.forServer(scheduler, getServer());
            final var kitCatalog = new com.dravorax.essentialsdx.kits.KitCatalog(configurations);
            kitService = new com.dravorax.essentialsdx.kits.KitService(kitLedger, kitCatalog, configurations,
                    scheduler, economyConnection.service(), messages, getLogger(), playerCheckpoint);
            final var kitMenu = new com.dravorax.essentialsdx.menu.KitMenuController(configurations,
                    kitCatalog, kitService, messages, scheduler);
            signs = new com.dravorax.essentialsdx.signs.SignsListener(this, configurations, messages, scheduler);
            discord = new com.dravorax.essentialsdx.discord.DiscordBridge(this, configurations, scheduler, users);
            moderationRepository.notificationPolicy(() -> com.dravorax.essentialsdx.discord.ModerationNoticePolicy.read(
                    configurations.file(com.dravorax.essentialsdx.discord.DiscordSettings.FILE)));
            moderationDiscord = new com.dravorax.essentialsdx.discord.ModerationNoticeDispatcher(moderationRepository,
                    () -> configurations.file(com.dravorax.essentialsdx.discord.DiscordSettings.FILE), getLogger()::warning);
            final CooldownService cooldowns = new CooldownService();
            final PunishmentService punishments = new PunishmentService(
                    moderationRepository, configurations, scheduler, messages);
            final TeleportCoordinator teleports = new TeleportCoordinator(
                    this, configurations, scheduler, regions, messages, users, punishments::teleportRestriction);
            final DefaultHomeService homes = new DefaultHomeService(locations, configurations, regions);
            final DefaultWarpService warps = new DefaultWarpService(locations, regions);
            final int tpaExpiry = Math.max(5, Math.min(3600, configurations.file("modules/teleport/config.yml")
                    .getInt("tpa.request-expiry-seconds", 60)));
            final DefaultTpaService tpa = new DefaultTpaService(Duration.ofSeconds(tpaExpiry), configurations);
            final DefaultRtpService rtp = new DefaultRtpService(
                    configurations, scheduler, regions, teleports, cooldowns, messages);
            teleportCleanup = () -> {
                cleanup("RTP searches", rtp::close);
                cleanup("teleports", teleports::close);
            };

            final MenuController menus = new MenuController(configurations, messages, teleports, scheduler, homes, warps);
            menus.watchWarps(locations);
            final var homeDashboard = new com.dravorax.essentialsdx.menu.HomeMenuController(
                    configurations, homes, locations, regions, teleports, scheduler, messages);
            menus.homeDashboard(homeDashboard);
            final AdminMenuController adminMenu = new AdminMenuController(configurations, modules, messages, scheduler);
            final var setupMenu = new com.dravorax.essentialsdx.menu.SetupMenuController(
                    configurations, modules, scheduler, messages, locations, regions);
            final WelcomeMenuController welcomeMenu = new WelcomeMenuController(configurations, messages, scheduler);
            final PunishMenuController punishMenus = new PunishMenuController(
                    configurations, messages, punishments, scheduler);
            final HistoryMenuController historyMenu = new HistoryMenuController(
                    configurations, messages, punishments, scheduler);
            final var caseMenu = new com.dravorax.essentialsdx.menu.CaseMenuController(configurations, moderationRepository,
                    scheduler, messages, teleports, regions, users, profiles);
            final DestinationCommands destinationCommands = new DestinationCommands(
                    homes, homes, warps, locations, teleports, rtp, users, regions, menus, messages, configurations, scheduler);
            final TpaCommands tpaCommands = new TpaCommands(
                    tpa, teleports, regions, scheduler, messages, menus, configurations, users);
            final MessagingCommands messagingCommands = new MessagingCommands(users, scheduler, messages, configurations);
            restarts = new com.dravorax.essentialsdx.command.RestartService(this, configurations, scheduler, messages);
            final UtilityCommands utilityCommands = new UtilityCommands(
                    this, configurations, scheduler, users, messages, teleports, regions, restarts);
            utilityCommands.inventoryViews().start();
            final var speedCommands = new com.dravorax.essentialsdx.command.SpeedCommands(
                    speedPreferences, configurations, scheduler, messages);
            final SellService selling = new SellService(economyConnection.service(), configurations);
            selling.enableSqlSales(scheduler, playerCheckpoint);
            worthCleanup = com.dravorax.essentialsdx.worth.WorthDisplay.start(this, configurations, scheduler, selling);
            final SellMenuController sellMenu = new SellMenuController(
                    configurations, messages, scheduler, selling);
            final EconomyCommands economyCommands = new EconomyCommands(
                    economyConnection.service(), configurations, scheduler, messages, selling, sellMenu);
            final var statsMenu = new com.dravorax.essentialsdx.menu.StatsMenuController(
                    configurations, messages, scheduler, economyConnection.service(), users);
            final var leaderboards = new com.dravorax.essentialsdx.menu.LeaderboardMenuController(
                    configurations, messages, scheduler, economyConnection.service(), profiles::top, profiles::recordStatistic);
            final ItemCommands itemCommands = new ItemCommands(configurations, scheduler, messages);
            final ModerationCommands moderationCommands = new ModerationCommands(
                    punishments, punishMenus, historyMenu, messages, scheduler, configurations);
            final CommandRegistry commandRegistry = new CommandRegistry(this, messages, modules);
            final HelpMenuController helpMenu = new HelpMenuController(configurations, messages, scheduler, commandRegistry);
            final PlayerCommands playerCommands = new PlayerCommands(
                    profiles, users, configurations, messages, helpMenu);
            final NicknameCommands nicknameCommands = new NicknameCommands(
                    profiles, users, configurations, scheduler, messages);
            final StaffCommands staffCommands = new StaffCommands(users, configurations, scheduler, messages);
            final HubCommands hubCommands = new HubCommands(
                    this, configurations, locations, warps, teleports, messages);
            final NetworkCommands networkCommands = new NetworkCommands(this, configurations, messages, teleports);
            final AfkManager afk = new AfkManager(users, configurations, scheduler, messages);
            final AnnouncementManager announcements = new AnnouncementManager(configurations, scheduler, messages);
            final var countdown = new com.dravorax.essentialsdx.command.CountdownService(configurations, scheduler, messages);
            final VanishListener vanishListener = new VanishListener(
                    users, configurations, scheduler, messages, this);
            featureCleanup = () -> {
                cleanup("warp menus", menus::close);
                cleanup("stats menus", statsMenu::close);
                cleanup("leaderboards", leaderboards::close);
                cleanup("privileged inventory views", utilityCommands.inventoryViews()::close);
                cleanup("case desk", caseMenu::close);
                cleanup("balance leaderboard", economyCommands.balanceTopMenu()::close);
                cleanup("vanish", vanishListener::close);
                cleanup("announcements", announcements::close);
                cleanup("countdown", countdown::close);
                cleanup("AFK", afk::close);
            };
            final AdminCommands adminCommands = new AdminCommands(
                    this, configurations, modules, scheduler, regions, teleports, tpa,
                    cooldowns, locations, messages,
                    new EssentialsXMigrationService(this, scheduler, locations, storageFile), adminMenu, setupMenu, sqlEconomy);
            Bukkit.getPluginManager().registerEvents(adminCommands.reloadMenu(), this);
            final Runnable existingCleanup = featureCleanup;
            featureCleanup = () -> { cleanup("reload menus", adminCommands.reloadMenu()::close); existingCleanup.run(); };
            accessRepository = new com.dravorax.essentialsdx.access.AccessRepository(
                    getDataFolder().toPath().resolve("modules/maintenance/data/access.sqlite"));
            final var accessController = new com.dravorax.essentialsdx.access.AccessController(accessRepository, configurations, scheduler, messages);
            Bukkit.getPluginManager().registerEvents(accessController, this);
            adminCommands.registry(commandRegistry);
            final var caseCommands = new com.dravorax.essentialsdx.command.CaseCommands(moderationRepository, configurations, messages, scheduler);
            caseCommands.menu(caseMenu);
            CommandInstaller.installSupplemental(commandRegistry, accessController, caseCommands, countdown, announcements);
            CommandInstaller.installStats(commandRegistry, statsMenu);
            CommandInstaller.installLeaderboards(commandRegistry, leaderboards);
            Bukkit.getPluginManager().registerEvents(leaderboards, this);
            try {
                preferences = new com.dravorax.essentialsdx.settings.PlayerPreferences(configurations, scheduler,
                        getDataFolder().toPath().resolve(com.dravorax.essentialsdx.settings.PlayerPreferences.DATA));
            } catch (java.sql.SQLException unavailable) {
                throw new IllegalStateException("Cannot safely open player preferences", unavailable);
            }
            messages.preferences(preferences);
            settingsEffects = new com.dravorax.essentialsdx.settings.SettingsEffects(configurations, scheduler, preferences, messages);
            final var settingsMenu = new com.dravorax.essentialsdx.menu.SettingsMenuController(
                    configurations, scheduler, preferences, settingsEffects, messages);
            CommandInstaller.installSettings(commandRegistry, settingsMenu);
            inventoryModules = new com.dravorax.essentialsdx.inventory.InventoryModules(this, configurations, messages,
                    scheduler, commandRegistry, users,
                    id -> users.captureConversation(id,id).map(UserStateService.Conversation::senderSession).orElse(null),
                    p -> kitService.busy(p.getUniqueId()) || selling.busy(p.getUniqueId()),
                    com.dravorax.essentialsdx.inventory.SnapshotStore.sqlite(getDataFolder().toPath()
                            .resolve("modules/inventoryrestore/data/history.sqlite")), "standalone");
            Bukkit.getPluginManager().registerEvents(settingsEffects, this);
            Bukkit.getPluginManager().registerEvents(settingsMenu, this);
            CommandInstaller.installTime(commandRegistry, new com.dravorax.essentialsdx.command.TimeCommands(configurations, scheduler, messages));
            CommandInstaller.install(commandRegistry, adminCommands, destinationCommands, tpaCommands,
                    messagingCommands, utilityCommands, speedCommands, itemCommands, economyCommands,
                    new com.dravorax.essentialsdx.command.WorkstationCommands(configurations, messages, scheduler),
                    kitMenu,
                    moderationCommands, playerCommands, nicknameCommands, staffCommands,
                    afk, hubCommands, networkCommands, homes, warps);
            final Runnable unwatchCommandText = configurations.onReload(() -> scheduler.runGlobal(commandRegistry::refreshPermissionMessages));
            final Runnable cleanupBeforeCommandText = featureCleanup;
            featureCleanup = () -> { unwatchCommandText.run(); cleanupBeforeCommandText.run(); };

            Bukkit.getPluginManager().registerEvents(menus, this);
            Bukkit.getPluginManager().registerEvents(homeDashboard, this);
            Bukkit.getPluginManager().registerEvents(kitMenu, this);
            Bukkit.getPluginManager().registerEvents(kitService, this);
            Bukkit.getPluginManager().registerEvents(kitService.commandRewards(), this);
            Bukkit.getPluginManager().registerEvents(signs, this);
            Bukkit.getPluginManager().registerEvents(discord, this);
            Bukkit.getPluginManager().registerEvents(adminMenu, this);
            Bukkit.getPluginManager().registerEvents(setupMenu, this);
            Bukkit.getPluginManager().registerEvents(welcomeMenu, this);
            Bukkit.getPluginManager().registerEvents(punishMenus, this);
            Bukkit.getPluginManager().registerEvents(historyMenu, this);
            Bukkit.getPluginManager().registerEvents(caseMenu, this);
            Bukkit.getPluginManager().registerEvents(helpMenu, this);
            Bukkit.getPluginManager().registerEvents(statsMenu, this);
            Bukkit.getPluginManager().registerEvents(sellMenu, this);
            Bukkit.getPluginManager().registerEvents(utilityCommands.inventoryViews(), this);
            Bukkit.getPluginManager().registerEvents(selling, this);
            Bukkit.getPluginManager().registerEvents(economyCommands.balanceTopMenu(), this);
            Bukkit.getPluginManager().registerEvents(
                    new ModerationListener(punishments, configurations, scheduler, messages), this);
            Bukkit.getPluginManager().registerEvents(afk, this);
            Bukkit.getPluginManager().registerEvents(speedCommands, this);
            Bukkit.getPluginManager().registerEvents(
                    new PlayerLifecycleListener(profiles, users, nicknameCommands, configurations, messages,
                            welcomeMenu, scheduler, locations, teleports), this);
            Bukkit.getPluginManager().registerEvents(
                    new StaffListener(users, staffCommands, configurations, scheduler, messages), this);
            Bukkit.getPluginManager().registerEvents(vanishListener, this);
            final AntiAbuseListener antiAbuse = new AntiAbuseListener(configurations, messages);
            Bukkit.getPluginManager().registerEvents(antiAbuse, this);
            Bukkit.getOnlinePlayers().forEach(antiAbuse::beginSession);
            Bukkit.getPluginManager().registerEvents(new RestartCommandRoutingListener(), this);
            Bukkit.getPluginManager().registerEvents(
                    new CoreListener(this, teleports, tpa, users, regions, scheduler, configurations), this);
            getServer().getMessenger().registerOutgoingPluginChannel(this, "BungeeCord");

            final EssentialsDxApi api = new DefaultEssentialsDxApi(homes, warps, teleports, tpa, rtp, regions);
            Bukkit.getServicesManager().register(EssentialsDxApi.class, api, this, ServicePriority.Normal);

            if (configurations.file("integrations.yml").getBoolean("placeholderapi.enabled", true)
                    && Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
                placeholderCleanup = PlaceholderIntegration.register(this, configurations, homes, regions, users);
            }

            if (Bukkit.getPluginManager().getPlugin("MultiRegionDX") != null) {
                getLogger().warning("MultiRegionDX was detected, but no public API adapter registered. "
                        + "EssentialsDX remains in safe standalone mode.");
            }
            printBanner(Duration.ofNanos(System.nanoTime() - startedAt));
        } catch (final RuntimeException | LinkageError exception) {
            getLogger().log(Level.SEVERE, "EssentialsDX could not start safely and will be disabled", exception);
            Bukkit.getPluginManager().disablePlugin(this);
        }
    }

    @Override
    public void onDisable() {
        if (inventoryModules != null) cleanup("trades and inventory backups", inventoryModules::close);
        if (restarts != null) cleanup("restart countdown", restarts::close);
        if (kitService != null) cleanup("kit admission", kitService::stop);
        if (signs != null) cleanup("signs", signs::close);
        if (discord != null) cleanup("Discord", discord::close);
        if (moderationDiscord != null) cleanup("moderation Discord", moderationDiscord::close);
        cleanup("placeholders", placeholderCleanup);
        cleanup("worth tooltips", worthCleanup);
        cleanup("economy bridge", economyCleanup);
        cleanup("feature tasks", featureCleanup);
        cleanup("teleport tasks", teleportCleanup);
        cleanup("services", () -> Bukkit.getServicesManager().unregisterAll(this));
        // Profiles own a queue of already-accepted metadata edits. Flush that
        // queue before the scheduler rejects any writer that has not started.
        if (profiles != null) cleanup("profiles", profiles::close);
        if (settingsEffects != null) cleanup("settings effects", settingsEffects::close);
        // Stop admitting work before final snapshots or closing SQL connections.
        if (scheduler != null) cleanup("scheduler", scheduler::close);
        if (preferences != null) cleanup("player settings", preferences::close);
        if (kitLedger != null) cleanup("kit ledger", () -> {
            try { kitLedger.close(); } catch (java.sql.SQLException failure) { throw new IllegalStateException(failure); }
        });
        if (locations != null) {
            cleanup("locations", locations::close);
        }
        if (speedPreferences != null) cleanup("speed preferences", speedPreferences::close);
        if (regions != null) {
            cleanup("region adapter", regions::reset);
        }
        if (economyRepository != null) {
            cleanup("YAML economy", economyRepository::close);
        }
        if (sqlEconomy != null) cleanup("SQL economy", sqlEconomy::close);
        // JDBC's JVM-global registry must not retain this plugin's classloader after disable.
        java.sql.DriverManager.drivers().filter(driver -> driver.getClass().getClassLoader() == getClass().getClassLoader())
                .forEach(driver -> {
                    try { java.sql.DriverManager.deregisterDriver(driver); }
                    catch (java.sql.SQLException failure) { getLogger().log(Level.WARNING, "Could not release JDBC driver registration", failure); }
                });
        if (moderationRepository != null) {
            cleanup("moderation", moderationRepository::close);
        }
        if (accessRepository != null) cleanup("login policy", accessRepository::close);
        if (messages != null) {
            cleanup("messages", messages::close);
        }
    }

    private void cleanup(final String resource, final Runnable close) {
        try {
            close.run();
        } catch (final RuntimeException | LinkageError failure) {
            getLogger().log(Level.SEVERE, "Could not close " + resource + "; continuing remaining cleanup", failure);
        }
    }

    private void printBanner(final Duration startup) {
        if (!configurations.file("config.yml").getBoolean("startup.console-banner", true)) {
            return;
        }
        final long enabled = modules.states().values().stream().filter(Boolean::booleanValue).count();
        final String[] art = {
                "  +----------------------------------------------------+",
                "  |   E E E   D D D     X   X                           |",
                "  |   E       D    D     X X    ESSENTIALSDX             |",
                "  |   E E E   D    D      X     by DravoraX              |",
                "  |   E       D    D     X X    MODULAR SERVER CORE      |",
                "  |   E E E   D D D     X   X                           |",
                "  +----------------------------------------------------+"};
        final boolean colors = configurations.file("config.yml").getBoolean("startup.console-colors", true);
        for (int index = 0; index < art.length; index++) {
            if (!colors) getLogger().info(art[index]);
            else {
                String color = index < 2 ? "aqua" : index < 4 ? "heading" : "lime";
                messages.sendRaw(Bukkit.getConsoleSender(), "<" + color + "><art></" + color + ">", java.util.Map.of("art", art[index]));
            }
        }
        getLogger().info("Version: " + getDescription().getVersion()
                + " | Platform: " + Bukkit.getName()
                + " | Java: " + System.getProperty("java.version"));
        getLogger().info("Modules: " + enabled + "/" + modules.states().size()
                + " | Region provider: " + regions.active().id()
                + " | Startup: " + startup.toMillis() + "ms");
    }
}
