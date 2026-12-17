// SPDX-License-Identifier: Apache-2.0
package io.github.draper002.simdisguise

import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class LocalRecordsTest {
    private val us = SavedChoice("US", "T-Mobile")
    private val record = HistoryRecord(1000L, 2, Edit.APPLY, us, Outcome.NOT_APPLIED)

    @Test fun profilesRoundTripAndRejectBadPresets() {
        val id = UUID.randomUUID().toString()
        val profile = Profile(id, "北美 | Work", us)
        assertEquals(profile, decodeProfile(profile.encodeRecord()))
        val keep = profile.copy(choice = SavedChoice("JP", null))
        assertEquals(keep, decodeProfile(keep.encodeRecord()))
        assertNull(decodeProfile("bad|US|AT&T|bad"))
        assertNull(decodeProfile("$id|JP|T-Mobile|bad"))
        assertNull(decodeProfile("$id|JP||"))
    }

    @Test fun namesAreTrimmedAndCannotInjectNewRows() {
        assertEquals("出差", profileName("  出差 "))
        assertEquals("1".repeat(32), profileName("1".repeat(32)))
        for (s in listOf("  ", "1".repeat(33), "x\ny", "a\tb", "A\u202eTest", "a\u2028b")) {
            assertNull(profileName(s))
        }
    }

    @Test fun historyIsLocalizedOnReadAndContainsNoPersonalIds() {
        assertEquals("1000|2|APPLY|US|T-Mobile|NOT_APPLIED", record.encode())
        assertEquals(record, HistoryRecord.decode(record.encode()))
        assertFalse(record.display(false).success)
        assertTrue(record.display(true).detail.contains("T-Mobile USA"))
        assertEquals("应用设置", record.display(false).action)
        assertEquals("Apply", record.display(true).action)
        assertNull(HistoryRecord.decode("1000|2|APPLY|GB|T-Mobile|APPLIED"))
        assertNull(HistoryRecord.decode("1000|2|RESTORE|US|T-Mobile|RESTORED"))
        assertNull(HistoryRecord.decode("1000|1|SAVE|US||SAVED|unexpected"))
    }

    @Test fun boundedNewestFirstHistoryKeepsTheLastFiftyEntries() {
        val rows = (1L..72L).fold("") { old, time -> prependHistory(old, record.copy(time = time)) }
        val times = rows.lines().map { HistoryRecord.decode(it)!!.time }
        assertEquals((72L downTo 23L).toList(), times)
    }
}
