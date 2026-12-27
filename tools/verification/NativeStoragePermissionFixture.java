import java.sql.Connection;
import java.sql.Driver;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.model.user.User;
import net.luckperms.api.node.Node;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

/** DISPOSABLE TEST ADDON ONLY. Narrow real permission changes and a temporary SQL writer lock. */
public final class NativeStoragePermissionFixture extends JavaPlugin {
    private static final UUID ACTOR = UUID.fromString("76045f59-19b2-36f7-a1b6-35624eb84525");
    private static final Set<String> CONTROLLED = Set.of("essentialsdx.command.essentialsdx",
            "essentialsdx.admin.storage", "essentialsdx.admin.storage.cancel", "essentialsdx.antiabuse.bypass");
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon(true).name("edx-local-storage-fixture").factory());
    private LuckPerms permissions;
    private Set<Node> original;
    private volatile Connection gate;

    @Override public void onEnable() {
        String root = getServer().getWorldContainer().getAbsolutePath().replace('\\','/');
        if (getServer().getPort() != 25580 || !getServer().getIp().equals("127.0.0.1")
                || !root.contains("edx-native-20260915/folia"))
            throw new IllegalStateException("Restricted disposable loopback Folia fixture");
        permissions = getServer().getServicesManager().load(LuckPerms.class);
        if (permissions == null) throw new IllegalStateException("Real LuckPerms required");
    }
    private Player actor() {
        Player player = Bukkit.getPlayer(ACTOR);
        if (player == null) throw new IllegalStateException("Existing fixture actor must be online");
        return player;
    }
    private User user() {
        User user = permissions.getUserManager().getUser(ACTOR);
        if (user == null) throw new IllegalStateException("Fixture actor must be loaded");
        return user;
    }
    private void own(Player player, Runnable task) {
        try {
            Object scheduler = player.getClass().getMethod("getScheduler").invoke(player);
            Object result = scheduler.getClass().getMethod("execute", Plugin.class, Runnable.class, Runnable.class, long.class)
                    .invoke(scheduler, this, (Runnable) () -> {
                        try {
                            if (!Boolean.TRUE.equals(Bukkit.class.getMethod("isOwnedByCurrentRegion", org.bukkit.entity.Entity.class).invoke(null, player)))
                                throw new IllegalStateException("Wrong entity owner");
                            task.run();
                        } catch (ReflectiveOperationException failure) { throw new IllegalStateException(failure); }
                    }, (Runnable) () -> getLogger().warning("Fixture player retired"), 1L);
            if (Boolean.FALSE.equals(result)) throw new IllegalStateException("Fixture scheduler rejected");
        } catch (ReflectiveOperationException failure) { throw new IllegalStateException(failure); }
    }
    private void reply(Player admin, String text) { own(admin, () -> admin.sendMessage(text)); }
    private void replace(String key, boolean value) {
        User user = user();
        for (Node node : Set.copyOf(user.data().toCollection())) if (node.getKey().equals(key)) user.data().remove(node);
        user.data().add(Node.builder(key).value(value).build()); user.getCachedData().invalidate();
    }
    private void save(Player admin, String message) {
        permissions.getUserManager().saveUser(user()).whenComplete((ignored, failure) ->
                reply(admin, failure == null ? message : "STORAGE_FIXTURE_FAILURE " + failure.getClass().getSimpleName()));
    }
    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player admin) || !admin.isOp() || !admin.getName().equals("DXAudit") || args.length != 1) return true;
        switch (args[0]) {
            case "setup" -> own(actor(), () -> {
                if (actor().isOp()) throw new IllegalStateException("Fixture actor must NOT be OP");
                if (original == null) original = user().data().toCollection().stream()
                        .filter(node -> CONTROLLED.contains(node.getKey())).collect(Collectors.toUnmodifiableSet());
                replace("essentialsdx.command.essentialsdx", true); replace("essentialsdx.admin.storage", true);
                replace("essentialsdx.admin.storage.cancel", false); replace("essentialsdx.antiabuse.bypass", true);
                save(admin, "STORAGE_FIXTURE_READY op=false cancel=" + actor().hasPermission("essentialsdx.admin.storage.cancel"));
            });
            case "grant", "deny" -> own(actor(), () -> {
                if (original == null) throw new IllegalStateException("Setup required before temporary grants");
                replace("essentialsdx.admin.storage.cancel", args[0].equals("grant"));
                save(admin, "STORAGE_FIXTURE_PERMISSION cancel=" + actor().hasPermission("essentialsdx.admin.storage.cancel"));
            });
            case "lock" -> {
                if (original == null || gate != null) throw new IllegalStateException("Setup required and gate must be free");
                try {
                    Plugin essentials = Bukkit.getPluginManager().getPlugin("EssentialsDX");
                    Driver driver = (Driver) Class.forName("org.sqlite.JDBC", true, essentials.getClass().getClassLoader()).getConstructor().newInstance();
                    gate = driver.connect("jdbc:sqlite:" + essentials.getDataFolder().toPath().resolve("data/economy.sqlite").toAbsolutePath(), new Properties());
                    try (var sql = gate.createStatement()) {sql.execute("PRAGMA busy_timeout=2000"); sql.execute("BEGIN IMMEDIATE");}
                    Connection held = gate;
                    timer.schedule(() -> unlock(held), 20, TimeUnit.SECONDS); reply(admin, "STORAGE_FIXTURE_SQL_LOCKED");
                } catch (Exception failure) {unlock(); throw new IllegalStateException(failure);}
            }
            case "unlock" -> {unlock(); reply(admin, "STORAGE_FIXTURE_SQL_UNLOCKED");}
            case "restore" -> {
                unlock(); own(actor(), () -> {
                    if (original == null) throw new IllegalStateException("No original nodes captured");
                    User user = user();
                    for (Node node : Set.copyOf(user.data().toCollection())) if (CONTROLLED.contains(node.getKey())) user.data().remove(node);
                    original.forEach(user.data()::add); user.getCachedData().invalidate();
                    save(admin, "STORAGE_FIXTURE_RESTORED op=" + actor().isOp());
                });
            }
            default -> reply(admin, "Use setup|grant|deny|lock|unlock|restore on disposable fixture only");
        }
        return true;
    }
    private synchronized void unlock() { unlock(gate); }
    private synchronized void unlock(Connection expected) {
        if (gate == null || gate != expected) return;
        try {gate.close();} catch (Exception failure) {getLogger().warning("Fixture lock close failed");} finally {gate = null;}
    }
    @Override public void onDisable() {timer.shutdownNow(); unlock();}
}
