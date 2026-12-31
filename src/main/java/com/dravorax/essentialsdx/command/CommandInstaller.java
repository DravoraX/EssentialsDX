package com.dravorax.essentialsdx.command;

import com.dravorax.essentialsdx.api.service.HomeService;
import com.dravorax.essentialsdx.api.service.WarpService;
import com.dravorax.essentialsdx.menu.StatsMenuController;
import com.dravorax.essentialsdx.module.ModuleManager.Module;
import java.util.List;
import java.util.Map;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

public final class CommandInstaller {
    private CommandInstaller() { }

    public static void installInventoryModules(CommandRegistry registry,
            com.dravorax.essentialsdx.inventory.TradeModule trade,
            com.dravorax.essentialsdx.inventory.InventoryRestoreModule restore) {
        registry.register("trade", "essentialsdx.command.trade", Module.TRADE, trade::command, trade::suggestions);
        registry.register("invrestore", "essentialsdx.command.invrestore", Module.INVENTORY_RESTORE,
                restore::inventory, restore::suggestions);
        registry.register("ecrestore", "essentialsdx.command.ecrestore", Module.INVENTORY_RESTORE,
                restore::enderChest, restore::suggestions);
    }

    public static void installSettings(CommandRegistry registry, com.dravorax.essentialsdx.menu.SettingsMenuController menu) {
        registry.register("settings", com.dravorax.essentialsdx.menu.SettingsMenuController.PERMISSION, Module.SETTINGS, menu::command);
    }

    public static void installLeaderboards(final CommandRegistry registry,
                                           final com.dravorax.essentialsdx.menu.LeaderboardMenuController leaderboards) {
        registry.register("leaderboards", com.dravorax.essentialsdx.menu.LeaderboardMenuController.PERMISSION,
                Module.LEADERBOARDS, leaderboards::command, leaderboards::suggestions);
    }

    public static void installStats(final CommandRegistry registry, final StatsMenuController stats) {
        registry.register("stats", StatsMenuController.PERMISSION, Module.STATS, stats::command, stats::suggestions);
    }
    public static void installTime(final CommandRegistry registry, final TimeCommands time) {
        registry.register("day", "essentialsdx.command.day", Module.TIME, time::day);
        registry.register("night", "essentialsdx.command.night", Module.TIME, time::night);
        registry.register("afternoon", "essentialsdx.command.afternoon", Module.TIME, time::afternoon);
    }

    /** Kept beside the main installer so acceptance inspects the exact production registrations. */
    public static void installSupplemental(final CommandRegistry registry,
            final com.dravorax.essentialsdx.access.AccessController access,
            final CaseCommands cases, final CountdownService countdown,
            final com.dravorax.essentialsdx.announcement.AnnouncementManager announcements) {
        registry.register("maintenance", "essentialsdx.command.maintenance", Module.MAINTENANCE, access::maintenance, access::maintenanceSuggestions);
        registry.register("banip", "essentialsdx.command.banip", Module.IP_BANS, access::banIp);
        registry.register("unbanip", "essentialsdx.command.unbanip", Module.IP_BANS, access::unbanIp);
        registry.register("report", "essentialsdx.command.report", Module.MODERATION, cases::report);
        registry.register("cases", "essentialsdx.command.cases", Module.MODERATION, cases::cases, cases::suggestions);
        installBroadcasts(registry, countdown, announcements);
    }

    public static void installBroadcasts(final CommandRegistry registry, final CountdownService countdown,
            final com.dravorax.essentialsdx.announcement.AnnouncementManager announcements) {
        registry.register("countdown", "essentialsdx.command.countdown", Module.COUNTDOWN, countdown::command);
        registry.register("announcement", "essentialsdx.command.announcement", Module.ANNOUNCEMENTS, announcements::command);
    }

    public static void installAfk(final CommandRegistry registry, final com.dravorax.essentialsdx.afk.AfkManager afk) {
        registry.register("afk", "essentialsdx.command.afk", Module.AFK, afk::command);
    }

    public static void installKits(final CommandRegistry registry, final com.dravorax.essentialsdx.menu.KitMenuController kits) {
        registry.register("kit", "essentialsdx.command.kit", Module.KITS, kits::command, kits::suggestions);
        registry.register("kits", "essentialsdx.command.kit", Module.KITS, kits::command, kits::suggestions);
    }

    public static void installWorkstations(final CommandRegistry registry, final WorkstationCommands workstations) {
        for (final WorkstationCommands.Station station : WorkstationCommands.Station.values()) {
            registry.register(station.command(), station.permission(), Module.WORKSTATIONS,
                    context -> workstations.open(context, station));
        }
    }

    public static void install(final CommandRegistry registry, final AdminCommands admin,
                               final DestinationCommands destinations, final TpaCommands tpa,
                               final MessagingCommands messaging, final UtilityCommands utility,
                               final SpeedCommands speeds,
                               final ItemCommands items, final EconomyCommands economy,
                               final WorkstationCommands workstations,
                               final com.dravorax.essentialsdx.menu.KitMenuController kits,
                               final ModerationCommands moderation,
                               final PlayerCommands playerCommands, final NicknameCommands nicknames,
                               final StaffCommands staff, final com.dravorax.essentialsdx.afk.AfkManager afk,
                               final HubCommands hub,
                               final NetworkCommands network,
                               final HomeService homes, final WarpService warps) {
        registry.register("essentialsdx", "essentialsdx.command.essentialsdx", null,
                admin::execute, admin::suggestions);
        installKits(registry, kits);
        installWorkstations(registry, workstations);

        registry.register("home", "essentialsdx.command.home", Module.HOMES, destinations::home,
                destinations::homeSuggestions);
        registry.register("renamehome", "essentialsdx.command.renamehome", Module.HOMES, destinations::renameHome,
                context -> context.sender() instanceof Player player && context.arguments().length <= 1
                        ? List.copyOf(homes.list(player.getUniqueId()).keySet()) : List.of());
        registry.register("sethome", "essentialsdx.command.sethome", Module.HOMES, destinations::setHome);
        registry.register("delhome", "essentialsdx.command.delhome", Module.HOMES, destinations::deleteHome,
                context -> context.sender() instanceof Player player
                        ? List.copyOf(homes.list(player.getUniqueId()).keySet()) : List.of());
        registry.register("homes", "essentialsdx.command.home", Module.HOMES, destinations::listHomes);

        registry.register("warp", "essentialsdx.command.warp", Module.WARPS, destinations::warp,
                destinations::warpSuggestions);
        registry.register("setwarp", "essentialsdx.command.setwarp", Module.WARPS, destinations::setWarp);
        registry.register("delwarp", "essentialsdx.command.delwarp", Module.WARPS, destinations::deleteWarp,
                destinations::deleteWarpSuggestions);
        registry.register("warps", "essentialsdx.command.warp", Module.WARPS, destinations::listWarps);

        registry.register("spawn", "essentialsdx.command.spawn", Module.SPAWN, destinations::spawn);
        registry.register("setspawn", "essentialsdx.command.setspawn", Module.SPAWN, destinations::setSpawn);
        registry.register("firstspawn", "essentialsdx.command.firstspawn", Module.SPAWN, destinations::firstSpawn);
        registry.register("setfirstspawn", "essentialsdx.command.setfirstspawn", Module.SPAWN,
                destinations::setFirstSpawn);
        registry.register("back", "essentialsdx.command.back", Module.TELEPORT, destinations::back);
        registry.register("rtp", "essentialsdx.command.rtp", Module.RTP, destinations::rtp,
                destinations::rtpSuggestions);

        registry.register("tpa", "essentialsdx.command.tpa", Module.TELEPORT, tpa::requestTo,
                CommandInstaller::onlinePlayers);
        registry.register("tpahere", "essentialsdx.command.tpa", Module.TELEPORT, tpa::requestHere,
                CommandInstaller::onlinePlayers);
        registry.register("tpaccept", "essentialsdx.command.tpa", Module.TELEPORT, tpa::accept,
                CommandInstaller::onlinePlayers);
        registry.register("tpdeny", "essentialsdx.command.tpa", Module.TELEPORT, tpa::deny,
                CommandInstaller::onlinePlayers);
        registry.register("tpcancel", "essentialsdx.command.tpa", Module.TELEPORT, tpa::cancel);
        registry.register("tpaauto", "essentialsdx.command.tpaauto", Module.TELEPORT, tpa::automatic);

        registry.register("msg", "essentialsdx.command.msg", Module.MESSAGING, messaging::message,
                CommandInstaller::onlinePlayersFirstArgument);
        registry.register("reply", "essentialsdx.command.msg", Module.MESSAGING, messaging::reply);
        registry.register("ignore", "essentialsdx.command.ignore", Module.MESSAGING, messaging::ignore,
                CommandInstaller::onlinePlayers);

        installBalances(registry, economy);
        registry.register("sell", "essentialsdx.command.sell", Module.ECONOMY, economy::sell);
        registry.register("sellall", "essentialsdx.command.sellall", Module.ECONOMY, economy::sellAll);

        registry.register("punish", "essentialsdx.command.punish", Module.MODERATION, moderation::punish,
                CommandInstaller::onlinePlayers);
        registry.register("kick", "essentialsdx.command.kick", Module.MODERATION, moderation::kick,
                CommandInstaller::onlinePlayersFirstArgument);
        registry.register("ban", "essentialsdx.command.ban", Module.MODERATION, moderation::ban,
                CommandInstaller::onlinePlayersFirstArgument);
        registry.register("tempban", "essentialsdx.command.tempban", Module.MODERATION, moderation::tempBan,
                CommandInstaller::onlinePlayersFirstArgument);
        registry.register("unban", "essentialsdx.command.unban", Module.MODERATION, moderation::unban);
        registry.register("mute", "essentialsdx.command.mute", Module.MODERATION, moderation::mute,
                CommandInstaller::onlinePlayersFirstArgument);
        registry.register("tempmute", "essentialsdx.command.tempmute", Module.MODERATION, moderation::tempMute,
                CommandInstaller::onlinePlayersFirstArgument);
        registry.register("unmute", "essentialsdx.command.unmute", Module.MODERATION, moderation::unmute);
        registry.register("warn", "essentialsdx.command.warn", Module.MODERATION, moderation::warn,
                CommandInstaller::onlinePlayersFirstArgument);
        registry.register("warnings", "essentialsdx.command.warnings", Module.MODERATION, moderation::warnings,
                CommandInstaller::onlinePlayers);
        registry.register("clearhistory", "essentialsdx.command.clearhistory", Module.MODERATION, moderation::clearHistory);
        registry.register("history", "essentialsdx.command.history", Module.MODERATION, moderation::history,
                CommandInstaller::onlinePlayers);
        registry.register("freeze", "essentialsdx.command.freeze", Module.MODERATION, moderation::freeze,
                CommandInstaller::onlinePlayersFirstArgument);
        registry.register("unfreeze", "essentialsdx.command.freeze", Module.MODERATION, moderation::unfreeze,
                CommandInstaller::onlinePlayers);
        registry.register("jail", "essentialsdx.command.jail", Module.MODERATION, moderation::jail,
                CommandInstaller::onlinePlayersFirstArgument);
        registry.register("unjail", "essentialsdx.command.jail", Module.MODERATION, moderation::unjail,
                CommandInstaller::onlinePlayers);

        registry.register("socialspy", "essentialsdx.command.socialspy", Module.STAFF, staff::socialSpy);
        registry.register("commandspy", "essentialsdx.command.commandspy", Module.STAFF, staff::commandSpy);
        registry.register("staffchat", "essentialsdx.command.staffchat", Module.STAFF, staff::staffChat,
                context -> context.arguments().length <= 1 ? List.of("on", "off") : List.of());
        registry.register("sudo", "essentialsdx.command.sudo", Module.STAFF, staff::sudo,
                CommandInstaller::onlinePlayersFirstArgument);
        registry.register("spectate", "essentialsdx.command.spectate", Module.STAFF, staff::spectate,
                CommandInstaller::onlinePlayers);
        registry.register("inspect", "essentialsdx.command.inspect", Module.STAFF, staff::inspect,
                CommandInstaller::onlinePlayers);

        registry.register("seen", "essentialsdx.command.seen", Module.PLAYER, playerCommands::seen,
                CommandInstaller::onlinePlayers);
        registry.register("lastseen", "essentialsdx.command.lastseen", Module.PLAYER, playerCommands::lastSeen,
                CommandInstaller::onlinePlayers);
        registry.register("firstjoin", "essentialsdx.command.firstjoin", Module.PLAYER, playerCommands::firstJoin,
                CommandInstaller::onlinePlayers);
        registry.register("playtime", "essentialsdx.command.playtime", Module.PLAYER, playerCommands::playtime,
                CommandInstaller::onlinePlayers);
        registry.register("list", "essentialsdx.command.list", Module.PLAYER, playerCommands::list);
        registry.register("help", com.dravorax.essentialsdx.menu.HelpMenuController.PLAYER_PERMISSION, Module.PLAYER,
                playerCommands::help, playerCommands::helpSuggestions);
        registry.register("admin", com.dravorax.essentialsdx.menu.HelpMenuController.ADMIN_PERMISSION, null,
                playerCommands::adminHelp, playerCommands::adminHelpSuggestions);
        registry.register("motd", "essentialsdx.command.motd", Module.PLAYER, playerCommands::motd);
        registry.register("rules", "essentialsdx.command.rules", Module.PLAYER, utility::rules);

        installNicknames(registry, nicknames);
        installAfk(registry, afk);
        registry.register("hub", "essentialsdx.command.hub", Module.HUB, hub::hub);
        registry.register("server", "essentialsdx.command.server", Module.NETWORK,
                network::server, network::suggestions);

        installItems(registry, items);

        installNativeUtilities(registry, utility);
        installSpeeds(registry, speeds);
        registry.register("enderchest", "essentialsdx.command.enderchest", Module.UTILITY, utility::enderChest);
        registry.register("invsee", "essentialsdx.command.invsee", Module.UTILITY, utility::inventorySee,
                CommandInstaller::onlinePlayers);
        registry.register("top", "essentialsdx.command.top", Module.UTILITY, utility::top);
        registry.register("jump", "essentialsdx.command.jump", Module.UTILITY, utility::jump);
        registry.register("restart", "essentialsdx.command.restart", Module.UTILITY, utility::restart,
                context -> List.of("confirm", "cancel"));
        registry.register("vanish", "essentialsdx.command.vanish", Module.VANISH, utility::vanish);
    }

    public static void installNicknames(CommandRegistry registry, NicknameCommands nicknames) {
        registry.register("nick", "essentialsdx.command.nick", Module.NICKNAMES, nicknames::nick,
                CommandInstaller::onlinePlayersFirstArgument);
        registry.register("realname", "essentialsdx.command.realname", Module.NICKNAMES, nicknames::realName);
        registry.register("namecolor", "essentialsdx.command.namecolor", Module.NICKNAMES, nicknames::nameColor,
                context -> List.of("red", "orange", "green", "lime", "yellow", "white", "gray", "#FB7185"));
        registry.register("glow", "essentialsdx.command.glow", Module.NICKNAMES, nicknames::glow,
                CommandInstaller::onlinePlayers);
    }

    public static void installNativeUtilities(CommandRegistry registry, NativePlayerUtilityCommands utility) {
        final Map<String, CommandAction> commands = Map.ofEntries(
                Map.entry("heal", utility::heal), Map.entry("feed", utility::feed),
                Map.entry("fly", utility::fly), Map.entry("god", utility::god),
                Map.entry("ping", utility::ping), Map.entry("near", utility::near),
                Map.entry("whois", utility::whoIs), Map.entry("clearinventory", utility::clearInventory),
                Map.entry("suicide", utility::suicide), Map.entry("gmc", utility::gameModeCreative),
                Map.entry("gms", utility::gameModeSurvival), Map.entry("gma", utility::gameModeAdventure),
                Map.entry("gmsp", utility::gameModeSpectator));
        commands.forEach((label, action) -> registry.register(label, "essentialsdx.command." + label,
                Module.UTILITY, action, context -> label.equals("near") || label.equals("suicide")
                        ? List.of() : onlinePlayers(context)));
    }

    public static void installSpeeds(CommandRegistry registry, SpeedCommands speeds) {
        final Map<String, CommandAction> commands = Map.of(
                "speed", speeds::speed, "walkspeed", speeds::walk, "flyspeed", speeds::fly);
        commands.forEach((label, action) -> registry.register(label, "essentialsdx.command." + label,
                Module.UTILITY, action, context -> context.arguments().length <= 1
                        ? List.of("reset", "1", "2", "3", "4", "5", "6", "7", "8", "9", "10")
                        : onlinePlayers(context)));
    }

    public static void installBalances(final CommandRegistry registry, final EconomyCommands economy) {
        registry.register("balance", "essentialsdx.command.balance", Module.ECONOMY, economy::balance,
                CommandInstaller::onlinePlayers);
        registry.register("pay", "essentialsdx.command.pay", Module.ECONOMY, economy::pay,
                CommandInstaller::onlinePlayersFirstArgument);
        registry.register("eco", "essentialsdx.command.eco", Module.ECONOMY, economy::eco,
                context -> context.arguments().length <= 1
                        ? List.of("give", "take", "set") : onlinePlayers(context));
        registry.register("baltop", "essentialsdx.command.baltop", Module.ECONOMY, economy::balanceTop);
    }

    public static void installItems(final CommandRegistry registry, final ItemCommands items) {
        registry.register("give", "essentialsdx.command.give", Module.ITEMS, items::give,
                CommandInstaller::onlinePlayersFirstArgument);
        registry.register("item", "essentialsdx.command.item", Module.ITEMS, items::item);
        registry.register("more", "essentialsdx.command.more", Module.ITEMS, items::more);
        registry.register("hat", "essentialsdx.command.hat", Module.ITEMS, items::hat);
        registry.register("repair", "essentialsdx.command.repair", Module.ITEMS, items::repair,
                context -> List.of("hand", "all"));
        registry.register("enchant", "essentialsdx.command.enchant", Module.ITEMS, items::enchant,
                context -> context.arguments().length <= 1
                        ? org.bukkit.Registry.ENCHANTMENT.stream()
                        .map(ItemCommands::enchantmentName).sorted().toList()
                        : List.of("1", "2", "3", "4", "5"));
        registry.register("unenchant", "essentialsdx.command.unenchant", Module.ITEMS, items::unenchant,
                context -> List.of("all"));
        registry.register("itemname", "essentialsdx.command.itemname", Module.ITEMS, items::itemName);
        registry.register("rename", "essentialsdx.command.itemname", Module.ITEMS, items::itemName);
        registry.register("lore", "essentialsdx.command.lore", Module.ITEMS, items::lore,
                context -> context.arguments().length <= 1
                        ? List.of("add", "set", "remove", "clear") : List.of());
        registry.register("book", "essentialsdx.command.book", Module.ITEMS, items::book,
                context -> context.arguments().length <= 1
                        ? List.of("title", "author", "sign", "unsign") : List.of());
        registry.register("skull", "essentialsdx.command.skull", Module.ITEMS, items::skull,
                CommandInstaller::onlinePlayers);
    }

    private static List<String> onlinePlayers(final CommandContext context) {
        return Bukkit.getOnlinePlayers().stream()
                .filter(player -> !(context.sender() instanceof Player sender) || sender.canSee(player))
                .map(Player::getName)
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .toList();
    }

    private static List<String> onlinePlayersFirstArgument(final CommandContext context) {
        return context.arguments().length <= 1 ? onlinePlayers(context) : List.of();
    }

}
