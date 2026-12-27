import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

/** DISPOSABLE LOOPBACK TEST ADDON ONLY. Never ship this helper with EssentialsDX. */
public final class NativeLookupFixture extends JavaPlugin {
    private static final UUID ADMIN = UUID.fromString("80a81c62-b964-31eb-815b-a016c58cb9b2");
    private static final UUID ACTOR = UUID.fromString("76045f59-19b2-36f7-a1b6-35624eb84525");
    private static final UUID TARGET = UUID.fromString("350f43d8-fbab-30ea-bc53-56ce4e1a1338");
    private final AtomicReference<PermissionAttachment> grant = new AtomicReference<>();
    @Override public void onEnable() {
        String platform = Map.of(25579,"paper",25580,"folia",25583,"spigot",25584,"purpur").get(getServer().getPort());
        String root = getServer().getWorldContainer().getAbsolutePath().replace('\\','/');
        if (platform == null || !getServer().getIp().equals("127.0.0.1") || !root.contains("edx-native-20260915/" + platform))
            throw new IllegalStateException("Restricted to named disposable loopback fixtures");
        var essentials = getServer().getPluginManager().getPlugin("EssentialsDX");
        var profiles = YamlConfiguration.loadConfiguration(essentials.getDataFolder().toPath().resolve("data/profiles.yml").toFile());
        String original = profiles.getString("players." + TARGET + ".nickname");
        if (original != null && !original.isBlank()) throw new IllegalStateException("Refusing to overwrite an unrelated saved nickname");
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
                    }, (Runnable) () -> getLogger().warning("LOOKUP_FIXTURE_RETIRED"), 1L);
            if (Boolean.FALSE.equals(accepted)) throw new IllegalStateException("Player scheduler retired");
        } catch (ReflectiveOperationException failure) { throw new IllegalStateException(failure); }
    }
    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player admin) || !admin.getUniqueId().equals(ADMIN) || !admin.isOp() || args.length != 1) return false;
        Player actor = Bukkit.getPlayer(ACTOR);
        if (actor == null) throw new IllegalStateException("Disposable non-OP actor required");
        if (args[0].equals("grant")) own(actor, () -> {
            if (grant.get() != null || actor.isOp() || actor.hasPermission("essentialsdx.command.realname")
                    || actor.hasPermission("essentialsdx.vanish.see")) throw new IllegalStateException("Unexpected existing fixture authority");
            PermissionAttachment attachment = actor.addAttachment(this, "essentialsdx.command.realname", true);
            grant.set(attachment);
            own(admin, () -> admin.sendMessage("LOOKUP_FIXTURE_GRANTED"));
        });
        else if (args[0].equals("restore")) own(actor, () -> {
            PermissionAttachment attachment = grant.getAndSet(null);
            if (attachment != null) attachment.remove();
            if (actor.hasPermission("essentialsdx.command.realname") || actor.isOp())
                throw new IllegalStateException("Fixture authority was not restored");
            own(admin, () -> admin.sendMessage("LOOKUP_FIXTURE_RESTORED"));
        });
        else return false;
        return true;
    }
    @Override public void onDisable() { grant.set(null); /* Bukkit retires plugin-owned attachments. */ }
}
