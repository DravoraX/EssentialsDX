package com.dravorax.essentialsdx.command;

import com.dravorax.essentialsdx.api.model.StoredLocation;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.region.RegionProviderRegistry;
import com.dravorax.essentialsdx.teleport.TeleportCoordinator;
import com.dravorax.essentialsdx.user.UserStateService;
import java.util.Optional;
import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

public final class UtilityCommands extends NativePlayerUtilityCommands {
    private final JavaPlugin plugin;
    private final TeleportCoordinator teleports;
    private final RegionProviderRegistry regions;
    private final RestartService restarts;
    private final PlayerInventoryCommands inventory;

    public PrivilegedInventoryViews inventoryViews() { return inventory.views(); }

    public UtilityCommands(final JavaPlugin plugin, final ConfigurationManager configurations,
                           final PlatformScheduler scheduler, final UserStateService users,
                           final MessageService messages, final TeleportCoordinator teleports,
                           final RegionProviderRegistry regions, final RestartService restarts) {
        super(configurations, scheduler, users, messages);
        this.plugin = plugin;
        this.teleports = teleports;
        this.regions = regions;
        this.restarts = restarts;
        this.inventory = new PlayerInventoryCommands(configurations, scheduler, messages);
    }

    public boolean enderChest(final CommandContext context) {
        return inventory.enderChest(context);
    }

    public boolean inventorySee(final CommandContext context) {
        return inventory.inventorySee(context);
    }

    public boolean vanish(final CommandContext context) {
        final Optional<Player> player = context.player();
        if (player.isEmpty()) {
            return true;
        }
        final boolean enabled = users.toggleVanish(player.get().getUniqueId());
        for (final Player viewer : Bukkit.getOnlinePlayers()) {
            if (viewer.getUniqueId().equals(player.get().getUniqueId())) {
                continue;
            }
            scheduler.runEntity(viewer, () -> {
                com.dravorax.essentialsdx.user.VanishVisibility.refresh(plugin, viewer, player.get(), users, configurations);
            }, () -> { });
        }
        toggleResponse(context.sender(), "Vanish", player.get(), enabled);
        return true;
    }

    public boolean rules(final CommandContext context) {
        return PlayerInformationCommands.rules(context, configurations, messages);
    }

    public boolean top(final CommandContext context) {
        final Optional<Player> player = context.player();
        if (player.isEmpty()) {
            return true;
        }
        final Location origin = player.get().getLocation();
        final int y = origin.getWorld().getHighestBlockYAt(origin.getBlockX(), origin.getBlockZ()) + 1;
        final Location destination = new Location(origin.getWorld(), origin.getBlockX() + 0.5, y,
                origin.getBlockZ() + 0.5, origin.getYaw(), origin.getPitch());
        teleports.request(player.get(), StoredLocation.from(
                destination, regions.active().currentRegion(player.get()), null), "top");
        return true;
    }

    public boolean jump(final CommandContext context) {
        final Optional<Player> player = context.player();
        if (player.isEmpty()) {
            return true;
        }
        final int distance = Math.max(1, Math.min(128,
                configurations.file("modules/utility/config.yml").getInt("jump-distance", 12)));
        final org.bukkit.block.Block target = player.get().getTargetBlockExact(distance, FluidCollisionMode.NEVER);
        if (target == null) {
            messages.send(context.sender(), "utility.jump-no-target");
            return true;
        }
        final Location destination = target.getLocation().add(0.5, 1.0, 0.5);
        destination.setYaw(player.get().getLocation().getYaw());
        destination.setPitch(player.get().getLocation().getPitch());
        teleports.request(player.get(), StoredLocation.from(
                destination, regions.active().currentRegion(player.get()), null), "jump");
        return true;
    }

    public boolean restart(final CommandContext context) {
        return restarts.command(context);
    }
}
