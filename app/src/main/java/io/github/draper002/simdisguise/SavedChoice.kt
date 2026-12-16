// SPDX-License-Identifier: Apache-2.0
package io.github.draper002.simdisguise

import android.content.Context
import java.util.Locale

/** The user's explicit choice is independent of both the system readback and the restore snapshot. */
data class SavedChoice(val country: String, val carrierLabel: String?) {
    val displayName: String? get() = carrierLabel?.let { CarrierCatalog.displayNameFor(country, it) }
    val valid: Boolean get() = country in regions && (carrierLabel == null || displayName != null)

    fun matches(sim: SimInfo): Boolean = valid && sim.country == country &&
        (carrierLabel == null || displayName == sim.configuredName)

    fun action(sim: SimInfo, paired: Boolean): SaveAction = when {
        !valid || !sim.ready -> SaveAction.DISABLED
        matches(sim) && this == sim.saved -> SaveAction.CURRENT
        matches(sim) && carrierLabel == null && sim.saved == null -> SaveAction.UNCHANGED
        matches(sim) -> SaveAction.SAVE
        !paired -> if (this == sim.saved) SaveAction.WAIT_FOR_PAIRING else SaveAction.SAVE
        this == sim.saved -> SaveAction.APPLY
        else -> SaveAction.SAVE_AND_APPLY
    }

    internal fun encode(sim: SimInfo): String {
        require(valid && sim.ready && sim.operatorNumeric.matches(Regex("[0-9]{5,6}")))
        return listOf(sim.slot.toString(), sim.operatorNumeric, country, carrierLabel.orEmpty()).joinToString("|")
    }

    companion object {
        private val regions = Locale.getISOCountries().toSet()
        internal fun decode(value: String?, sim: SimInfo): SavedChoice? {
            val parts = value?.split('|') ?: return null
            if (parts.size != 4 || parts[0] != sim.slot.toString() || parts[1] != sim.operatorNumeric ||
                !sim.operatorNumeric.matches(Regex("[0-9]{5,6}"))) return null
            return SavedChoice(parts[2], parts[3].ifEmpty { null }).takeIf { it.valid }
        }
    }
}

enum class SaveAction(val caption: String, val enabled: Boolean, val applyNow: Boolean) {
    DISABLED("保存选择", false, false),
    UNCHANGED("保存选择", false, false),
    CURRENT("已应用", false, false),
    WAIT_FOR_PAIRING("已保存", false, false),
    SAVE("保存选择", true, false),
    APPLY("应用到系统", true, true),
    SAVE_AND_APPLY("保存并应用", true, true)
}

/** A data network or roaming label may change while returning from Settings. */
internal fun SimInfo.sameTarget(other: SimInfo?): Boolean =
    ready && other != null && other.ready && id == other.id && slot == other.slot &&
        operatorNumeric == other.operatorNumeric && country == other.country &&
        configuredName == other.configuredName && restoreCountry == other.restoreCountry

/** UI process only. No pairing secrets, addresses, or commands are stored here. */
internal class ChoiceStore(context: Context) {
    private val preferences = context.getSharedPreferences("saved_choices_v1", Context.MODE_PRIVATE)
    private fun key(sim: SimInfo) = "sim_" + sim.id

    fun read(sim: SimInfo) = SavedChoice.decode(preferences.getString(key(sim), null), sim)

    fun save(sim: SimInfo, selection: SavedChoice) {
        check(preferences.edit().putString(key(sim), selection.encode(sim)).commit()) {
            "未能保存选择，请检查手机可用空间。"
        }
    }

    fun clear(sim: SimInfo) {
        check(preferences.edit().remove(key(sim)).commit()) { "系统已还原，本机保存的选择未能清除。" }
    }
}
