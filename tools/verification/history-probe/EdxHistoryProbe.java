import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.plugin.java.JavaPlugin;
import java.util.UUID;

/** Disposable fixture-only temporary permissions, never packaged in EssentialsDX. */
public final class EdxHistoryProbe extends JavaPlugin implements Listener {
    private PermissionAttachment attachment;
    private static final UUID AUDITOR = UUID.fromString("80a81c62-b964-31eb-815b-a016c58cb9b2");
    @Override public void onEnable() {
        if (!getServer().getIp().equals("127.0.0.1") || (getServer().getPort()!=25579 && getServer().getPort()!=25580)) {
            getServer().getPluginManager().disablePlugin(this); return;
        }
        getServer().getPluginManager().registerEvents(this, this);
    }
    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player) || !player.getUniqueId().equals(AUDITOR) || !player.isOp()) return true;
        if (args.length!=1 || !(args[0].equals("on") || args[0].equals("off"))) return true;
        // Player command/quit callbacks run on the player's owning region.
        if (attachment!=null) { player.removeAttachment(attachment); attachment=null; }
        if (args[0].equals("on")) {
            attachment=player.addAttachment(this);
            attachment.setPermission("essentialsdx.command.clearhistory",true);
            attachment.setPermission("essentialsdx.punish.action.archive",true);
            attachment.setPermission("essentialsdx.history.archived",true);
        }
        player.sendMessage("HISTORY_PERMISSIONS_"+args[0].toUpperCase(java.util.Locale.ROOT));
        return true;
    }
    @EventHandler public void quit(PlayerQuitEvent event) {
        if (event.getPlayer().getUniqueId().equals(AUDITOR) && attachment!=null) {
            event.getPlayer().removeAttachment(attachment); attachment=null;
        }
    }
}
