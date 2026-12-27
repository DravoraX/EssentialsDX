package com.dravorax.essentialsdx.access;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.net.InetAddress;
import java.nio.file.Path;
import java.util.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AccessControllerTest {
    @TempDir Path root;
    @Test void namesWorkBeforeFirstJoinAndDoNotBypassIpBans() throws Exception {
        var configs=mock(ConfigurationManager.class);var file=new YamlConfiguration();when(configs.file(anyString())).thenReturn(file);
        var messages=mock(MessageService.class);when(messages.legacy(anyString(),anyMap())).thenReturn("Blocked");
        try(var repository=new AccessRepository(root.resolve("names.sqlite"))) {
            repository.allowName("NewPlayer",true,"Console").join();repository.maintenance(true,"Upgrade","Console").join();
            var controller=new AccessController(repository,configs,mock(PlatformScheduler.class),messages);
            var event=mock(AsyncPlayerPreLoginEvent.class);when(event.getUniqueId()).thenReturn(UUID.randomUUID());
            when(event.getName()).thenReturn("NEWPLAYER");when(event.getAddress()).thenReturn(InetAddress.getLoopbackAddress());
            controller.onLogin(event);verify(event,never()).disallow(any(AsyncPlayerPreLoginEvent.Result.class),anyString());
            repository.ban(UUID.randomUUID(),InetAddress.getLoopbackAddress().getAddress(),0,"Repeated attacks","Console").join();
            controller.onLogin(event);verify(event).disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER,"Blocked");
        }
    }
    @Test void asyncLoginUsesUuidAllowlistNotUnsafePermissionProviderReads() throws Exception {
        UUID owner = UUID.randomUUID(); var messages=mock(MessageService.class); var configs=mock(ConfigurationManager.class);
        var yaml=new YamlConfiguration(); yaml.set("enabled",true); yaml.set("allowed-uuids",List.of());
        when(configs.file(anyString())).thenReturn(yaml); when(messages.legacy(anyString(),anyMap())).thenReturn("Policy refusal");
        try(var repository=new AccessRepository(root.resolve("access.sqlite"))) {
            repository.allow(owner,true,"Console").join(); repository.maintenance(true,"Storage upgrade","Console").join();
            var controller=new AccessController(repository,configs,mock(PlatformScheduler.class),messages);
            var blocked=mock(AsyncPlayerPreLoginEvent.class); when(blocked.getUniqueId()).thenReturn(UUID.randomUUID()); when(blocked.getAddress()).thenReturn(InetAddress.getLoopbackAddress());
            controller.onLogin(blocked); verify(blocked).disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER,"Policy refusal");
            var allowed=mock(AsyncPlayerPreLoginEvent.class); when(allowed.getUniqueId()).thenReturn(owner); when(allowed.getAddress()).thenReturn(InetAddress.getLoopbackAddress());
            controller.onLogin(allowed); verify(allowed,never()).disallow(any(AsyncPlayerPreLoginEvent.Result.class),anyString());
        }
    }
    @Test void ipPolicyDoesNotGetBypassedByMaintenanceAllowlistAndDisabledModuleStopsEnforcement() throws Exception {
        UUID owner=UUID.randomUUID(); var messages=mock(MessageService.class); var configs=mock(ConfigurationManager.class);
        var maintenance=new YamlConfiguration(); maintenance.set("enabled",true); maintenance.set("allowed-uuids",List.of(owner.toString()));
        var bans=new YamlConfiguration(); bans.set("enabled",true);
        when(configs.file(AccessController.MAINTENANCE)).thenReturn(maintenance); when(configs.file(AccessController.IP_BANS)).thenReturn(bans);
        when(messages.legacy(anyString(),anyMap())).thenReturn("Connection blocked");
        try(var repository=new AccessRepository(root.resolve("access.sqlite"))) {
            repository.ban(owner,InetAddress.getLoopbackAddress().getAddress(),0,"Repeated attack attempts","Console").join();
            var controller=new AccessController(repository,configs,mock(PlatformScheduler.class),messages);
            var event=mock(AsyncPlayerPreLoginEvent.class); when(event.getUniqueId()).thenReturn(owner); when(event.getAddress()).thenReturn(InetAddress.getLoopbackAddress());
            controller.onLogin(event); verify(event).disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER,"Connection blocked");
            bans.set("enabled",false); clearInvocations(event); controller.onLogin(event); verify(event,never()).disallow(any(AsyncPlayerPreLoginEvent.Result.class),anyString());
        }
    }
}
