package com.dravorax.essentialsdx.listener;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.moderation.PunishmentService;
import com.dravorax.essentialsdx.command.NicknameCommands;
import com.dravorax.essentialsdx.menu.WelcomeMenuController;
import com.dravorax.essentialsdx.storage.LocationRepository;
import com.dravorax.essentialsdx.teleport.TeleportCoordinator;
import com.dravorax.essentialsdx.region.RegionProviderRegistry;
import com.dravorax.essentialsdx.user.*;
import com.dravorax.essentialsdx.api.model.StoredLocation;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import org.bukkit.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.player.*;
import org.junit.jupiter.api.Test;

class BetaReliabilityListenerTest {
    @Test void joinRoutingRechecksRevisionDestinationAndPolicyThroughoutPreparation() {
        var configs=mock(ConfigurationManager.class);var spawn=new YamlConfiguration();spawn.set("first-join.enabled",true);
        var join=new YamlConfiguration();join.set("enabled",false);when(configs.file(anyString())).thenReturn(join);when(configs.file("modules/spawn/config.yml")).thenReturn(spawn);
        when(configs.revision()).thenReturn(1L);var player=mock(Player.class);var id=UUID.randomUUID();when(player.getUniqueId()).thenReturn(id);when(player.getName()).thenReturn("NewPlayer");
        var profiles=mock(PlayerProfileRepository.class);when(profiles.joinDurably(eq(id),anyString(),anyLong())).thenReturn(CompletableFuture.completedFuture(null));
        var locations=mock(LocationRepository.class);var target=mock(StoredLocation.class);when(locations.firstSpawn()).thenReturn(Optional.of(target));
        var scheduler=mock(PlatformScheduler.class);var tasks=new ArrayDeque<Runnable>();doAnswer(c->{tasks.add(c.getArgument(1));return null;}).when(scheduler).runLaterEntity(eq(player),any(),any(),anyLong());
        var travel=mock(TeleportCoordinator.class);var listener=new PlayerLifecycleListener(profiles,new UserStateService(),mock(NicknameCommands.class),configs,mock(MessageService.class),mock(WelcomeMenuController.class),scheduler,locations,travel);
        listener.onJoin(new PlayerJoinEvent(player,"joined"));tasks.remove().run();
        var guard=org.mockito.ArgumentCaptor.forClass(java.util.function.BooleanSupplier.class);
        verify(travel).requestImmediate(eq(player),eq(target),eq("first-join-spawn"),guard.capture());assertTrue(guard.getValue().getAsBoolean());
        when(configs.revision()).thenReturn(2L);assertFalse(guard.getValue().getAsBoolean());when(configs.revision()).thenReturn(1L);
        when(locations.firstSpawn()).thenReturn(Optional.of(mock(StoredLocation.class)));assertFalse(guard.getValue().getAsBoolean());when(locations.firstSpawn()).thenReturn(Optional.of(target));
        spawn.set("enabled",false);assertFalse(guard.getValue().getAsBoolean());spawn.set("enabled",true);
        spawn.set("first-join.enabled",false);assertFalse(guard.getValue().getAsBoolean());
    }
    @Test void freezePolicyCoversEveryNativeTeleportCauseAndCanBeExplicitlyDisabled() {
        var configs=mock(ConfigurationManager.class);var file=new YamlConfiguration();
        when(configs.file(anyString())).thenReturn(file);
        var punishments=mock(PunishmentService.class);var player=mock(Player.class);var id=UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);when(punishments.frozen(id)).thenReturn(true);
        when(punishments.teleportRestriction(id)).thenAnswer(c->file.getBoolean("prevent-frozen-movement",true)?"moderation.frozen":null);
        var world=mock(World.class);var listener=new ModerationListener(punishments,configs,mock(PlatformScheduler.class),mock(MessageService.class));
        for(var cause:PlayerTeleportEvent.TeleportCause.values()) {
            var event=new PlayerTeleportEvent(player,new Location(world,0,64,0),new Location(world,100,64,100),cause);
            listener.onTeleport(event);assertTrue(event.isCancelled(),cause.toString());
        }
        var portal=mock(PlayerPortalEvent.class);when(portal.getPlayer()).thenReturn(player);
        listener.onPortal(portal);verify(portal).setCancelled(true);
        file.set("prevent-frozen-movement",false);
        var event=new PlayerTeleportEvent(player,new Location(world,0,64,0),new Location(world,100,64,100),PlayerTeleportEvent.TeleportCause.COMMAND);
        listener.onTeleport(event);assertFalse(event.isCancelled());
    }
    @Test void disabledModerationDoesNotEnforceAnyRegisteredEvent() throws Exception {
        var configs=mock(ConfigurationManager.class);var file=new YamlConfiguration();file.set("enabled",false);
        when(configs.file(anyString())).thenReturn(file);var punishments=mock(PunishmentService.class);var player=mock(Player.class);
        var listener=new ModerationListener(punishments,configs,mock(PlatformScheduler.class),mock(MessageService.class));
        listener.onJoin(new PlayerJoinEvent(player,"join"));
        listener.onLogin(new AsyncPlayerPreLoginEvent("Player",java.net.InetAddress.getLoopbackAddress(),UUID.randomUUID()));
        var chat=new AsyncPlayerChatEvent(true,player,"text",new HashSet<>());listener.onChat(chat);assertFalse(chat.isCancelled());
        listener.onMove(new PlayerMoveEvent(player,new Location(null,0,64,0),new Location(null,2,64,0)));
        var teleport=new PlayerTeleportEvent(player,new Location(null,0,64,0),new Location(null,2,64,0));
        listener.onTeleport(teleport);assertFalse(teleport.isCancelled());verifyNoInteractions(punishments);
    }
    @Test void frozenPlayerCannotUsePluginTeleportToMoveAway() {
        var config=mock(ConfigurationManager.class);var file=new YamlConfiguration();file.set("prevent-frozen-movement",true);
        when(config.file(anyString())).thenReturn(file);var punishments=mock(PunishmentService.class);var player=mock(Player.class);var id=UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);when(punishments.frozen(id)).thenReturn(true);
        when(punishments.teleportRestriction(id)).thenReturn("moderation.frozen");
        var event=new PlayerTeleportEvent(player,new Location(mock(World.class),0,64,0),new Location(mock(World.class),100,64,100),PlayerTeleportEvent.TeleportCause.PLUGIN);
        new ModerationListener(punishments,config,mock(PlatformScheduler.class),mock(MessageService.class)).onTeleport(event);
        assertTrue(event.isCancelled(),"prevent-frozen-movement must also prevent teleport displacement");
    }
    @Test void disabledModerationModuleMustNotContinueBlockingMovement() {
        var config=mock(ConfigurationManager.class);var file=new YamlConfiguration();file.set("enabled",false);
        when(config.file(anyString())).thenReturn(file);var punishments=mock(PunishmentService.class);var player=mock(Player.class);var id=UUID.randomUUID();var world=mock(World.class);
        when(player.getUniqueId()).thenReturn(id);when(punishments.frozen(id)).thenReturn(true);
        var to=new Location(world,2,64,0);var event=new PlayerMoveEvent(player,new Location(world,0,64,0),to);
        new ModerationListener(punishments,config,mock(PlatformScheduler.class),mock(MessageService.class)).onMove(event);
        assertEquals(to,event.getTo(),"module enabled:false must disable live movement enforcement");
    }
    @Test void disablingFirstJoinRoutingBeforeDelayedCallbackMustPreventStaleTeleport() {
        var configs=mock(ConfigurationManager.class);var spawn=new YamlConfiguration();spawn.set("enabled",true);spawn.set("first-join.enabled",true);
        var join=new YamlConfiguration();join.set("enabled",false);when(configs.file(anyString())).thenReturn(join);when(configs.file("modules/spawn/config.yml")).thenReturn(spawn);
        var player=mock(Player.class);var id=UUID.randomUUID();when(player.getUniqueId()).thenReturn(id);when(player.getName()).thenReturn("NewPlayer");
        var profiles=mock(PlayerProfileRepository.class);when(profiles.joinDurably(eq(id),anyString(),anyLong())).thenReturn(CompletableFuture.completedFuture(null));
        var locations=mock(LocationRepository.class);var target=mock(StoredLocation.class);when(locations.firstSpawn()).thenReturn(Optional.of(target));
        var scheduler=mock(PlatformScheduler.class);var tasks=new ArrayList<Runnable>();doAnswer(c->{tasks.add(c.getArgument(1));return null;}).when(scheduler).runLaterEntity(eq(player),any(),any(),anyLong());
        var travel=mock(TeleportCoordinator.class);var listener=new PlayerLifecycleListener(profiles,new UserStateService(),mock(NicknameCommands.class),configs,mock(MessageService.class),mock(WelcomeMenuController.class),scheduler,locations,travel);
        listener.onJoin(new PlayerJoinEvent(player,"joined"));assertEquals(1,tasks.size());
        spawn.set("first-join.enabled",false);tasks.getFirst().run();
        verifyNoInteractions(travel);
    }
}
