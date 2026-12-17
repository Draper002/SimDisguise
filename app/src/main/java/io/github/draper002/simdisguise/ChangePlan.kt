// SPDX-License-Identifier: Apache-2.0
package io.github.draper002.simdisguise

import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal enum class Edit(val zh: String, val en: String) {
    SAVE("本机保存", "Save"), APPLY("应用设置", "Apply"), RESTORE("还原设置", "Restore")
}

internal enum class Outcome(val ok: Boolean, val zh: String, val en: String) {
    SAVED(true, "已保存到本机", "Saved locally"),
    ALREADY(true, "设置已一致", "Already matched"),
    APPLIED(true, "已应用", "Applied"),
    RESTORED(true, "已还原", "Restored"),
    UNCONFIRMED(false, "尚未确认，请刷新", "Unconfirmed, refresh to check"),
    NOT_APPLIED(false, "已保存，未确认应用", "Saved, application not confirmed"),
    FAILED(false, "未完成，请刷新核对", "Incomplete, refresh to check"),
    SKIPPED(false, "上一步未完成，已跳过", "Skipped after previous issue")
}

internal data class Change(val sim: SimInfo, val edit: Edit, val choice: SavedChoice? = null) {
    val country: String get() = choice?.country ?: sim.restoreCountry.orEmpty()

    fun valid(): Boolean = sim.ready && sim.slot > 0 && sim.id >= 0 && when (edit) {
        Edit.RESTORE -> choice == null && country in Locale.getISOCountries()
        Edit.APPLY, Edit.SAVE -> choice?.valid == true
    }

    fun stillCurrent(cards: List<SimInfo>): Boolean {
        val other = cards.singleOrNull { it.id == sim.id || it.slot == sim.slot } ?: return false
        return sim.sameTarget(other) && sim.carrierKnown == other.carrierKnown
    }
}

/** Checks every target, including duplicate subscriptions and stale slots, before any write. */
internal fun validateChanges(plan: List<Change>, cards: List<SimInfo>): Boolean =
    plan.size in 1..2 && plan.map { it.sim.id }.distinct().size == plan.size &&
        plan.map { it.sim.slot }.distinct().size == plan.size &&
        plan.all { it.edit == plan.first().edit && it.valid() && it.stillCurrent(cards) }

internal data class ChangeResult(val outcome: Outcome, val message: String)

/** No rollback or automatic retry. A failed reply may be a completed system write. */
internal suspend fun runSequential(
    plan: List<Change>,
    apply: suspend (Change) -> ChangeResult,
    remember: (Change, Outcome) -> Unit,
    failure: (Exception) -> String,
    skipped: String
): List<ChangeResult> {
    val results = mutableListOf<ChangeResult>()
    for (change in plan.sortedBy { it.sim.slot }) {
        currentCoroutineContext().ensureActive()
        val result = if (results.lastOrNull()?.outcome?.ok == false) {
            ChangeResult(Outcome.SKIPPED, skipped)
        } else try {
            apply(change)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (e: Exception) {
            ChangeResult(Outcome.FAILED, failure(e))
        }
        remember(change, result.outcome)
        results += result.copy(message = "SIM ${change.sim.slot} · ${result.message}")
    }
    return results
}
