package io.github.draper002.simdisguise;

import org.junit.Test;
import static org.junit.Assert.*;

public class LocalRequestTest {
    private static final String APK =
            "/data/app/~~RKgC919Gki-Q==/" + BuildConfig.APPLICATION_ID + "-1Bd4sls_Ug==/base.apk";

    @Test public void bothChoicesMapToOurOwnEntryPoint() {
        for (String action : new String[]{"apply", "restore"}) {
            String output = LocalRequest.command(APK, action, 2, "us", "310260");
            assertTrue(output.endsWith("io.github.draper002.simdisguise.compat.LocalOperation " +
                    action + " 2 us 310260"));
        }
    }

    @Test public void unknownAndMalformedRequestsAreRejected() {
        for (String code : new String[]{"zz", "00", "", "us ", "us\n", "U", "us 46011", "US"}) {
            assertThrows(IllegalArgumentException.class, () ->
                    LocalRequest.command(APK, "apply", 1, code, "46011"));
        }
        assertThrows(IllegalArgumentException.class, () ->
                LocalRequest.command(APK, "other", 1, "cn", "46011"));
        assertThrows(IllegalArgumentException.class, () ->
                LocalRequest.command(APK, "restore", -1, "cn", "46011"));
        assertThrows(IllegalArgumentException.class, () ->
                LocalRequest.command(APK, "apply", 1, "cn", "4601x"));
    }

    @Test public void otherInstallPathsAreRejected() {
        for (String path : new String[]{APK+" ", APK.replace("002", "003"), "/tmp/base.apk",
                APK.replace("~~", "../"), APK.replace("~~", "a b")}) {
            assertThrows(IllegalArgumentException.class, () ->
                    LocalRequest.command(path, "apply", 1, "jp", "46011"));
        }
    }

    @Test public void acceptsOneCompleteReplyOnly() {
        assertEquals("OK", LocalRequest.readResult("preface\r\nSIMDISGUISE/1 OK\r\n"));
        assertEquals("PENDING", LocalRequest.readResult("SIMDISGUISE/1 PENDING"));
        assertThrows(SecurityException.class, () -> LocalRequest.readResult("SIMDISGUISE/1 DENIED"));
        for (String text : new String[]{"", "OK", "SIMDISGUISE/1 OK\nSIMDISGUISE/1 OK", "SIMDISGUISE/1 BAD",
                "SIMDISGUISE/1 TIMEOUT", "SIMDISGUISE/1 CHANGED", "SIMDISGUISE/1 OKAY"}) {
            assertThrows(IllegalStateException.class, () -> LocalRequest.readResult(text));
        }
    }
}
