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

class KitCommandRewardsTest {
    @TempDir Path root;
    @Test void trustModelRejectsSlashNewlineUnknownRootAndUnknownPlaceholder() {
        var file=new YamlConfiguration(); file.set("enabled",true); file.set("allowed-player-commands",List.of("minecraft:help")); file.set("allowed-console-commands",List.of()); file.createSection("kits");
        assertTrue(KitCommandRewards.trusted(file,"PLAYER","minecraft:help"));
        assertFalse(KitCommandRewards.trusted(file,"CONSOLE","minecraft:help"));
        assertFalse(KitCommandRewards.trusted(file,"PLAYER","/minecraft:help"));
        assertFalse(KitCommandRewards.trusted(file,"PLAYER","minecraft:help\nstop"));
        assertFalse(KitCommandRewards.trusted(file,"PLAYER","op Player"));
        file.set("kits.starter.commands",List.of(Map.of("mode","PLAYER","command","minecraft:help %unsafe%")));
        assertFalse(KitCommandRewards.validate(file).isEmpty());
    }
    @Test void capturedArgumentsRequireReceivePermissionAndNoCommandInjectionName() throws Exception {
        try(var ledger=new KitLedger(root.resolve("kits.sqlite"))) {
            var configs=mock(ConfigurationManager.class); var file=new YamlConfiguration(); file.set("enabled",true); file.set("allowed-player-commands",List.of("minecraft:help"));
            file.set("kits.starter.commands",List.of(Map.of("mode","PLAYER","command","minecraft:help %player% %uuid% %tier% %operation%")));
            when(configs.file(KitCommandRewards.FILE)).thenReturn(file);
            var player=mock(Player.class); when(player.getName()).thenReturn("Player"); when(player.getUniqueId()).thenReturn(UUID.randomUUID());
            var rewards=new KitCommandRewards(ledger,mock(KitCatalog.class),configs,mock(PlatformScheduler.class),Logger.getAnonymousLogger());
            assertThrows(IllegalArgumentException.class,()->rewards.capture(player,"starter",2));
            when(player.hasPermission("essentialsdx.kits.command-rewards.receive")).thenReturn(true);
            assertTrue(rewards.capture(player,"starter",2).getFirst().command().contains("%player%"));
            when(player.getName()).thenReturn("Player op Other"); assertThrows(IllegalArgumentException.class,()->rewards.capture(player,"starter",2)); rewards.close();
        }
    }
    @Test void queuedNamePlaceholderTargetsTheCurrentAccountAndRejectsInjectedNames() {
        assertEquals("minecraft:give Renamed diamond ref", KitCommandRewards.resolveCommand("minecraft:give %player% diamond %operation%", "Renamed", "ref"));
        assertThrows(IllegalArgumentException.class, () -> KitCommandRewards.resolveCommand("minecraft:give %player% diamond", "Name Other", "ref"));
        assertEquals("minecraft:help", KitCommandRewards.resolveCommand("minecraft:help", null, "ref"));
    }
    @Test void dispatchAndPermissionRevocationAfterReservationNeverReplay() throws Exception {
        try(var ledger=new KitLedger(root.resolve("kits.sqlite"))) {
            UUID id=UUID.randomUUID(); var configs=mock(ConfigurationManager.class); var file=new YamlConfiguration(); file.set("enabled",true); file.set("allowed-player-commands",List.of("minecraft:help"));
            when(configs.file(KitCommandRewards.FILE)).thenReturn(file); when(configs.revision()).thenReturn(1L);
            var catalog=mock(KitCatalog.class); var kit=mock(KitCatalog.Kit.class);
            when(catalog.commandEnabled("kit")).thenReturn(true); when(catalog.find("starter")).thenReturn(Optional.of(kit)); when(catalog.allowed(any(),eq(kit))).thenReturn(true);
            var player=mock(Player.class); when(player.getUniqueId()).thenReturn(id); when(player.isOnline()).thenReturn(true); when(player.hasPermission(anyString())).thenReturn(true); when(player.performCommand(anyString())).thenReturn(true);
            var scheduler=mock(PlatformScheduler.class); var workers=new ArrayDeque<Runnable>(); var owners=new ArrayDeque<Runnable>();
            doAnswer(call->{workers.add(call.getArgument(0));return null;}).when(scheduler).runAsync(any(),any());
            doAnswer(call->{owners.add(call.getArgument(1));return null;}).when(scheduler).runEntity(any(),any(),any());
            var rewards=new KitCommandRewards(ledger,catalog,configs,scheduler,Logger.getAnonymousLogger());
            String grant=ledger.prepareGrant(id,"starter",1000,0,List.of(new KitLedger.Payload(0,new byte[]{1})),216,List.of(new KitLedger.CommandReward("PLAYER","minecraft:help")));
            ledger.commitPrepared(grant); rewards.resume(player); workers.remove().run(); owners.remove().run(); workers.remove().run();
            when(player.hasPermission(anyString())).thenReturn(false); owners.remove().run(); workers.remove().run();
            verify(player,never()).performCommand(anyString()); assertEquals(1,ledger.commandRewards(id,"REVIEW").size());
            when(player.hasPermission(anyString())).thenReturn(true); rewards.resume(player); workers.remove().run();
            verify(player,never()).performCommand(anyString());
            String next=ledger.prepareGrant(id,"starter",2000,0,List.of(new KitLedger.Payload(0,new byte[]{1})),216,List.of(new KitLedger.CommandReward("PLAYER","minecraft:help")));
            ledger.commitPrepared(next); rewards.resume(player);
            while(!workers.isEmpty()||!owners.isEmpty()){if(!workers.isEmpty())workers.remove().run();else owners.remove().run();}
            verify(player,times(1)).performCommand("minecraft:help"); assertEquals(1,ledger.commandRewards(id,"COMPLETE").size()); rewards.close();
        }
    }

    @Test void retiringPlayerAfterReservationMakesRewardReviewableWithoutRestartOrReplay() throws Exception {
        rejectedDispatchIsReviewed("PLAYER");
    }

    @Test void rejectingGlobalDispatchMakesConsoleRewardReviewableWithoutRestartOrReplay() throws Exception {
        rejectedDispatchIsReviewed("CONSOLE");
    }

    private void rejectedDispatchIsReviewed(String mode) throws Exception {
        record Task(Runnable run, Runnable reject) { }
        UUID id = UUID.randomUUID();
        try (var ledger = new KitLedger(root.resolve("kits.sqlite"))) {
            var configs = mock(ConfigurationManager.class);
            var file = new YamlConfiguration();
            file.set("enabled", true);
            file.set("allowed-player-commands", List.of("minecraft:help"));
            file.set("allowed-console-commands", List.of("minecraft:help"));
            when(configs.file(KitCommandRewards.FILE)).thenReturn(file);
            when(configs.revision()).thenReturn(1L);
            var catalog = mock(KitCatalog.class);
            var kit = mock(KitCatalog.Kit.class);
            when(catalog.commandEnabled("kit")).thenReturn(true);
            when(catalog.find("starter")).thenReturn(Optional.of(kit));
            when(catalog.allowed(any(), eq(kit))).thenReturn(true);
            var player = mock(Player.class);
            when(player.getUniqueId()).thenReturn(id);
            when(player.isOnline()).thenReturn(true);
            when(player.hasPermission(anyString())).thenReturn(true);
            var scheduler = mock(PlatformScheduler.class);
            var workers = new ArrayDeque<Runnable>();
            var owners = new ArrayDeque<Task>();
            var globals = new ArrayDeque<Task>();
            doAnswer(call -> { workers.add(call.getArgument(0)); return null; }).when(scheduler).runAsync(any(), any());
            doAnswer(call -> { owners.add(new Task(call.getArgument(1), call.getArgument(2))); return null; }).when(scheduler).runEntity(any(), any(), any());
            doAnswer(call -> { globals.add(new Task(call.getArgument(0), call.getArgument(1))); return null; }).when(scheduler).runGlobal(any(), any());
            try (var rewards = new KitCommandRewards(ledger, catalog, configs, scheduler, Logger.getAnonymousLogger())) {
                String grant = ledger.prepareGrant(id, "starter", 1000, 0,
                        List.of(new KitLedger.Payload(0, new byte[] {1})), 216,
                        List.of(new KitLedger.CommandReward(mode, "minecraft:help")));
                ledger.commitPrepared(grant);
                rewards.resume(player);
                workers.remove().run(); // read pending rewards
                owners.remove().run().run(); // permissions before reservation
                workers.remove().run(); // durable IN_FLIGHT
                String reward = ledger.commandRewards(id, "IN_FLIGHT").getFirst().id();
                if (mode.equals("CONSOLE")) {
                    owners.remove().run().run();
                    globals.remove().reject().run();
                } else {
                    when(player.isOnline()).thenReturn(false);
                    owners.remove().reject().run();
                }
                assertEquals(1, workers.size(), "Retirement must settle the reserved reward, not hide it until restart");
                workers.remove().run();
                assertTrue(ledger.commandRewards(id, "IN_FLIGHT").isEmpty());
                assertEquals(reward, ledger.commandRewards(id, "REVIEW").getFirst().id());
                assertFalse(ledger.reserveCommand(reward));
                when(player.isOnline()).thenReturn(true);
                rewards.resume(player);
                workers.remove().run();
                verify(player, never()).performCommand(anyString());
                assertTrue(owners.isEmpty());
                assertTrue(globals.isEmpty());
            }
        }
    }
}
