// SPDX-License-Identifier: Apache-2.0
package io.github.draper002.simdisguise

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ChangePlanTest {
    private val first = SimInfo(41, 1, "SIM 1", "CN", "CN", true, true, "CN", "中国电信", null, "46003")
    private val second = first.copy(slot = 2, id = 42, operatorNumeric = "46001")
    private val cards = listOf(first, second)
    private val us = SavedChoice("US", "T-Mobile")
    private val jp = SavedChoice("JP", "au")
    private val both = listOf(Change(second, Edit.APPLY, jp), Change(first, Edit.APPLY, us))

    @Test fun checksAllTargetsBeforeEitherSlotIsTouched() {
        assertTrue(validateChanges(both, cards))
        assertTrue(validateChanges(both.map { it.copy(choice = us) }, cards))
        assertTrue(validateChanges(cards.map { Change(it, Edit.RESTORE) }, cards))
        assertFalse(validateChanges(both, listOf(first)))
        assertFalse(validateChanges(both, listOf(first, second.copy(ready = false))))
        assertFalse(validateChanges(both, listOf(first, second.copy(slot = 1))))
        assertFalse(validateChanges(both, listOf(first, second.copy(operatorNumeric = "46003"))))
        assertFalse(validateChanges(both, listOf(first.copy(carrierKnown = true), second)))
        assertFalse(validateChanges(both, listOf(first, second.copy(restoreCountry = null))))
    }

    @Test fun rejectDuplicateMixedOrInvalidRequests() {
        val a = Change(first, Edit.APPLY, us)
        assertFalse(validateChanges(emptyList(), cards))
        assertFalse(validateChanges(listOf(a, a), cards))
        assertFalse(validateChanges(listOf(a, Change(second, Edit.RESTORE)), cards))
        assertFalse(validateChanges(listOf(a, Change(second, Edit.APPLY)), cards))
        assertFalse(validateChanges(listOf(a.copy(choice = SavedChoice("CN", "au"))), cards))
        assertFalse(validateChanges(listOf(Change(first, Edit.RESTORE, us)), cards))
        assertFalse(Change(first.copy(restoreCountry = null), Edit.RESTORE).valid())
        assertFalse(Change(first.copy(restoreCountry = "XX"), Edit.RESTORE).valid())
    }

    @Test fun separateChoicesStayWithTheirSlotsInOrder() = runBlocking {
        val actions = mutableListOf<Pair<Int, String>>()
        val history = mutableListOf<Outcome>()
        val result = runSequential(both, {
            actions.add(it.sim.slot to it.country)
            ChangeResult(Outcome.APPLIED, it.country)
        }, { _, outcome -> history.add(outcome) }, { "failed" }, "skip")
        assertEquals(listOf(1 to "US", 2 to "JP"), actions)
        assertEquals(listOf(Outcome.APPLIED, Outcome.APPLIED), history)
        assertEquals(listOf("SIM 1 · US", "SIM 2 · JP"), result.map { it.message })
    }

    @Test fun failureOrUnconfirmedReadbackStopsBeforeNextSlot() = runBlocking {
        for (fail in listOf(true, false)) {
            val attempted = mutableListOf<Int>()
            val result = runSequential(both, {
                attempted.add(it.sim.slot)
                if (fail) error("No response")
                ChangeResult(Outcome.UNCONFIRMED, "unconfirmed")
            }, { _, _ -> }, { "failed" }, "skip")
            assertEquals(listOf(1), attempted)
            assertFalse(result.first().outcome.ok)
            assertEquals(Outcome.SKIPPED, result.last().outcome)
        }
    }

    @Test fun partialSuccessIsNotRetriedOrReverted() = runBlocking {
        val actions = mutableListOf<Int>()
        val result = runSequential(cards.map { Change(it, Edit.RESTORE) }, {
            actions.add(it.sim.slot)
            if (it.sim.slot == 2) error("Disconnected")
            ChangeResult(Outcome.RESTORED, "done")
        }, { _, _ -> }, { "failed" }, "skip")
        assertEquals(listOf(1, 2), actions)
        assertEquals(listOf(Outcome.RESTORED, Outcome.FAILED), result.map { it.outcome })
    }

    @Test fun cancellationIsNotSwallowed() = runBlocking {
        val slots = mutableListOf<Int>()
        try {
            runSequential(both, {
                slots.add(it.sim.slot)
                throw CancellationException()
            }, { _, _ -> fail("Unexpected history") }, { "failed" }, "skip")
            fail("Expected cancellation")
        } catch (_: CancellationException) {
            assertEquals(listOf(1), slots)
        }
    }
}
