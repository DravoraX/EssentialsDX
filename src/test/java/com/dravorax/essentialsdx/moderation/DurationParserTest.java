package com.dravorax.essentialsdx.moderation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class DurationParserTest {
    @org.junit.jupiter.api.Test void describesSecondsWithoutMisleadingZeroMinutes() {
        org.junit.jupiter.api.Assertions.assertEquals("30s", DurationParser.describe(30_000));
        org.junit.jupiter.api.Assertions.assertEquals("1m 30s", DurationParser.describe(90_000));
        org.junit.jupiter.api.Assertions.assertEquals("1h", DurationParser.describe(3_600_000));
    }
    @Test
    void parsesCompoundAndPermanentDurations() {
        assertEquals(Duration.ofMinutes(90), DurationParser.parse("1h30m").orElseThrow());
        assertEquals(Duration.ZERO, DurationParser.parse("permanent").orElseThrow());
        assertEquals(Duration.ofDays(14), DurationParser.parse("2w").orElseThrow());
    }

    @Test
    void rejectsMalformedOrUnboundedDurations() {
        assertTrue(DurationParser.parse("tomorrow").isEmpty());
        assertTrue(DurationParser.parse("999y").isEmpty());
        assertTrue(DurationParser.parse("1h nope").isEmpty());
    }
}
