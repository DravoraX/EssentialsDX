package com.dravorax.essentialsdx.regional;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravorax.essentialsdx.afk.AfkManager;
import com.dravorax.essentialsdx.announcement.AnnouncementManager;
import com.dravorax.essentialsdx.command.CommandInstaller;
import com.dravorax.essentialsdx.command.CommandRegistry;
import com.dravorax.essentialsdx.command.CountdownService;
import com.dravorax.essentialsdx.command.EconomyCommands;
import com.dravorax.essentialsdx.command.ItemCommands;
import com.dravorax.essentialsdx.command.MessagingCommands;
import com.dravorax.essentialsdx.command.NicknameCommands;
import com.dravorax.essentialsdx.command.NativePlayerUtilityCommands;
import com.dravorax.essentialsdx.command.PlayerInventoryCommands;
import com.dravorax.essentialsdx.command.PlayerInformationCommands;
import com.dravorax.essentialsdx.command.WorkstationCommands;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.economy.SellService;
import com.dravorax.essentialsdx.economy.SqlSaleCoordinator;
import com.dravorax.essentialsdx.kits.KitCatalog;
import com.dravorax.essentialsdx.menu.KitMenuController;
import com.dravorax.essentialsdx.listener.AntiAbuseListener;
import com.dravorax.essentialsdx.menu.CaseMenuController;
import com.dravorax.essentialsdx.menu.HelpMenuController;
import com.dravorax.essentialsdx.menu.PunishMenuController;
import com.dravorax.essentialsdx.menu.StatsMenuController;
import com.dravorax.essentialsdx.menu.LeaderboardMenuController;
import com.dravorax.essentialsdx.menu.SellMenuController;
import com.dravorax.essentialsdx.storage.PlayerDataCheckpoint;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.module.ModuleManager.Module;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.user.UserStateService;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

/** Worker-facing features that use the same UI and command handlers as the standalone build. */
final class RegionalWorkerServices implements AutoCloseable {
    private final UserStateService users = new UserStateService();
    private AfkManager afk;
    private AnnouncementManager announcements;
    private CountdownService countdown;
    private StatsMenuController stats;
    private LeaderboardMenuController leaderboards;
    private EconomyCommands economyCommands;
    private SqlSaleCoordinator sales;
    private com.dravorax.essentialsdx.inventory.InventoryModules inventoryModules;
    private Runnable worthCleanup = () -> { };
    private RegionalKitService kits;
    private PlayerInventoryCommands inventory;
    private RegionalStaffServices staff;
    private RegionalSudoCommands sudo;
    private RegionalHistoryCommands history;
    private RegionalHistoryArchiveCommands historyArchive;
    private RegionalMuteSessions mutes;
    private RegionalPunishmentCommands punishmentCommands;
    private CaseMenuController caseMenu;
    private RegionalCaseCommands cases;
    private RegionalNicknames nicknameStore;
    private NicknameCommands nicknames;
    private RegionalVanish vanish;

    void install(JavaPlugin plugin, ConfigurationManager configs, PlatformScheduler scheduler,
                 MessageService messages, CommandRegistry commands, RegionalPreferences ownership, RegionalEconomy economy,
                 RegionalLedger ledger, PlayerWriteQueue writes, RegionalTravel travel, RegionalBanSessions bans,
                 RegionalMovementSessions movementRestrictions, AntiAbuseListener commandProtection, Consumer<Player> activate,
                 RegionalSaleStore saleStore, boolean sharedSales, RegionalKitStore kitStore, RegionalNetworkVanish networkVanish,
                 RegionalProfiles profiles) {
        var manager = Bukkit.getPluginManager();
        afk = new AfkManager(users, configs, scheduler, messages);
        announcements = new AnnouncementManager(configs, scheduler, messages);
        countdown = new CountdownService(configs, scheduler, messages);
        boolean workerVanish = configs.file(RegionalSettings.FILE).getBoolean(RegionalVanish.FEATURE, false);
        boolean networkTravel = configs.file(RegionalSettings.FILE).getBoolean("network-travel.enabled", false);
        if ((networkVanish != null || workerVanish && !networkTravel)
                && configs.file("modules/vanish/config.yml").getBoolean("enabled", true)) {
            vanish = new RegionalVanish(plugin, configs, messages, scheduler, users,
                    player -> ownership.authoritative(player) && bans.allowsCommands(player), networkVanish);
        }
        commands.register("vanish", RegionalVanish.PERMISSION, Module.VANISH, context -> {
            if (vanish != null) return vanish.command(context);
            messages.sendRaw(context.sender(), "<orange>Worker vanish is unavailable.</orange> "
                    + "<muted>Check the vanish settings in modules/multiregion/config.yml.</muted>");
            return true;
        });
        var help = new HelpMenuController(configs, messages, scheduler, commands, label -> commands.access(label)
                .filter(access -> !java.util.Set.of("sell", "sellall").contains(access.command()) || sharedSales)
                .filter(access -> access.module() != Module.KITS || (kits != null && kits.enabled()))
                .filter(access -> access.module() != Module.VANISH || vanish != null)
                .filter(access -> access.module() != Module.IP_BANS || RegionalIpBanAccess.enabled(configs)).isPresent());
        var information = new PlayerInformationCommands(users, configs, messages, help);
        staff = new RegionalStaffServices(plugin, users, configs, scheduler, messages, ownership);
        var messaging = new MessagingCommands(users, scheduler, messages, configs, staff::authority);
        nicknameStore = new RegionalNicknames(ownership, ledger, writes, scheduler,
                configs.file("modules/nicknames/config.yml").getBoolean("enabled", true));
        nicknames = new NicknameCommands(nicknameStore, users, configs, scheduler, messages);
        stats = new StatsMenuController(configs, messages, scheduler, economy, users,
                (player, name) -> economy.balance(player));
        var selling = new SellService(economy, configs, () -> sharedSales);
        var checkpoint = PlayerDataCheckpoint.forServer(scheduler, plugin.getServer());
        sales = selling.enableRegionalSales(new RegionalSaleBackend(configs, ownership, staff, saleStore, writes,
                        bans::allowsCommands), scheduler, checkpoint);
        worthCleanup = com.dravorax.essentialsdx.worth.WorthDisplay.start(plugin, configs, scheduler, selling);
        var kitCatalog = new KitCatalog(configs);
        RegionalKitStore.CatalogVersion kitVersion = null;
        if (kitCatalog.enabled() && configs.file(RegionalSettings.FILE).getBoolean("features.shared-kits", false)) {
            try {
                var identity = RegionalKitCatalog.identity(configs, plugin.getServer().getBukkitVersion());
                kitStore.activateCatalog(identity);
                kitVersion = identity;
            } catch (RuntimeException unavailable) {
                plugin.getLogger().warning("Regional kits are unavailable. Check features.kit-catalog-epoch and matching kit/economy files on every worker ("
                        + unavailable.getClass().getSimpleName() + ").");
            }
        }
        boolean kitExperience = configs.file(RegionalSettings.FILE).getBoolean("features.shared-kit-xp", false);
        kits = new RegionalKitService(configs, kitCatalog, scheduler, messages, kitStore, kitVersion, kitExperience, economy, writes,
                checkpoint, ownership::authority, staff::authority, bans::allowsCommands, plugin.getLogger());
        var kitMenu = new KitMenuController(configs, kitCatalog, kits, messages, scheduler, kits::enabled,
                false, kits::supportsUpgrade);
        CommandInstaller.installKits(commands, kitMenu);
        inventoryModules = new com.dravorax.essentialsdx.inventory.InventoryModules(plugin, configs, messages,
                scheduler, commands, users, this::activeSession,
                p -> saleBusy(p.getUniqueId()) || kitBusy(p.getUniqueId()) || cameraActive(p.getUniqueId()) || !bans.allowsCommands(p),
                new com.dravorax.essentialsdx.inventory.SnapshotStore.Database() {
                    @Override public <T> T transaction(com.dravorax.essentialsdx.inventory.SnapshotStore.Sql<T> work) {
                        return ledger.transaction(work::run);
                    }
                }, configs.file(RegionalSettings.FILE).getString("server-id","worker"));
        manager.registerEvents(kitMenu, plugin);
        var sellMenu = new SellMenuController(configs, messages, scheduler, selling);
        economyCommands = new EconomyCommands(economy, configs, scheduler, messages, selling, sellMenu, economy::change);
        manager.registerEvents(sellMenu, plugin);
        var utilities = new NativePlayerUtilityCommands(configs, scheduler, users, messages,
                player -> ownership.authority(player.getUniqueId()).orElse(null));
        inventory = new PlayerInventoryCommands(configs, scheduler, messages,
                player -> ownership.authority(player.getUniqueId()).orElse(null));

        CommandInstaller.installItems(commands, new ItemCommands(configs, scheduler, messages, ownership::authoritative));
        CommandInstaller.installWorkstations(commands, new WorkstationCommands(configs, messages, scheduler, ownership::authoritative));
        CommandInstaller.installNativeUtilities(commands, utilities);
        CommandInstaller.installBalances(commands, economyCommands);
        commands.register("sell", "essentialsdx.command.sell", Module.ECONOMY, economyCommands::sell);
        commands.register("sellall", "essentialsdx.command.sellall", Module.ECONOMY, economyCommands::sellAll);
        commands.register("enderchest", "essentialsdx.command.enderchest", Module.UTILITY, inventory::enderChest);
        commands.register("invsee", "essentialsdx.command.invsee", Module.UTILITY, inventory::inventorySee,
                context -> context.arguments().length <= 1 ? visibleNames(context.sender()) : List.of());
        CommandInstaller.installBroadcasts(commands, countdown, announcements);
        CommandInstaller.installAfk(commands, afk);
        CommandInstaller.installStats(commands, stats);
        leaderboards = new LeaderboardMenuController(configs, messages, scheduler, economy, profiles::top, profiles::recordStatistic);
        CommandInstaller.installLeaderboards(commands, leaderboards);
        manager.registerEvents(leaderboards, plugin);
        CommandInstaller.installNicknames(commands, nicknames);
        commands.register("list", "essentialsdx.command.list", Module.PLAYER, information::list);
        commands.register("help", HelpMenuController.PLAYER_PERMISSION, Module.PLAYER,
                information::help, information::helpSuggestions);
        commands.register("admin", HelpMenuController.ADMIN_PERMISSION, null,
                information::adminHelp, information::adminHelpSuggestions);
        commands.register("motd", "essentialsdx.command.motd", Module.PLAYER, information::motd);
        commands.register("rules", "essentialsdx.command.rules", Module.PLAYER,
                context -> PlayerInformationCommands.rules(context, configs, messages));
        commands.register("msg", "essentialsdx.command.msg", Module.MESSAGING, messaging::message,
                context -> context.arguments().length <= 1 ? visibleNames(context.sender()) : List.of());
        commands.register("reply", "essentialsdx.command.msg", Module.MESSAGING, messaging::reply);
        commands.register("ignore", "essentialsdx.command.ignore", Module.MESSAGING, messaging::ignore,
                context -> context.arguments().length <= 1 ? visibleNames(context.sender()) : List.of());
        manager.registerEvents(afk, plugin);
        manager.registerEvents(help, plugin);
        manager.registerEvents(stats, plugin);
        manager.registerEvents(utilities, plugin);
        manager.registerEvents(economyCommands.balanceTopMenu(), plugin);
        manager.registerEvents(inventory.views(), plugin);
        inventory.views().start();
        staff.install(commands, movementRestrictions::blocksTravel);
        sudo = new RegionalSudoCommands(configs, scheduler, messages, commands, staff::authority, bans::allowsCommands,
                commandProtection::allowCommand, System::nanoTime, plugin.getLogger());
        sudo.install();
        var punishments = new RegionalPunishmentStore(ledger);
        var kicks = new RegionalKickCommands(configs, scheduler, messages, ownership, punishments, writes, staff);
        kicks.install(commands);
        mutes = new RegionalMuteSessions(configs, scheduler, messages, new RegionalMuteStore(ledger), writes,
                ownership::authority, System::nanoTime, plugin.getLogger());
        punishmentCommands = new RegionalPunishmentCommands(configs, scheduler, messages, mutes, bans, movementRestrictions, bans::find,
                ownership, staff, activate);
        punishmentCommands.install(commands);
        var presets = new RegionalPresetCommands(configs, scheduler, messages, ownership, staff, bans,
                writes, punishments, punishmentCommands, kicks);
        var punishMenu = new PunishMenuController(configs, messages, presets, scheduler);
        manager.registerEvents(punishMenu, plugin);
        presets.install(commands, punishMenu);
        mutes.install(plugin);
        history = new RegionalHistoryCommands(configs, scheduler, messages, staff, punishments, ledger, writes);
        history.install(plugin, commands);
        historyArchive = new RegionalHistoryArchiveCommands(configs, scheduler, messages, ownership, punishments, writes, staff);
        historyArchive.install(commands);
        var caseBackend = new RegionalCases(ledger, ownership, writes, users, scheduler, travel, activate);
        caseMenu = new CaseMenuController(configs, scheduler, messages, users, caseBackend);
        cases = new RegionalCaseCommands(configs, messages, scheduler, caseBackend, new RegionalCaseCommands.Menu() {
            @Override public boolean enabled() { return caseMenu.enabled(); }
            @Override public void open(Player player, String status, int page) { caseMenu.open(player, status, page); }
        });
        manager.registerEvents(caseMenu, plugin);
        cases.install(commands);
    }

    private List<String> visibleNames(org.bukkit.command.CommandSender sender) {
        return Bukkit.getOnlinePlayers().stream()
                .filter(player -> !(sender instanceof Player viewer) || viewer.canSee(player))
                .map(Player::getName).sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }

    boolean saleBusy(UUID player) { return sales != null && sales.busy(player); }
    boolean kitBusy(UUID player) { return kits != null && kits.busy(player); }
    boolean cameraActive(UUID player) { return staff != null && staff.cameraActive(player); }
    boolean vanishActive(UUID player) { return vanish != null && vanish.active(player); }

    void joinPresence(Player viewer, boolean hidden) {
        if (vanish != null) {
            if (hidden) vanish.restore(viewer);
            vanish.joined(viewer);
        }
    }

    void rebindPresence(Player player) {
        if (vanish != null) vanish.rebound(player);
    }

    void quitPresence(PlayerQuitEvent event) {
        if (vanish != null) vanish.quit(event);
    }

    Object activeSession(UUID player) { return staff == null ? null : staff.authority(player); }

    Object localSession(UUID player) {
        return users.captureConversation(player, player).map(UserStateService.Conversation::senderSession).orElse(null);
    }

    void join(Player player, FencedPlayerWrite lease) {
        users.beginSession(player.getUniqueId());
        bindMuteSession(player, lease);
        if (sales != null) sales.reconcile(player);
        if (kits != null) {
            kits.reconcile(player);
            kits.starter(player);
        }
        if (nicknameStore != null) nicknameStore.begin(player, nicknames);
    }

    void bindMuteSession(Player player, FencedPlayerWrite lease) {
        if (mutes != null) mutes.begin(player, lease);
    }

    void quit(Player player, boolean owned) {
        if (mutes != null) mutes.retire(player);
        if (owned) retireState(player.getUniqueId());
    }

    void retire(UUID player) {
        if (mutes != null) mutes.retire(player);
        retireState(player);
    }

    private void retireState(UUID player) {
        users.removeEphemeral(player);
        if (sudo != null) sudo.retire(player);
        if (punishmentCommands != null) punishmentCommands.retire(player);
        if (history != null) history.retire(player);
        if (caseMenu != null) caseMenu.retire(player);
        if (cases != null) cases.retire(player);
        if (nicknameStore != null) nicknameStore.retire(player);
        if (inventory != null) inventory.views().retire(player);
    }

    @Override public void close() {
        if (inventoryModules != null) inventoryModules.close();
        worthCleanup.run();
        if (vanish != null) vanish.close();
        if (kits != null) kits.close();
        if (punishmentCommands != null) punishmentCommands.close();
        if (mutes != null) mutes.close();
        if (cases != null) cases.close();
        if (caseMenu != null) caseMenu.close();
        if (historyArchive != null) historyArchive.close();
        if (history != null) history.close();
        if (sudo != null) sudo.close();
        if (staff != null) staff.close();
        if (nicknameStore != null) nicknameStore.close();
        if (inventory != null) inventory.views().close();
        if (stats != null) stats.close();
        if (leaderboards != null) leaderboards.close();
        if (economyCommands != null) economyCommands.balanceTopMenu().close();
        if (countdown != null) countdown.close();
        if (announcements != null) announcements.close();
        if (afk != null) afk.close();
    }
}
