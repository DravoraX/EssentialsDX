import java.util.LinkedHashMap;
import java.util.Map;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/** PRIVATE LOOPBACK TEST ADDON ONLY. Changes/restores fixture world-border centres. */
public final class SpigotRtpAcceptanceFixture extends JavaPlugin {
    private final Map<World, Location> original = new LinkedHashMap<>();
    @Override public void onEnable() {
        String root = getServer().getWorldContainer().getAbsolutePath().replace('\\', '/');
        if (getServer().getPort() != 25583 || !getServer().getIp().equals("127.0.0.1")
                || !root.contains("edx-native-20260915/spigot"))
            throw new IllegalStateException("Restricted to exact disposable Spigot loopback fixture");
        for (String name : new String[]{"world", "world_nether", "world_the_end"}) {
            World world = Bukkit.getWorld(name);
            if (world == null) throw new IllegalStateException("Missing disposable world " + name);
            original.put(world, world.getWorldBorder().getCenter());
        }
    }
    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player) || !player.isOp() || !player.getName().equals("DXAudit")) return true;
        if (args.length != 1) return true;
        if (args[0].equals("restore")) { restore(); player.sendMessage("FIXTURE_BORDERS_RESTORED"); return true; }
        String name = switch (args[0]) { case "overworld" -> "world"; case "nether" -> "world_nether"; case "end" -> "world_the_end"; default -> ""; };
        World world = Bukkit.getWorld(name); if (world == null) return true;
        // Actual decoded native Status=minecraft:full, not just region-header presence,
        // verified an existing 9x9 neighbourhood for every chosen centre.
        double x = switch (args[0]) { case "overworld" -> -72; case "nether" -> -1016; default -> 2728; };
        double z = switch (args[0]) { case "overworld" -> -72; case "nether" -> -712; default -> -2840; };
        world.getWorldBorder().setCenter(x, z);
        player.sendMessage("FIXTURE_BORDER_READY " + args[0]); return true;
    }
    private void restore() { original.forEach((world, centre) -> world.getWorldBorder().setCenter(centre)); }
    @Override public void onDisable() { restore(); }
}
