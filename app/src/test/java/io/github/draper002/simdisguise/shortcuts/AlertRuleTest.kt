// SPDX-License-Identifier: Apache-2.0
package io.github.draper002.simdisguise.shortcuts

import io.github.draper002.simdisguise.SavedChoice
import io.github.draper002.simdisguise.SimInfo
import org.junit.Assert.*
import org.junit.Test

class AlertRuleTest {
    private val applied = SimInfo(42, 1, "Test", "US", "CN", true, true, "CN", "Original",
        "T-Mobile USA", "46003", SavedChoice("US", "T-Mobile"))
    private val baseline = AlertRule.observe(null, applied).marker

    @Test fun onlyRealLossIsReportedAndItRearmsAfterRecovery() {
        assertNotNull(baseline)
        for (lost in listOf(applied.copy(country = "CN"),
                applied.copy(configuredName = null, carrierKnown = true))) {
            val change = AlertRule.observe(baseline, lost)
            assertTrue(change.notifyUser)
            assertFalse(AlertRule.observe(change.marker, lost).notifyUser)
            val recovered = AlertRule.observe(change.marker, applied)
            assertTrue(recovered.cancel)
            assertEquals(baseline, recovered.marker)
            assertTrue(AlertRule.observe(recovered.marker, lost).notifyUser)
        }
    }

    @Test fun unreadableOrMissingCardDoesNotTriggerAnAlert() {
        for (card in listOf(null, applied.copy(ready = false, country = ""),
                applied.copy(configuredName = null, carrierKnown = false))) {
            val pending = AlertRule.observe(baseline, card)
            assertFalse(pending.notifyUser)
            assertEquals(baseline, pending.marker)
        }
    }

    @Test fun offlineDraftAndDifferentTargetsDoNotCountAsLoss() {
        val changed = applied.copy(country = "CN")
        assertFalse(AlertRule.observe(null, changed).notifyUser)
        for (other in listOf(changed.copy(id = 44), changed.copy(slot = 2),
                changed.copy(operatorNumeric = "46000"), changed.copy(saved = null),
                changed.copy(saved = SavedChoice("JP", null)))) {
            val result = AlertRule.observe(baseline, other)
            assertFalse(result.notifyUser)
            assertTrue(result.cancel)
            assertNull(result.marker)
        }
    }

    @Test fun networkChangesAndDisplayLagAreNotConfigurationLoss() {
        val roaming = applied.copy(network = "CA", spn = "Another name", defaultData = false)
        val observed = AlertRule.observe(baseline, roaming)
        assertEquals(baseline, observed.marker)
        assertFalse(observed.notifyUser)
    }
}
