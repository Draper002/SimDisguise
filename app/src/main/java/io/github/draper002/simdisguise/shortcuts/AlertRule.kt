// SPDX-License-Identifier: Apache-2.0
package io.github.draper002.simdisguise.shortcuts

import io.github.draper002.simdisguise.SimInfo
import io.github.draper002.simdisguise.status
import java.security.MessageDigest

/**
 * Alert only when a configuration that previously matched now definitely differs.
 * An offline draft, a SIM replacement and a temporarily unreadable value are not losses.
 */
internal data class AlertRule(val marker: String?, val notifyUser: Boolean = false, val cancel: Boolean = false) {
    companion object {
        fun observe(previous: String?, card: SimInfo?): AlertRule {
            if (card == null || !card.ready) return AlertRule(previous, cancel = true)
            val choice = card.saved ?: return AlertRule(null, cancel = true)
            if (!choice.valid || !card.operatorNumeric.matches(Regex("[0-9]{5,6}"))) {
                return AlertRule(previous, cancel = true)
            }
            // No raw SIM identifiers or profile names in the reminder store.
            val target = "${card.id}|${choice.encode(card)}".toByteArray()
            val key = java.util.Base64.getEncoder().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(target)
            )
            val result = card.status()
            return when {
                result.matches -> AlertRule(key, cancel = true)
                previous == "sent:$key" -> AlertRule(previous)
                previous != key -> AlertRule(null, cancel = true)
                result.mismatch -> AlertRule("sent:$key", notifyUser = true)
                else -> AlertRule(previous)
            }
        }
    }
}
