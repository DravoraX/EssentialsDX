package com.dravorax.essentialsdx.storage;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.zip.GZIPOutputStream;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PlayerDataCheckpointTest {
    private static final String RECEIPT = "sale_inventory_checkpoint_v1";
    private static final String FULL_RECEIPT = "essentialsdx:" + RECEIPT;
    @TempDir Path directory;

    @Test void matchesOnlyTheExactSavedRootPdcReceipt() throws IOException {
        var checkpoint = checkpoint();
        UUID operation = UUID.randomUUID();
        Path file = checkpoint.file(mock(Player.class));
        assertFalse(checkpoint.verify(file, RECEIPT, operation).join());

        write(file, data -> {
            data.writeByte(10); data.writeUTF("Inventory");
            string(data, FULL_RECEIPT, operation.toString());
            data.writeByte(0);
            data.writeByte(10); data.writeUTF("BukkitValues");
            string(data, FULL_RECEIPT, UUID.randomUUID().toString());
            data.writeByte(0);
        });
        assertFalse(checkpoint.verify(file, RECEIPT, operation).join());

        write(file, data -> {
            data.writeByte(9); data.writeUTF("Inventory"); data.writeByte(10); data.writeInt(1);
            string(data, "id", "minecraft:stone"); data.writeByte(0);
            data.writeByte(11); data.writeUTF("UUID"); data.writeInt(4);
            for (int i = 0; i < 4; i++) data.writeInt(i);
            compoundWithReceipt(data, operation);
        });
        assertTrue(checkpoint.verify(file, RECEIPT, operation).join());
        assertFalse(checkpoint.verify(file, RECEIPT, UUID.randomUUID()).join());
    }

    @Test void refusesDuplicateMalformedAndTruncatedFiles() throws IOException {
        var checkpoint = checkpoint();
        UUID operation = UUID.randomUUID();
        Path file = checkpoint.file(mock(Player.class));
        write(file, data -> {
            data.writeByte(10); data.writeUTF("BukkitValues");
            string(data, FULL_RECEIPT, operation.toString());
            string(data, FULL_RECEIPT, operation.toString());
            data.writeByte(0);
        });
        assertFalse(checkpoint.verify(file, RECEIPT, operation).join());

        write(file, data -> {
            compoundWithReceipt(data, operation);
            data.writeByte(7); data.writeUTF("Bad"); data.writeInt(-1);
        });
        assertFalse(checkpoint.verify(file, RECEIPT, operation).join());

        write(file, data -> compoundWithReceipt(data, operation));
        byte[] valid = Files.readAllBytes(file);
        Files.write(file, java.util.Arrays.copyOf(valid, valid.length - 3));
        assertFalse(checkpoint.verify(file, RECEIPT, operation).join());
    }

    @Test void usesThePrimaryFolderForLegacyAndModernInsteadOfThePlayersDimension() {
        var server = mock(Server.class);
        var other = world("nether", directory.resolve("nether"));
        Path root = directory.resolve("custom-universe").resolve("survival");
        var player = mock(Player.class);
        var id = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);
        when(player.getWorld()).thenReturn(other);
        var legacyWorld = world("overworld", root);
        when(server.getWorlds()).thenReturn(List.of(other, legacyWorld));
        when(server.getBukkitVersion()).thenReturn("1.21.11-R0.1-SNAPSHOT");
        assertEquals(root.resolve("playerdata").resolve(id + ".dat"),
                PlayerDataCheckpoint.forServer(mock(PlatformScheduler.class), server).file(player));

        var modernWorld = world("overworld", root.resolve("dimensions/minecraft/overworld"));
        when(server.getWorlds()).thenReturn(List.of(modernWorld, other));
        when(server.getBukkitVersion()).thenReturn("26.2-R0.1-SNAPSHOT");
        assertEquals(root.resolve("players/data").resolve(id + ".dat"),
                PlayerDataCheckpoint.forServer(mock(PlatformScheduler.class), server).file(player));
        when(server.getWorlds()).thenReturn(List.of(other));
        assertThrows(IllegalStateException.class,
                () -> PlayerDataCheckpoint.forServer(mock(PlatformScheduler.class), server).file(player));
        verify(player, never()).getWorld();
    }

    @Test void setsTheExactBukkitKeyBeforeSavingAndSchedulerRejectionCompletesFalse() {
        var scheduler = mock(PlatformScheduler.class);
        doAnswer(call -> { call.getArgument(1, Runnable.class).run(); return null; }).when(scheduler).runAsync(any(), any());
        var checkpoint = new PlayerDataCheckpoint(scheduler, player -> directory.resolve("player.dat"));
        var player = mock(Player.class);
        var data = mock(PersistentDataContainer.class);
        when(player.getPersistentDataContainer()).thenReturn(data);
        UUID operation = UUID.randomUUID();
        checkpoint.markAndSave(player, RECEIPT, operation);
        var order = inOrder(data, player);
        order.verify(data).set(new NamespacedKey("essentialsdx", RECEIPT), PersistentDataType.STRING, operation.toString());
        order.verify(player).saveData();
        for (int i = 0; i < 40; i++) assertFalse(checkpoint.verify(checkpoint.file(player), RECEIPT, operation).join());
        verify(scheduler, times(40)).runAsync(any(), any());
    }

    private PlayerDataCheckpoint checkpoint() {
        var scheduler = mock(PlatformScheduler.class);
        doAnswer(call -> { call.getArgument(0, Runnable.class).run(); return null; }).when(scheduler).runAsync(any(), any());
        return new PlayerDataCheckpoint(scheduler, player -> directory.resolve("player.dat"));
    }

    private static World world(String key, Path path) {
        var world = mock(World.class);
        when(world.getKey()).thenReturn(new NamespacedKey("minecraft", key));
        when(world.getWorldFolder()).thenReturn(path.toFile());
        return world;
    }

    private static void write(Path file, Writer body) throws IOException {
        try (var data = new DataOutputStream(new GZIPOutputStream(Files.newOutputStream(file)))) {
            data.writeByte(10); data.writeUTF("");
            body.write(data);
            data.writeByte(0);
        }
    }

    private static void compoundWithReceipt(DataOutputStream data, UUID operation) throws IOException {
        data.writeByte(10); data.writeUTF("BukkitValues");
        string(data, FULL_RECEIPT, operation.toString());
        data.writeByte(0);
    }

    private static void string(DataOutputStream data, String name, String value) throws IOException {
        data.writeByte(8); data.writeUTF(name); data.writeUTF(value);
    }

    @FunctionalInterface private interface Writer { void write(DataOutputStream output) throws IOException; }
}
