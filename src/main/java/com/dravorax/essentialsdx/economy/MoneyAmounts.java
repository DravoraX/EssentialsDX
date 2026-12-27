package com.dravorax.essentialsdx.economy;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Bounds decimal work before scaling or rendering attacker-controlled exponents. */
public final class MoneyAmounts {
    private MoneyAmounts() { }

    public static BigDecimal normalize(final BigDecimal amount, final int decimals, final RoundingMode rounding) {
        if (amount == null || amount.precision() > 128 || amount.scale() < -128 || amount.scale() > 128
                || (long) amount.precision() - amount.scale() > 30)
            throw new IllegalArgumentException("Amount exceeds the supported decimal range");
        final BigDecimal normalized = amount.setScale(Math.max(0, Math.min(8, decimals)), rounding);
        requireStored(normalized);
        return normalized;
    }

    public static void requireStored(final BigDecimal amount) {
        if (amount == null || amount.precision() > 38 || amount.scale() > 8 || amount.scale() < -30
                || (long) amount.precision() - amount.scale() > 30)
            throw new IllegalArgumentException("Amount exceeds the supported storage range");
    }

    public static void requireNonNegative(final BigDecimal amount) {
        requireStored(amount);
        if (amount.signum() < 0) throw new IllegalArgumentException("Amount must not be negative");
    }
}
