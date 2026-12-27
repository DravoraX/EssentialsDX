package com.dravorax.essentialsdx.config;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.NoSuchFileException;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import org.bukkit.configuration.file.YamlConfiguration;

/** Validates on the configuration worker, before repositories can open colliding files. */
final class StoragePathPolicy {
    private StoragePathPolicy() { }
    private record Target(String key, String name, String owner) { }

    static void validate(Path root, YamlConfiguration config, List<String> resources, List<String> errors) {
        root = root.toAbsolutePath().normalize();
        final Inspection inspection;
        try { inspection = new Inspection(root); }
        catch (IOException failure) { errors.add("storage.yml: cannot resolve plugin data directory safely."); return; }
        var targets = new ArrayList<Target>();
        for (String resource : resources) targets.add(new Target("managed configuration " + resource, resource, resource));
        // Fixed module storage must not be reused by a configurable repository.
        database(targets, "kit ledger", "modules/kits/data/kits.sqlite", "kits");
        database(targets, "speed preferences", "modules/utility/data/speeds.sqlite", "speeds");
        database(targets, "player settings", com.dravorax.essentialsdx.settings.PlayerPreferences.DATA, "settings");
        targets.add(new Target("speed preferences lock", "modules/utility/data/speeds.sqlite.lock", "speeds-lock"));
        for (String key : List.of("storage.file", "storage.economy-file", "storage.moderation-file", "storage.profiles-file", "economy.sqlite-file")) {
            Object raw = config.get(key);
            if (!(raw instanceof String name) || name.isBlank()) {
                errors.add("storage.yml at " + key + ": expected a relative file path.");
                continue;
            }
            try {
                inspection.validatePath(name);
                if (key.equals("economy.sqlite-file")) database(targets, key, name, "economy-ledger");
                else {
                    targets.add(new Target(key, name, key));
                    targets.add(new Target(key + " backup", name + ".bak", key + "-backup"));
                    if (key.equals("storage.economy-file")) database(targets, key + " ledger", name + ".sqlite", "economy-ledger");
                    if (key.equals("storage.moderation-file")) database(targets, key + " ledger", name + ".sqlite", "moderation-ledger");
                }
            } catch (IOException | IllegalArgumentException failure) {
                errors.add("storage.yml at " + key + ": " + failure.getMessage());
            }
        }
        // Resource names are fixed and already distinct; compare configurable/fixed
        // data targets against them, not every configuration file against every other.
        for (int i = resources.size(); i < targets.size(); i++) {
            Target left = targets.get(i);
            for (int j = 0; j < i; j++) {
                Target right = targets.get(j);
                String a = left.name.toLowerCase(Locale.ROOT), b = right.name.toLowerCase(Locale.ROOT);
                // Explicit SQLITE may intentionally reuse the legacy economy ledger after migration.
                if (a.equals(b) && left.owner.equals(right.owner)) continue;
                boolean collision = a.equals(b) || a.startsWith(b + "/") || b.startsWith(a + "/");
                try {
                    if (!collision) collision = inspection.sameFile(left.name, right.name);
                } catch (IOException failure) {
                    errors.add("storage.yml: cannot safely compare " + left.key + " with " + right.key + ".");
                }
                if (collision) errors.add("storage.yml: " + left.key + " conflicts with " + right.key + "; choose separate files.");
            }
        }
        // Derived backups/SQLite siblings must also be regular, confined targets.
        for (Target target : targets) {
            try { inspection.validatePath(target.name); }
            catch (IOException | IllegalArgumentException failure) {
                errors.add("storage.yml: " + target.key + ": " + failure.getMessage());
            }
        }
    }

    private static void database(List<Target> targets, String key, String name, String owner) {
        for (String suffix : List.of("", "-wal", "-shm", "-journal"))
            targets.add(new Target(key + suffix, name + suffix, owner + suffix));
    }

    /** One filesystem snapshot per validation, never cached across reloads/saves. */
    private static final class Inspection {
        private final Path root;
        private final Path realRoot;
        private final HashMap<Path, BasicFileAttributes> attributes = new HashMap<>();
        private final HashMap<Path, Path> realPaths = new HashMap<>();
        Inspection(Path root) throws IOException {
            this.root = root;
            realRoot = Files.exists(root) ? root.toRealPath() : root;
        }
        private BasicFileAttributes attributes(Path path) throws IOException {
            if (attributes.containsKey(path)) return attributes.get(path);
            BasicFileAttributes result;
            try { result = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS); }
            catch (NoSuchFileException absent) { result = null; }
            attributes.put(path, result);
            return result;
        }
        private boolean sameFile(String a, String b) throws IOException {
            Path first = root.resolve(a), second = root.resolve(b);
            var left = attributes(first); var right = attributes(second);
            if (left == null || right == null) return false;
            // Keys are compared only after resolving confinement to one root. On
            // providers without keys retain the portable isSameFile fallback.
            if (left.fileKey() != null && right.fileKey() != null) return left.fileKey().equals(right.fileKey());
            return Files.isSameFile(first, second);
        }
        private Path realPath(Path path) throws IOException {
            Path value = realPaths.get(path);
            if (value == null) { value = path.toRealPath(); realPaths.put(path, value); }
            return value;
        }
        private void validatePath(String name) throws IOException {
            if (name.isBlank() || name.startsWith("/") || name.contains("\\") || name.contains(":")
                    || name.codePoints().anyMatch(Character::isISOControl))
                throw new IOException("use a relative file path with forward slashes, without drive letters or control characters.");
            Path relative = Path.of(name);
            if (relative.isAbsolute() || !relative.normalize().equals(relative)
                    || !relative.toString().replace('\\', '/').equals(name) || name.equals("."))
                throw new IOException("path must be canonical and may not use '.' or '..' segments.");
            String first = relative.getName(0).toString();
            if (first.equalsIgnoreCase("recovery") || first.equalsIgnoreCase("backups"))
                throw new IOException("recovery/ and backups/ are reserved; choose a data file elsewhere.");
            Path current = root;
            for (Path part : relative) {
                String text = part.toString();
                if (text.endsWith(".") || text.endsWith(" ") || text.matches("(?i)(con|prn|aux|nul|com[1-9]|lpt[1-9])(\\..*)?"))
                    throw new IOException("path uses a reserved or non-portable file name.");
                current = current.resolve(part);
                var state = attributes(current);
                if (state != null && state.isSymbolicLink()) throw new IOException("symbolic links are not supported for storage targets.");
                if (state != null) {
                    if (!realPath(current).startsWith(realRoot)) throw new IOException("path resolves outside the plugin folder.");
                    if (!current.equals(root.resolve(relative)) && !state.isDirectory())
                        throw new IOException("a parent path is a file, not a directory.");
                }
            }
            if (!current.startsWith(root) || current.equals(root)) throw new IOException("path must stay inside the plugin folder.");
            if (attributes(current) != null && !attributes(current).isRegularFile())
                throw new IOException("target is not a regular file.");
        }
    }
}
