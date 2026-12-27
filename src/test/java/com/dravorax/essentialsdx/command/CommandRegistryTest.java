package com.dravorax.essentialsdx.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.module.ModuleManager;
import java.util.List;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;

class CommandRegistryTest {
    @Test @SuppressWarnings("unchecked")
    void everyDeclaredCommandAliasAndNamespacedAliasRejectsAnUnprivilegedSender() throws Exception {
        try (var stream = getClass().getClassLoader().getResourceAsStream("plugin.yml")) {
            java.util.Map<String, Object> metadata = new org.yaml.snakeyaml.Yaml().load(stream);
            var commands = (java.util.Map<String, java.util.Map<String, Object>>) metadata.get("commands");
            for (var entry : commands.entrySet()) {
                String name = entry.getKey(), permission = (String) entry.getValue().get("permission");
                var nativeCommand = mock(PluginCommand.class); var handler = mock(CommandAction.class);
                when(nativeCommand.getName()).thenReturn(name); when(plugin.getCommand(name)).thenReturn(nativeCommand);
                registry.register(name, permission, null, handler, context -> List.of("hidden"));
                var labels = new java.util.ArrayList<String>(); labels.add(name);
                Object aliases = entry.getValue().get("aliases");
                if (aliases instanceof List<?> list) list.forEach(alias -> labels.add(alias.toString()));
                else if (aliases instanceof String alias) labels.add(alias);
                for (String alias : List.copyOf(labels)) labels.add("essentialsdx:" + alias);
                for (String alias : labels) {
                    registry.onCommand(sender, nativeCommand, alias, new String[0]);
                    assertEquals(List.of(), registry.onTabComplete(sender, nativeCommand, alias, new String[0]), alias);
                }
                verify(handler, never()).execute(any()); verify(nativeCommand).setPermission(permission);
            }
        }
    }
    private final JavaPlugin plugin = mock(JavaPlugin.class);
    private final MessageService messages = mock(MessageService.class);
    private final ModuleManager modules = mock(ModuleManager.class);
    private final PluginCommand command = mock(PluginCommand.class);
    private final CommandSender sender = mock(CommandSender.class);
    private final CommandAction action = mock(CommandAction.class);
    private final CommandRegistry registry = new CommandRegistry(plugin, messages, modules);

    private void register() {
        when(plugin.getCommand("workbench")).thenReturn(command);
        when(command.getName()).thenReturn("workbench");
        when(modules.commandEnabled(ModuleManager.Module.WORKSTATIONS, "workbench")).thenReturn(true);
        registry.register("workbench", "essentialsdx.command.workbench", ModuleManager.Module.WORKSTATIONS,
                action, context -> List.of("example"));
    }

    @Test void storagePauseExplainsExpectedRejectionWithoutLoggingAnInternalFailure() {
        register(); when(sender.hasPermission("essentialsdx.command.workbench")).thenReturn(true);
        when(action.execute(any())).thenThrow(new com.dravorax.essentialsdx.storage.StorageUnavailableException("Owner setup is saving; retry."));
        registry.onCommand(sender, command, "workbench", new String[0]);
        verify(messages).sendRaw(sender, "<orange><problem></orange>", java.util.Map.of("problem", "Owner setup is saving; retry."));
        verify(plugin, never()).getLogger();
    }

    @Test
    void inspectorResolvesCanonicalAliasAndNamespaceWithoutInventingPermissions() {
        when(command.getAliases()).thenReturn(List.of("craft"));
        register();
        when(modules.enabled(ModuleManager.Module.WORKSTATIONS)).thenReturn(true);
        when(modules.commandConfigured(ModuleManager.Module.WORKSTATIONS, "workbench")).thenReturn(true);
        for (String name : List.of("workbench", "craft", "/EssentialsDX:CRAFT")) {
            var access = registry.access(name).orElseThrow();
            assertEquals("workbench", access.command()); assertEquals("essentialsdx.command.workbench", access.permission());
            assertEquals(true, access.commandEnabled()); assertEquals(true, access.moduleEnabled());
        }
        assertEquals(java.util.Optional.empty(), registry.access("minecraft:craft"));
    }

    @Test
    void rejectsUnprivilegedCanonicalAliasAndNamespacedForms() {
        register();
        for (final String label : List.of("workbench", "craft", "essentialsdx:craft")) {
            registry.onCommand(sender, command, label, new String[0]);
            assertEquals(List.of(), registry.onTabComplete(sender, command, label, new String[0]));
        }
        verify(action, never()).execute(any());
        verify(command).setPermission("essentialsdx.command.workbench");
    }

    @Test
    void explicitGrantAllowsOnlyEnabledCommand() {
        register();
        when(sender.hasPermission("essentialsdx.command.workbench")).thenReturn(true);
        registry.onCommand(sender, command, "craft", new String[0]);
        verify(action).execute(any());
        assertEquals(List.of("example"), registry.onTabComplete(sender, command, "craft", new String[0]));
    }

    @Test
    void permissionGrantDoesNotBypassModuleSwitch() {
        register();
        when(sender.hasPermission("essentialsdx.command.workbench")).thenReturn(true);
        when(modules.commandEnabled(ModuleManager.Module.WORKSTATIONS, "workbench")).thenReturn(false);
        registry.onCommand(sender, command, "craft", new String[0]);
        verify(action, never()).execute(any());
    }
    @Test void disabledCommandDoesNotFalselyClaimItsModuleIsOff() {
        register();when(sender.hasPermission("essentialsdx.command.workbench")).thenReturn(true);
        when(modules.commandEnabled(ModuleManager.Module.WORKSTATIONS,"workbench")).thenReturn(false);
        when(modules.enabled(ModuleManager.Module.WORKSTATIONS)).thenReturn(true);
        registry.onCommand(sender,command,"craft",new String[0]);
        verify(messages).send(sender,"error.command-disabled",java.util.Map.of("command","workbench","file","modules/workstations/config.yml"));
        verify(action,never()).execute(any());
    }
    @Test @SuppressWarnings("deprecation") void reloadRefreshesBukkitsOwnCachedPermissionDenial() {
        register();when(messages.configuredLegacy("messages.yml","error.no-permission","You do not have permission to use this command.")).thenReturn("New denial");
        registry.refreshPermissionMessages();verify(command).setPermissionMessage("New denial");
    }

    @Test
    void registrationCannotAccidentallyOmitPermission() {
        when(plugin.getCommand("workbench")).thenReturn(command);
        assertThrows(NullPointerException.class, () -> registry.register("workbench", null, null, action));
    }
}
