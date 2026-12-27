package com.dravorax.essentialsdx.command;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

import com.dravorax.essentialsdx.api.model.StoredLocation;
import com.dravorax.essentialsdx.api.service.WarpService;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.teleport.TeleportCoordinator;
import com.dravorax.essentialsdx.user.PlayerProfileRepository;
import com.dravorax.essentialsdx.user.UserStateService;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import net.kyori.adventure.platform.bukkit.BukkitAudiences;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

/** Regression expectations promoted from the independent 0.3.3 red probes, with
 * positive controls and deferred-change checks. The old evidence stays intact. */
class AuditFixesRegressionTest {
    @Test void godIsSuspendedWithUtilityDisabledAndRestoredWhenEnabledWithoutRecipientPermission() {
        var configs=mock(ConfigurationManager.class);var yaml=new YamlConfiguration();yaml.set("enabled",false);
        when(configs.file(anyString())).thenReturn(yaml);
        var users=new UserStateService();var player=mock(Player.class);var id=UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);users.toggleGod(id);
        var damage=mock(EntityDamageEvent.class);when(damage.getEntity()).thenReturn(player);
        var listener=new com.dravorax.essentialsdx.listener.CoreListener(mock(JavaPlugin.class),
            mock(TeleportCoordinator.class),mock(com.dravorax.essentialsdx.api.service.TpaService.class),
            users,mock(com.dravorax.essentialsdx.region.RegionProviderRegistry.class),mock(PlatformScheduler.class),configs);
        listener.onDamage(damage);verify(damage,never()).setCancelled(true);
        yaml.set("enabled",true);listener.onDamage(damage);verify(damage).setCancelled(true);
        verify(player,never()).hasPermission(anyString());
    }

    @ParameterizedTest @ValueSource(strings={"definitelynotacolor","newline","bold","reset:foo","#f","#1234567","#zzzzzz","aqua\n"})
    void invalidNameColorNeverPersists(String input) { nicknameProbe("namecolor",input,false,false); }
    @ParameterizedTest @ValueSource(strings={"aqua","DARK_AQUA","green","reset"})
    void legitimateNamedColorAndResetStillPersist(String input) { nicknameProbe("namecolor",input,true,false); }
    @Test void hexNameColorStillWorksWhenRgbEnabled() { nicknameProbe("namecolor","#12AbEf",true,true); }
    @Test void hexNameColorIsBlockedWhenRgbDisabled() { nicknameProbe("namecolor","#12AbEf",false,false); }
    @ParameterizedTest @ValueSource(strings={"&x&f&f&0&0&0&0Alice","&X&F&F&0&0&0&0Alice","&#ff0000Alice","§x§f§f§0§0§0§0Alice","<#ff0000>Alice","<color:#ff0000>Alice"})
    void disabledRgbRejectsAllSupportedHexForms(String input) { nicknameProbe("nick",input,false,false); }
    @ParameterizedTest @ValueSource(strings={"&x&f&f&0&0&0&0Alice","<#ff0000>Alice"})
    void enabledRgbPositiveControl(String input) { nicknameProbe("nick",input,true,true); }
    @Test void legacyNamedColorRemainsAllowedWithoutRgb() { nicknameProbe("nick","&aAlice",true,false); }
    @ParameterizedTest @ValueSource(strings={"<newline>Alice","Alice\nBob","Alice\tBob"})
    void nicknameControlCharactersAreRejected(String input) { nicknameProbe("nick",input,false,true); }

    private void nicknameProbe(String command,String input,boolean persist,boolean rgb) {
        var configs=mock(ConfigurationManager.class);var yaml=new YamlConfiguration();
        yaml.set("allow-rgb",rgb);yaml.set("allow-placeholderapi",false);yaml.set("typography.small-caps",false);
        when(configs.file(anyString())).thenReturn(yaml);when(configs.revision()).thenReturn(1L);
        var scheduler=mock(PlatformScheduler.class);var player=mock(Player.class);var id=UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);when(player.getName()).thenReturn("Alice");when(player.getDisplayName()).thenReturn("Alice");
        when(player.isOnline()).thenReturn(true);when(player.hasPermission(anyString())).thenReturn(true);
        doAnswer(call->{call.<Runnable>getArgument(1).run();return null;}).when(scheduler).runEntity(eq(player),any(),any());
        var profiles=mock(PlayerProfileRepository.class);when(profiles.nicknameDurably(any(),anyString(),any())).thenReturn(CompletableFuture.completedFuture(null));
        var plugin=mock(JavaPlugin.class);
        try(var factory=mockStatic(BukkitAudiences.class)) {
            factory.when(()->BukkitAudiences.create(plugin)).thenReturn(mock(BukkitAudiences.class,RETURNS_DEEP_STUBS));
            try(var messages=new MessageService(plugin,configs)) {
                var commands=new NicknameCommands(profiles,new UserStateService(),configs,scheduler,messages);
                var context=new CommandContext(player,command,new String[]{input},messages);
                if(command.equals("namecolor"))commands.nameColor(context);else commands.nick(context);
                if(persist)verify(profiles).nicknameDurably(eq(id),eq("Alice"),nullable(String.class));
                else verify(profiles,never()).nicknameDurably(any(),anyString(),any());
            }
        }
    }

    @Test void textListsAndAutomaticSelectionRespectCuratedWarpDiscoveryButDirectTypingStillWorks() {
        var configs=mock(ConfigurationManager.class);var yaml=new YamlConfiguration();
        yaml.set("open-menu-when-no-name",false);yaml.set("show-unlisted",false);yaml.createSection("destinations");
        when(configs.file(anyString())).thenReturn(yaml);
        var warps=mock(WarpService.class);var destination=new StoredLocation("world",0,65,0,0,0,null,null);
        when(warps.list()).thenReturn(Map.of("secretmarket",destination));when(warps.find("secretmarket")).thenReturn(Optional.of(destination));
        var player=mock(Player.class);when(player.hasPermission(anyString())).thenReturn(true);
        var messages=mock(MessageService.class);var teleports=mock(TeleportCoordinator.class);
        var commands=new DestinationCommands(null,null,warps,null,teleports,null,null,null,null,messages,configs,null);
        commands.listWarps(new CommandContext(player,"warps",new String[0],messages));
        commands.warp(new CommandContext(player,"warp",new String[0],messages));
        verify(messages,never()).send(eq(player),eq("warps.list"),anyMap());verifyNoInteractions(teleports);
        commands.warp(new CommandContext(player,"warp",new String[]{"secretmarket"},messages));
        verify(teleports).request(eq(player),eq(destination),eq("warp"),any(BooleanSupplier.class));
        clearInvocations(teleports);yaml.set("destinations.secretmarket.enabled",true);
        commands.warp(new CommandContext(player,"warp",new String[0],messages));
        verify(teleports).request(eq(player),eq(destination),eq("warp"),any(BooleanSupplier.class));
        commands.listWarps(new CommandContext(player,"warps",new String[0],messages));
        verify(messages).send(player,"warps.list",Map.of("warps","secretmarket"));
    }

    @Test void hubWarpChecksModuleCommandAndDestinationPolicyAtAdmissionAndDeferredCommit() {
        var configs=mock(ConfigurationManager.class);var hub=new YamlConfiguration();var warp=new YamlConfiguration();var menu=new YamlConfiguration();
        hub.set("mode","WARP");hub.set("warp-name","hub");
        when(configs.file("modules/hub/config.yml")).thenReturn(hub);
        when(configs.file("modules/warps/config.yml")).thenReturn(warp);
        when(configs.file("modules/warps/menu.yml")).thenReturn(menu);
        var warps=mock(WarpService.class);var location=new StoredLocation("world",0,65,0,0,0,null,null);
        when(warps.find("hub")).thenReturn(Optional.of(location));
        var teleports=mock(TeleportCoordinator.class);var messages=mock(MessageService.class);var player=mock(Player.class);
        var commands=new HubCommands(mock(JavaPlugin.class),configs,null,warps,teleports,messages);
        var context=new CommandContext(player,"hub",new String[0],messages);
        for(String key:List.of("enabled","commands.warp")) {
            warp.set(key,false);commands.hub(context);verifyNoInteractions(teleports);warp.set(key,true);
        }
        menu.set("destinations.hub.enabled",false);commands.hub(context);verifyNoInteractions(teleports);
        menu.set("destinations.hub.enabled",true);menu.set("destinations.hub.permission","hub.vip");
        commands.hub(context);verifyNoInteractions(teleports);
        when(player.hasPermission("hub.vip")).thenReturn(true);commands.hub(context);
        var guard=ArgumentCaptor.forClass(BooleanSupplier.class);
        verify(teleports).request(eq(player),eq(location),eq("hub"),guard.capture());
        assertTrue(guard.getValue().getAsBoolean()); // /hub replaces the base /warp permission.
        for(String key:List.of("enabled","commands.warp")) {
            warp.set(key,false);assertFalse(guard.getValue().getAsBoolean());warp.set(key,true);
        }
        when(player.hasPermission("hub.vip")).thenReturn(false);assertFalse(guard.getValue().getAsBoolean());
        when(player.hasPermission("hub.vip")).thenReturn(true);
        menu.set("destinations.hub.enabled",false);assertFalse(guard.getValue().getAsBoolean());menu.set("destinations.hub.enabled",true);
        hub.set("mode","SPAWN");assertFalse(guard.getValue().getAsBoolean());hub.set("mode","WARP");
        hub.set("warp-name","other");assertFalse(guard.getValue().getAsBoolean());hub.set("warp-name","hub");
        when(warps.find("hub")).thenReturn(Optional.empty());assertFalse(guard.getValue().getAsBoolean());
    }
}
