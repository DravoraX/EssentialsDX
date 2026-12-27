package com.dravorax.essentialsdx.command;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.*;
import org.junit.jupiter.api.Test;

class DeferredCommandRegressionTest {
    @Test void whoisRechecksPrivateResponseAfterTargetSnapshot() {
        var actor=mock(Player.class);var target=mock(Player.class);var world=mock(org.bukkit.World.class);
        when(actor.hasPermission(anyString())).thenReturn(true);when(target.getName()).thenReturn("Target");
        when(target.getUniqueId()).thenReturn(UUID.randomUUID());when(target.getWorld()).thenReturn(world);when(world.getName()).thenReturn("Secret");
        when(target.getLocation()).thenReturn(new org.bukkit.Location(world,123,70,456));when(target.getGameMode()).thenReturn(org.bukkit.GameMode.SURVIVAL);
        var configs=mock(ConfigurationManager.class);when(configs.file(anyString())).thenReturn(new YamlConfiguration());
        var scheduler=mock(PlatformScheduler.class);var messages=mock(MessageService.class);var tasks=new ArrayDeque<Runnable>();
        doAnswer(c->{tasks.add(c.getArgument(1));return null;}).when(scheduler).runEntity(any(),any(),any());
        var commands=new UtilityCommands(mock(org.bukkit.plugin.java.JavaPlugin.class),configs,scheduler,new com.dravorax.essentialsdx.user.UserStateService(),messages,
                mock(com.dravorax.essentialsdx.teleport.TeleportCoordinator.class),mock(com.dravorax.essentialsdx.region.RegionProviderRegistry.class),mock(RestartService.class));
        try(var bukkit=mockStatic(Bukkit.class)) {
            bukkit.when(()->Bukkit.getPlayerExact("Target")).thenReturn(target);
            commands.whoIs(new CommandContext(actor,"whois",new String[]{"Target"},messages));
            tasks.remove().run();tasks.remove().run(); // Actor authorization, then target snapshot.
            when(actor.hasPermission(anyString())).thenReturn(false);tasks.remove().run();
            verify(messages,never()).sendUnprefixed(eq(actor),anyString(),anyMap());
            verify(messages).send(actor,"error.action-recheck");
        }
    }
    @Test void revokedGiveNeverReachesTargetAndModuleChangesInvalidateAdmittedWork() {
        for(boolean revoke:List.of(true,false)) {
            var actor=mock(Player.class);var target=mock(Player.class);when(actor.hasPermission(anyString())).thenReturn(true);
            var config=new YamlConfiguration();var configs=mock(ConfigurationManager.class);when(configs.file(anyString())).thenReturn(config);
            var scheduler=mock(PlatformScheduler.class);var messages=mock(MessageService.class);var tasks=new ArrayDeque<Runnable>();
            doAnswer(c->{tasks.add(c.getArgument(1));return null;}).when(scheduler).runEntity(any(),any(),any());
            var material=mock(Material.class);when(material.isItem()).thenReturn(true);when(material.getMaxStackSize()).thenReturn(64);
            try(var bukkit=mockStatic(Bukkit.class);var materials=mockStatic(Material.class)) {
                bukkit.when(()->Bukkit.getPlayerExact("Target")).thenReturn(target);materials.when(()->Material.matchMaterial("stone")).thenReturn(material);
                new ItemCommands(configs,scheduler,messages).give(new CommandContext(actor,"give",new String[]{"Target","stone"},messages));
                assertEquals(1,tasks.size());
                if(revoke)when(actor.hasPermission(anyString())).thenReturn(false);
                else {tasks.remove().run();config.set("enabled",false);}
                while(!tasks.isEmpty())tasks.remove().run();verify(target,never()).getInventory();
            }
        }
    }
    @Test void deferredGiveRejectsEitherPlayerAfterLossOfWorkerAuthority() {
        for (boolean revokeActor : List.of(true, false)) {
            var actor = mock(Player.class);
            var target = mock(Player.class);
            when(actor.hasPermission("essentialsdx.command.give")).thenReturn(true);
            var messages = mock(MessageService.class);
            var configs = mock(ConfigurationManager.class);
            when(configs.file("modules/items/config.yml")).thenReturn(new YamlConfiguration());
            var scheduler = mock(PlatformScheduler.class);
            var tasks = new ArrayDeque<Runnable>();
            doAnswer(call -> { tasks.add(call.getArgument(1)); return null; })
                    .when(scheduler).runEntity(any(), any(), any());
            var authority = new AtomicBoolean(true);
            Player changing = revokeActor ? actor : target;
            var commands = new ItemCommands(configs, scheduler, messages,
                    player -> player != changing || authority.get());
            var material = mock(Material.class);
            when(material.isItem()).thenReturn(true);
            try (var bukkit = mockStatic(Bukkit.class); var materials = mockStatic(Material.class)) {
                bukkit.when(() -> Bukkit.getPlayerExact("Target")).thenReturn(target);
                materials.when(() -> Material.matchMaterial("stone")).thenReturn(material);
                commands.give(new CommandContext(actor, "give", new String[]{"Target", "stone"}, messages));
                tasks.remove().run();
                assertEquals(1, tasks.size());
                authority.set(false);
                while (!tasks.isEmpty()) tasks.remove().run();
                verify(target, never()).getInventory();
                verify(messages).send(actor, "error.action-recheck");
            }
        }
    }

    @Test void skullLookupCannotGiveAnItemAfterTheRecipientStartsAWorkerHandoff() {
        var actor = mock(Player.class);
        when(actor.getUniqueId()).thenReturn(UUID.randomUUID());
        when(actor.isOnline()).thenReturn(true);
        when(actor.hasPermission("essentialsdx.command.skull")).thenReturn(true);
        var configs = mock(ConfigurationManager.class);
        when(configs.file("modules/items/config.yml")).thenReturn(new YamlConfiguration());
        var scheduler = mock(PlatformScheduler.class);
        var lookups = new ArrayDeque<Runnable>();
        var replies = new ArrayDeque<Runnable>();
        doAnswer(call -> { lookups.add(call.getArgument(0)); return null; })
                .when(scheduler).runAsync(any(), any());
        doAnswer(call -> { replies.add(call.getArgument(1)); return null; })
                .when(scheduler).runEntity(any(), any(), any());
        var authority = new AtomicBoolean(true);
        var messages = mock(MessageService.class);
        var commands = new ItemCommands(configs, scheduler, messages, player -> authority.get());
        var owner = mock(OfflinePlayer.class);
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getOfflinePlayer("Owner")).thenReturn(owner);
            commands.skull(new CommandContext(actor, "skull", new String[]{"Owner"}, messages));
            lookups.remove().run();
            authority.set(false);
            replies.remove().run();
            verify(actor, never()).getInventory();
            verify(messages).send(actor, "error.action-recheck");
        }
    }

    @Test void nativeUtilitiesRejectAChangedTargetLeaseBeforeTheDeferredMutation() {
        var actor = mock(Player.class);
        var target = mock(Player.class);
        when(actor.getUniqueId()).thenReturn(UUID.randomUUID());
        when(target.getUniqueId()).thenReturn(UUID.randomUUID());
        when(actor.hasPermission(anyString())).thenReturn(true);
        when(actor.isOnline()).thenReturn(true);
        var configs = mock(ConfigurationManager.class);
        when(configs.file("modules/utility/config.yml")).thenReturn(new YamlConfiguration());
        var scheduler = mock(PlatformScheduler.class);
        var messages = mock(MessageService.class);
        var tasks = new ArrayDeque<Runnable>();
        doAnswer(call -> { tasks.add(call.getArgument(1)); return null; })
                .when(scheduler).runEntity(any(), any(), any());
        var lease = new AtomicReference<>(new Object());
        var utility = new NativePlayerUtilityCommands(configs, scheduler,
                new com.dravorax.essentialsdx.user.UserStateService(), messages,
                player -> player == target ? lease.get() : actor);
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getPlayerExact("Target")).thenReturn(target);
            utility.feed(new CommandContext(actor, "feed", new String[]{"Target"}, messages));
            tasks.remove().run();
            assertEquals(1, tasks.size());
            lease.set(new Object());
            while (!tasks.isEmpty()) tasks.remove().run();
            verify(target, never()).setFoodLevel(anyInt());
            verify(messages).sendRaw(eq(actor), contains("Action not applied"));
        }
    }

    @Test void clearConfirmationCannotBeReusedAfterAWorkerHandoff() {
        var actor = mock(Player.class);
        when(actor.getName()).thenReturn("Actor");
        when(actor.getUniqueId()).thenReturn(UUID.randomUUID());
        when(actor.hasPermission(anyString())).thenReturn(true);
        when(actor.isOnline()).thenReturn(true);
        var configs = mock(ConfigurationManager.class);
        when(configs.file("modules/utility/config.yml")).thenReturn(new YamlConfiguration());
        var scheduler = mock(PlatformScheduler.class);
        var messages = mock(MessageService.class);
        var lease = new AtomicReference<>(new Object());
        var utility = new NativePlayerUtilityCommands(configs, scheduler,
                new com.dravorax.essentialsdx.user.UserStateService(), messages, player -> lease.get());
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getPlayerExact("Actor")).thenReturn(actor);
            utility.clearInventory(new CommandContext(actor, "clearinventory", new String[0], messages));
            lease.set(new Object());
            utility.clearInventory(new CommandContext(actor, "clearinventory", new String[]{"Actor", "confirm"}, messages));
            verify(messages, times(2)).send(actor, "utility.inventory-confirm",
                    Map.of("command", "/clearinventory Actor confirm"));
            verifyNoInteractions(scheduler);
            verify(actor, never()).getInventory();
        }
    }

    @Test void listRespectsOtherPluginsVisibilityAndDisabledNicknameModuleDoesNotRestore() {
        var actor=mock(Player.class);var hidden=mock(Player.class);when(actor.getUniqueId()).thenReturn(UUID.randomUUID());when(hidden.getUniqueId()).thenReturn(UUID.randomUUID());
        when(actor.canSee(hidden)).thenReturn(false);
        var config=new YamlConfiguration();var configs=mock(ConfigurationManager.class);when(configs.file(anyString())).thenReturn(config);
        var messages=mock(MessageService.class);var profiles=mock(com.dravorax.essentialsdx.user.PlayerProfileRepository.class);
        try(var bukkit=mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getOnlinePlayers).thenReturn(List.of(hidden));
            new PlayerCommands(profiles,new com.dravorax.essentialsdx.user.UserStateService(),configs,messages,mock(com.dravorax.essentialsdx.menu.HelpMenuController.class))
                    .list(new CommandContext(actor,"list",new String[]{},messages));
            verify(messages).send(actor,"player.list",Map.of("count",0,"players",""));
        }
        config.set("enabled",false);
        new NicknameCommands(profiles,new com.dravorax.essentialsdx.user.UserStateService(),configs,mock(PlatformScheduler.class),messages).applySaved(actor);
        verifyNoInteractions(profiles);verify(actor,never()).setDisplayName(anyString());verify(actor,never()).setPlayerListName(anyString());
    }
}
