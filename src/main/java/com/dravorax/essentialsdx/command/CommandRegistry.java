package com.dravorax.essentialsdx.command;

import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.module.ModuleManager;
import com.dravorax.essentialsdx.module.ModuleManager.Module;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.logging.Level;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabCompleter;
import org.bukkit.plugin.java.JavaPlugin;

public final class CommandRegistry implements CommandExecutor, TabCompleter {
    private final JavaPlugin plugin;
    private final MessageService messages;
    private final ModuleManager modules;
    private final Map<String, Registration> registrations = new LinkedHashMap<>();
    private final Map<String, String> aliases = new LinkedHashMap<>();

    public CommandRegistry(final JavaPlugin plugin, final MessageService messages, final ModuleManager modules) {
        this.plugin = plugin;
        this.messages = messages;
        this.modules = modules;
    }

    @SuppressWarnings("deprecation") // Legacy Bukkit gate still needs the configured denial on Spigot.
    public void register(final String label, final String permission, final Module module,
                         final CommandAction action, final CommandSuggestions suggestions) {
        final String normalized = label.toLowerCase(Locale.ROOT);
        final PluginCommand command = Objects.requireNonNull(plugin.getCommand(normalized),
                "Command is missing from plugin.yml: " + normalized);
        Objects.requireNonNull(permission, "Every EssentialsDX command must have a permission");
        registrations.put(normalized, new Registration(permission, module, action, suggestions));
        aliases.put(normalized, normalized);
        command.getAliases().forEach(alias -> aliases.put(alias.toLowerCase(Locale.ROOT), normalized));
        command.setPermission(permission);
        command.setPermissionMessage(messages.configuredLegacy("messages.yml", "error.no-permission",
                "You do not have permission to use this command."));
        command.setExecutor(this);
        command.setTabCompleter(this);
    }

    public void register(final String label, final String permission, final Module module,
                         final CommandAction action) {
        register(label, permission, module, action, context -> List.of());
    }
    /** Bukkit performs its own permission check before onCommand; refresh its cached text too. Global owner only. */
    @SuppressWarnings("deprecation")
    public void refreshPermissionMessages() {
        String denial=messages.configuredLegacy("messages.yml","error.no-permission","You do not have permission to use this command.");
        registrations.keySet().forEach(label->{PluginCommand command=plugin.getCommand(label);if(command!=null)command.setPermissionMessage(denial);});
    }

    @Override
    public boolean onCommand(final CommandSender sender, final Command command, final String label,
                             final String[] arguments) {
        final Registration registration = registrations.get(command.getName().toLowerCase(Locale.ROOT));
        if (registration == null) {
            return false;
        }
        if (!sender.hasPermission(registration.permission)) {
            messages.send(sender, "error.no-permission");
            return true;
        }
        if (registration.module != null && !modules.commandEnabled(registration.module,command.getName())) {
            if(!modules.enabled(registration.module))messages.send(sender,"error.module-disabled",Map.of("module",registration.module.name().toLowerCase(Locale.ROOT)));
            else messages.send(sender,"error.command-disabled",Map.of("command",command.getName(),"file",registration.module.configurationFile()));
            return true;
        }
        try {
            return registration.action.execute(new CommandContext(sender, label, arguments, messages));
        } catch (final com.dravorax.essentialsdx.storage.StorageUnavailableException expected) {
            messages.sendRaw(sender, "<orange><problem></orange>", Map.of("problem", expected.getMessage()));
            return true;
        } catch (final RuntimeException exception) {
            final String reference = UUID.randomUUID().toString().substring(0, 8);
            plugin.getLogger().log(Level.SEVERE, "Command failure reference " + reference, exception);
            messages.send(sender, "error.internal", Map.of("reference", reference));
            return true;
        }
    }

    @Override
    public List<String> onTabComplete(final CommandSender sender, final Command command, final String alias,
                                      final String[] arguments) {
        final Registration registration = registrations.get(command.getName().toLowerCase(Locale.ROOT));
        if (registration == null || (registration.module != null
                && !modules.commandEnabled(registration.module, command.getName()))
                || (registration.permission != null && !sender.hasPermission(registration.permission))) {
            return List.of();
        }
        final String prefix = arguments.length == 0 ? "" : arguments[arguments.length - 1].toLowerCase(Locale.ROOT);
        final List<String> matches = new ArrayList<>();
        for (final String suggestion : registration.suggestions.suggest(
                new CommandContext(sender, alias, arguments, messages))) {
            if (suggestion.toLowerCase(Locale.ROOT).startsWith(prefix)) {
                matches.add(suggestion);
            }
        }
        return matches;
    }

    /** Uses the actual registration, so aliases do not invent different permission nodes. */
    public java.util.Optional<CommandAccess> access(String requested) {
        String label = requested.toLowerCase(Locale.ROOT).replaceFirst("^/", "");
        if (label.startsWith("essentialsdx:")) label = label.substring("essentialsdx:".length());
        String canonical = aliases.get(label);
        if (canonical == null) return java.util.Optional.empty();
        Registration registration = registrations.get(canonical);
        Module module = registration.module;
        return java.util.Optional.of(new CommandAccess(canonical, registration.permission, module,
                module == null || modules.enabled(module), module == null || modules.commandConfigured(module, canonical)));
    }

    /** Enumerates canonical plugin commands for the administrative guide. */
    public List<CommandHelp> helpEntries() {
        var result = new ArrayList<CommandHelp>(registrations.size());
        for (String label : registrations.keySet().stream().sorted().toList()) {
            var command = plugin.getCommand(label);
            if (command == null) continue;
            String usage = Objects.requireNonNullElse(command.getUsage(), "").replace("<command>", label);
            result.add(new CommandHelp(label, usage.isBlank() ? "/" + label : usage, Objects.requireNonNullElse(command.getDescription(), "")));
        }
        return List.copyOf(result);
    }

    public record CommandHelp(String label, String usage, String description) { }

    public record CommandAccess(String command, String permission, Module module, boolean moduleEnabled, boolean commandEnabled) { }

    private record Registration(String permission, Module module, CommandAction action,
                                CommandSuggestions suggestions) { }
}
