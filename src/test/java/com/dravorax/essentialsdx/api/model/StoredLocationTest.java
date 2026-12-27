package com.dravorax.essentialsdx.api.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class StoredLocationTest {
    @Test
    void normalizesBlankOptionalRoutingFields() {
        final StoredLocation location = new StoredLocation("world", 1, 2, 3, 4, 5, " ", "");
        assertNull(location.region());
        assertNull(location.server());
        assertEquals("world", location.world());
    }

    @Test
    void rejectsNonFiniteCoordinates() {
        assertThrows(IllegalArgumentException.class,
                () -> new StoredLocation("world", Double.NaN, 2, 3, 0, 0, null, null));
        assertThrows(IllegalArgumentException.class,
                () -> new StoredLocation("world", 1, Double.POSITIVE_INFINITY, 3, 0, 0, null, null));
    }

    @Test
    void rejectsBlankWorld() {
        assertThrows(IllegalArgumentException.class,
                () -> new StoredLocation(" ", 1, 2, 3, 0, 0, null, null));
    }
}

