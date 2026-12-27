package com.dravorax.essentialsdx.migration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EssentialsXDataReaderTest {
    @TempDir
    Path temporary;

    @Test
    void readsCurrentEssentialsXLocationsAndSkipsUnsafeRecords() throws Exception {
        final Path userdata = Files.createDirectories(temporary.resolve("userdata"));
        final Path warps = Files.createDirectories(temporary.resolve("warps"));
        final UUID owner = UUID.randomUUID();
        Files.writeString(userdata.resolve(owner + ".yml"), """
                homes:
                  base:
                    world: 00000000-0000-0000-0000-000000000001
                    world-name: world
                    x: 1.5
                    y: 70
                    z: -3.5
                    yaw: 90
                    pitch: 10
                  '<click:run_command:/op>':
                    world: world
                    x: 0
                    y: 64
                    z: 0
                """);
        Files.writeString(warps.resolve("market.yml"), """
                name: market
                world: world
                world-name: world
                x: 20
                y: 80
                z: 30
                yaw: 0
                pitch: 0
                """);
        Files.writeString(temporary.resolve("spawn.yml"), """
                spawns:
                  default:
                    world: world
                    world-name: world
                    x: 0
                    y: 65
                    z: 0
                    yaw: 0
                    pitch: 0
                """);

        final var plan = new EssentialsXDataReader().read(temporary);

        assertEquals(1, plan.users());
        assertEquals(1, plan.homeCount());
        assertEquals("world", plan.homes().get(owner).get("base").world());
        assertEquals(1, plan.warps().size());
        assertEquals(20, plan.warps().get("market").x());
        assertNotNull(plan.spawn());
        assertEquals(1, plan.skipped());
    }

    @Test
    void ignoresNonUuidUserFilesAndMissingCoordinates() throws Exception {
        final Path userdata = Files.createDirectories(temporary.resolve("userdata"));
        final Path warps = Files.createDirectories(temporary.resolve("warps"));
        Files.writeString(userdata.resolve("player-name.yml"), "homes: {}\n");
        Files.writeString(warps.resolve("broken.yml"), "name: broken\nworld: world\nx: 1\n");

        final var plan = new EssentialsXDataReader().read(temporary);

        assertEquals(0, plan.users());
        assertEquals(0, plan.homeCount());
        assertEquals(0, plan.warps().size());
        assertEquals(2, plan.skipped());
    }
}
