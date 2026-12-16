package io.github.draper002.simdisguise.adb

import org.junit.Assert.*
import org.junit.Test

class PairingReplyTest {
    @Test fun shortReplyNeedsCurrentPairingPort() {
        for (port in listOf(null, 0, 1023, 65536)) {
            assertSame(PairingReply.MissingPort, PairingReply.parse("000123", port))
        }
        val r = PairingReply.parse(" 000123 ", 45678) as PairingReply.Ready
        assertEquals(45678, r.port)
        assertEquals("000123", r.code)
        assertFalse(r.toString().contains("000123"))
    }

    @Test fun explicitPortWinsAndAcceptsPhoneKeyboards() {
        for (separator in listOf(" ", "  ", "　", ":", "：", "，", ", ")) {
            for (hint in listOf(56789, null)) {
                val result = PairingReply.parse("41321" + separator + "012345", hint) as PairingReply.Ready
                assertEquals(41321, result.port)
                assertEquals("012345", result.code)
            }
        }
    }

    @Test fun boundsAndExactFormat() {
        for (port in listOf(1024, 65535)) {
            val r = PairingReply.parse("$port 111111", null) as PairingReply.Ready
            assertEquals(port, r.port)
        }
        for (bad in listOf(null, "", "1", "12345", "1234567", "abcd12", "１２３４５６",
                "65536 123456", "1023 123456", "01234 111111", "41321012345",
                "41321\n012345", "127.0.0.1:41321 012345", "123456 123456", "1".repeat(1000))) {
            assertSame(PairingReply.Invalid, PairingReply.parse(bad, 45678))
        }
    }
}
