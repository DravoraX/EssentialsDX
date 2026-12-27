package com.dravorax.essentialsdx.teleport;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.VoxelShape;
import org.junit.jupiter.api.Test;

class SafetyValidatorTest {
    @Test void witherRoseOnOtherwiseSafeGroundIsRejected() {
        var terrain = new Terrain(); terrain.put(100, 64, 200, Material.WITHER_ROSE);
        assertFalse(terrain.safe(terrain.at(100.5, 64, 200.5)));
    }
    @Test void translatedCollisionBoxesSupportNormalGroundButNotFloatingAir() {
        var t = new Terrain(); assertTrue(t.safe(t.at(100.5, 64, 200.5)));
        t.put(100, 63, 200, Material.AIR);
        assertFalse(t.safe(t.at(100.5, 64, 200.5)));
    }
    @Test void slabCarpetAndSnowUseTheirActualSurfaceHeight() {
        for (double height : List.of(0.5, 0.0625, 0.25)) {
            var t = new Terrain(); t.put(100, 64, 200, Material.OAK_SLAB, new BoundingBox(0, 0, 0, 1, height, 1));
            assertTrue(t.safe(t.at(100.5, 64 + height, 200.5)), "fractional height " + height);
            assertFalse(t.safe(t.at(100.5, 64, 200.5)), "inside supporting shape");
        }
    }
    @Test void stairsTestEveryPartRatherThanOneApproximateBox() {
        var t = new Terrain(); t.put(100, 64, 200, Material.OAK_STAIRS,
                new BoundingBox(0, 0, 0, 1, .5, 1), new BoundingBox(.5, .5, 0, 1, 1, 1));
        assertTrue(t.safe(t.at(100.2, 64.5, 200.5)));
        assertFalse(t.safe(t.at(100.4, 64.5, 200.5)));
        assertTrue(t.safe(t.at(100.75, 65, 200.5)));
    }
    @Test void tallFenceSupportAndOpenDoorGapAreHandled() {
        var t = new Terrain(); t.put(100, 63, 200, Material.OAK_FENCE, new BoundingBox(.375, 0, .375, .625, 1.5, .625));
        assertTrue(t.safe(t.at(100.5, 64.5, 200.5)));
        var door = new Terrain(); door.put(100, 64, 200, Material.OAK_DOOR, new BoundingBox(0, 0, 0, .1875, 1, 1));
        assertTrue(door.safe(door.at(100.65, 64, 200.5)));
        assertFalse(door.safe(door.at(100.25, 64, 200.5)));
    }
    @Test void nearbyWallAndCeilingIntersectTheWholePlayerBody() {
        var t = new Terrain(); t.put(101, 64, 200, Material.STONE, Terrain.CUBE);
        assertFalse(t.safe(t.at(100.85, 64, 200.5)));
        assertTrue(t.safe(t.at(100.5, 64, 200.5)));
        t.put(100, 65, 200, Material.STONE, Terrain.CUBE);
        assertFalse(t.safe(t.at(100.5, 64, 200.5)));
    }
    @Test void projectingShapeFromANeighbourAlsoBlocksArrival() {
        var t = new Terrain(); t.put(101, 64, 200, Material.MOVING_PISTON, new BoundingBox(-.4, 0, 0, 1, 1, 1));
        assertFalse(t.safe(t.at(100.5, 64, 200.5)));
    }
    @Test void waterLavaHazardsAndPortalsAreRejected() {
        for (Material material : List.of(Material.WATER, Material.LAVA, Material.FIRE, Material.POWDER_SNOW,
                Material.SWEET_BERRY_BUSH, Material.NETHER_PORTAL, Material.END_GATEWAY)) {
            var t = new Terrain(); t.put(100, 64, 200, material);
            assertFalse(t.safe(t.at(100.5, 64, 200.5)), material.name());
        }
        var t = new Terrain(); t.put(100, 63, 200, Material.MAGMA_BLOCK, Terrain.CUBE);
        assertFalse(t.safe(t.at(100.5, 64, 200.5)));
    }
    @Test void waterloggedFluidMustNotReachThePlayersBody() {
        var t = new Terrain(); var water = mock(Waterlogged.class); when(water.isWaterlogged()).thenReturn(true);
        var slab = t.put(100, 64, 200, Material.OAK_SLAB, new BoundingBox(0, 0, 0, 1, .5, 1));
        when(slab.getBlockData()).thenReturn(water); assertFalse(t.safe(t.at(100.5, 64.5, 200.5)));
        var top = new Terrain(); var topSlab = top.put(100, 63, 200, Material.OAK_SLAB, new BoundingBox(0, .5, 0, 1, 1, 1));
        when(topSlab.getBlockData()).thenReturn(water); assertTrue(top.safe(top.at(100.5, 64, 200.5)));
    }
    @Test void unloadedOrForeignNeighbourPreventsAllBlockReads() {
        for (boolean foreign : List.of(false, true)) {
            var t = new Terrain(); Location edge = t.at(16, 64, 16);
            when(t.world.isChunkLoaded(0, 0)).thenReturn(foreign);
            assertFalse(t.safety.safe(edge, SafetyValidator.Dimensions.STANDING, (x, z) -> !foreign || x != 0 || z != 0));
            verify(t.world, never()).getBlockAt(anyInt(), anyInt(), anyInt());
        }
    }
    @Test void borderAppliesToFullBodyAndWorldHeightIncludesHeadroom() {
        var t = new Terrain(); when(t.border.getSize()).thenReturn(20.0);
        assertFalse(t.safe(t.at(9.9, 64, 0))); assertTrue(t.safe(t.at(9.5, 64, 0)));
        when(t.border.getSize()).thenReturn(60_000_000.0);
        assertFalse(t.safe(t.at(100.5, 319, 200.5))); assertFalse(t.safe(t.at(100.5, -65, 200.5)));
        assertFalse(t.safe(t.at(Double.NaN, 64, 0)));
    }
    @Test void recoveryIsBoundedNearestFirstAndPreservesSavedCoordinates() {
        var t = new Terrain(); Location origin = t.at(100.5, 64, 200.5);
        var columns = HomeRecovery.columns(origin, 2); assertEquals(25, columns.size());
        assertEquals(origin, columns.getFirst()); assertEquals(81, HomeRecovery.columns(origin, 1000).size());
        columns.getFirst().add(1, 0, 0); assertEquals(100.5, origin.getX());
        t.put(100, 64, 200, Material.OAK_SLAB, new BoundingBox(0, 0, 0, 1, .5, 1));
        assertEquals(List.of(64.0, 64.5, 63.0, 62.0), t.safety.heights(origin, SafetyValidator.Dimensions.STANDING, 2, (x, z) -> true)
                .stream().map(Location::getY).toList());
    }
    @Test void footprintPreloadsBothSidesOfNegativeAndPositiveChunkBoundaries() {
        var t = new Terrain();
        assertEquals(Set.of(new SafetyValidator.ChunkPosition(0, 0), new SafetyValidator.ChunkPosition(0, 1),
                new SafetyValidator.ChunkPosition(1, 0), new SafetyValidator.ChunkPosition(1, 1)),
                new HashSet<>(SafetyValidator.chunks(t.at(16, 64, 16), SafetyValidator.Dimensions.STANDING)));
        assertTrue(SafetyValidator.chunks(t.at(-16, 64, -16), SafetyValidator.Dimensions.STANDING)
                .contains(new SafetyValidator.ChunkPosition(-2, -2)));
    }
    static final class Terrain {
        static final BoundingBox CUBE = new BoundingBox(0, 0, 0, 1, 1, 1);
        final World world = mock(World.class); final WorldBorder border = mock(WorldBorder.class);
        final SafetyValidator safety = new SafetyValidator(); final Map<String, Block> blocks = new HashMap<>();
        Terrain() {
            when(world.getName()).thenReturn("world"); when(world.getMinHeight()).thenReturn(-64); when(world.getMaxHeight()).thenReturn(320);
            when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(true); when(world.getWorldBorder()).thenReturn(border);
            when(border.getCenter()).thenReturn(new Location(world, 0, 0, 0)); when(border.getSize()).thenReturn(60_000_000.0);
            Block air = block(Material.AIR), stone = block(Material.STONE, CUBE);
            when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenAnswer(call -> blocks.getOrDefault(
                    key(call.getArgument(0), call.getArgument(1), call.getArgument(2)), call.<Integer>getArgument(1) <= 63 ? stone : air));
        }
        Location at(double x, double y, double z) { return new Location(world, x, y, z, 45, 10); }
        boolean safe(Location location) { return safety.safe(location, SafetyValidator.Dimensions.STANDING, (x, z) -> true); }
        Block put(int x, int y, int z, Material material, BoundingBox... boxes) {
            Block block = block(material, boxes); blocks.put(key(x, y, z), block); return block;
        }
        private static String key(int x, int y, int z) { return x + ":" + y + ":" + z; }
        private static Block block(Material material, BoundingBox... boxes) {
            var block = mock(Block.class); var shape = mock(VoxelShape.class);
            when(block.getType()).thenReturn(material); when(block.isLiquid()).thenReturn(material == Material.WATER || material == Material.LAVA);
            when(block.getCollisionShape()).thenReturn(shape); when(shape.getBoundingBoxes()).thenReturn(List.of(boxes)); return block;
        }
    }
}
