package com.dravorax.essentialsdx.command;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.Map;
import java.util.function.Function;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;

/** Shared portable inventory commands. Regional viewers and targets must hold live leases. */
public final class PlayerInventoryCommands {
    private final PlatformScheduler scheduler;
    private final MessageService messages;
    private final PrivilegedInventoryViews views;

    public PlayerInventoryCommands(ConfigurationManager configs, PlatformScheduler scheduler, MessageService messages) {
        this(scheduler, messages, new PrivilegedInventoryViews(configs, scheduler, messages));
    }

    public PlayerInventoryCommands(ConfigurationManager configs, PlatformScheduler scheduler, MessageService messages,
                                   Function<Player, ?> playerAuthority) {
        this(scheduler, messages, new PrivilegedInventoryViews(configs, scheduler, messages, playerAuthority));
    }

    private PlayerInventoryCommands(PlatformScheduler scheduler, MessageService messages, PrivilegedInventoryViews views) {
        this.scheduler = scheduler;
        this.messages = messages;
        this.views = views;
    }

    public PrivilegedInventoryViews views() { return views; }

    public boolean enderChest(final CommandContext context) {
        Player viewer = context.player().orElse(null);
        if (viewer == null) return true;
        if (context.arguments().length == 0) {
            views.open(viewer, viewer, viewer::getEnderChest, "enderchest");
        } else if (!viewer.hasPermission("essentialsdx.command.enderchest.others")) {
            messages.send(viewer, "error.no-permission");
        } else {
            openTarget(viewer, context.argument(0), Player::getEnderChest, "enderchest");
        }
        return true;
    }

    public boolean inventorySee(final CommandContext context) {
        Player viewer = context.player().orElse(null);
        if (viewer == null) return true;
        if (context.arguments().length != 1) {
            messages.send(viewer, "error.invalid-arguments", Map.of("usage", "/invsee <player>"));
        } else {
            openTarget(viewer, context.argument(0), Player::getInventory, "invsee");
        }
        return true;
    }

    private void openTarget(Player viewer, String name, Function<Player, Inventory> source, String command) {
        Player target = Bukkit.getPlayerExact(name);
        if (target == null) {
            messages.send(viewer, "error.player-not-found", Map.of("player", name));
        } else if (scheduler.isFolia() && viewer != target) {
            messages.send(viewer, "error.folia-cross-entity");
        } else {
            views.open(viewer, target, () -> source.apply(target), command);
        }
    }
}
