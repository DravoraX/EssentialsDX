package com.dravorax.essentialsdx.moderation;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.bukkit.configuration.file.YamlConfiguration;

/** Version-one payload shared by legacy import and the durable ledger. */
final class PunishmentCodec {
    private PunishmentCodec() { }
    static List<PunishmentRecord> decode(YamlConfiguration yaml) {
        var section = yaml.getConfigurationSection("records");
        if (section == null) {
            if (yaml.contains("records")) throw new IllegalArgumentException("records must be a mapping");
            return List.of();
        }
        var result = new ArrayList<PunishmentRecord>();
        for (String id : section.getKeys(false)) {
            if (!section.isConfigurationSection(id)) throw new IllegalArgumentException("Invalid punishment " + id);
            String p = id + ".";
            result.add(new PunishmentRecord(UUID.fromString(id), UUID.fromString(section.getString(p + "player-id", "")),
                    section.getString(p + "player-name", "Unknown"), UUID.fromString(section.getString(p + "staff-id", "")),
                    section.getString(p + "staff-name", "Unknown"), PunishmentType.valueOf(section.getString(p + "type", "")),
                    section.getString(p + "reason", "No reason provided"), section.getLong(p + "duration-millis"),
                    section.getLong(p + "created-at"), section.getLong(p + "expires-at"), section.getString(p + "ip-hash", ""),
                    section.getString(p + "evidence", ""), section.getBoolean(p + "active"), section.getLong(p + "revoked-at"),
                    section.getString(p + "revoked-by", ""), section.getString(p + "offence-id", ""),
                    section.getString(p + "revoked-by-id", ""), section.getString(p + "revocation-reason", "")));
        }
        return List.copyOf(result);
    }
    static String encode(Collection<PunishmentRecord> records) {
        var yaml = new YamlConfiguration();
        for (var r : records) {
            String p = "records." + r.id() + ".";
            yaml.set(p + "player-id", r.playerId().toString()); yaml.set(p + "player-name", r.playerName());
            yaml.set(p + "staff-id", r.staffId().toString()); yaml.set(p + "staff-name", r.staffName());
            yaml.set(p + "type", r.type().name()); yaml.set(p + "reason", r.reason());
            yaml.set(p + "duration-millis", r.durationMillis()); yaml.set(p + "created-at", r.createdAtEpochMilli());
            yaml.set(p + "expires-at", r.expiresAtEpochMilli()); yaml.set(p + "ip-hash", r.ipHash());
            yaml.set(p + "evidence", r.evidence()); yaml.set(p + "active", r.active());
            yaml.set(p + "revoked-at", r.revokedAtEpochMilli()); yaml.set(p + "revoked-by", r.revokedBy());
            yaml.set(p + "offence-id", r.offenceId()); yaml.set(p + "revoked-by-id", r.revokedById());
            yaml.set(p + "revocation-reason", r.revocationReason());
        }
        return yaml.saveToString();
    }
}
