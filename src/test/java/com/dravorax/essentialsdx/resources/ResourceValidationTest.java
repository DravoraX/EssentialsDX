package com.dravorax.essentialsdx.resources;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

class ResourceValidationTest {
    @Test
    @SuppressWarnings("unchecked")
    void permissionGuideIncludesEveryDeclaredNode() throws IOException {
        try (InputStream input = Files.newInputStream(Path.of("src/main/resources/plugin.yml"))) {
            Map<String, Object> plugin = new Yaml().load(input);
            Map<String, Object> permissions = (Map<String, Object>) plugin.get("permissions");
            String guide = Files.readString(Path.of("docs/PERMISSIONS.md"));
            for (String permission : permissions.keySet()) {
                assertTrue(guide.contains("`" + permission + "`"), () -> "Permission guide omits " + permission);
            }
        }
    }
    private static final Pattern DOTTED_LITERAL = Pattern.compile(
            "\\\"([a-z][a-z0-9-]*(?:\\.[a-z][a-z0-9-]*)+)\\\"");
    private static final Pattern MESSAGE_CALL = Pattern.compile(
            "messages\\.(?:send|sendUnprefixed)\\s*\\((.*?);", Pattern.DOTALL);
    @Test
    void everyYamlResourceParses() throws IOException {
        final Path resources = Path.of("src", "main", "resources");
        try (Stream<Path> files = Files.walk(resources)) {
            final var yamlFiles = files.filter(Files::isRegularFile)
                    .filter(path -> path.toString().endsWith(".yml"))
                    .toList();
            assertFalse(yamlFiles.isEmpty());
            for (final Path file : yamlFiles) {
                final String header = Files.readString(file).lines().limit(10)
                        .collect(java.util.stream.Collectors.joining("\n"));
                assertTrue(header.toUpperCase(java.util.Locale.ROOT).contains("ESSENTIALSDX"),
                        () -> "Missing EssentialsDX ASCII header: " + file);
                try (InputStream input = Files.newInputStream(file)) {
                    assertNotNull(new Yaml().load(input), () -> "Empty YAML resource: " + file);
                }
            }
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void pluginMetadataContainsTheRegisteredCommandSurface() throws IOException {
        final Map<String, Object> plugin;
        try (InputStream input = Files.newInputStream(Path.of("src", "main", "resources", "plugin.yml"))) {
            plugin = new Yaml().load(input);
        }
        final Map<String, Object> commands = (Map<String, Object>) plugin.get("commands");
        final Set<String> expected = Set.of(
                "day", "night", "afternoon",
                "maintenance", "banip", "unbanip",
                "report", "cases", "essentialsdx", "home", "sethome", "delhome", "homes", "renamehome", "warp", "setwarp", "delwarp",
                "warps", "spawn", "setspawn", "firstspawn", "setfirstspawn", "tpa", "tpahere", "tpaccept", "tpdeny", "tpcancel", "tpaauto", "rtp",
                "back", "msg", "reply", "ignore", "heal", "feed", "fly", "god", "speed", "walkspeed", "flyspeed", "workbench",
                "enderchest", "invsee", "vanish", "ping", "near", "whois", "rules", "clearinventory",
                "balance", "pay", "eco", "baltop", "sell", "sellall", "give", "item", "more", "hat",
                "repair", "enchant", "unenchant", "itemname", "rename", "lore", "book", "skull",
                "punish", "kick", "ban", "tempban", "unban", "mute", "tempmute", "unmute", "warn",
                "warnings", "history", "clearhistory", "freeze", "unfreeze", "jail", "unjail", "socialspy", "commandspy",
                "staffchat", "sudo", "spectate", "inspect", "seen", "lastseen", "firstjoin", "playtime", "stats", "settings", "leaderboards",
                "list", "help", "admin", "trade", "invrestore", "ecrestore", "motd", "nick", "realname", "namecolor", "glow", "afk", "hub", "top",
                "jump", "suicide", "gmc", "gms", "gma", "gmsp", "restart", "server",
                "anvil", "grindstone", "smithingtable", "loom", "enchantingtable", "kit", "kits", "announcement", "countdown");
        assertEquals(expected, commands.keySet());
        assertTrue(Boolean.TRUE.equals(plugin.get("folia-supported")));
        final Map<String, Object> permissions = (Map<String, Object>) plugin.get("permissions");
        for (final var entry : commands.entrySet()) {
            final Map<String, Object> command = (Map<String, Object>) entry.getValue();
            assertTrue(permissions.containsKey(command.get("permission")),
                    () -> "Command lacks a declared permission: " + entry.getKey());
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void onlyThePlayerGuideAndTradeAreGrantedToNonOperatorsByDefault() throws IOException {
        try (InputStream input = Files.newInputStream(Path.of("src", "main", "resources", "plugin.yml"))) {
            final Map<String, Object> plugin = new Yaml().load(input);
            final Map<String, Object> permissions = (Map<String, Object>) plugin.get("permissions");
            for (final var permission : permissions.entrySet()) {
                final Map<String, Object> definition = (Map<String, Object>) permission.getValue();
                if (Set.of("essentialsdx.command.help", "essentialsdx.command.trade").contains(permission.getKey())) {
                    assertEquals(Boolean.TRUE, definition.get("default"));
                    continue;
                }
                assertTrue("op".equals(definition.get("default")) || Boolean.FALSE.equals(definition.get("default")),
                        () -> "Non-operator default grant: " + permission.getKey());
            }
        }
    }

    @Test
    void commandPermissionParentIncludesEveryBaseCommand() throws IOException {
        assertPermissionParentComplete("essentialsdx.command.");
    }

    @Test
    void adminPermissionParentIncludesEveryAdminCommand() throws IOException {
        assertPermissionParentComplete("essentialsdx.admin.");
    }

    @SuppressWarnings("unchecked")
    private static void assertPermissionParentComplete(final String prefix) throws IOException {
        final Map<String, Object> plugin;
        try (InputStream input = Files.newInputStream(Path.of("src", "main", "resources", "plugin.yml"))) {
            plugin = new Yaml().load(input);
        }
        final Map<String, Object> permissions = (Map<String, Object>) plugin.get("permissions");
        final Map<String, Object> parent = (Map<String, Object>) permissions.get(prefix + '*');
        final Map<String, Object> children = (Map<String, Object>) parent.get("children");
        for (final String permission : permissions.keySet()) {
            if (permission.startsWith(prefix) && !permission.equals(prefix + '*')
                    && (prefix.equals("essentialsdx.admin.") || !permission.substring(prefix.length()).contains("."))) {
                // Archiving accountability data must be explicitly granted, never inherited from OP's command wildcard.
                assertEquals(permission.equals("essentialsdx.command.clearhistory") ? Boolean.FALSE : Boolean.TRUE, children.get(permission),
                        () -> "Permission parent is missing " + permission);
            }
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void everyLiteralMessageKeyUsedByJavaExists() throws IOException {
        final Map<String, Object> messageTree;
        try (InputStream input = Files.newInputStream(Path.of("src", "main", "resources", "messages.yml"))) {
            messageTree = new Yaml().load(input);
        }
        final Set<String> messageRoots = messageTree.keySet();
        final Set<String> used = new HashSet<>();
        try (Stream<Path> files = Files.walk(Path.of("src", "main", "java"))) {
            for (final Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
                final Matcher callMatcher = MESSAGE_CALL.matcher(Files.readString(file));
                while (callMatcher.find()) {
                    final Matcher literalMatcher = DOTTED_LITERAL.matcher(callMatcher.group(1));
                    while (literalMatcher.find()) {
                        final String key = literalMatcher.group(1);
                        if (messageRoots.contains(key.substring(0, key.indexOf('.')))) {
                            used.add(key);
                        }
                    }
                }
            }
        }
        final Set<String> missing = new java.util.TreeSet<>();
        for (final String key : used) {
            Object current = messageTree;
            for (final String part : key.split("\\.")) {
                current = current instanceof Map<?, ?> map ? map.get(part) : null;
            }
            if (!(current instanceof String)) {
                missing.add(key);
            }
        }
        assertTrue(missing.isEmpty(), () -> "Missing messages.yml keys: " + missing);
    }
}
