import java.sql.Connection;
import java.sql.Driver;
import java.util.Properties;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.plugin.java.JavaPlugin;

/** DISPOSABLE TEST ADDON ONLY. Never include this class or its JAR in a public release. */
public final class NativeSaleCheckpointGate extends JavaPlugin implements Listener {
    private boolean armed;
    private Connection gate;
    private final ScheduledExecutorService timeout = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon(true).name("edx-disposable-sale-gate").factory());
    @Override public void onEnable() {
        int port = getServer().getPort();
        String root = getServer().getWorldContainer().getAbsolutePath().replace('\\', '/');
        if ((port != 25579 && port != 25580) || !getServer().getIp().equals("127.0.0.1")
                || !root.contains("edx-native-20260915/" + (port == 25579 ? "paper" : "folia")))
            throw new IllegalStateException("This fault-injection addon is restricted to disposable loopback fixtures");
        getServer().getPluginManager().registerEvents(this, this);
    }
    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player) || !player.isOp() || !player.getName().equals("DXRegion2")
                || args.length != 1 || !args[0].equals("arm")) return true;
        if (armed || gate != null) throw new IllegalStateException("Gate already armed");
        armed = true; sender.sendMessage("Disposable sale checkpoint gate armed."); return true;
    }
    @EventHandler public void onClose(InventoryCloseEvent event) throws Exception {
        if (!armed || !event.getPlayer().getName().equals("DXRegion2")) return;
        var essentials = getServer().getPluginManager().getPlugin("EssentialsDX");
        var holder = event.getInventory().getHolder();
        if (holder == null || holder.getClass().getClassLoader() != essentials.getClass().getClassLoader()) return;
        armed = false;
        String name = getServer().getPort() == 25580 ? "economy.sqlite" : "economy.yml.sqlite";
        String file = essentials.getDataFolder().toPath().resolve("data").resolve(name).toAbsolutePath().toString();
        Driver driver = (Driver) Class.forName("org.sqlite.JDBC", true, essentials.getClass().getClassLoader()).getConstructor().newInstance();
        gate = driver.connect("jdbc:sqlite:" + file, new Properties());
        try (var sql = gate.createStatement()) { sql.execute("PRAGMA busy_timeout=5000"); sql.execute("BEGIN IMMEDIATE"); }
        getLogger().warning("DISPOSABLE SQL writer gate held; native inventory checkpoint proceeds. Force-stop only this fixture.");
        timeout.schedule(this::release, 20, TimeUnit.SECONDS);
    }
    private synchronized void release() {
        if (gate == null) return;
        try { gate.close(); } catch (Exception ignored) { } finally { gate = null; }
    }
    @Override public void onDisable() { timeout.shutdownNow(); release(); }
}
