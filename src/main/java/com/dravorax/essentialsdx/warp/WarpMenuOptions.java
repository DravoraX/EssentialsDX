package com.dravorax.essentialsdx.warp;

import java.util.Locale;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;

/** Menu-specific access is enforced for direct /warp too, not just hidden cards. */
public final class WarpMenuOptions {
    public static final String FILE="modules/warps/menu.yml";
    private WarpMenuOptions() { }
    public static String entry(String name){return "destinations."+name.toLowerCase(Locale.ROOT)+".";}
    public static boolean allowed(CommandSender player,String name,YamlConfiguration menu){
        String path=entry(name),permission=menu.getString(path+"permission","");
        return menu.getBoolean(path+"enabled",true)&&(permission==null||permission.isBlank()||player.hasPermission(permission));
    }
    public static boolean listed(String name,YamlConfiguration menu){
        return menu.getBoolean("show-unlisted",true)||menu.isConfigurationSection("destinations."+name.toLowerCase(Locale.ROOT));
    }
}
