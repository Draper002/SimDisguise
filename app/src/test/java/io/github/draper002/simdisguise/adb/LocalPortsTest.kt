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

    @Test fun bothAddressesNeedLocalProofEvenWithDualStack() {
        val localV6 = InetAddress.getByName("2001:db8::1")
        val unknownV6 = InetAddress.getByName("2001:db8::2")
        val links = listOf(localV6)
        fun check(vararg hosts: InetAddress) =
            PortFilter.local(40210, hosts.toList(), links) { it == here }
        assertEquals(40210, check(here, localV6))
        assertEquals(40210, check(localV6))
        assertNull(check(here, unknownV6))
        assertNull(check(here, localV6, peer))
        assertNull(check(localV6, unknownV6))
    }

    @Test fun linkPropertiesCannotMakeSpecialAddressesAcceptable() {
        for (value in listOf("0.0.0.0", "127.0.0.1", "224.0.0.1", "::", "::1", "ff02::1")) {
            val host = InetAddress.getByName(value)
            assertNull(PortFilter.local(40210, listOf(host), listOf(host)) { false })
        }
    }

    @Test fun sameNameOnTwoKnownNetworksIsNotTheSameService() {
        val wifi = "instance" to 101L
        assertTrue(PortFilter.sameInstance(wifi, wifi))
        assertTrue(PortFilter.sameInstance(wifi, "instance" to null))
        assertTrue(PortFilter.sameInstance("instance" to null, wifi))
        assertFalse(PortFilter.sameInstance(wifi, "instance" to 102L))
        assertFalse(PortFilter.sameInstance(wifi, "other" to null))
    }
}
