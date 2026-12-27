package com.dravorax.essentialsdx.moderation;

import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;
import org.bukkit.configuration.file.YamlConfiguration;

/** Pure authorization policy shared by commands and the GUI, evaluated at commit time. */
public final class PunishmentPolicy {
    public static final String FILE = "modules/moderation/policy.yml";
    public record Role(String name, int power, Duration maximum, boolean permanent) { }
    private final YamlConfiguration config;

    public PunishmentPolicy(final YamlConfiguration config) { this.config = config; }

    public Role role(final Predicate<String> permissions, final boolean op, final boolean console) {
        if (console) return new Role("console", Integer.MAX_VALUE, Duration.ZERO, true);
        Role selected = op ? new Role("operator", 100, Duration.ZERO, true)
                : new Role("unassigned", 0, Duration.ZERO, false);
        var section = config.getConfigurationSection("roles");
        if (section != null) {
            for (String id : section.getKeys(false).stream().sorted().toList()) {
                if (!permissions.test(section.getString(id + ".permission", "essentialsdx.role." + id))) continue;
                final Role role = new Role(id, section.getInt(id + ".power"),
                        maximumDuration(section.getString(id + ".maximum-duration", "unlimited")),
                        section.getBoolean(id + ".allow-permanent", false));
                if (role.power > selected.power) selected = role;
            }
        }
        return selected;
    }

    public String denial(final Predicate<String> permissions, final Role staff, final int targetPower,
                         final boolean self, final PunishmentType type, final Duration duration,
                         final String evidence) {
        return denial(permissions, staff, targetPower, self, type.name(), actionPermission(type),
                type != PunishmentType.KICK && type != PunishmentType.WARN, duration, evidence);
    }

    public String ipBanDenial(Predicate<String> permissions, Role staff, Duration duration, String evidence) {
        return denial(permissions, staff, 0, false, "IP_BAN", "essentialsdx.punish.action.ip_ban", true, duration, evidence);
    }

    private String denial(Predicate<String> permissions, Role staff, int targetPower, boolean self,
                          String type, String actionPermission, boolean durationApplies, Duration duration, String evidence) {
        if (!permissions.test(actionPermission)) return "Missing " + actionPermission;
        if (self) return "You cannot punish yourself.";
        if (staff.power <= targetPower) return "Target is equally or more highly ranked than you.";
        if (duration == null || duration.isNegative()) return "Duration must be non-negative.";
        if (durationApplies) {
            if (duration.isZero() && !staff.permanent) return "Your role cannot issue permanent punishments.";
            if (!staff.maximum.isZero() && duration.compareTo(staff.maximum) > 0) {
                return "Your role's maximum is " + DurationParser.describe(staff.maximum.toMillis()) + ".";
            }
        }
        if (config.getStringList("evidence.required-types").contains(type)
                && (evidence == null || evidence.strip().length() < config.getInt("evidence.minimum-length", 8))) {
            return "Evidence is required. Use --evidence followed by a case link or concrete notes.";
        }
        return null;
    }

    public static String actionPermission(final PunishmentType type) {
        return "essentialsdx.punish.action." + type.name().toLowerCase(java.util.Locale.ROOT);
    }

    public static Duration maximumDuration(final String value) {
        if ("unlimited".equalsIgnoreCase(value)) return Duration.ZERO;
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Missing maximum duration");
        return DurationParser.parse(value).filter(duration -> !duration.isZero()).orElseThrow(
                () -> new IllegalArgumentException("Use a finite duration or unlimited"));
    }
}
