package io.github.draper002.simdisguise.compat;

import org.junit.Test;
import static org.junit.Assert.*;

public class CarrierDisplayTest {
    @Test public void identifiedSubsetUsesBothValuesOrRequestsAFullRead() {
        assertNotNull(CarrierDisplay.decodeFields(true, true, true, true, "T-Mobile USA"));
        assertNotNull(CarrierDisplay.decodeFields(true, true, false, true, ""));
        assertNull(CarrierDisplay.decodeFields(true, true, false, false, null));
        assertNull(CarrierDisplay.decodeFields(true, true, null, true, "Original"));
    }

    @Test public void fullReadDistinguishesExplicitNullFromMissingName() {
        assertNotNull(CarrierDisplay.decodeFields(false, true, false, true, null));
        assertThrows(IllegalStateException.class,
                () -> CarrierDisplay.decodeFields(false, true, false, false, null));
        assertThrows(IllegalStateException.class,
                () -> CarrierDisplay.decodeFields(false, true, null, true, "Original"));
    }

    @Test public void unidentifiedOrMalformedValuesCannotBecomeSnapshots() {
        for (boolean subset : new boolean[]{false, true}) {
            assertThrows(IllegalStateException.class,
                    () -> CarrierDisplay.decodeFields(subset, false, false, true, ""));
            assertThrows(IllegalStateException.class,
                    () -> CarrierDisplay.decodeFields(subset, false, null, false, null));
            assertThrows(IllegalStateException.class,
                    () -> CarrierDisplay.decodeFields(subset, true, "true", true, "Original"));
            assertThrows(IllegalStateException.class,
                    () -> CarrierDisplay.decodeFields(subset, true, false, true, 123));
        }
    }
}
