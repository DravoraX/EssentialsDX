package com.dravorax.essentialsdx.moderation;

import java.util.UUID;
import org.bukkit.configuration.file.YamlConfiguration;

/** Reports are allegations, not automatic punishments. Edits produce separate audit events. */
public record CaseRecord(UUID id, UUID targetId, UUID reporterId, String reporterName, String reason,
                         String status, String assignee, String evidence, String appeal,
                         long createdAt, long updatedAt, int revision) {
    public CaseRecord {
        java.util.Objects.requireNonNull(id); java.util.Objects.requireNonNull(targetId); java.util.Objects.requireNonNull(reporterId);
        reporterName = text(reporterName, 64, false); reason = text(reason, 1000, false);
        assignee = text(assignee, 64, true); evidence = text(evidence, 2000, true); appeal = text(appeal, 1000, true);
        if (!java.util.Set.of("OPEN", "CLOSED").contains(status) || createdAt < 0 || updatedAt < createdAt || revision < 1)
            throw new IllegalArgumentException("Invalid case state");
    }
    static String text(String value, int maximum, boolean emptyAllowed) {
        if (value == null || (!emptyAllowed && value.isBlank()) || value.length() > maximum
                || value.codePoints().anyMatch(Character::isISOControl)) throw new IllegalArgumentException("Invalid case text (maximum " + maximum + " characters; no control characters)");
        return value.strip();
    }
    public CaseRecord changed(String action, String value, long now) {
        value = text(value, action.equals("EVIDENCE") ? 2000 : 1000, false);
        return new CaseRecord(id, targetId, reporterId, reporterName, reason,
                action.equals("CLOSE") ? "CLOSED" : action.equals("REOPEN") ? "OPEN" : status,
                action.equals("ASSIGN") ? UUID.fromString(value).toString() : assignee,
                action.equals("EVIDENCE") ? value : evidence, action.equals("APPEAL") ? value : appeal,
                createdAt, Math.max(createdAt, now), Math.addExact(revision, 1));
    }
    String encode() {
        var y = new YamlConfiguration();
        y.set("id", id.toString()); y.set("target", targetId.toString()); y.set("reporter", reporterId.toString());
        y.set("reporter-name", reporterName); y.set("reason", reason); y.set("status", status); y.set("assignee", assignee);
        y.set("evidence", evidence); y.set("appeal", appeal); y.set("created", createdAt); y.set("updated", updatedAt); y.set("revision", revision);
        return y.saveToString();
    }
    static CaseRecord decode(String payload) throws org.bukkit.configuration.InvalidConfigurationException {
        var y = new YamlConfiguration(); y.loadFromString(payload);
        return new CaseRecord(UUID.fromString(y.getString("id", "")), UUID.fromString(y.getString("target", "")),
                UUID.fromString(y.getString("reporter", "")), y.getString("reporter-name"), y.getString("reason"),
                y.getString("status"), y.getString("assignee", ""), y.getString("evidence", ""), y.getString("appeal", ""),
                y.getLong("created"), y.getLong("updated"), y.getInt("revision"));
    }
    public record Event(long sequence, String action, UUID actorId, String actorName, String detail, long createdAt) { }
}
