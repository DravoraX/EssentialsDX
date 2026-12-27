package com.dravorax.essentialsdx.moderation;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import org.bukkit.configuration.file.YamlConfiguration;

/** Selection is reviewed first and recomputed at confirmation, including its offence count. */
public final class EscalationPolicy {
    private EscalationPolicy() { }
    public record Selection(PunishmentType type, Duration duration, long previousOffences, long configRevision) {
        public Selection(PunishmentType type, Duration duration, long previousOffences) {
            this(type, duration, previousOffences, 0L);
        }
    }

    public static Selection select(final YamlConfiguration policy, final String preset,
                                   final PunishmentType original, final Duration duration,
                                   final List<PunishmentRecord> history, final long now) {
        if (!policy.getBoolean("escalation.enabled", true)) return new Selection(original, duration, 0);
        final long since = now - Duration.ofDays(policy.getInt("escalation.lookback-days", 30)).toMillis();
        final long previous = history.stream().filter(record -> record.offenceId().equals(preset)
                && record.revokedAtEpochMilli() == 0 && record.createdAtEpochMilli() >= since).count();
        return select(policy, preset, original, duration, previous);
    }

    public static Selection select(final YamlConfiguration policy, final String preset,
                                   final PunishmentType original, final Duration duration, final long previous) {
        if (!policy.getBoolean("escalation.enabled", true)) return new Selection(original, duration, 0);
        var selected = new Selection(original, duration, previous);
        long highest = -1;
        for (var stage : policy.getMapList("escalation.offences." + preset + ".stages")) {
            final long after = Long.parseLong(String.valueOf(stage.get("after")));
            if (after <= previous && after > highest) {
                selected = new Selection(PunishmentType.valueOf(String.valueOf(stage.get("type"))
                        .toUpperCase(Locale.ROOT)), DurationParser.parse(String.valueOf(stage.get("duration"))).orElseThrow(),
                        previous);
                highest = after;
            }
        }
        return selected;
    }
}
