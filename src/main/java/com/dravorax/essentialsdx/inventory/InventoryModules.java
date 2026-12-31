package com.dravorax.essentialsdx.inventory;

import com.dravorax.essentialsdx.command.*;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.user.UserStateService;
import java.util.UUID;
import java.util.function.*;
import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;

public final class InventoryModules implements AutoCloseable {
    private final TradeModule trade;
    private final InventoryRestoreModule restore;
    private final PlatformScheduler scheduler;
    private final Runnable unwatch;

    public InventoryModules(JavaPlugin plugin, ConfigurationManager configs, MessageService messages,
                            PlatformScheduler scheduler, CommandRegistry commands, UserStateService users,
                            Function<UUID,Object> session, Predicate<org.bukkit.entity.Player> busy, SnapshotStore.Database db, String server) {
        this.scheduler = scheduler;
        var access = new InventoryAccess(scheduler,session,busy);
        trade = new TradeModule(configs,messages,access,users,plugin.getLogger());
        restore = new InventoryRestoreModule(configs,messages,access,new SnapshotStore(db),server,plugin.getLogger());
        CommandInstaller.installInventoryModules(commands,trade,restore);
        var manager = plugin.getServer().getPluginManager();
        manager.registerEvents(new Chest.Events(),plugin);
        manager.registerEvents(trade,plugin);
        manager.registerEvents(restore,plugin);
        unwatch = configs.onReload(() -> scheduler.runGlobal(() -> Bukkit.getOnlinePlayers().forEach(p ->
                scheduler.runEntity(p, () -> {
                    if (p.getOpenInventory().getTopInventory().getHolder() instanceof Chest) p.closeInventory();
                }, () -> {}))));
    }

    @Override public void close() {
        unwatch.run();
        trade.close();
        if (!scheduler.isFolia()) Bukkit.getOnlinePlayers().forEach(p -> {
            if (p.getOpenInventory().getTopInventory().getHolder() instanceof Chest) p.closeInventory();
        });
        restore.close();
    }
}
