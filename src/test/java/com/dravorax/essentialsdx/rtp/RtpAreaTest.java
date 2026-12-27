package com.dravorax.essentialsdx.rtp;

import java.util.Random;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RtpAreaTest {
    @Test void impossibleBorderNeverShrinksTheConfiguredMinimum() {
        assertTrue(RtpArea.create(0, 0, 100, 500, 5000).isEmpty());
        assertTrue(RtpArea.create(0, 0, 32, 0, 5000).isEmpty());
        assertTrue(RtpArea.create(0, 0, 1000, 20, 20).isEmpty());
    }

    @Test void invalidNumbersFailClosed() {
        for (double invalid : new double[] {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
            assertTrue(RtpArea.create(invalid, 0, 1000, 0, 20).isEmpty());
            assertTrue(RtpArea.create(0, invalid, 1000, 0, 20).isEmpty());
            assertTrue(RtpArea.create(0, 0, invalid, 0, 20).isEmpty());
            assertTrue(RtpArea.create(0, 0, 1000, invalid, 20).isEmpty());
            assertTrue(RtpArea.create(0, 0, 1000, 0, invalid).isEmpty());
        }
    }

    @Test void snappedBlockCentresRespectBothRadiiAndOffCentreBorders() {
        var random = new Random(7801);
        for (double center : new double[] {0, .27, -34.8, 12345.4}) {
            var area = RtpArea.create(center, -center, 1100, 500, 5000).orElseThrow();
            for (int i = 0; i < 2000; i++) {
                var column = area.sample(random).orElseThrow();
                double radius = Math.hypot(column.x() + .5 - center, column.z() + .5 + center);
                assertTrue(radius >= 500 && radius <= 534, "Actual block centre must respect the annulus");
            }
        }
    }

    @Test void impossibleWorldCoordinatesReturnWithoutUnboundedRetries() {
        var area = RtpArea.create(40_000_000, 40_000_000, 1000, 0, 20).orElseThrow();
        assertTrue(area.sample(new Random(1)).isEmpty());
    }
}
