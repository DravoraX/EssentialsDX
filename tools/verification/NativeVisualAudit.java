import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.plugin.java.JavaPlugin;

/** Disposable, observation-only click diagnostics. NEVER DISTRIBUTE WITH THE CORE. */
public final class NativeVisualAudit extends JavaPlugin implements Listener {
    @Override public void onEnable() {
        String root = getServer().getWorldContainer().getAbsolutePath().replace('\\', '/');
        if (!getServer().getIp().equals("127.0.0.1") || !root.contains("edx-visual-20261016/")
                || getServer().getPort() < 25586 || getServer().getPort() > 25589)
            throw new IllegalStateException("Disposable visual fixtures only");
        getServer().getPluginManager().registerEvents(this, this);
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
    public void observe(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        var holder = event.getView().getTopInventory().getHolder();
        getLogger().info("VISUAL_CLICK actor=" + player.getName() + " slot=" + event.getRawSlot()
                + " type=" + event.getClick() + " cancelled=" + event.isCancelled()
                + " holder=" + (holder == null ? "null" : holder.getClass().getName()));
    }
}
