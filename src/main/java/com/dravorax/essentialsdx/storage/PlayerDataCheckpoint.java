package com.dravorax.essentialsdx.storage;

import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;

/** Verifies an exact receipt in Minecraft's current player file after the native owner-thread save. */
public final class PlayerDataCheckpoint {
    private static final String NAMESPACE = "essentialsdx";
    private static final String BUKKIT_VALUES = "BukkitValues";
    private static final Pattern IDENTIFIER = Pattern.compile("[a-z0-9_-]{1,96}");
    private static final Pattern MODERN_VERSION = Pattern.compile("^26\\.\\d+(?:[.+-]|$)");
    private static final long MAX_COMPRESSED = 32L * 1024 * 1024;
    private static final long MAX_EXPANDED = 64L * 1024 * 1024;
    private static final int MAX_DEPTH = 64;
    private static final int END = 0;
    private static final int STRING = 8;
    private static final int COMPOUND = 10;

    private final PlatformScheduler scheduler;
    private final Function<Player, Path> playerDataFile;
    private final Semaphore reads = new Semaphore(32);

    public PlayerDataCheckpoint(PlatformScheduler scheduler, Function<Player, Path> playerDataFile) {
        this.scheduler = Objects.requireNonNull(scheduler);
        this.playerDataFile = Objects.requireNonNull(playerDataFile);
    }

    /** Resolve the primary save once at startup; a player's current dimension does not choose the file. */
    public static PlayerDataCheckpoint forServer(PlatformScheduler scheduler, Server server) {
        Path store = playerDirectory(server);
        return new PlayerDataCheckpoint(scheduler, player -> store == null ? null
                : store.resolve(player.getUniqueId() + ".dat"));
    }

    private static Path playerDirectory(Server server) {
        String version = server.getBukkitVersion();
        if (version == null) return null;
        boolean modern = MODERN_VERSION.matcher(version).find();
        if (!modern && !version.matches("^1\\.21\\.11(?:[-+].*)?$")) return null;

        if (modern) {
            try {
                var method = server.getClass().getMethod("getLevelDirectory");
                if (method.invoke(server) instanceof Path root)
                    return root.toAbsolutePath().normalize().resolve("players").resolve("data");
            } catch (ReflectiveOperationException | RuntimeException unavailable) {
                // Older Bukkit APIs only expose the loaded overworld's directory.
            }
        }
        var overworld = new NamespacedKey("minecraft", "overworld");
        for (World world : server.getWorlds()) {
            if (!overworld.equals(world.getKey())) continue;
            Path root = world.getWorldFolder().toPath().toAbsolutePath().normalize();
            if (!modern) return root.resolve("playerdata");
            if (root.endsWith(Path.of("dimensions", "minecraft", "overworld")))
                return root.getParent().getParent().getParent().resolve("players").resolve("data");
            // Other layouts have no verified authoritative directory.
            return null;
        }
        return null;
    }

    public Path file(Player player) {
        Path path = playerDataFile.apply(player);
        if (path == null) throw new IllegalStateException("Authoritative player data path is unavailable");
        return path;
    }

    /** Caller owns the player and has applied this operation's inventory or experience change. */
    public void markAndSave(Player player, String key, UUID operation) {
        player.getPersistentDataContainer().set(key(key), PersistentDataType.STRING, operation.toString());
        player.saveData();
    }

    public CompletableFuture<Boolean> verify(Path file, String key, UUID operation) {
        String field = key(key).toString();
        String expected = operation.toString();
        if (!reads.tryAcquire()) return CompletableFuture.completedFuture(false);
        var result = new CompletableFuture<Boolean>();
        var released = new AtomicBoolean();
        Runnable release = () -> { if (released.compareAndSet(false, true)) reads.release(); };
        Runnable rejected = () -> {
            release.run();
            result.complete(false);
        };
        try {
            scheduler.runAsync(() -> {
                boolean verified = false;
                try {
                    if (!result.isDone()) verified = contains(file, field, expected);
                } finally {
                    release.run();
                    result.complete(verified);
                }
            }, rejected);
        } catch (RuntimeException unavailable) {
            rejected.run();
        }
        return result.completeOnTimeout(false, 8, TimeUnit.SECONDS);
    }

    /** Terminal kit receipts can be removed from live data after their SQL commit. */
    public void clearLater(Player player, String key, UUID operation) {
        NamespacedKey field = key(key);
        String expected = operation.toString();
        scheduler.runEntity(player, () -> {
            var data = player.getPersistentDataContainer();
            if (expected.equals(data.get(field, PersistentDataType.STRING))) data.remove(field);
        }, () -> { });
    }

    private static NamespacedKey key(String key) {
        if (key == null || !IDENTIFIER.matcher(key).matches())
            throw new IllegalArgumentException("Invalid player checkpoint key");
        return new NamespacedKey(NAMESPACE, key);
    }

    private static boolean contains(Path file, String field, String expected) {
        if (file == null || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) return false;
        try (var raw = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS);
             var gzip = new GZIPInputStream(new LimitedInput(raw, MAX_COMPRESSED));
             var data = new DataInputStream(new LimitedInput(gzip, MAX_EXPANDED))) {
            if (data.readUnsignedByte() != COMPOUND) return false;
            skipText(data);
            boolean found = false;
            boolean match = false;
            int type;
            while ((type = data.readUnsignedByte()) != END) {
                String name = data.readUTF();
                if (BUKKIT_VALUES.equals(name)) {
                    if (found || type != COMPOUND) return false;
                    found = true;
                    match = receipt(data, field, expected);
                } else skipTag(data, type, 1);
            }
            // Read the gzip trailer before accepting a receipt from the compound.
            return match && data.read() == -1;
        } catch (IOException | RuntimeException invalid) {
            return false;
        }
    }

    private static boolean receipt(DataInputStream data, String field, String expected) throws IOException {
        boolean found = false;
        boolean match = false;
        int type;
        while ((type = data.readUnsignedByte()) != END) {
            String name = data.readUTF();
            if (field.equals(name)) {
                if (found || type != STRING) throw new IOException("Invalid or duplicate player receipt");
                found = true;
                match = expected.equals(data.readUTF());
            } else skipTag(data, type, 2);
        }
        return match;
    }

    private static void skipTag(DataInputStream data, int type, int depth) throws IOException {
        if (depth > MAX_DEPTH) throw new IOException("Player data nesting limit exceeded");
        switch (type) {
            case 1, 2 -> data.skipNBytes(type);
            case 3, 5 -> data.skipNBytes(4);
            case 4, 6 -> data.skipNBytes(8);
            case 7 -> data.skipNBytes(length(data));
            case STRING -> skipText(data);
            case 9 -> {
                int element = data.readUnsignedByte();
                int size = length(data);
                int width = switch (element) {
                    case END -> 0;
                    case 1 -> 1;
                    case 2 -> 2;
                    case 3, 5 -> 4;
                    case 4, 6 -> 8;
                    default -> -1;
                };
                if (element > 12 || element == END && size > 0) throw new IOException("Invalid player data list type");
                if (width >= 0) data.skipNBytes((long) width * size);
                else for (int i = 0; i < size; i++) skipTag(data, element, depth + 1);
            }
            case COMPOUND -> {
                int tag;
                while ((tag = data.readUnsignedByte()) != END) {
                    skipText(data);
                    skipTag(data, tag, depth + 1);
                }
            }
            case 11 -> data.skipNBytes(4L * length(data));
            case 12 -> data.skipNBytes(8L * length(data));
            default -> throw new IOException("Unknown player data tag");
        }
    }

    private static int length(DataInputStream data) throws IOException {
        int size = data.readInt();
        if (size < 0 || size > MAX_EXPANDED) throw new IOException("Invalid player data length");
        return size;
    }

    private static void skipText(DataInputStream data) throws IOException {
        data.skipNBytes(data.readUnsignedShort());
    }

    private static final class LimitedInput extends FilterInputStream {
        private long available;

        LimitedInput(InputStream input, long limit) {
            super(input);
            available = limit;
        }

        @Override public int read() throws IOException {
            if (available == 0) throw new EOFException("Player data size limit exceeded");
            int result = in.read();
            if (result >= 0) available--;
            return result;
        }

        @Override public int read(byte[] buffer, int offset, int size) throws IOException {
            if (size == 0) return 0;
            if (available == 0) throw new EOFException("Player data size limit exceeded");
            int count = in.read(buffer, offset, (int) Math.min(size, available));
            if (count > 0) available -= count;
            return count;
        }

        @Override public long skip(long size) throws IOException {
            if (size <= 0) return 0;
            if (available == 0) throw new EOFException("Player data size limit exceeded");
            long count = in.skip(Math.min(size, available));
            available -= count;
            return count;
        }
    }
}
