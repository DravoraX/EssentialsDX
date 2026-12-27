package com.dravorax.essentialsdx.kits;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.kits.storage.KitLedger;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.nio.file.Path;
import java.util.*;
import java.util.logging.Logger;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BetaReliabilityKitTest {
    @TempDir Path root;
    @Test void unavailableEarlierKitMustNotStarveLaterAuthorizedReward() throws Exception { run(false); }
    @Test void positiveControlBothAuthorizedRewardsDispatchExactlyOnce() throws Exception { run(true); }
    private void run(boolean permitFirst) throws Exception {
        try(var ledger=new KitLedger(root.resolve("kits.sqlite"))) {
            var id=UUID.randomUUID();var configs=mock(ConfigurationManager.class);var file=new YamlConfiguration();
            file.set("enabled",true);file.set("allowed-player-commands",List.of("minecraft:help"));
            when(configs.file(KitCommandRewards.FILE)).thenReturn(file);when(configs.revision()).thenReturn(1L);
            var catalog=mock(KitCatalog.class);var locked=mock(KitCatalog.Kit.class);var allowed=mock(KitCatalog.Kit.class);
            when(catalog.commandEnabled("kit")).thenReturn(true);when(catalog.find("retired")).thenReturn(Optional.of(locked));when(catalog.find("current")).thenReturn(Optional.of(allowed));
            var player=mock(Player.class);when(player.getUniqueId()).thenReturn(id);when(player.isOnline()).thenReturn(true);
            when(player.hasPermission(anyString())).thenReturn(true);when(player.performCommand(anyString())).thenReturn(true);
            when(catalog.allowed(player,locked)).thenReturn(permitFirst);when(catalog.allowed(player,allowed)).thenReturn(true);
            var scheduler=mock(PlatformScheduler.class);var tasks=new ArrayDeque<Runnable>();
            doAnswer(c->{tasks.add(c.getArgument(0));return null;}).when(scheduler).runAsync(any(),any());
            doAnswer(c->{tasks.add(c.getArgument(1));return null;}).when(scheduler).runEntity(any(),any(),any());
            for(String kit:List.of("retired","current")) {
                var grant=ledger.prepareGrant(id,kit,System.currentTimeMillis(),0,List.of(new KitLedger.Payload(0,new byte[]{1})),216,
                    List.of(new KitLedger.CommandReward("PLAYER","minecraft:help "+kit)));
                ledger.commitPrepared(grant);Thread.sleep(3);
            }
            try(var rewards=new KitCommandRewards(ledger,catalog,configs,scheduler,Logger.getAnonymousLogger())) {
                rewards.resume(player);int budget=100;while(!tasks.isEmpty()&&budget-->0)tasks.remove().run();assertTrue(tasks.isEmpty());
                verify(player,times(1)).performCommand("minecraft:help current");
                verify(player,times(permitFirst?1:0)).performCommand("minecraft:help retired");
                if (!permitFirst) {
                    var pending=ledger.commandRewards(id,"PENDING");assertEquals(1,pending.size());assertEquals("retired",pending.getFirst().kit());
                    when(catalog.allowed(player,locked)).thenReturn(true);rewards.resume(player);
                    budget=100;while(!tasks.isEmpty()&&budget-->0)tasks.remove().run();assertTrue(tasks.isEmpty());
                    verify(player,times(1)).performCommand("minecraft:help retired");verify(player,times(1)).performCommand("minecraft:help current");
                    assertTrue(ledger.commandRewards(id,"PENDING").isEmpty());
                }
            }
        }
    }
}
