package com.dravorax.essentialsdx.regional;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;

/** Resolves a startup-only secret without putting it in managed YAML. */
final class RegionalDatabasePassword {
    private static final String FILE_HINT = "modules/multiregion/database-password.txt";
    private static final Path SECRET = Path.of(FILE_HINT);
    private static final int MAX_BYTES = 4096;

    private RegionalDatabasePassword() { }

    static String resolve(Path pluginFolder, boolean allowFile, String environmentPassword) {
        if (environmentPassword != null && !environmentPassword.isBlank()) return environmentPassword;
        if (!allowFile) {
            throw new Unavailable("Set the configured database password environment variable or enable database.password-file.");
        }
        try {
            return fromFile(pluginFolder);
        } catch (IOException | SecurityException failure) {
            // I/O errors must not leak absolute paths, contents or provider details.
            throw new Unavailable("Check that " + FILE_HINT + " is a readable, regular file inside the plugin folder with no symbolic links.");
        }
    }

    private static String fromFile(Path pluginFolder) throws IOException {
        Path root = pluginFolder.toRealPath();
        Path directory = root;
        for (Path component : SECRET.getParent()) {
            directory = directory.resolve(component);
            if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS) || !directory.toRealPath().startsWith(root)) {
                throw new IOException();
            }
        }
        Path file = directory.resolve(SECRET.getFileName());
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || !file.toRealPath().startsWith(root)) {
            throw new IOException();
        }
        try (var input = Files.newInputStream(file, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = input.readNBytes(MAX_BYTES + 1);
            try {
                return decode(bytes);
            } finally {
                Arrays.fill(bytes, (byte) 0);
            }
        }
    }

    private static String decode(byte[] bytes) {
        if (bytes.length > MAX_BYTES) throw invalidContents();
        int start = bytes.length >= 3 && bytes[0] == (byte) 0xEF
                && bytes[1] == (byte) 0xBB && bytes[2] == (byte) 0xBF ? 3 : 0;
        int end = bytes.length;
        if (end > start && bytes[end - 1] == '\n') {
            end--;
            if (end > start && bytes[end - 1] == '\r') end--;
        }
        final String password;
        try {
            password = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes, start, end - start)).toString();
        } catch (IOException failure) {
            throw invalidContents();
        }
        if (password.isBlank() || password.codePoints().anyMatch(Character::isISOControl)) throw invalidContents();
        return password;
    }

    private static Unavailable invalidContents() {
        return new Unavailable(FILE_HINT + " must contain one non-blank UTF-8 password line, at most "
                + MAX_BYTES + " bytes, with no control characters.");
    }

    static final class Unavailable extends IllegalArgumentException {
        private Unavailable(String message) { super(message); }
    }
}
