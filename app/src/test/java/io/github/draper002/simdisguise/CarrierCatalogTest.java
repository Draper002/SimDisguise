package io.github.draper002.simdisguise;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static org.junit.Assert.*;

public class CarrierCatalogTest {
    @Test public void usLabelsPreserveOrderAndAcceptLowercaseRegion() {
        assertEquals(Arrays.asList("AT&T", "T-Mobile", "Verizon", "Sprint"),
                CarrierCatalog.namesFor("us"));
        assertTrue(CarrierCatalog.contains("uS", "T-Mobile"));
        assertEquals("T-Mobile USA", CarrierCatalog.displayNameFor("US", "T-Mobile"));
        assertTrue(CarrierCatalog.contains("US", "AT&T"));
    }

    @Test public void localizedNamesAndSharedBrandsHaveRegionSpecificValues() {
        assertEquals("China Telecom", CarrierCatalog.displayNameFor("CN", "中国电信"));
        assertEquals("3HK", CarrierCatalog.displayNameFor("hk", "3香港"));
        assertEquals("Vodafone UK", CarrierCatalog.displayNameFor("GB", "Vodafone"));
        assertEquals("Vodafone DE", CarrierCatalog.displayNameFor("DE", "Vodafone"));
        assertFalse(CarrierCatalog.contains("JP", "T-Mobile"));
        assertNull(CarrierCatalog.displayNameFor("US", "中国电信"));
    }

    @Test public void unknownInputsNeverSelectAnotherOperator() {
        for (String region : new String[]{null, "", "X", "US ", "USA", "Uſ", "PT", "ZZ"}) {
            assertTrue(CarrierCatalog.namesFor(region).isEmpty());
            assertFalse(CarrierCatalog.contains(region, "T-Mobile"));
        }
        for (String name : new String[]{null, "", "t-mobile", "T-Mobile ", "T-Mobile USA",
                "T-Mobile\n", "自定义", "Test"}) {
            assertFalse(CarrierCatalog.contains("US", name));
            assertNull(CarrierCatalog.displayNameFor("US", name));
        }
    }

    @Test public void selectorsAreReadOnlyAndRoundTrip() {
        assertThrows(UnsupportedOperationException.class,
                () -> CarrierCatalog.namesFor("US").add("Test"));
        int regions = 0;
        int entries = 0;
        for (String iso : Locale.getISOCountries()) {
            List<String> names = CarrierCatalog.namesFor(iso);
            if (!names.isEmpty()) regions++;
            for (String name : names) {
                entries++;
                assertTrue(CarrierCatalog.contains(iso, name));
                assertFalse(CarrierCatalog.displayNameFor(iso, name).isEmpty());
            }
        }
        assertEquals(23, regions);
        assertEquals(74, entries);
    }
}
