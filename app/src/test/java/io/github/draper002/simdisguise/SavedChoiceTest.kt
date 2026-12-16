package io.github.draper002.simdisguise

import org.junit.Assert.*
import org.junit.Test

class SavedChoiceTest {
    private val sim = SimInfo(42, 1, "中国电信", "US", "CN", true, true,
        "CN", "中国电信", null, "46003")
    private val choice = SavedChoice("US", "T-Mobile")

    @Test fun usOnlyCarrierChangeDoesNotDependOnDiscovery() {
        assertEquals("T-Mobile USA", choice.displayName)
        assertEquals(SaveAction.SAVE_AND_APPLY, choice.action(sim, true))
        assertEquals(SaveAction.SAVE, choice.action(sim, false))
        assertFalse(choice.matches(sim))
        val saved = sim.copy(saved = choice)
        assertEquals(SaveAction.APPLY, choice.action(saved, true))
        assertEquals(SaveAction.WAIT_FOR_PAIRING, choice.action(saved, false))
    }

    @Test fun savedLabelSurvivesConfigurationRefresh() {
        val stored = choice.encode(sim)
        val applied = sim.copy(configuredName = "T-Mobile USA", saved = choice)
        assertEquals(choice, SavedChoice.decode(stored, applied))
        assertEquals(SaveAction.CURRENT, choice.action(applied, true))
        assertEquals(SaveAction.SAVE, choice.action(applied.copy(saved = null), true))
        assertFalse(choice.matches(applied.copy(country = "CN")))
        assertFalse(choice.matches(sim.copy(spn = "T-Mobile USA")))
        assertEquals(SaveAction.APPLY, choice.action(applied.copy(configuredName = null), true))
    }

    @Test fun savedChoicesAndRestoreDataAreIndependent() {
        val keep = SavedChoice("US", null)
        assertEquals(keep, SavedChoice.decode(keep.encode(sim), sim))
        assertEquals(SaveAction.UNCHANGED, keep.action(sim, true))
        assertEquals(SaveAction.SAVE, keep.action(sim.copy(saved = choice), true))
        assertEquals(SaveAction.SAVE_AND_APPLY, SavedChoice("HK", null).action(sim, true))
        assertEquals(SaveAction.DISABLED, choice.action(sim.copy(ready = false), true))
    }

    @Test fun ignoreMismatchedOrCorruptPreferences() {
        val raw = choice.encode(sim)
        assertNull(SavedChoice.decode(raw, sim.copy(slot = 2)))
        assertNull(SavedChoice.decode(raw, sim.copy(operatorNumeric = "46001")))
        for (value in listOf(null, "", "1|46003|ZZ|", "1|46003|CN|T-Mobile", "1|46003|US|AT&T|x")) {
            assertNull(SavedChoice.decode(value, sim))
        }
    }

    @Test fun recheckTheCardAndTargetsWithoutDependingOnRoamingOrDataLabels() {
        assertTrue(sim.sameTarget(sim.copy(network = "HK", name = "Roaming", defaultData = false, saved = choice)))
        for (other in listOf(null, sim.copy(id = 43), sim.copy(slot = 2), sim.copy(country = "CA"),
            sim.copy(ready = false), sim.copy(operatorNumeric = "46001"),
            sim.copy(configuredName = "New"), sim.copy(restoreCountry = null))) {
            assertFalse(sim.sameTarget(other))
        }
    }
}
