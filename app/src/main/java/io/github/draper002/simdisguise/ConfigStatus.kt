// SPDX-License-Identifier: Apache-2.0
package io.github.draper002.simdisguise

/** UNUSED means there is no target. UNKNOWN means the system did not supply a usable value. */
enum class Match { MATCH, MISMATCH, UNKNOWN, UNUSED }

data class ConfigStatus(val country: Match, val carrier: Match) {
    val matches: Boolean get() = country == Match.MATCH && (carrier == Match.MATCH || carrier == Match.UNUSED)
    val mismatch: Boolean get() = country == Match.MISMATCH || carrier == Match.MISMATCH
}

/** Compare the requested overrides, not the network country or the potentially stale display name. */
fun SimInfo.status(choice: SavedChoice? = saved): ConfigStatus {
    if (choice == null) return ConfigStatus(Match.UNUSED, Match.UNUSED)
    val iso = when {
        !ready || !choice.valid || country.isBlank() -> Match.UNKNOWN
        choice.country == country -> Match.MATCH
        else -> Match.MISMATCH
    }
    val name = when {
        choice.carrierLabel == null -> Match.UNUSED
        !ready || !choice.valid || !carrierKnown -> Match.UNKNOWN
        choice.displayName == configuredName -> Match.MATCH
        else -> Match.MISMATCH
    }
    return ConfigStatus(iso, name)
}
