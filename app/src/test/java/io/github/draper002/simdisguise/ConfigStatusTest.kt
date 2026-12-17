// SPDX-License-Identifier: Apache-2.0
package io.github.draper002.simdisguise

import org.junit.Assert.*
import org.junit.Test

class ConfigStatusTest {
    private val sim = SimInfo(41, 1, "SIM", "US", "CN", true, true, "CN", "中国电信",
        "T-Mobile USA", "46003", SavedChoice("US", "T-Mobile"))

    @Test fun comparesSystemOverridesIndependentlyOfNetworkAndSpn() {
        assertTrue(sim.status().matches)
        assertFalse(sim.status().mismatch)
        assertEquals(ConfigStatus(Match.MATCH, Match.MATCH), sim.status())
        assertEquals(ConfigStatus(Match.MISMATCH, Match.MATCH), sim.copy(country = "CN").status())
        assertEquals(ConfigStatus(Match.MATCH, Match.MISMATCH), sim.copy(configuredName = null).status())
        assertTrue(sim.copy(configuredName = null).status().mismatch)
        assertTrue(sim.copy(country = "HK").status().mismatch)
    }

    @Test fun unavailableReadbackDoesNotImplyLossOrSuccess() {
        val missing = sim.copy(configuredName = null, carrierKnown = false)
        assertEquals(ConfigStatus(Match.MATCH, Match.UNKNOWN), missing.status())
        assertFalse(missing.status().matches)
        assertFalse(missing.status().mismatch)
        val unready = sim.copy(ready = false, country = "HK").status()
        assertEquals(ConfigStatus(Match.UNKNOWN, Match.UNKNOWN), unready)
        assertFalse(unready.mismatch)
    }

    @Test fun unsavedOrOptionalDoesNotRaiseAnAlert() {
        val empty = sim.copy(saved = null).status()
        assertFalse(empty.matches)
        assertFalse(empty.mismatch)
        assertEquals(ConfigStatus(Match.UNUSED, Match.UNUSED), empty)
        val keep = sim.copy(carrierKnown = false).status(SavedChoice("US", null))
        assertEquals(Match.UNUSED, keep.carrier)
        assertTrue(keep.matches)
    }
}
