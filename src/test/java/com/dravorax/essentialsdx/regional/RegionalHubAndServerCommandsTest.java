package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

class RegionalHubAndServerCommandsTest {
    @Test void hubSpawnUsesTheExplicitCardAndRechecksConfiguration() throws Exception {
        var f = new Fixture();
        f.hubConfig.set("regional-spawn-destination", "eu-overworld");
        var guard = new AtomicReference<BooleanSupplier>();
        doAnswer(call -> { guard.set(call.getArgument(3)); return null; }).when(f.spawns).go(any(), eq("HUB"), any(), any());
        f.hub.command(f.context("hub"));
        verify(f.spawns).go(eq(f.player), eq("HUB"), eq(f.settings.destinations().get("eu-overworld")), any());
        assertTrue(guard.get().getAsBoolean());
        f.spawnConfig.set("commands.spawn", false);
        assertFalse(guard.get().getAsBoolean());
        f.spawnConfig.set("commands.spawn", true);
        f.hubConfig.set("regional-spawn-destination", "sa-overworld");
        assertFalse(guard.get().getAsBoolean());
    }

    @Test void hubWarpUsesOnlyTheReviewedModuleChoiceAndRejectsProxyAndUnsetSpawn() throws Exception {
        var f = new Fixture();
        f.hub.command(f.context("hub"));
        verify(f.travel).say(eq(f.player), eq("hub-spawn-missing"), anyString());
        f.hubConfig.set("mode", "PROXY");
        f.hub.command(f.context("hub"));
        verify(f.travel).say(eq(f.player), eq("hub-proxy-unavailable"), anyString());
        verify(f.player, never()).sendPluginMessage(any(), anyString(), any());
        verify(f.spawns, never()).go(any(), eq("HUB"), any(), any());
        verifyNoInteractions(f.warps);

        f.hubConfig.set("mode", "WARP");
        f.hubConfig.set("warp-name", "network-lobby");
        var guard = new AtomicReference<BooleanSupplier>();
        doAnswer(call -> { guard.set(call.getArgument(2)); return null; }).when(f.warps).hub(any(), anyString(), any());
        f.hub.command(f.context("hub"));
        verify(f.warps).hub(eq(f.player), eq("network-lobby"), any());
        assertTrue(guard.get().getAsBoolean());
        f.hubConfig.set("warp-name", "other");
        assertFalse(guard.get().getAsBoolean());
    }

    @Test void serverOnlyOffersExplicitAccessibleAliasesAndNeverSendsProxyMessages() throws Exception {
        var f = new Fixture();
        f.networkConfig.set("servers", List.of("raw"));
        f.networkConfig.set("allow-any-server", true);
        f.networkConfig.set("regional-destinations.lobby", "eu-overworld");
        f.networkConfig.set("regional-destinations.stale", "missing-card");
        f.networkConfig.set("regional-destinations.locked", "sa-overworld");
        f.networkConfig.set("regional-destinations.invalid", true);
        when(f.player.hasPermission("edx.test.sa")).thenReturn(false);
        assertEquals(List.of("lobby"), f.servers.complete(f.context("server", "")));
        f.servers.command(f.context("server", "raw"));
        f.servers.command(f.context("server", "locked"));
        verify(f.travel, times(2)).say(eq(f.player), eq("server-alias-unavailable"), anyString());
        verify(f.spawns, never()).go(any(), eq("SERVER"), any(), any());

        var guard = new AtomicReference<BooleanSupplier>();
        doAnswer(call -> { guard.set(call.getArgument(3)); return null; }).when(f.spawns).go(any(), eq("SERVER"), any(), any());
        f.servers.command(f.context("server", "LOBBY"));
        verify(f.spawns).go(eq(f.player), eq("SERVER"), eq(f.settings.destinations().get("eu-overworld")), any());
        assertTrue(guard.get().getAsBoolean());
        f.networkConfig.set("commands.server", false);
        assertFalse(guard.get().getAsBoolean());
        f.networkConfig.set("commands.server", true);
        f.networkConfig.set("regional-destinations.lobby", "sa-overworld");
        assertFalse(guard.get().getAsBoolean());
        verify(f.player, never()).sendPluginMessage(any(), anyString(), any());
    }

    private static final class Fixture {
        final ConfigurationManager configs = mock(ConfigurationManager.class);
        final MessageService messages = mock(MessageService.class);
        final RegionalTravel travel = mock(RegionalTravel.class);
        final RegionalSpawns spawns = mock(RegionalSpawns.class);
        final RegionalWarps warps = mock(RegionalWarps.class);
        final PlatformScheduler scheduler = mock(PlatformScheduler.class);
        final Player player = mock(Player.class);
        final YamlConfiguration hubConfig = new YamlConfiguration();
        final YamlConfiguration spawnConfig = new YamlConfiguration();
        final YamlConfiguration networkConfig = new YamlConfiguration();
        final RegionalSettings settings;
        final RegionalHubCommands hub;
        final RegionalServerCommands servers;

        Fixture() throws Exception {
            var regional = RegionalSettingsTest.defaults();
            regional.set("enabled", true);
            regional.set("destinations.eu-overworld.enabled", true);
            regional.set("destinations.sa-overworld.enabled", true);
            regional.set("destinations.sa-overworld.permission", "edx.test.sa");
            settings = RegionalSettings.parse(regional);
            for (var path : Map.of(RegionalSettings.FILE, regional, RegionalHubCommands.CONFIG, hubConfig,
                    "modules/spawn/config.yml", spawnConfig, "modules/network/config.yml", networkConfig).entrySet()) {
                when(configs.file(path.getKey())).thenReturn(path.getValue());
            }
            when(player.isOnline()).thenReturn(true);
            when(player.hasPermission(anyString())).thenReturn(true);
            doAnswer(call -> { call.<Runnable>getArgument(1).run(); return null; }).when(scheduler).runEntity(any(), any(), any());
            hub = new RegionalHubCommands(settings, configs, scheduler, messages, travel, warps, spawns);
            servers = new RegionalServerCommands(settings, configs, scheduler, messages, travel, spawns);
        }

        CommandContext context(String command, String... args) { return new CommandContext(player, command, args, messages); }
    }
}
