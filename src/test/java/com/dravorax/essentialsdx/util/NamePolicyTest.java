package com.dravorax.essentialsdx.util;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class NamePolicyTest {
    @Test
    void acceptsExpectedDestinationNames() {
        assertTrue(NamePolicy.validDestinationName("home"));
        assertTrue(NamePolicy.validDestinationName("base_2"));
        assertTrue(NamePolicy.validDestinationName("nether-roof"));
        assertTrue(NamePolicy.validDestinationName("A123"));
    }

    @Test
    void rejectsUnsafeOrAmbiguousNames() {
        assertFalse(NamePolicy.validDestinationName(null));
        assertFalse(NamePolicy.validDestinationName(""));
        assertFalse(NamePolicy.validDestinationName("contains space"));
        assertFalse(NamePolicy.validDestinationName("../escape"));
        assertFalse(NamePolicy.validDestinationName("<click:run_command:'/op me'>"));
        assertFalse(NamePolicy.validDestinationName("a".repeat(25)));
    }
}

