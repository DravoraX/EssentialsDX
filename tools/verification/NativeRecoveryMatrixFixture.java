import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.Driver;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

/** DISPOSABLE LOOPBACK TEST ADDON. Never package with or install beside a public release. */
public final class NativeRecoveryMatrixFixture extends JavaPlugin implements Listener {
    private final Properties fixture = new Properties();
    private static final Map<Integer, String> PLATFORMS = Map.of(
            25579, "paper", 25580, "folia", 25583, "spigot", 25584, "purpur");
    private static final NamespacedKey RECEIPT = new NamespacedKey("essentialsdx", "sale_inventory_checkpoint_v1");
    private static final NamespacedKey INITIALIZED = new NamespacedKey("nativerecoverymatrixfixture", "initialized");

    @Override public void onEnable() {
        String platform = PLATFORMS.get(getServer().getPort());
        String container = getServer().getWorldContainer().getAbsolutePath().replace('\\', '/');
        if (platform == null || !getServer().getIp().equals("127.0.0.1")
                || !container.contains("edx-native-20260915/" + platform))
            throw new IllegalStateException("Restricted to named disposable loopback fixtures");
        try (var input = Files.newInputStream(getDataFolder().toPath().resolve("matrix.properties"))) {
            fixture.load(input);
        } catch (Exception failure) { throw new IllegalStateException("Explicit test manifest required", failure); }
        getServer().getPluginManager().registerEvents(this, this);
    }

    private boolean controlled(Player player) {
        return player.getName().matches("DXR[0-9a-f]{6}[0-8]")
                && UUID.nameUUIDFromBytes(("OfflinePlayer:" + player.getName()).getBytes(StandardCharsets.UTF_8))
                        .equals(player.getUniqueId())
                && fixture.containsKey(player.getName() + ".case");
    }
    private void owner(Player player) {
        if (getServer().getPort() != 25580) {
            if (!Bukkit.isPrimaryThread()) throw new IllegalStateException("Not main thread");
            return;
        }
        try {
            if (!Boolean.TRUE.equals(Bukkit.class.getMethod("isOwnedByCurrentRegion", org.bukkit.entity.Entity.class)
                    .invoke(null, player))) throw new IllegalStateException("Not player owner");
        } catch (ReflectiveOperationException failure) { throw new IllegalStateException(failure); }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    @SuppressWarnings("deprecation")
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        if (!controlled(player)) return;
        owner(player);
        if (player.isOp()) throw new IllegalStateException("Matrix identities must not be OP");
        player.addAttachment(this, "essentialsdx.command.sell", true);
        if (player.getPersistentDataContainer().has(INITIALIZED, PersistentDataType.BYTE)) return;
        if (!player.getInventory().isEmpty()) throw new IllegalStateException("Refusing unrelated inventory");
        player.setGameMode(GameMode.SURVIVAL);
        player.setInvulnerable(true);
        ItemStack custom = new ItemStack(Material.DIAMOND, 4);
        var meta = custom.getItemMeta();
        meta.setDisplayName("EDX native receipt matrix");
        meta.setLore(List.of("Exact retained metadata", fixture.getProperty(player.getName() + ".case")));
        custom.setItemMeta(meta);
        player.getInventory().setItem(0, custom);
        if (!fixture.getProperty(player.getName() + ".case").equals("interrupted-recovery"))
            player.getInventory().setItem(1, new ItemStack(Material.DIAMOND, 4));
        for (int slot = 2; slot < 36; slot++) player.getInventory().setItem(slot, new ItemStack(Material.BARRIER, 64));
        player.getInventory().setHeldItemSlot(1);
        String receipt = fixture.getProperty(player.getName() + ".receipt");
        if (receipt != null) player.getPersistentDataContainer().set(RECEIPT, PersistentDataType.STRING, receipt);
        player.getPersistentDataContainer().set(INITIALIZED, PersistentDataType.BYTE, (byte) 1);
        player.saveData(); // Real native checkpoint on the player owner, before the production join reconciler.
        getLogger().info("MATRIX_NATIVE_SEEDED " + player.getName());
    }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player) || !controlled(player) || args.length != 1
                || !args[0].equals("disconnect")
                || !fixture.getProperty(player.getName() + ".case").equals("disconnect-before-debit")) return false;
        owner(player);
        try {
            var essentials = getServer().getPluginManager().getPlugin("EssentialsDX");
            Driver driver = (Driver) Class.forName("org.sqlite.JDBC", true, essentials.getClass().getClassLoader())
                    .getConstructor().newInstance();
            String database = getServer().getPort() == 25579 ? "economy.yml.sqlite" : "economy.sqlite";
            String file = essentials.getDataFolder().toPath().resolve("data").resolve(database).toAbsolutePath().toString();
            try (var connection = driver.connect("jdbc:sqlite:" + file, new Properties());
                 var query = connection.prepareStatement("SELECT id FROM edx_sales WHERE player_id=? AND state='DEBIT_INTENT'")) {
                query.setString(1, player.getUniqueId().toString());
                // Brigadier may defer performCommand until this command frame returns. Invoke the
                // real Bukkit PluginCommand (including its permission/executor checks) immediately
                // so only the production coordinator's deferred inventory callback is held.
                var saleCommand = ((JavaPlugin) essentials).getCommand("sell");
                player.getInventory().setHeldItemSlot(1);
                if (saleCommand == null || !saleCommand.execute(player, "sell", new String[] {"hand"}))
                    throw new IllegalStateException("Sale command refused");
                // TEST ONLY: hold this owner's callback for at most 3 s while the real async intent commits.
                // No production scheduler, permission or sale implementation is replaced.
                long deadline = System.nanoTime() + 3_000_000_000L;
                while (System.nanoTime() < deadline) {
                    try (var rows = query.executeQuery()) {
                        if (rows.next()) {
                            getLogger().info("MATRIX_DISCONNECT_AT_INTENT " + rows.getString(1));
                            player.kickPlayer("EDX disposable disconnect before item removal");
                            return true;
                        }
                    }
                    Thread.sleep(5);
                }
                throw new IllegalStateException("Real debit intent did not commit within test gate");
            }
        } catch (Exception failure) { throw new IllegalStateException("Disposable disconnect fixture failed", failure); }
    }
}
