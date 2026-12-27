package com.dravorax.essentialsdx.moderation;

import static org.junit.jupiter.api.Assertions.*;
import java.time.Duration;
import java.util.Set;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class PunishmentPolicyTest {
    private PunishmentPolicy policy() {
        var yaml = new YamlConfiguration();
        yaml.set("roles.helper.permission", "role.helper");
        yaml.set("roles.helper.power", 10);
        yaml.set("roles.helper.maximum-duration", "1h");
        yaml.set("roles.helper.allow-permanent", false);
        yaml.set("evidence.required-types", java.util.List.of("BAN", "TEMP_BAN", "BLACKLIST"));
        yaml.set("evidence.minimum-length", 8);
        return new PunishmentPolicy(yaml);
    }
    @Test void noAssignedRoleCannotPunishOrdinaryPlayers() {
        var policy = policy();
        var role = policy.role(permission -> false, false, false);
        assertNotNull(policy.denial(permission -> true, role, 0, false, PunishmentType.WARN, Duration.ZERO, ""));
    }
    @Test void equalAndHigherStaffAreProtectedEvenWithActionPermission() {
        var p = policy();
        var helper = p.role(permission -> true, false, false);
        for (int target : new int[]{10, 30, 100})
            assertNotNull(p.denial(permission -> true, helper, target, false, PunishmentType.WARN, Duration.ZERO, ""));
        assertNull(p.denial(permission -> true, helper, 0, false, PunishmentType.WARN, Duration.ZERO, ""));
    }
    @Test void rejectsMissingActionPermissionAndSelfTarget() {
        var p = policy(); var role = p.role(permission -> true, false, false);
        assertNotNull(p.denial(permission -> false, role, 0, false, PunishmentType.WARN, Duration.ZERO, ""));
        assertNotNull(p.denial(permission -> true, role, 0, true, PunishmentType.WARN, Duration.ZERO, ""));
    }
    @Test void maximumAndPermanentLimitsAreSeparate() {
        var p = policy(); var role = p.role(permission -> true, false, false);
        assertNull(p.denial(permission -> true, role, 0, false, PunishmentType.TEMP_MUTE, Duration.ofHours(1), ""));
        assertNotNull(p.denial(permission -> true, role, 0, false, PunishmentType.TEMP_MUTE, Duration.ofSeconds(3601), ""));
        assertNotNull(p.denial(permission -> true, role, 0, false, PunishmentType.MUTE, Duration.ZERO, ""));
    }
    @Test void seriousActionsNeedConcreteEvidenceEvenForConsole() {
        var p = policy(); var console = p.role(permission -> true, true, true);
        assertNotNull(p.denial(permission -> true, console, 100, false, PunishmentType.BAN, Duration.ZERO, ""));
        assertNull(p.denial(permission -> true, console, 100, false, PunishmentType.BAN, Duration.ZERO, "Case link 123"));
    }
    @Test void staleEscalationSelectionsDifferWhenHistoryChanges() {
        var yaml = new YamlConfiguration();
        yaml.set("escalation.offences.spam.stages", java.util.List.of(
                java.util.Map.of("after", 1, "type", "TEMP_MUTE", "duration", "1h")));
        long now = System.currentTimeMillis();
        var original = EscalationPolicy.select(yaml, "spam", PunishmentType.TEMP_MUTE, Duration.ofMinutes(10),
                java.util.List.of(), now);
        var record = new PunishmentRecord(java.util.UUID.randomUUID(), java.util.UUID.randomUUID(), "target",
                java.util.UUID.randomUUID(), "staff", PunishmentType.TEMP_MUTE, "spam", 600000, now, now + 600000,
                "", "", true, 0, "", "spam", "", "");
        var escalated = EscalationPolicy.select(yaml, "spam", PunishmentType.TEMP_MUTE, Duration.ofMinutes(10),
                java.util.List.of(record), now);
        assertNotEquals(original, escalated);
        assertEquals(Duration.ofHours(1), escalated.duration());
        assertEquals(original, EscalationPolicy.select(yaml, "spam", PunishmentType.TEMP_MUTE, Duration.ofMinutes(10),
                java.util.List.of(record.revoked("owner", "id", "Appeal accepted", now)), now));
    }
    @Test void revocationPreservesOriginalFactsAndRecordsActorReason() {
        var id = java.util.UUID.randomUUID(); var actor = java.util.UUID.randomUUID();
        var record = new PunishmentRecord(id, java.util.UUID.randomUUID(), "target", actor, "original",
                PunishmentType.BAN, "original reason", 0, 1, 0, "", "evidence", true, 0, "");
        var revoked = record.revoked("reviewer", "reviewer-id", "Successful appeal", 2);
        assertEquals(actor, revoked.staffId());
        assertEquals("original reason", revoked.reason());
        assertEquals("Successful appeal", revoked.revocationReason());
        assertEquals("reviewer-id", revoked.revokedById());
        assertEquals(id, revoked.id());
        assertFalse(revoked.effectiveAt(3));
    }
}
