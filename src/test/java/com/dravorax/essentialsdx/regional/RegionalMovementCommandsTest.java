package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

class RegionalMovementCommandsTest {
    @Test void clipsTheRayBeforeAnUnownedChunkAndRetainsReachableBlocks() {
        var start = new Location(null, 14, 65, 8);
        double distance = RegionalMovementCommands.readableRayLength(start, new Vector(1, 0, 0), 12,
                (x, z) -> x == 0 && z == 0);
        assertTrue(distance > 1.9 && distance < 2);

        var negative = new Location(null, -14, 65, -8);
        assertEquals(distance, RegionalMovementCommands.readableRayLength(negative, new Vector(-1, 0, 0), 12,
                (x, z) -> x == -1 && z == -1), 1.0e-9);
    }

    @Test void verifiesCornerAndEdgeChunksWithoutRequiringUnrelatedChunks() {
        var diagonal = new Vector(1, 0, 1).normalize();
        var origin = new Location(null, 1, 65, 1);
        double truncated = RegionalMovementCommands.readableRayLength(origin, diagonal, 30, (x, z) -> x == z);
        assertTrue(truncated < Math.hypot(15, 15));
        assertEquals(60, RegionalMovementCommands.readableRayLength(origin, diagonal, 60, (x, z) -> Math.abs(x - z) <= 1));
        assertEquals(0, RegionalMovementCommands.readableRayLength(new Location(null, 16, 65, 8),
                new Vector(0, 1, 0), 12, (x, z) -> x == 1));
    }

    @Test void topReadsHeightOnlyOnAnOwnedLoadedColumnAndHonorsItsSearchLimit() {
        var f = new Fixture("top");
        when(f.world.getHighestBlockYAt(8, 8)).thenReturn(85);
        f.run();
        verify(f.world, never()).getHighestBlockYAt(anyInt(), anyInt());
        when(f.scheduler.ownsChunk(f.world, 0, 0)).thenReturn(true);
        f.run();
        verify(f.world, never()).getHighestBlockYAt(anyInt(), anyInt());
        when(f.world.isChunkLoaded(0, 0)).thenReturn(true);
        f.config.set("top-search-height", 10);
        f.run();
        verify(f.travel, never()).moveLocal(any(), anyString(), any());
        f.config.set("top-search-height", 30);
        f.run();
        verify(f.travel).moveLocal(f.player, "top", new Location(f.world, 8.5, 86, 8.5));
    }

    @Test void jumpUsesTheClippedRangeAndPreservesThePlayersView() {
        var f = new Fixture("jump");
        when(f.player.getLocation()).thenReturn(new Location(f.world, 14, 65, 8, -90, 0));
        when(f.player.getEyeLocation()).thenReturn(new Location(f.world, 14, 66.62, 8, -90, 0));
        when(f.scheduler.ownsChunk(f.world, 0, 0)).thenReturn(true);
        when(f.world.isChunkLoaded(0, 0)).thenReturn(true);
        var block = mock(Block.class);
        when(block.getX()).thenReturn(15);
        when(block.getY()).thenReturn(66);
        when(block.getZ()).thenReturn(8);
        when(f.world.rayTraceBlocks(any(), any(), doubleThat(length -> length > 1.9 && length < 2),
                eq(FluidCollisionMode.NEVER), eq(false))).thenReturn(new RayTraceResult(new Vector(15, 66.62, 8), block, BlockFace.WEST));
        f.run();
        verify(f.travel).moveLocal(f.player, "jump", new Location(f.world, 15.5, 67, 8.5, -90, 0));
        verify(f.world, never()).isChunkLoaded(1, 0);
    }

    private static final class Fixture {
        final RegionalTravel travel = mock(RegionalTravel.class);
        final PlatformScheduler scheduler = mock(PlatformScheduler.class);
        final ConfigurationManager configs = mock(ConfigurationManager.class);
        final MessageService messages = mock(MessageService.class);
        final YamlConfiguration config = new YamlConfiguration();
        final Player player = mock(Player.class);
        final World world = mock(World.class);
        final String command;
        final RegionalMovementCommands commands;

        Fixture(String command) {
            this.command = command;
            commands = new RegionalMovementCommands(travel, scheduler, configs, messages);
            when(configs.file("modules/utility/config.yml")).thenReturn(config);
            when(travel.canMove(player, command)).thenReturn(true);
            when(player.getLocation()).thenReturn(new Location(world, 8.5, 65, 8.5));
            when(world.getMinHeight()).thenReturn(-64);
            when(world.getMaxHeight()).thenReturn(320);
            doAnswer(call -> { call.<Runnable>getArgument(1).run(); return null; }).when(scheduler).runEntity(eq(player), any(), any());
        }

        void run() { assertTrue(commands.command(command, new CommandContext(player, command, new String[0], messages))); }
    }
}
