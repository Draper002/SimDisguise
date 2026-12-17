// SPDX-License-Identifier: Apache-2.0
package io.github.draper002.simdisguise.online

import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class ReleasePolicyTest {
    @Test fun comparesFullStableVersionsNumerically() {
        assertTrue(ReleasePolicy.compare("v0.10.0", "0.9.12")!! > 0)
        assertTrue(ReleasePolicy.compare("v1.0.0", "0.999.9")!! > 0)
        assertTrue(ReleasePolicy.compare("0.3.12", "0.3.2")!! > 0)
        assertTrue(ReleasePolicy.compare("0.2.3", "0.3.0")!! < 0)
        assertEquals(0, ReleasePolicy.compare("v0.3.0", "0.3.0"))
    }

    @Test fun unknownVersionsCannotTriggerAFalseUpdate() {
        for (invalid in listOf("", "1.2", "v1.2.3-rc1", "v0.03.7", "tag-9.0.0",
                "1.2.3/redirect", "1.2.3.4", "-1.0.0", "v2147483648.0.1", "1.2.3\n")) {
            assertNull(ReleasePolicy.compare(invalid, "0.3.0"))
            assertNull(ReleasePolicy.compare("0.3.0", invalid))
        }
    }

    @Test fun onlyProjectPublishedApkIsRecognized() {
        val expected = "https://github.com/Draper002/SimDisguise/releases/download/v0.3.0/SimDisguise.apk"
        assertTrue(ReleasePolicy.isReleaseApk("v0.3.0", "SimDisguise.apk", "uploaded", expected))
        assertFalse(ReleasePolicy.isReleaseApk("v0.3.0", "SimDisguise.apk", "starter", expected))
        assertFalse(ReleasePolicy.isReleaseApk("v0.3.0", "debug.apk", "uploaded", expected))
        assertFalse(ReleasePolicy.isReleaseApk("v0.3.1", "SimDisguise.apk", "uploaded", expected))
        assertFalse(ReleasePolicy.isReleaseApk("v0.3.0", "SimDisguise.apk", "uploaded",
            expected.replace("github.com", "github.com.invalid")))
        assertEquals("https://github.com/Draper002/SimDisguise/releases/latest/download/SimDisguise.apk",
            ReleasePolicy.APK)
    }

    @Test fun lookupExposesOnlyValidCountryCodes() {
        assertEquals("US", countryCode("us"))
        assertEquals("HK", countryCode("HK"))
        for (raw in listOf("", "United States", "U", "A1", "ZZ", " US", "US\n", "İr")) {
            assertNull(countryCode(raw))
        }
    }

    @Test fun capsBodiesEvenWhenLengthIsUnknown() {
        assertEquals("hello", "hello".byteInputStream().boundedBody(5))
        assertThrows(IOException::class.java) { "hello".byteInputStream().boundedBody(4) }
        assertThrows(IOException::class.java) { "0".repeat(4_097).byteInputStream().boundedBody(4_096) }
    }
}
