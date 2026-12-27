import java.sql.Connection;
import java.sql.Driver;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.model.user.User;
import net.luckperms.api.node.Node;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

/** LOCAL TEST ADDON ONLY: real LuckPerms changes, never ship with EssentialsDX. */
public final class NativePermissionFixture extends JavaPlugin implements Listener {
    private static final UUID ACTOR = UUID.fromString("76045f59-19b2-36f7-a1b6-35624eb84525");
    private static final UUID TARGET = UUID.fromString("d4764133-9715-3d8d-b788-e52457996077");
    private static final List<String> COMMANDS = List.of("heal", "feed", "fly", "god", "speed", "ping",
            "clearinventory", "gmc", "gms", "gma", "gmsp", "walkspeed", "flyspeed", "glow", "sudo", "inspect");
    private static final Set<String> BASE_TARGET = Set.of("sudo", "inspect");
    private final AtomicReference<String> armed = new AtomicReference<>();
    private final ScheduledExecutorService timeout = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon(true).name("edx-local-permission-fixture").factory());
    private LuckPerms permissions;
    private Set<Node> originalNodes;
    private Location originalActorLocation;
    private boolean originalActorInvulnerable;
    private ItemStack[] originalInventory;
    private GameMode originalMode;
    private boolean originalFlight, originalFlying, originalInvulnerable, originalGlow;
    private float originalWalk, originalFly;
    private double originalHealth;
    private int originalFood;
    private float originalSaturation;
    private Connection speedGate;
    private volatile boolean targetFixtureActive;

    @Override public void onEnable() {
        String container = getServer().getWorldContainer().getAbsolutePath().replace('\\', '/');
        if (getServer().getPort() != 25580 || !getServer().getIp().equals("127.0.0.1")
                || !container.contains("edx-native-20260915/folia"))
            throw new IllegalStateException("Restricted to explicit loopback disposable Folia fixture");
        permissions = getServer().getServicesManager().load(LuckPerms.class);
        if (permissions == null) throw new IllegalStateException("Real LuckPerms required");
        getServer().getPluginManager().registerEvents(this, this);
    }

    private Player actor() { return Bukkit.getPlayer(ACTOR); }
    private Player target() { return Bukkit.getPlayer(TARGET); }
    private User user() {
        User user = permissions.getUserManager().getUser(ACTOR);
        if (user == null) throw new IllegalStateException("Fixture actor must be loaded");
        return user;
    }
    private String permission(String command, boolean others) {
        return "essentialsdx.command." + command + (others ? ".others" : "");
    }
    private boolean controlled(Node node) {
        return COMMANDS.stream().anyMatch(command -> node.getKey().equals(permission(command, false))
                || node.getKey().equals(permission(command, true)));
    }
    private void replace(String command, boolean others, boolean grant) {
        User user = user();
        String key = permission(command, others);
        for (Node node : Set.copyOf(user.data().toCollection()))
            if (node.getKey().equals(key)) user.data().remove(node);
        var builder = Node.builder(key).value(grant);
        if (others && grant) builder.withContext("world", "world");
        user.data().add(builder.build());
        user.getCachedData().invalidate();
    }
    private void save(Player admin, String message) {
        permissions.getUserManager().saveUser(user()).whenComplete((ignored, failure) ->
                reply(admin, failure == null ? message : "FIXTURE_FAILURE " + failure.getClass().getSimpleName()));
    }
    private void own(Player player, Runnable task) {
        if (player == null) throw new IllegalStateException("Fixture account not online");
        try {
            Object scheduler = player.getClass().getMethod("getScheduler").invoke(player);
            Object accepted = scheduler.getClass().getMethod("execute", Plugin.class, Runnable.class, Runnable.class, long.class)
                    .invoke(scheduler, this, (Runnable) () -> {
                        try {
                            boolean owned = (boolean) Bukkit.class.getMethod("isOwnedByCurrentRegion", org.bukkit.entity.Entity.class)
                                    .invoke(null, player);
                            if (!owned) throw new IllegalStateException("Wrong entity owner");
                            task.run();
                        } catch (ReflectiveOperationException failure) { throw new IllegalStateException(failure); }
                    }, (Runnable) () -> getLogger().warning("Fixture account retired"), 1L);
            if (Boolean.FALSE.equals(accepted)) throw new IllegalStateException("Fixture scheduler refused");
        } catch (ReflectiveOperationException failure) { throw new IllegalStateException(failure); }
    }
    private void reply(Player admin, String text) { own(admin, () -> admin.sendMessage(text)); }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player admin) || !admin.isOp() || !admin.getName().equals("DXAudit") || args.length == 0)
            return true;
        switch (args[0]) {
            case "setup" -> {
                own(actor(), () -> {
                    if (originalNodes == null) {
                        originalNodes = Set.copyOf(user().data().toCollection());
                        originalActorLocation = actor().getLocation().clone();
                        originalActorInvulnerable = actor().isInvulnerable();
                    }
                    // Normal difficulty avoids peaceful regeneration changing the assertions.
                    // Protect both fixture accounts from unrelated mob damage during the run.
                    actor().setInvulnerable(true);
                    for (String name : COMMANDS) {
                        replace(name, false, true);
                        if (!BASE_TARGET.contains(name)) replace(name, true, true);
                    }
                    save(admin, "FIXTURE_PERMISSIONS_READY");
                });
                own(target(), () -> {
                    Player player = target();
                    if (originalInventory == null) {
                        originalInventory = player.getInventory().getContents(); originalMode = player.getGameMode();
                        originalFlight = player.getAllowFlight(); originalFlying = player.isFlying();
                        originalWalk = player.getWalkSpeed(); originalFly = player.getFlySpeed();
                        originalHealth = player.getHealth(); originalFood = player.getFoodLevel();
                        originalSaturation = player.getSaturation(); originalInvulnerable = player.isInvulnerable();
                        originalGlow = player.isGlowing();
                    }
                    targetFixtureActive = true;
                    player.setGameMode(GameMode.SURVIVAL); player.setInvulnerable(true); player.setAllowFlight(false);
                    player.setWalkSpeed(.2f); player.setFlySpeed(.1f); player.setHealth(8); player.setFoodLevel(7);
                    player.setGlowing(false);
                    player.getInventory().clear(); player.getInventory().setItem(0, new ItemStack(Material.DIAMOND, 3));
                    reply(admin, "FIXTURE_TARGET_READY");
                });
            }
            case "grant", "deny", "deny-base" -> {
                if (args.length != 2 || !COMMANDS.contains(args[1])) return true;
                own(actor(), () -> { replace(args[1], !args[0].equals("deny-base") && !BASE_TARGET.contains(args[1]), args[0].equals("grant"));
                    save(admin, "FIXTURE_PERMISSION_CHANGED " + args[1] + " " + args[0]); });
            }
            case "arm" -> {
                if (args.length == 2 && COMMANDS.contains(args[1]) && armed.compareAndSet(null, args[1]))
                    reply(admin, "FIXTURE_REVOCATION_ARMED " + args[1]);
            }
            case "snapshot" -> own(target(), () -> {
                Player player = target(); int diamonds = 0;
                for (ItemStack stack : player.getInventory().getContents())
                    if (stack != null && stack.getType() == Material.DIAMOND) diamonds += stack.getAmount();
                reply(admin, "FIXTURE_STATE health=" + player.getHealth() + " food=" + player.getFoodLevel()
                        + " flight=" + player.getAllowFlight() + " mode=" + player.getGameMode()
                        + " walk=" + player.getWalkSpeed() + " fly=" + player.getFlySpeed() + " diamonds=" + diamonds
                        + " glow=" + player.isGlowing()
                        + " x=" + player.getLocation().getX() + " z=" + player.getLocation().getZ());
            });
            case "context" -> {
                if (args.length != 2 || !List.of("world", "world_nether").contains(args[1])) return true;
                own(actor(), () -> {
                    Player player = actor(); Location location = args[1].equals("world") ? originalActorLocation
                            : new Location(Bukkit.getWorld("world_nether"), .5, 80, .5);
                    player.setInvulnerable(true);
                    try { @SuppressWarnings("unchecked") var future = (java.util.concurrent.CompletableFuture<Boolean>)
                            player.getClass().getMethod("teleportAsync", Location.class).invoke(player, location);
                        future.whenComplete((moved, failure) -> own(player, () -> reply(admin,
                                failure != null || !Boolean.TRUE.equals(moved)
                                        ? "FIXTURE_CONTEXT_FAILED moved=" + moved + " failure="
                                                + (failure == null ? "none" : failure.getClass().getSimpleName())
                                        : "FIXTURE_CONTEXT " + player.getWorld().getName() + " others="
                                                + player.hasPermission(permission("heal", true)))));
                    } catch (ReflectiveOperationException failure) { throw new IllegalStateException(failure); }
                });
            }
            case "lock-speed" -> {
                if (speedGate != null) throw new IllegalStateException("Already locked");
                try {
                    Plugin essentials = Bukkit.getPluginManager().getPlugin("EssentialsDX");
                    Driver driver = (Driver) Class.forName("org.sqlite.JDBC", true, essentials.getClass().getClassLoader())
                            .getConstructor().newInstance();
                    speedGate = driver.connect("jdbc:sqlite:" + essentials.getDataFolder().toPath()
                            .resolve("modules/utility/data/speeds.sqlite").toAbsolutePath(), new Properties());
                    try (var sql = speedGate.createStatement()) { sql.execute("PRAGMA busy_timeout=2000"); sql.execute("BEGIN IMMEDIATE"); }
                    timeout.schedule(this::unlock, 15, TimeUnit.SECONDS);
                    reply(admin, "FIXTURE_SPEED_LOCKED");
                } catch (Exception failure) { throw new IllegalStateException(failure); }
            }
            case "unlock-speed" -> { unlock(); reply(admin, "FIXTURE_SPEED_UNLOCKED"); }
            case "restore" -> {
                armed.set(null); unlock();
                own(actor(), () -> {
                    for (Node node : Set.copyOf(user().data().toCollection())) if (controlled(node)) user().data().remove(node);
                    if (originalNodes != null) originalNodes.stream().filter(this::controlled).forEach(user().data()::add);
                    actor().setInvulnerable(originalActorInvulnerable);
                    save(admin, "FIXTURE_PERMISSIONS_RESTORED");
                });
                own(target(), () -> {
                    if (originalInventory == null) return;
                    Player player = target(); player.setGameMode(originalMode); player.setAllowFlight(originalFlight);
                    player.setFlying(originalFlying);
                    player.setWalkSpeed(originalWalk); player.setFlySpeed(originalFly); player.setHealth(originalHealth);
                    player.setFoodLevel(originalFood); player.setSaturation(originalSaturation);
                    player.setInvulnerable(originalInvulnerable); player.getInventory().setContents(originalInventory);
                    player.setGlowing(originalGlow);
                    targetFixtureActive = false;
                    reply(admin, "FIXTURE_TARGET_RESTORED");
                });
            }
            default -> reply(admin, "Unknown fixture operation");
        }
        return true;
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void beforeCommand(PlayerCommandPreprocessEvent event) {
        if (!event.getPlayer().getUniqueId().equals(ACTOR)) return;
        String command = event.getMessage().substring(1).split(" ")[0];
        String expected = armed.get();
        if (!command.equals(expected) || !armed.compareAndSet(expected, null)) return;
        own(event.getPlayer(), () -> {
            boolean others = !BASE_TARGET.contains(command);
            boolean before = event.getPlayer().hasPermission(permission(command, others));
            replace(command, others, false);
            boolean after = event.getPlayer().hasPermission(permission(command, others));
            getLogger().info("REAL_LUCKPERMS_REVOKE command=" + command + " before=" + before + " after=" + after
                    + " thread=" + Thread.currentThread().getName());
            permissions.getUserManager().saveUser(user());
        });
    }

    // Freeze unrelated vanilla regeneration only while this disposable target is
    // under test. Explicit heal/feed setters remain observable; no server setting,
    // permission check or rate limit is weakened to obtain the expected baseline.
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void freezeRegeneration(org.bukkit.event.entity.EntityRegainHealthEvent event) {
        if (targetFixtureActive && event.getEntity().getUniqueId().equals(TARGET)) event.setCancelled(true);
    }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void freezeFood(org.bukkit.event.entity.FoodLevelChangeEvent event) {
        if (targetFixtureActive && event.getEntity().getUniqueId().equals(TARGET)) event.setCancelled(true);
    }
    private synchronized void unlock() {
        if (speedGate == null) return;
        try { speedGate.close(); } catch (Exception failure) { getLogger().warning(failure.toString()); }
        finally { speedGate = null; }
    }
    @Override public void onDisable() { timeout.shutdownNow(); unlock(); }
}
