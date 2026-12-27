package com.dravorax.essentialsdx.economy;

import static org.junit.jupiter.api.Assertions.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class MoneyAmountsTest {
    @Test void rejectsHugeExponentsBeforeRoundingOrRendering() {
        assertTimeoutPreemptively(Duration.ofSeconds(1), () -> {
            for (String amount : new String[] {"1e100000000", "1e-100000000", "1e2147483647", "0e-2147483647"}) {
                BigDecimal decimal = new BigDecimal(amount);
                assertThrows(IllegalArgumentException.class, () -> MoneyAmounts.normalize(decimal, 2, RoundingMode.HALF_UP));
                assertThrows(IllegalArgumentException.class, () -> MoneyAmounts.requireStored(decimal));
            }
        });
    }

    @Test void retainsSupportedPrecisionAndExistingRounding() {
        assertEquals(new BigDecimal("12.35"), MoneyAmounts.normalize(new BigDecimal("12.345"), 2, RoundingMode.HALF_UP));
        assertDoesNotThrow(() -> MoneyAmounts.requireStored(new BigDecimal("999999999999999999999999999999.99999999")));
        assertThrows(IllegalArgumentException.class, () -> MoneyAmounts.requireNonNegative(BigDecimal.ONE.negate()));
    }
}
