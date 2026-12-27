package com.dravorax.essentialsdx.command;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/** Read-only explanation. It never dispatches the inspected command or changes permissions. */
public final class PermissionInspector {
    private PermissionInspector() { }
    public record Finding(boolean passed, String label, String explanation) { }

    public static List<Finding> inspect(CommandRegistry.CommandAccess access, Predicate<String> granted,
                                        Set<String> declaredNodes, boolean others, boolean folia) {
        var findings = new ArrayList<Finding>();
        findings.add(new Finding(granted.test(access.permission()), "Base permission", access.permission()));
        if (access.command().equals("tpaauto"))
            findings.add(new Finding(granted.test("essentialsdx.command.tpa"), "Teleport-request permission", "essentialsdx.command.tpa"));
        if (access.command().equals("clearhistory"))
            findings.add(new Finding(granted.test("essentialsdx.punish.action.archive"), "History archive action", "essentialsdx.punish.action.archive"));
        if (access.command().equals("banip"))
            findings.add(new Finding(granted.test("essentialsdx.punish.action.ip_ban"), "IP-ban action", "essentialsdx.punish.action.ip_ban"));
        if (access.module() != null) {
            String file = access.module().configurationFile();
            findings.add(new Finding(access.moduleEnabled(), "Module enabled", file + " -> enabled"));
            findings.add(new Finding(access.commandEnabled(), "Command enabled", file + " -> commands." + access.command()));
        }
        String node = access.permission() + ".others";
        if (declaredNodes.contains(node)) {
            findings.add(new Finding(!others || granted.test(node), others ? "Other-player permission" : "Other-player permission (not needed for self)", node));
        }
        if (folia && others && Set.of("invsee", "enderchest").contains(access.command()))
            findings.add(new Finding(false, "Folia safety restriction", "Live cross-player inventory views are disabled; permissions cannot override region ownership."));
        return List.copyOf(findings);
    }

    public static String conditionalHint(String command) {
        return switch (command) {
            case "rtp" -> "Destination permissions, cooldown, world/region rules and search capacity are checked when used. Try /edx doctor rtp <destination>.";
            case "clearhistory" -> "Explicit archive action permission, lower target rank, an audit reason and one-use confirmation are required. Active restrictions and escalation records are never cleared.";
            case "history" -> "The all view also requires essentialsdx.history.archived; ordinary history excludes archived inactive records.";
            case "tpaauto" -> "Session-only incoming /tpa consent. /tpahere stays manual. Automatic acceptance also requires commands.tpaccept and the current teleport permissions; disconnect resets consent.";
            case "speed", "walkspeed", "flyspeed" -> "modules/utility/speeds.yml also controls the feature, maximum levels, persistence and permission-checked join restoration. A busy/failed durable save is not applied; /flyspeed never grants flight.";
            case "home", "homes", "sethome", "delhome", "renamehome" -> "Home set/delete/rename actions have separate command permissions; home limits and teleport rules still apply.";
            case "kit", "kits" -> "Each kit/tier may require its own permission, cooldown and payment; editing requires separate kit admin permissions. Command rewards additionally require essentialsdx.kits.command-rewards.receive and owner allowlists.";
            case "maintenance" -> "Allow your in-game name with /maintenance allow <IGN> before enabling in game. OP alone does not bypass the login policy; saved names/optional UUIDs survive restart.";
            case "banip" -> "Requires IP-ban action authority, higher staff role power, the role duration cap and permanent authority where applicable. Target must be online; shared/proxy IPs affect other accounts.";
            case "unbanip" -> "Use the saved ban-reference UUID and an audit reason. Revocation does not delete its original record.";
            case "punish", "ban", "tempban", "mute", "tempmute", "warn", "kick", "freeze", "jail" -> "Punishment action, staff role, target rank, duration and evidence are checked against modules/moderation/policy.yml.";
            case "essentialsdx" -> "Admin subcommands also require essentialsdx.admin.<subcommand>. This check does not grant access.";
            case "warp", "warps" -> "Individual warp permissions, cooldowns and region rules still apply.";
            default -> "This is a permission/configuration snapshot, not execution approval. Arguments, cooldowns, target state and other plugins may still block the action.";
        };
    }
}
