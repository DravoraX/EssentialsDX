package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.command.CommandRegistry;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.module.ModuleManager.Module;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.entity.Player;
import org.bukkit.permissions.Permission;
import org.bukkit.plugin.PluginDescriptionFile;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;

class RegionalAdminCommandsTest {
    @Test void statusRemainsWithWorkerAndOtherActionsRequireTheirOwnPermission() {
        var f = new Fixture();
        assertFalse(f.admin.execute(f.context()));
        assertFalse(f.admin.execute(f.context("status")));
        assertEquals(List.of("status", "help"), f.admin.suggestions(f.context()));
        assertTrue(f.admin.execute(f.context("debug")));
        verify(f.messages).send(f.viewer, "error.no-permission");
        verify(f.scheduler, never()).pendingTasks();
    }

    @Test void permissionsInspectionUsesLiveTargetPermissionsAndChecksTheOtherPlayerNode() {
        var f = new Fixture();
        f.prepareInspector();
        f.admin.execute(f.context("permissions", "check", "Target", "/gmc", "others"));
        verify(f.target, never()).hasPermission(any(String.class));
        f.entity.remove().run();
        verify(f.target).hasPermission("essentialsdx.command.gmc");
        verify(f.target).hasPermission("essentialsdx.command.gmc.others");
        f.entity.remove().run();
        verify(f.messages).sendRaw(eq(f.viewer), contains("BLOCKED"), argThat(values ->
                "essentialsdx.command.gmc.others".equals(values.get("detail"))));
    }

    @Test void permissionsInspectionDiscardsResponseIfStaffPermissionWasRevoked() {
        var f = new Fixture();
        f.prepareInspector();
        f.admin.execute(f.context("permissions", "check", "Target", "/gmc"));
        f.entity.remove().run();
        when(f.viewer.hasPermission("essentialsdx.admin.permissions")).thenReturn(false);
        f.entity.remove().run();
        verify(f.messages, never()).sendRaw(eq(f.viewer), any(String.class), any());
    }

    @Test void configurationPreviewRunsOffThreadAndConfirmationNeverAppliesWorkerConfig() {
        var f = new Fixture();
        when(f.viewer.hasPermission("essentialsdx.admin.reload")).thenReturn(true);
        var review = mock(ConfigurationManager.ReviewedState.class);
        when(review.changes()).thenReturn(List.of("modules/multiregion/config.yml:postgresql.password"));
        when(f.configs.prepareReview()).thenReturn(review);
        f.admin.execute(f.context("reload", "preview"));
        verify(f.configs, never()).prepareReview();
        f.async.remove().run();
        verify(f.configs).prepareReview();
        f.entity.remove().run();
        verify(f.messages).sendRaw(eq(f.viewer), contains("<detail>"), argThat(values ->
                "modules/multiregion/config.yml:postgresql.password".equals(values.get("detail"))));
        f.admin.execute(f.context("reload", "confirm"));
        verify(f.configs, never()).applyReviewedReload(any());
    }

    @Test void doctorOnlySuggestsLiveRtpDestinationsForAuthorizedStaff() {
        var f = new Fixture();
        assertEquals(List.of(), f.admin.suggestions(f.context("doctor", "rtp", "")));
        when(f.viewer.hasPermission("essentialsdx.admin.doctor")).thenReturn(true);
        assertEquals(List.of("nether"), f.admin.suggestions(f.context("doctor", "rtp", "")));
    }

    @Test void doctorExplainsMissingRegionalWorldUsingCorrectConfigurationFile() {
        var f = new Fixture();
        when(f.viewer.hasPermission("essentialsdx.admin.doctor")).thenReturn(true);
        when(f.commands.access("rtp")).thenReturn(Optional.of(new CommandRegistry.CommandAccess(
                "rtp", "essentialsdx.command.rtp", Module.RTP, true, true)));
        f.admin.execute(f.context("doctor", "rtp", "nether"));
        verify(f.server, never()).getWorld(any(String.class));
        f.global.remove().run();
        verify(f.server).getWorld("world_nether");
        f.entity.remove().run();
        verify(f.messages).sendRaw(eq(f.viewer), any(String.class), argThat(values ->
                String.valueOf(values.get("value")).contains("modules/multiregion/config.yml → worlds.nether")));
    }

    @Test void doctorExplainsHeightAndBorderFailuresWithoutReadingChunks() {
        var f = new Fixture();
        when(f.viewer.hasPermission("essentialsdx.admin.doctor")).thenReturn(true);
        when(f.commands.access("rtp")).thenReturn(Optional.of(new CommandRegistry.CommandAccess(
                "rtp", "essentialsdx.command.rtp", Module.RTP, true, true)));
        World world = mock(World.class);
        WorldBorder border = mock(WorldBorder.class);
        when(f.server.getWorld("world_nether")).thenReturn(world);
        when(world.getMaxHeight()).thenReturn(20);
        when(world.getWorldBorder()).thenReturn(border);
        when(border.getCenter()).thenReturn(new Location(world, 5_000.0, 0.0, 5_000.0));
        when(border.getSize()).thenReturn(100.0);
        f.admin.execute(f.context("doctor", "rtp", "nether"));
        f.global.remove().run();
        f.entity.remove().run();
        verify(f.messages).sendRaw(eq(f.viewer), any(String.class), argThat(values ->
                String.valueOf(values.get("value")).contains("height range misses usable world heights")));
        verify(f.messages).sendRaw(eq(f.viewer), any(String.class), argThat(values ->
                String.valueOf(values.get("value")).contains("search area is outside the world border")));
        verify(world, never()).getChunkAt(0, 0);
    }

    private static final class Fixture {
        final JavaPlugin plugin = mock(JavaPlugin.class);
        final Server server = mock(Server.class);
        final Player viewer = mock(Player.class);
        final Player target = mock(Player.class);
        final ConfigurationManager configs = mock(ConfigurationManager.class);
        final PlatformScheduler scheduler = mock(PlatformScheduler.class);
        final CommandRegistry commands = mock(CommandRegistry.class);
        final MessageService messages = mock(MessageService.class);
        final Queue<Runnable> entity = new ArrayDeque<>();
        final Queue<Runnable> async = new ArrayDeque<>();
        final Queue<Runnable> global = new ArrayDeque<>();
        final RegionalAdminCommands admin;

        Fixture() {
            var description = mock(PluginDescriptionFile.class);
            when(description.getPermissions()).thenReturn(List.of(new Permission("essentialsdx.command.gmc.others")));
            when(plugin.getDescription()).thenReturn(description);
            when(plugin.getServer()).thenReturn(server);
            when(viewer.hasPermission("essentialsdx.regional.status")).thenReturn(true);
            when(viewer.isOnline()).thenReturn(true);
            doAnswer(call -> { entity.add(call.getArgument(1)); return null; }).when(scheduler)
                    .runEntity(any(), any(), any());
            doAnswer(call -> { async.add(call.getArgument(0)); return null; }).when(scheduler)
                    .runAsync(any(), any());
            doAnswer(call -> { global.add(call.getArgument(0)); return null; }).when(scheduler)
                    .runGlobal(any(), any());
            var point = new RegionalSettings.Point("nether", 0, 64, 0, 0, 0);
            var choice = new RegionalSettings.Destination("nether", "eu", "Nether", "NETHERRACK", "",
                    point, "nether", -1000, 1000, -1000, 1000, 64, 120, true);
            var settings = new RegionalSettings(true, "eu-1", Set.of("eu"), Map.of("nether", "world_nether"),
                    Map.of("nether", choice), 8, 30, 0, 0, "TITLE", false, false);
            admin = new RegionalAdminCommands(plugin, configs, scheduler, messages, commands, settings, "1.5", () -> true);
        }

        void prepareInspector() {
            when(viewer.hasPermission("essentialsdx.admin.permissions")).thenReturn(true);
            when(server.getPlayerExact("Target")).thenReturn(target);
            when(target.isOnline()).thenReturn(true);
            when(target.getName()).thenReturn("Target");
            when(target.hasPermission("essentialsdx.command.gmc")).thenReturn(true);
            when(commands.access("/gmc")).thenReturn(Optional.of(new CommandRegistry.CommandAccess(
                    "gmc", "essentialsdx.command.gmc", Module.UTILITY, true, true)));
        }

        CommandContext context(String... arguments) {
            return new CommandContext(viewer, "edx", arguments, messages);
        }
    }
}
