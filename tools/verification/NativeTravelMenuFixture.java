import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

/** DISPOSABLE LOOPBACK ADDON. Temporary command grants only; NEVER SHIP OR INSTALL LIVE. */
public final class NativeTravelMenuFixture extends JavaPlugin {
    private static final UUID ADMIN = UUID.fromString("80a81c62-b964-31eb-815b-a016c58cb9b2");
    private static final UUID ACTOR = UUID.fromString("76045f59-19b2-36f7-a1b6-35624eb84525");
    private static final List<String> NODES = List.of("essentialsdx.command.warp", "essentialsdx.command.rtp", "essentialsdx.command.tpa");
    private final AtomicReference<PermissionAttachment> grant = new AtomicReference<>();
    @Override public void onEnable() {
        String platform = Map.of(25579,"paper",25580,"folia",25583,"spigot",25584,"purpur").get(getServer().getPort());
        String root = getServer().getWorldContainer().getAbsolutePath().replace('\\','/');
        if (platform == null || !getServer().getIp().equals("127.0.0.1") || !root.contains("edx-native-20260915/" + platform))
            throw new IllegalStateException("Named disposable loopback fixtures only");
        Plugin core = getServer().getPluginManager().getPlugin("EssentialsDX");
        if (core == null || !core.getDescription().getVersion().equals("0.2.16-SNAPSHOT"))
            throw new IllegalStateException("Exact candidate metadata required");
    }
    private void own(Player player, Runnable action) {
        if (getServer().getPort() != 25580) { getServer().getScheduler().runTask(this, action); return; }
        try {
            Object scheduler = player.getClass().getMethod("getScheduler").invoke(player);
            Object accepted = scheduler.getClass().getMethod("execute", Plugin.class, Runnable.class, Runnable.class, long.class)
                    .invoke(scheduler, this, (Runnable) () -> {
                        try {
                            if (!Boolean.TRUE.equals(Bukkit.class.getMethod("isOwnedByCurrentRegion", org.bukkit.entity.Entity.class)
                                    .invoke(null, player))) throw new IllegalStateException("Wrong player owner");
                        } catch (ReflectiveOperationException failure) { throw new IllegalStateException(failure); }
                        action.run();
                    }, (Runnable) () -> getLogger().warning("TRAVEL_FIXTURE_RETIRED"), 1L);
            if (Boolean.FALSE.equals(accepted)) throw new IllegalStateException("Player scheduler retired");
        } catch (ReflectiveOperationException failure) { throw new IllegalStateException(failure); }
    }
    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player admin) || !admin.getUniqueId().equals(ADMIN) || !admin.isOp() || args.length != 1) return false;
        String mode = args[0]; if (!List.of("grant", "denywarp", "denyrtp", "allow", "restore").contains(mode)) return false;
        Player actor = Bukkit.getPlayer(ACTOR); if (actor == null) throw new IllegalStateException("Non-OP fixture actor required");
        own(actor, () -> {
            if (actor.isOp()) throw new IllegalStateException("Never grants or tests with actor OP");
            if (mode.equals("grant")) {
                if (grant.get() != null || NODES.stream().anyMatch(actor::hasPermission))
                    throw new IllegalStateException("Unexpected existing fixture authority");
                PermissionAttachment attachment = actor.addAttachment(this);
                NODES.forEach(node -> attachment.setPermission(node, true)); grant.set(attachment);
            } else if (mode.equals("restore")) {
                PermissionAttachment attachment = grant.getAndSet(null); if (attachment != null) attachment.remove();
                if (NODES.stream().anyMatch(actor::hasPermission)) throw new IllegalStateException("Authority not restored");
            } else {
                PermissionAttachment attachment = grant.get(); if (attachment == null) throw new IllegalStateException("Grant first");
                if (mode.equals("allow")) NODES.forEach(node -> attachment.setPermission(node, true));
                else attachment.setPermission("essentialsdx.command." + (mode.equals("denywarp") ? "warp" : "rtp"), false);
            }
            own(admin, () -> admin.sendMessage("TRAVEL_FIXTURE_" + mode.toUpperCase(java.util.Locale.ROOT)));
        });
        return true;
    }
    @Override public void onDisable() { grant.set(null); /* Bukkit retires addon-owned attachments. */ }
}
