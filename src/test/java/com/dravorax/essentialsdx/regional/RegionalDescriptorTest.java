package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import java.util.*;
import org.yaml.snakeyaml.Yaml;
import org.junit.jupiter.api.Test;

class RegionalDescriptorTest {
    @Test @SuppressWarnings("unchecked") void workerHardDependsAndDeclaresItsImplementedFeatureSurface() throws Exception {
        var root = (Map<String,Object>) new Yaml().load(Files.readString(Path.of("src/regional/resources/plugin.yml")));
        assertEquals(List.of("MultiRegionDX"), root.get("depend")); assertEquals(List.of("LuckPerms", "PlaceholderAPI", "packetevents"), root.get("softdepend"));
        assertEquals("com.dravorax.essentialsdx.regional.RegionalEssentialsDxPlugin", root.get("main"));
        var commands = (Map<String,Map<String,Object>>) root.get("commands");
        assertEquals(Set.of("rtp","spawn","tpa","tpahere","tpaccept","tpdeny","tpcancel","edx","day","night","afternoon",
                "home","homes","sethome","delhome","renamehome","warp","warps","setwarp","delwarp",
                "give","item","more","hat","repair","enchant","unenchant","itemname","rename","lore","book","skull",
                "workbench","anvil","grindstone","smithingtable","loom","enchantingtable","afk","countdown","announcement",
                "list","help","admin","trade","invrestore","ecrestore","motd","rules","msg","reply","ignore","stats","settings","leaderboards",
                "balance","pay","eco","sell","sellall","baltop","kit","kits","heal","feed","fly","god","ping","near","whois","clearinventory",
                "suicide","gmc","gms","gma","gmsp","speed","walkspeed","flyspeed","enderchest","invsee",
                "seen","lastseen","firstjoin","playtime","restart","staffchat","socialspy","commandspy","sudo","spectate","vanish","inspect","top","jump","back",
                "tpaauto","nick","realname","namecolor","glow","kick","warn","warnings","mute","tempmute","unmute","ban","tempban","unban","banip","unbanip","freeze","unfreeze","jail","unjail","punish","history","clearhistory","report","cases","maintenance","hub","server","setspawn","firstspawn","setfirstspawn"),
                commands.keySet());
        assertTrue(((List<?>) commands.get("workbench").get("aliases")).contains("craft"));
        assertTrue(((List<?>) commands.get("reply").get("aliases")).contains("r"));
        assertEquals(List.of("v"), commands.get("vanish").get("aliases"));
        assertEquals("essentialsdx.command.vanish", commands.get("vanish").get("permission"));
        assertEquals(List.of("reports"), commands.get("cases").get("aliases"));
        assertEquals("essentialsdx.command.freeze", commands.get("unfreeze").get("permission"));
        assertEquals("essentialsdx.command.jail", commands.get("unjail").get("permission"));
        var permissions = (Map<String,Map<String,Object>>) root.get("permissions");
        for (var command : commands.values()) assertTrue(permissions.containsKey(command.get("permission")));
        var restricted = Set.of("essentialsdx.command.clearhistory", "essentialsdx.punish.action.archive",
                "essentialsdx.history.archived", "essentialsdx.kits.boost.vip");
        var publicCommands = Set.of("essentialsdx.command.help", "essentialsdx.command.trade");
        permissions.forEach((node, permission) -> assertEquals(publicCommands.contains(node) ? Boolean.TRUE : node.startsWith("essentialsdx.role.")
                || restricted.contains(node) ? Boolean.FALSE : "op", permission.get("default"), node));
        var commandChildren = (Map<String, Object>) permissions.get("essentialsdx.command.*").get("children");
        assertEquals(Boolean.FALSE, commandChildren.get("essentialsdx.command.clearhistory"));
        assertEquals(List.of("essentialsdx", "essentials"), commands.get("edx").get("aliases"));
        String guide = Files.readString(Path.of("docs/PERMISSIONS.md")); for (String node : permissions.keySet()) assertTrue(guide.contains("`" + node + "`"), node);
    }
}
