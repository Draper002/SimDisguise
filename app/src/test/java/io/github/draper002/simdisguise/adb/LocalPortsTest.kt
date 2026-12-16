// SPDX-License-Identifier: Apache-2.0
package io.github.draper002.simdisguise.adb

import java.net.InetAddress
import org.junit.Assert.*
import org.junit.Test

class LocalPortsTest {
    private val here = InetAddress.getByAddress(byteArrayOf(10, 0, 0, 9))
    private val peer = InetAddress.getByAddress(byteArrayOf(10, 0, 0, 10))

    @Test fun pairingAndConnectionNeverCross() {
        assertTrue(PortFilter.matches("_adb-tls-pairing._tcp.", true))
        assertTrue(PortFilter.matches("._adb-tls-connect._tcp", false))
        assertTrue(PortFilter.matches("_ADB-TLS-CONNECT._tcp.local.", false))
        assertFalse(PortFilter.matches("_adb-tls-connect._tcp.", true))
        assertFalse(PortFilter.matches("_adb-tls-pairing._tcp.", false))
        assertFalse(PortFilter.matches("_adb-tls-connect._tcp.example", false))
        assertFalse(PortFilter.matches(null, true))
    }

    @Test fun acceptsOnlyValidPortsWithExclusivelyLocalHosts() {
        fun candidate(port: Int, vararg hosts: InetAddress) =
            PortFilter.local(port, hosts.toList()) { it == here }
        assertEquals(40123, candidate(40123, here))
        assertEquals(65535, candidate(65535, here))
        for (port in listOf(-1, 0, 1023, 65536)) assertNull(candidate(port, here))
        assertNull(candidate(40123))
        assertNull(candidate(40123, peer))
        assertNull(candidate(40123, here, peer))
        assertNull(PortFilter.local(40123, listOf(here)) { false })
        for (address in listOf(byteArrayOf(127, 0, 0, 1), ByteArray(4), byteArrayOf(-32, 0, 0, 1))) {
            assertNull(PortFilter.local(40123, listOf(InetAddress.getByAddress(address))) { true })
        }
    }

    @Test fun onlyOneDistinctPortMayBeSuggested() {
        assertNull(PortFilter.unique(emptyList()))
        assertNull(PortFilter.unique(listOf(null)))
        assertEquals(40123, PortFilter.unique(listOf(40123, null, 40123)))
        assertNull(PortFilter.unique(listOf(40123, null, 40124)))
    }
}
