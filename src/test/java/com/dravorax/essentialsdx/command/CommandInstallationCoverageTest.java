package com.dravorax.essentialsdx.command;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.module.ModuleManager;
import com.dravorax.essentialsdx.module.ModuleManager.Module;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.Stream;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.mockito.Answers;

/** Actual installed bindings and shared gates, NOT every handler's feature-success acceptance. */
class CommandInstallationCoverageTest {
    record Row(String name, String permission, Module module, List<String> aliases, PluginCommand command, String expectedHandler) {
        List<String> labels() {
            var labels = new LinkedHashSet<String>(); labels.add(name); labels.addAll(aliases);
            for (String label : List.copyOf(labels)) labels.add("essentialsdx:" + label);
            return List.copyOf(labels);
        }
    }
    static final class Fixture {
        final JavaPlugin plugin = mock(JavaPlugin.class);
        final MessageService messages = mock(MessageService.class);
        final ConfigurationManager configurations = mock(ConfigurationManager.class);
        final ModuleManager modules = new ModuleManager(configurations);
        final CommandRegistry registry = new CommandRegistry(plugin, messages, modules);
        final CommandSender sender = mock(CommandSender.class);
        final Map<String, YamlConfiguration> configs = new LinkedHashMap<>();
        final Map<String, Boolean> grants = new HashMap<>();
        final List<String> invoked = new ArrayList<>();
        final List<Row> rows = new ArrayList<>();

        <T> T handler(Class<T> type) {
            return mock(type, call -> {
                if (call.getArguments().length > 0 && call.getArgument(0) instanceof CommandContext context
                        && call.getMethod().getReturnType() == boolean.class) {
                    invoked.add(context.label() + "=" + type.getSimpleName() + "." + call.getMethod().getName());
                    return true;
                }
                return Answers.RETURNS_DEFAULTS.answer(call);
            });
        }
        @SuppressWarnings("unchecked") Fixture() throws Exception {
            var loader = getClass().getClassLoader();
            for (Module module : Module.values()) try (var input = loader.getResourceAsStream(module.configurationFile())) {
                assertNotNull(input, module.configurationFile());
                configs.put(module.configurationFile(), YamlConfiguration.loadConfiguration(new InputStreamReader(input, StandardCharsets.UTF_8)));
            }
            when(configurations.file(anyString())).thenAnswer(call -> Objects.requireNonNull(configs.get(call.getArgument(0))));
            when(sender.hasPermission(anyString())).thenAnswer(call -> grants.getOrDefault(call.getArgument(0), true));
            Map<String, Map<String, Object>> declared;
            try (var input = loader.getResourceAsStream("plugin.yml")) {
                var metadata = (Map<String, Object>) new org.yaml.snakeyaml.Yaml().load(input);
                declared = (Map<String, Map<String, Object>>) metadata.get("commands");
            }
            var contract = new Properties();
            try (var input = loader.getResourceAsStream("command-bindings-0.2.15.properties")) {
                assertNotNull(input, "Reviewed binding contract required");
                contract.load(new InputStreamReader(input, StandardCharsets.UTF_8));
            }
            assertEquals(declared.keySet(), contract.stringPropertyNames(), "Review command additions/removals deliberately");
            for (var entry : declared.entrySet()) {
                var command = mock(PluginCommand.class); String name = entry.getKey();
                Object rawAliases = entry.getValue().get("aliases");
                List<String> aliases = rawAliases instanceof List<?> list ? list.stream().map(Object::toString).toList()
                        : rawAliases instanceof String alias ? List.of(alias) : List.of();
                when(command.getName()).thenReturn(name); when(command.getAliases()).thenReturn(aliases);
                when(plugin.getCommand(name)).thenReturn(command);
            }
            CommandInstaller.installSupplemental(registry, handler(com.dravorax.essentialsdx.access.AccessController.class),
                    handler(CaseCommands.class), handler(CountdownService.class), handler(com.dravorax.essentialsdx.announcement.AnnouncementManager.class));
            CommandInstaller.installInventoryModules(registry, handler(com.dravorax.essentialsdx.inventory.TradeModule.class),
                    handler(com.dravorax.essentialsdx.inventory.InventoryRestoreModule.class));
            CommandInstaller.installTime(registry, handler(TimeCommands.class));
            CommandInstaller.installSettings(registry, handler(com.dravorax.essentialsdx.menu.SettingsMenuController.class));
            CommandInstaller.installStats(registry, handler(com.dravorax.essentialsdx.menu.StatsMenuController.class));
            CommandInstaller.installLeaderboards(registry, handler(com.dravorax.essentialsdx.menu.LeaderboardMenuController.class));
            CommandInstaller.install(registry, handler(AdminCommands.class), handler(DestinationCommands.class),
                    handler(TpaCommands.class), handler(MessagingCommands.class), handler(UtilityCommands.class),
                    handler(SpeedCommands.class), handler(ItemCommands.class), handler(EconomyCommands.class),
                    handler(WorkstationCommands.class), handler(com.dravorax.essentialsdx.menu.KitMenuController.class),
                    handler(ModerationCommands.class), handler(PlayerCommands.class), handler(NicknameCommands.class),
                    handler(StaffCommands.class), handler(com.dravorax.essentialsdx.afk.AfkManager.class),
                    handler(HubCommands.class), handler(NetworkCommands.class),
                    mock(com.dravorax.essentialsdx.api.service.HomeService.class), mock(com.dravorax.essentialsdx.api.service.WarpService.class));
            for (var entry : declared.entrySet()) {
                String name = entry.getKey(), permission = (String) entry.getValue().get("permission");
                var access = registry.access(name).orElseThrow(() -> new AssertionError("Uninstalled declared command: " + name));
                assertEquals(permission, access.permission(), name + " metadata/registration permission mismatch");
                var command = plugin.getCommand(name); verify(command).setPermission(permission);
                var expected = contract.getProperty(name).split("\\|", -1);
                assertEquals(4, expected.length, name);
                assertEquals(expected[0], permission, name + " reviewed permission changed");
                assertEquals(expected[1], access.module() == null ? "CORE" : access.module().name(), name + " reviewed module changed");
                assertEquals(expected[3], String.join(",", command.getAliases()), name + " reviewed aliases changed");
                rows.add(new Row(name, permission, access.module(), command.getAliases(), command, expected[2]));
            }
            assertEquals(127, rows.size(), "Update the versioned acceptance inventory deliberately when adding commands");
            enable();
        }
        void enable() {
            grants.clear(); invoked.clear();
            for (var config : configs.values()) config.set("enabled", true);
            for (Row row : rows) if (row.module != null) configs.get(row.module.configurationFile()).set("commands." + row.name, true);
        }
        void refused(Row row) {
            for (String label : row.labels()) {
                assertTrue(registry.onCommand(sender, row.command, label, new String[0]), label);
                assertEquals(List.of(), registry.onTabComplete(sender, row.command, label, new String[0]), label);
            }
            assertTrue(invoked.isEmpty(), "Denied/disabled request must not invoke any real binding");
        }
    }

    @TestFactory Stream<DynamicTest> installedCommandGateMatrix() throws Exception {
        var fixture = new Fixture(); var tests = new ArrayList<DynamicTest>();
        for (Row row : fixture.rows) {
            tests.add(DynamicTest.dynamicTest(row.name + " / canonical-alias-namespaced-authorized-routing", () -> {
                fixture.enable(); String method = null;
                for (String label : row.labels()) {
                    var access = fixture.registry.access("/" + label.toUpperCase(Locale.ROOT)).orElseThrow();
                    assertEquals(row.name, access.command()); assertEquals(row.permission, access.permission());
                    int before = fixture.invoked.size();
                    assertTrue(fixture.registry.onCommand(fixture.sender, row.command, label, new String[0]));
                    assertEquals(before + 1, fixture.invoked.size(), label + " must route once");
                    String routed = fixture.invoked.getLast().substring(label.length() + 1);
                    assertEquals(row.expectedHandler, routed, label + " invoked the wrong handler");
                    if (method == null) method = routed; else assertEquals(method, routed, "Alias changed action");
                }
                // Parsed only after the whole XML suite succeeds. Names/nodes are trusted descriptor identifiers.
                System.out.println("EDX_COMMAND_ROW\t" + row.name + "\t" + row.permission + "\t"
                        + (row.module == null ? "CORE" : row.module.name()) + "\t" + String.join(",", row.aliases) + "\t" + method);
            }));
            tests.add(DynamicTest.dynamicTest(row.name + " / missing-permission-denies-execution-and-completion", () -> {
                fixture.enable(); fixture.grants.put(row.permission, false); fixture.refused(row);
            }));
            if (row.module != null) {
                tests.add(DynamicTest.dynamicTest(row.name + " / disabled-module-denies-execution-and-completion", () -> {
                    fixture.enable(); fixture.configs.get(row.module.configurationFile()).set("enabled", false); fixture.refused(row);
                }));
                tests.add(DynamicTest.dynamicTest(row.name + " / disabled-command-denies-execution-and-completion", () -> {
                    fixture.enable(); fixture.configs.get(row.module.configurationFile()).set("commands." + row.name, false); fixture.refused(row);
                }));
            }
        }
        return tests.stream();
    }
}
