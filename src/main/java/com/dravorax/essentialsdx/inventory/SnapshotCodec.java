package com.dravorax.essentialsdx.inventory;

import com.dravorax.essentialsdx.kits.KitItems;
import java.io.*;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/** Prefer Paper's versioned native item format. Spigot uses the established kit codec.
 * The envelope binds a fixed slot layout, encoding and checksum. Never accept a partial restore. */
record SnapshotCodec(ItemStack[] inventory, ItemStack[] chest) {
    static final int MAX_BYTES = 4 * 1024 * 1024;
    private static final int MAGIC = 0x45445801;
    private static final Method WRITE = find("serializeAsBytes");
    private static final Method READ = find("deserializeBytes", byte[].class);

    private static Method find(String name, Class<?>... types) {
        try { return ItemStack.class.getMethod(name, types); }
        catch (NoSuchMethodException absent) { return null; }
    }

    static SnapshotCodec capture(Player p) {
        return new SnapshotCodec(InventoryAccess.copy(p.getInventory(),41), InventoryAccess.copy(p.getEnderChest(),27));
    }
    SnapshotCodec {
        if (inventory.length != 41 || chest.length != 27) throw new IllegalArgumentException("Invalid container size");
    }

    byte[] encode() {
        boolean nativeCodec = WRITE != null && READ != null;
        var buffer = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(buffer)) {
            out.writeInt(MAGIC);
            out.writeBoolean(nativeCodec);
            for (var slots : new ItemStack[][]{inventory,chest}) {
                for (var item : slots) {
                    if (KitItems.empty(item)) { out.writeInt(0); continue; }
                    byte[] bytes = nativeCodec ? (byte[]) WRITE.invoke(item)
                            : KitItems.encode(item).getBytes(StandardCharsets.US_ASCII);
                    if (bytes.length == 0 || bytes.length > 512 * 1024 || buffer.size() + bytes.length + 8 > MAX_BYTES)
                        throw new IOException("Oversized snapshot");
                    out.writeInt(bytes.length);
                    out.write(bytes);
                }
            }
            var crc = new CRC32();
            crc.update(buffer.toByteArray());
            out.writeInt((int)crc.getValue());
            if (buffer.size() > MAX_BYTES) throw new IOException("Oversized snapshot");
            return buffer.toByteArray();
        } catch (IOException | ReflectiveOperationException e) {
            throw new IllegalStateException("Snapshot encoding failed",e);
        }
    }

    static SnapshotCodec decode(byte[] bytes) {
        if (bytes == null || bytes.length < 9 || bytes.length > MAX_BYTES) throw new IllegalArgumentException("Invalid snapshot size");
        var crc = new CRC32();
        crc.update(bytes,0,bytes.length - 4);
        if ((int)crc.getValue() != java.nio.ByteBuffer.wrap(bytes,bytes.length - 4,4).getInt())
            throw new IllegalArgumentException("Snapshot checksum mismatch");
        try (var in = new DataInputStream(new ByteArrayInputStream(bytes,0,bytes.length - 4))) {
            if (in.readInt() != MAGIC) throw new IOException("Unsupported snapshot version");
            boolean nativeCodec = in.readBoolean();
            if (nativeCodec && READ == null) throw new IOException("Paper is required for this snapshot");
            var result = new SnapshotCodec(new ItemStack[41],new ItemStack[27]);
            for (var slots : new ItemStack[][]{result.inventory,result.chest}) {
                for (int i = 0; i < slots.length; i++) {
                    int length = in.readInt();
                    if (length == 0) continue;
                    if (length < 0 || length > 512 * 1024 || length > in.available()) throw new IOException("Invalid item length");
                    byte[] item = in.readNBytes(length);
                    slots[i] = nativeCodec ? (ItemStack) READ.invoke(null, (Object)item)
                            : KitItems.decode(new String(item,StandardCharsets.US_ASCII));
                    if (KitItems.empty(slots[i])) throw new IOException("Lost item");
                }
            }
            if (in.available() != 0) throw new IOException("Unexpected snapshot data");
            return result;
        } catch (IOException | ReflectiveOperationException e) {
            throw new IllegalArgumentException("Snapshot cannot be decoded",e);
        }
    }
}
