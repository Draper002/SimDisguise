// SPDX-License-Identifier: Apache-2.0
package io.github.draper002.simdisguise

import android.content.Context
import java.util.UUID

internal const val PROFILE_LIMIT = 30
internal const val HISTORY_LIMIT = 50

internal fun profileName(input: String): String? = input.trim().takeIf {
    it.length in 1..32 && it.none { c -> c.isISOControl() || c in '\u2028'..'\u202e' || c in '\u2066'..'\u2069' }
}

internal fun Profile.encodeRecord(): String =
    listOf(id, choice.country, choice.carrierLabel.orEmpty(), name).joinToString("|")

internal fun decodeProfile(line: String): Profile? {
    val parts = line.split('|', limit = 4)
    if (parts.size != 4 || runCatching { UUID.fromString(parts[0]).toString() }.getOrNull() != parts[0]) return null
    val choice = SavedChoice(parts[1], parts[2].ifEmpty { null })
    if (!choice.valid) return null
    return Profile(parts[0], profileName(parts[3]) ?: return null, choice)
}

/** Only slot, preset, action, outcome and time. Never persist subscription IDs or arbitrary messages. */
internal data class HistoryRecord(
    val time: Long, val slot: Int, val edit: Edit, val target: SavedChoice, val outcome: Outcome
) {
    fun encode(): String = listOf(time, slot, edit.name, target.country, target.carrierLabel.orEmpty(),
        outcome.name).joinToString("|")

    fun display(en: Boolean): HistoryEntry {
        val carrier = if (en) target.displayName else target.carrierLabel
        val detail = listOfNotNull(target.country, carrier, if (en) outcome.en else outcome.zh).joinToString(" · ")
        return HistoryEntry(time, slot, if (en) edit.en else edit.zh, detail, outcome.ok)
    }

    companion object {
        fun decode(line: String): HistoryRecord? {
            val parts = line.split('|')
            if (parts.size != 6) return null
            val time = parts[0].toLongOrNull()?.takeIf { it > 0 } ?: return null
            val slot = parts[1].toIntOrNull()?.takeIf { it > 0 } ?: return null
            val edit = Edit.entries.firstOrNull { it.name == parts[2] } ?: return null
            val choice = SavedChoice(parts[3], parts[4].ifEmpty { null })
            if (!choice.valid || (edit == Edit.RESTORE && choice.carrierLabel != null)) return null
            val outcome = Outcome.entries.firstOrNull { it.name == parts[5] } ?: return null
            return HistoryRecord(time, slot, edit, choice, outcome)
        }
    }
}

internal fun prependHistory(old: String, entry: HistoryRecord): String =
    (sequenceOf(entry.encode()) + old.lineSequence().filter { it.isNotBlank() })
        .take(HISTORY_LIMIT).joinToString("\n")

/** All writes are serialized in SimModel on the IO dispatcher in the UI process. */
internal class LocalRecords(context: Context) {
    private val data = context.getSharedPreferences("local_records_v1", Context.MODE_PRIVATE)
    private fun read(key: String) = data.getString(key, "").orEmpty()

    fun profiles(): List<Profile> = read("profiles").lineSequence()
        .mapNotNull(::decodeProfile).distinctBy { it.id }.toList()

    fun saveProfiles(list: List<Profile>): Boolean =
        data.edit().putString("profiles", list.joinToString("\n") { it.encodeRecord() }).commit()

    fun history(en: Boolean): List<HistoryEntry> = read("history").lineSequence()
        .mapNotNull { HistoryRecord.decode(it)?.display(en) }.take(HISTORY_LIMIT).toList()

    fun append(change: Change, outcome: Outcome): Boolean {
        val entry = HistoryRecord(System.currentTimeMillis(), change.sim.slot, change.edit,
            change.choice ?: SavedChoice(change.country, null), outcome)
        return data.edit().putString("history", prependHistory(read("history"), entry)).commit()
    }

    fun clearHistory() = data.edit().remove("history").commit()
}
