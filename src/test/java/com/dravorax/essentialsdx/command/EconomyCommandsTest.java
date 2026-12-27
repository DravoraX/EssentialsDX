package com.dravorax.essentialsdx.command;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.time.Duration;
import org.junit.jupiter.api.Test;

final class EconomyCommandsTest {
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"2.5k,2500.00", "1K,1000.00", "0.125m,125000.00",
            "2M,2000000.00", "1.5b,1500000000.00", "1B,1000000000.00", "0.5t,500000000000.00",
            "1T,1000000000000.00", "1e2k,100000.00", "0.000005k,0.01"})
    void abbreviationsExpandBeforeRounding(String raw, String expected) {
        assertEquals(new BigDecimal(expected), EconomyCommands.parseAmount(raw, 2).orElseThrow());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"", "k", "1kk", "1kb", "-1k", "1 k", " 1k",
            "1k ", "1,000", "NaNk", "1e2147483647t", "0e-2147483647k", "1e30k", "1e-129t"})
    void malformedAndOversizedAbbreviationsAreRejected(String raw) {
        assertTimeout(Duration.ofSeconds(1), () -> assertTrue(EconomyCommands.parseAmount(raw, 2).isEmpty()));
    }
    @Test
    void rejectsCompactExponentBombsWithoutExpandingThem() {
        assertTimeout(Duration.ofSeconds(1), () -> {
            for (String value : new String[]{"1e100000000", "1e-100000000", "1e2147483647",
                    "1e-2147483647", "0e100000000", "9".repeat(129), "NaN", "Infinity", "-1"}) {
                assertTrue(EconomyCommands.parseAmount(value, 2).isEmpty(), value);
            }
        });
    }

    @Test
    void boundedAmountsKeepRoundingAndScientificNotation() {
        assertEquals(new BigDecimal("12.35"), EconomyCommands.parseAmount("12.345", 2).orElseThrow());
        assertEquals(new BigDecimal("1000.00"), EconomyCommands.parseAmount("1e3", 2).orElseThrow());
        assertEquals(new BigDecimal("0.00"), EconomyCommands.parseAmount("0", 2).orElseThrow());
        assertEquals(new BigDecimal("0.12345678"), EconomyCommands.parseAmount("0.12345678", 8).orElseThrow());
        assertTrue(EconomyCommands.parseAmount("999999999999999999999999999999.999", 2).isEmpty());
        assertTrue(EconomyCommands.parseAmount(null, 2).isEmpty());
        assertTrue(EconomyCommands.parseAmount("1", 9).isEmpty());
    }
}
