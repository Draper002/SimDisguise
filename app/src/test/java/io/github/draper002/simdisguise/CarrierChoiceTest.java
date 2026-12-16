package io.github.draper002.simdisguise;

import org.junit.Test;
import static org.junit.Assert.*;

public class CarrierChoiceTest {
    @Test public void defaultDoesNotChangeName() {
        assertEquals(0, CarrierChoice.index("US", null));
        assertNull(CarrierChoice.resolve("apply", "us", 0));
        assertNull(CarrierChoice.resolve("restore", "us", 0));
        assertNull(CarrierChoice.resolve("apply", "nz", 0));
    }
    @Test public void resolvesByRegion() {
        assertEquals("T-Mobile USA", CarrierChoice.resolve("apply", "us", CarrierChoice.index("US", "T-Mobile")));
        assertEquals("China Telecom", CarrierChoice.resolve("apply", "cn", CarrierChoice.index("CN", "中国电信")));
        assertThrows(IllegalArgumentException.class, () -> CarrierChoice.index("GB", "T-Mobile"));
        assertThrows(IllegalArgumentException.class, () -> CarrierChoice.index("US", "Unknown"));
    }
    @Test public void rejectsInvalidIndexAndRestoreWithPreset() {
        for (int n : new int[] { -1, 5, 1024, Integer.MAX_VALUE })
            assertThrows(IllegalArgumentException.class, () -> CarrierChoice.resolve("apply", "us", n));
        assertThrows(IllegalArgumentException.class, () -> CarrierChoice.resolve("restore", "us", 1));
        assertThrows(IllegalArgumentException.class, () -> CarrierChoice.resolve("apply", "nz", 1));
    }
    @Test public void sendsOnlyPresetNumber() {
        String apk = "/data/app/~~a==" + "/" + BuildConfig.APPLICATION_ID + "-c==/base.apk";
        String request = LocalRequest.command(apk, "apply", 2, "us", "46011", CarrierChoice.index("us", "AT&T"));
        assertTrue(request.endsWith("apply 2 us 46011 1"));
        assertFalse(request.contains("AT&T"));
        assertThrows(IllegalArgumentException.class, () -> LocalRequest.command(apk,"restore",1,"us","46011",1));
        Exception err = assertThrows(IllegalStateException.class, () -> LocalRequest.readResult("SIMDISGUISE/1 DISPLAY"));
        assertEquals("DISPLAY_UNAVAILABLE",err.getMessage());
    }
}
