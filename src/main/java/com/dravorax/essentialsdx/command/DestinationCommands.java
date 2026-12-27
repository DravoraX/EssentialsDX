package com.dravorax.essentialsdx.command;

import com.dravorax.essentialsdx.api.model.StoredLocation;
import com.dravorax.essentialsdx.api.service.HomeService;
import com.dravorax.essentialsdx.api.service.RtpService;
import com.dravorax.essentialsdx.api.service.WarpService;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.home.DefaultHomeService;
import com.dravorax.essentialsdx.home.HomeIcons;
import com.dravorax.essentialsdx.menu.HomeMenuController;
import com.dravorax.essentialsdx.menu.MenuController;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.region.RegionProviderRegistry;
import com.dravorax.essentialsdx.storage.LocationRepository;
import com.dravorax.essentialsdx.teleport.TeleportCoordinator;
import com.dravorax.essentialsdx.user.UserStateService;
import java.util.Map;
import java.util.List;
import java.util.Optional;
import org.bukkit.entity.Player;

public final class DestinationCommands {
    private final HomeService homes;
    private final DefaultHomeService homeLimits;
    private final WarpService warps;
    private final LocationRepository locations;
    private final TeleportCoordinator teleports;
    private final RtpService rtp;
    private final UserStateService users;
    private final RegionProviderRegistry regions;
    private final MenuController menus;
    private final MessageService messages;
    private final ConfigurationManager configurations;
    private final com.dravorax.essentialsdx.platform.PlatformScheduler scheduler;

    public DestinationCommands(final HomeService homes, final DefaultHomeService homeLimits,
                               final WarpService warps, final LocationRepository locations,
                               final TeleportCoordinator teleports, final RtpService rtp,
                               final UserStateService users, final RegionProviderRegistry regions,
                               final MenuController menus, final MessageService messages,
                               final ConfigurationManager configurations,
                               final com.dravorax.essentialsdx.platform.PlatformScheduler scheduler) {
        this.homes = homes;
        this.homeLimits = homeLimits;
        this.warps = warps;
        this.locations = locations;
        this.teleports = teleports;
        this.rtp = rtp;
        this.users = users;
        this.regions = regions;
        this.menus = menus;
        this.messages = messages;
        this.configurations = configurations;
        this.scheduler = scheduler;
    }

    public boolean home(final CommandContext context) {
        // One-argument destinations named "set"/"remove" still work. Subcommands
        // require arguments and their own permissions, never just /home access.
        if (context.arguments().length >= 2) {
            String action = context.lowerArgument(0);
            if (action.equals("edit")) {
                if (context.arguments().length != 2) {
                    messages.send(context.sender(), "error.invalid-arguments", Map.of("usage", "/home edit <name>"));
                } else {
                    context.player().ifPresent(player -> menus.openHomeEditor(player, context.argument(1)));
                }
                return true;
            }
            if (action.equals("icon")) {
                var args = context.arguments();
                String query = String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length));
                context.player().ifPresent(player -> menus.openHomeIconPicker(player, args[1], query));
                return true;
            }
            String command = switch (action) { case "set" -> "sethome"; case "delete", "remove" -> "delhome"; case "rename" -> "renamehome"; default -> ""; };
            if (!command.isEmpty()) {
                if (!context.sender().hasPermission("essentialsdx.command." + command)) { messages.send(context.sender(), "error.no-permission"); return true; }
                if (!configurations.file("modules/homes/config.yml").getBoolean("enabled", true)
                        || !configurations.file("modules/homes/config.yml").getBoolean("commands." + command, true)) {
                    messages.send(context.sender(), "error.module-disabled", Map.of("module", "homes")); return true;
                }
                var nested = new CommandContext(context.sender(), command,
                        java.util.Arrays.copyOfRange(context.arguments(), 1, context.arguments().length), messages);
                return switch (command) { case "sethome" -> setHome(nested); case "delhome" -> deleteHome(nested); default -> renameHome(nested); };
            }
        }
        final Optional<Player> playerOptional = context.player();
        if (playerOptional.isEmpty()) {
            return true;
        }
        final Player player = playerOptional.get();
        final Map<String, StoredLocation> available = homes.list(player.getUniqueId());
        if (context.arguments().length == 0) {
            if (configurations.file("modules/homes/config.yml")
                    .getBoolean("open-menu-when-no-name", true)) {
                menus.openHomes(player, available);
            } else if (available.isEmpty()) {
                messages.send(player, "homes.empty");
            } else if (available.size() == 1) {
                teleports.request(player, available.values().iterator().next(), "home");
            } else {
                messages.send(player, "homes.list", Map.of("homes", String.join(", ", available.keySet())));
            }
            return true;
        }
        final String name = context.argument(0);
        homes.find(player.getUniqueId(), name).ifPresentOrElse(
                destination -> teleports.request(player, destination, "home"),
                () -> messages.send(player, "homes.missing", Map.of("home", name)));
        return true;
    }

    public boolean setHome(final CommandContext context) {
        if (context.arguments().length > 1) {
            messages.send(context.sender(), "error.invalid-arguments", Map.of("usage", "/home set <name>")); return true;
        }
        final Optional<Player> playerOptional = context.player();
        if (playerOptional.isEmpty()) {
            return true;
        }
        final Player player = playerOptional.get();
        final String name = context.arguments().length == 0 ? "home" : context.argument(0);
        final int limit = homeLimits.limit(player);
        homeLimits.setDurably(player, name).whenComplete((result, failure) -> scheduler.runEntity(player, () -> {
            if (failure != null) { messages.send(player, "homes.save-failed"); return; }
            switch (result) {
                case CREATED, UPDATED -> {
                    messages.send(player, "homes.set", Map.of("home", name));
                    messages.sound(player, "success", 0.55f, 1.35f);
                }
                case INVALID_NAME -> messages.send(player, "homes.invalid-name");
                case LIMIT_REACHED -> messages.send(player, "homes.limit", Map.of("limit", limit));
                case DISABLED_WORLD -> messages.send(player, "general.feature-unavailable", Map.of("feature", "Homes in this world"));
            }
        }, () -> { }));
        return true;
    }

    public boolean deleteHome(final CommandContext context) {
        final Optional<Player> playerOptional = context.player();
        if (playerOptional.isEmpty()) {
            return true;
        }
        if (context.arguments().length != 1) {
            messages.send(context.sender(), "error.invalid-arguments", Map.of("usage", "/delhome <name>"));
            return true;
        }
        final String name = context.argument(0);
        final Player player = playerOptional.get();
        final StoredLocation expected = homes.find(player.getUniqueId(), name).orElse(null);
        if (expected == null) { messages.send(player, "homes.missing", Map.of("home", name)); return true; }
        locations.removeHomeDurably(player.getUniqueId(), name, expected).whenComplete((result, failure) ->
                scheduler.runEntity(player, () -> {
                    if (failure != null) messages.send(player, "homes.save-failed");
                    else messages.send(player, result == LocationRepository.HomeChange.REMOVED ? "homes.deleted" : "homes.changed", Map.of("home", name));
                }, () -> { }));
        return true;
    }

    public boolean listHomes(final CommandContext context) {
        final Optional<Player> playerOptional = context.player();
        if (playerOptional.isEmpty()) {
            return true;
        }
        final Map<String, StoredLocation> available = homes.list(playerOptional.get().getUniqueId());
        if (configurations.file("modules/homes/config.yml").getBoolean("open-menu-when-no-name", true)) {
            menus.openHomes(playerOptional.get(), available);
        } else if (available.isEmpty()) {
            messages.send(context.sender(), "homes.empty");
        } else {
            messages.send(context.sender(), "homes.list", Map.of("homes", String.join(", ", available.keySet())));
        }
        return true;
    }

    public boolean renameHome(final CommandContext context) {
        if (context.arguments().length != 2) {
            messages.send(context.sender(), "error.invalid-arguments", Map.of("usage", "/home rename <old-name> <new-name>")); return true;
        }
        context.player().ifPresent(player -> menus.renameHomeReview(player, context.argument(0), context.argument(1)));
        return true;
    }

    public List<String> homeSuggestions(final CommandContext context) {
        if (!(context.sender() instanceof Player player)) return List.of();
        var results = new java.util.ArrayList<String>();
        if (context.arguments().length <= 1) {
            if (player.hasPermission("essentialsdx.command.sethome")) results.add("set");
            if (player.hasPermission("essentialsdx.command.delhome")) results.addAll(List.of("delete", "remove"));
            if (player.hasPermission("essentialsdx.command.renamehome")) results.add("rename");
            results.add("edit");
            if (HomeIcons.canChange(configurations.file(HomeMenuController.FILE), player)) results.add("icon");
            results.addAll(homes.list(player.getUniqueId()).keySet());
        } else if (context.arguments().length == 2) {
            String permission = switch (context.lowerArgument(0)) { case "delete", "remove" -> "delhome"; case "rename" -> "renamehome"; default -> ""; };
            boolean editor = context.lowerArgument(0).equals("edit") || context.lowerArgument(0).equals("icon")
                    && HomeIcons.canChange(configurations.file(HomeMenuController.FILE), player);
            if (editor || !permission.isEmpty() && player.hasPermission("essentialsdx.command." + permission)) {
                results.addAll(homes.list(player.getUniqueId()).keySet());
            }
        }
        return results;
    }

    public boolean warp(final CommandContext context) {
        final Optional<Player> playerOptional = context.player();
        if (playerOptional.isEmpty()) {
            return true;
        }
        final Map<String, StoredLocation> available = warps.list();
        if (context.arguments().length == 0) {
            if (configurations.file("modules/warps/config.yml")
                    .getBoolean("open-menu-when-no-name", true)) {
                menus.openWarps(playerOptional.get(), available);
            } else {
                var menu = configurations.file(com.dravorax.essentialsdx.warp.WarpMenuOptions.FILE);
                var permitted=available.entrySet().stream().filter(entry->warpDiscoverable(context.sender(),entry.getKey(),menu)).toList();
                if(permitted.isEmpty())messages.send(context.sender(),"warps.empty");
                else if(permitted.size()==1)warpTo(playerOptional.get(),permitted.getFirst().getKey(),permitted.getFirst().getValue());
                else messages.send(context.sender(),"warps.list",Map.of("warps",String.join(", ",permitted.stream().map(Map.Entry::getKey).toList())));
            }
            return true;
        }
        final String name = context.argument(0);
        if(!warpAllowed(context.sender(),name)){messages.send(context.sender(),"error.no-permission");return true;}
        warps.find(name).ifPresentOrElse(
                destination -> warpTo(playerOptional.get(),name,destination),
                () -> messages.send(context.sender(), "warps.missing", Map.of("warp", name)));
        return true;
    }
    private boolean warpAllowed(org.bukkit.command.CommandSender sender,String name) {
        return com.dravorax.essentialsdx.warp.WarpMenuOptions.allowed(sender,name,configurations.file(com.dravorax.essentialsdx.warp.WarpMenuOptions.FILE));
    }
    /** Called on the command sender's owner; permissions are never cached across requests. */
    public List<String> warpSuggestions(final CommandContext context) {
        if (context.arguments().length > 1) return List.of();
        final var menu = configurations.file(com.dravorax.essentialsdx.warp.WarpMenuOptions.FILE);
        return warps.list().keySet().stream()
                .filter(name -> com.dravorax.essentialsdx.warp.WarpMenuOptions.listed(name, menu)
                        && com.dravorax.essentialsdx.warp.WarpMenuOptions.allowed(context.sender(), name, menu))
                .toList();
    }
    /** The installer separately requires the staff deletion permission and module gate. */
    public List<String> deleteWarpSuggestions(final CommandContext context) {
        return context.arguments().length <= 1 ? List.copyOf(warps.list().keySet()) : List.of();
    }
    private void warpTo(Player player,String name,StoredLocation destination) {
        teleports.request(player,destination,"warp",()->player.hasPermission("essentialsdx.command.warp")&&warpAllowed(player,name)
                &&warps.find(name).filter(destination::equals).isPresent());
    }
    private boolean warpDiscoverable(org.bukkit.command.CommandSender sender, String name,
                                     org.bukkit.configuration.file.YamlConfiguration menu) {
        return com.dravorax.essentialsdx.warp.WarpMenuOptions.listed(name, menu)
                && com.dravorax.essentialsdx.warp.WarpMenuOptions.allowed(sender, name, menu);
    }

    public boolean setWarp(final CommandContext context) {
        final Optional<Player> playerOptional = context.player();
        if (playerOptional.isEmpty()) {
            return true;
        }
        if (context.arguments().length != 1) {
            messages.send(context.sender(), "error.invalid-arguments", Map.of("usage", "/setwarp <name>"));
            return true;
        }
        final Player player = playerOptional.get();
        final String name = context.argument(0);
        if (!com.dravorax.essentialsdx.util.NamePolicy.validDestinationName(name)) {
            messages.send(player, "warps.invalid-name"); return true;
        }
        locations.setWarpDurably(name, StoredLocation.from(player.getLocation(), regions.active().currentRegion(player), null))
                .whenComplete((result, failure) -> reply(context, () -> {
                    if (failure != null) { messages.send(player, "warps.save-failed"); return; }
                    if (result != LocationRepository.DestinationChange.CREATED && result != LocationRepository.DestinationChange.UPDATED) {
                        messages.send(player, "warps.changed"); return;
                    }
                    messages.send(player, "warps.set", Map.of("warp", name));
                    messages.sound(player, "success", 0.55f, 1.35f);
                }));
        return true;
    }

    public boolean deleteWarp(final CommandContext context) {
        if (context.arguments().length != 1) {
            messages.send(context.sender(), "error.invalid-arguments", Map.of("usage", "/delwarp <name>"));
            return true;
        }
        final String name = context.argument(0);
        final StoredLocation expected = warps.find(name).orElse(null);
        if (expected == null) { messages.send(context.sender(), "warps.missing", Map.of("warp", name)); return true; }
        locations.removeWarpDurably(name, expected).whenComplete((result, failure) -> reply(context, () -> {
            if (failure != null) messages.send(context.sender(), "warps.save-failed");
            else messages.send(context.sender(), result == LocationRepository.DestinationChange.REMOVED
                    ? "warps.deleted" : "warps.changed", Map.of("warp", name));
        }));
        return true;
    }

    public boolean listWarps(final CommandContext context) {
        final Optional<Player> playerOptional = context.player();
        if (playerOptional.isEmpty()) {
            if (warps.list().isEmpty()) {
                messages.send(context.sender(), "warps.empty");
            } else {
                messages.send(context.sender(), "warps.list", Map.of("warps", String.join(", ", warps.list().keySet())));
            }
            return true;
        }
        if (configurations.file("modules/warps/config.yml").getBoolean("open-menu-when-no-name", true)) {
            menus.openWarps(playerOptional.get(), warps.list());
        } else {
            var menu = configurations.file(com.dravorax.essentialsdx.warp.WarpMenuOptions.FILE);
            var permitted=warps.list().keySet().stream().filter(name->warpDiscoverable(context.sender(),name,menu)).toList();
            messages.send(context.sender(),permitted.isEmpty()?"warps.empty":"warps.list", Map.of("warps", String.join(", ",permitted)));
        }
        return true;
    }

    public boolean spawn(final CommandContext context) {
        final Optional<Player> playerOptional = context.player();
        if (playerOptional.isEmpty()) {
            return true;
        }
        locations.spawn().ifPresentOrElse(
                destination -> teleports.request(playerOptional.get(), destination, "spawn"),
                () -> messages.send(context.sender(), "spawn.missing"));
        return true;
    }

    public boolean setSpawn(final CommandContext context) {
        final Optional<Player> playerOptional = context.player();
        if (playerOptional.isEmpty()) {
            return true;
        }
        saveSpawn(context, playerOptional.get(), false);
        return true;
    }

    public boolean firstSpawn(final CommandContext context) {
        final Optional<Player> playerOptional = context.player();
        if (playerOptional.isEmpty()) {
            return true;
        }
        locations.firstSpawn().or(() -> configurations.file("modules/spawn/config.yml")
                        .getBoolean("first-join.fallback-to-regular-spawn", true) ? locations.spawn() : Optional.empty())
                .ifPresentOrElse(
                        destination -> teleports.request(playerOptional.get(), destination, "first-spawn"),
                        () -> messages.send(context.sender(), "spawn.first-missing"));
        return true;
    }

    public boolean setFirstSpawn(final CommandContext context) {
        final Optional<Player> playerOptional = context.player();
        if (playerOptional.isEmpty()) {
            return true;
        }
        saveSpawn(context, playerOptional.get(), true);
        return true;
    }

    private void saveSpawn(CommandContext context, Player player, boolean firstJoin) {
        locations.setSpawnDurably(StoredLocation.from(player.getLocation(), regions.active().currentRegion(player), null), firstJoin)
                .whenComplete((result, failure) -> reply(context, () -> {
                    if (failure != null) { messages.send(player, "spawn.save-failed"); return; }
                    messages.send(player, firstJoin ? "spawn.first-set" : "spawn.set");
                    messages.sound(player, "success", 0.55f, 1.35f);
                }));
    }

    private void reply(CommandContext context, Runnable action) {
        if (context.sender() instanceof Player player) scheduler.runEntity(player, action, () -> { });
        else scheduler.runGlobal(action);
    }

    public boolean back(final CommandContext context) {
        final Optional<Player> playerOptional = context.player();
        if (playerOptional.isEmpty()) {
            return true;
        }
        users.previousLocation(playerOptional.get().getUniqueId()).ifPresentOrElse(
                destination -> teleports.request(playerOptional.get(), destination, "back"),
                () -> messages.send(context.sender(), "teleport.no-back"));
        return true;
    }

    public boolean rtp(final CommandContext context) {
        context.player().ifPresent(player -> {
            final boolean selection = configurations.file("modules/rtp/config.yml")
                    .getBoolean("world-selection-menu", true);
            if (context.arguments().length == 0 && selection) {
                menus.openRtp(player, destination -> rtp.randomTeleport(player, destination));
                return;
            }
            // Keep old command links working; confirmation is no longer a separate step.
            if (context.arguments().length > 2 || (context.arguments().length == 2
                    && !context.argument(1).equalsIgnoreCase("confirm"))) {
                messages.send(player, "error.invalid-arguments", Map.of("usage", "/rtp [destination]"));
                return;
            }
            // World cards and named commands enter the same bounded search.
            final String requested = context.arguments().length == 0
                    ? configurations.file("modules/rtp/config.yml").getString("default-destination", "CURRENT")
                    : context.argument(0);
            if (requested == null || requested.isBlank()) rtp.randomTeleport(player);
            else rtp.randomTeleport(player, requested);
        });
        return true;
    }

    public List<String> rtpSuggestions(final CommandContext context) {
        if (context.arguments().length > 1) return List.of();
        return configurations.file("modules/rtp/worlds.yml")
                .getConfigurationSection("destinations") == null ? List.of() : configurations
                .file("modules/rtp/worlds.yml").getConfigurationSection("destinations")
                .getKeys(false).stream().sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }

    public boolean cancelTeleport(final CommandContext context) {
        final Optional<Player> player = context.player();
        if (player.isPresent()) {
            if (teleports.cancel(player.get())) {
                messages.send(context.sender(), "general.cancelled");
            } else {
                messages.send(context.sender(), "tpa.none");
            }
        }
        return true;
    }
}
