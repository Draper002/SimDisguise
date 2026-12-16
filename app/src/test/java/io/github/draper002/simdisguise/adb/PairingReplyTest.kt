package io.github.draper002.simdisguise.adb

import org.junit.Assert.*
import org.junit.Test

class PairingReplyTest {
    @Test fun sixDigitsEnableInAppSubmissionBeforeDiscovery() {
        for (valid in listOf("001234", "000000", "987654")) {
            assertTrue(PairingReply.canSubmit(valid, busy = false))
            assertFalse(PairingReply.canSubmit(valid, busy = true))
        }
        for (invalid in listOf("", "00123", "1234567", " 012345", "１２３４５６", "01a456")) {
            assertFalse(PairingReply.canSubmit(invalid, busy = false))
        }
    }

    @Test fun acceptsOnlyTheSixDigitsAndPreservesZeros() {
        assertEquals("000123", PairingReply.code(" 000123 "))
        assertEquals("001230", PairingReply.code("001230"))
        assertEquals("000000", PairingReply.code("000000"))
    }

    @Test fun rejectsExplicitNetworkParametersEvenWithAValidCode() {
        for (separator in listOf(" ", "  ", "　", ":", "：", "，", ", ", "", "\n")) {
            assertNull(PairingReply.code("41321" + separator + "012345"))
        }
        assertNull(PairingReply.code("127.0.0.1:41321 012345"))
    }

    @Test fun malformedRepliesAreNeverSubmitted() {
        for (bad in listOf(null, "", "1", "12345", "1234567", "abcd12", "１２３４５６",
                "123 456", "123456 123456", "1".repeat(1000))) {
            assertNull(PairingReply.code(bad))
        }
    }
}
