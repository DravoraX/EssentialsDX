package com.dravorax.essentialsdx.moderation;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class PunishmentRecordTest {
    @Test
    void activeRecordExpiresAndCanBeRevoked() {
        final PunishmentRecord record = new PunishmentRecord(
                UUID.randomUUID(), UUID.randomUUID(), "Player", UUID.randomUUID(), "Staff",
                PunishmentType.TEMP_BAN, "Reason", 1_000L, 10_000L, 11_000L,
                "hash", "evidence", true, 0L, "");
        assertTrue(record.effectiveAt(10_500L));
        assertFalse(record.effectiveAt(11_000L));
        assertFalse(record.revoked("Admin", 10_600L).effectiveAt(10_700L));
    }
}
