// SPDX-License-Identifier: Apache-2.0
package io.github.draper002.simdisguise

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.draper002.simdisguise.adb.LocalAdb
import io.github.draper002.simdisguise.adb.LocalConnection
import io.github.draper002.simdisguise.adb.LocalPorts
import io.github.draper002.simdisguise.adb.PairingReply
import io.github.draper002.simdisguise.compat.CountryOverrideCoordinator as Country
import io.github.draper002.simdisguise.shortcuts.Shortcuts
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Only confirmed user actions open a connection. Returning to the app is a local read. */
class SimModel(private val app: Application) : AndroidViewModel(app) {
    var state by mutableStateOf(ScreenState())
        private set
    var denied = false
        private set
    private var generation = 0
    @Volatile private var actionSession = 0L
    private val selections = ChoiceStore(app)
    private val records = LocalRecords(app)
    internal val connection = discovery(pairing = false)
    internal val pairingSearch = discovery(pairing = true)

    private fun discovery(pairing: Boolean) = LocalConnection(
        viewModelScope, settleMs = if (pairing) 8_000L else 6_000L
    ) { wifiOnly, onChange ->
        val listener = LocalPorts(app, pairing = pairing, wifiOnly = wifiOnly, onPort = onChange)
        listener.start()
        listener::stop
    }

    // Never start the next slot if the user left during a previous write.
    fun pauseActions() { actionSession++ }

    override fun onCleared() {
        pauseActions()
        connection.stop()
        pairingSearch.stop()
        super.onCleared()
    }

    private fun granted() = app.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) ==
            PackageManager.PERMISSION_GRANTED

    private fun tr(zh: String, en: String) = if (english(app)) en else zh
    private class Notice(message: String) : IllegalStateException(message)
    private fun requireUi(ok: Boolean, zh: String, en: String) {
        if (!ok) throw Notice(tr(zh, en))
    }

    fun permissionResult(granted: Boolean) {
        denied = !granted
        refresh(if (granted) "" else tr("需要电话状态权限才能读取 SIM 信息",
            "Allow Phone access to read SIM details."), !granted)
    }

    private suspend fun reload(request: Int, message: String, error: Boolean, pairing: Boolean = false) {
        val snapshot = withContext(Dispatchers.IO) {
            val cards = runCatching { readSimCards(app) }
            val ok = granted()
            val notice = if (cards.isFailure) tr("无法读取 SIM 信息，请稍后刷新。",
                "Could not read SIM details. Refresh to retry.") else ""
            ScreenState(
                phonePermission = ok,
                paired = LocalAdb.paired(app),
                sims = if (ok) cards.getOrDefault(emptyList()) else emptyList(),
                message = listOf(message, notice).filter { it.isNotBlank() }.joinToString("\n"),
                error = error || cards.isFailure,
                inAppPairing = pairing && error,
                profiles = records.profiles(),
                history = records.history(english(app))
            )
        }
        if (generation == request) {
            state = snapshot
            // A widget or notification failure must not turn a confirmed SIM operation into a retry.
            runCatching { Shortcuts.update(app, state.sims, state.paired, state.phonePermission) }
        }
    }

    fun refresh(message: String = "", error: Boolean = false) {
        if (state.busy) return
        val request = ++generation
        viewModelScope.launch { reload(request, message, error) }
    }

    private fun perform(inAppPairing: Boolean = false, operation: suspend () -> String) {
        if (state.busy) return
        val request = ++generation
        state = state.copy(busy = true, error = false, inAppPairing = inAppPairing,
            message = if (inAppPairing) tr("正在查找…", "Searching…") else "")
        viewModelScope.launch {
            val result = try {
                withContext(Dispatchers.IO) { operation() } to false
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: LinkageError) {
                tr("本机无法加载配对组件，请核对系统和安装包版本",
                    "Could not load the pairing component. Check your system and app versions.") to true
            } catch (failure: Exception) {
                explain(failure) to true
            }
            // A missing reply need not imply a failed write. Always read Android again.
            reload(request, result.first, result.second, inAppPairing)
        }
    }

    fun pair(code: String) = perform(inAppPairing = true) {
        val digits = PairingReply.code(code) ?: throw Notice(tr("请输入六位数字配对码", "Enter all six digits."))
        val port = withContext(Dispatchers.Main.immediate) {
            val current = pairingSearch.awaitCurrent()
            if (current == null || !pairingSearch.stillCurrent(current)) throw Notice(tr(
                "未找到本机配对请求。请保持系统配对弹窗打开，重新输入六位码，或改用通知栏。",
                "No local pairing request found. Keep the system dialog open, enter the six digits again or use a notification."))
            state = state.copy(message = tr("正在配对…", "Pairing…"))
            current
        }
        LocalAdb.pair(app, port, digits)
        tr("配对成功，正在自动查找本机无线调试。", "Paired. Looking for wireless debugging on this phone.")
    }

    fun forget() = perform {
        LocalAdb.forget(app)
        tr("已删除本机密钥。可在无线调试的已配对设备中移除对应记录",
            "Local key removed. You can remove the paired device in Wireless debugging.")
    }

    fun addProfile(name: String, choice: SavedChoice) = perform {
        val title = profileName(name) ?: throw Notice(tr("请输入 1 至 32 个字符的方案名称。",
            "Enter a profile name of 1 to 32 characters."))
        requireUi(choice.valid, "请重新选择地区和运营商。", "Choose a valid region and carrier.")
        val saved = records.profiles()
        requireUi(saved.size < PROFILE_LIMIT, "最多保存 $PROFILE_LIMIT 套方案。", "Limit of $PROFILE_LIMIT profiles reached.")
        requireUi(saved.none { it.name.equals(title, ignoreCase = true) },
            "已有同名方案，请换个名称。", "A profile with that name already exists.")
        val profile = Profile(UUID.randomUUID().toString(), title, choice)
        requireUi(records.saveProfiles(listOf(profile) + saved), "保存方案失败。", "Could not save the profile.")
        tr("已保存方案，未修改 SIM 设置。", "Profile saved. SIM settings are unchanged.")
    }

    fun deleteProfile(id: String) = perform {
        val remaining = records.profiles().filterNot { it.id == id }
        requireUi(records.saveProfiles(remaining), "删除方案失败。", "Could not remove the profile.")
        tr("方案已删除，已应用的设置仍保留。", "Profile deleted. Applied settings were kept.")
    }

    fun clearHistory() = perform {
        requireUi(records.clearHistory(), "清空记录失败。", "Could not clear history.")
        tr("操作记录已清空。", "History cleared.")
    }

    fun save(sim: SimInfo, choice: SavedChoice, applyNow: Boolean) =
        submit(listOf(Change(sim, if (applyNow) Edit.APPLY else Edit.SAVE, choice)))

    fun restore(sim: SimInfo) = submit(listOf(Change(sim, Edit.RESTORE)))

    fun applyBatch(choices: Map<SimInfo, SavedChoice>) =
        submit(choices.map { (sim, choice) -> Change(sim, Edit.APPLY, choice) })

    fun restoreBatch(cards: List<SimInfo>) = submit(cards.map { Change(it, Edit.RESTORE) })

    private fun submit(plan: List<Change>) {
        val session = actionSession
        perform {
            requireUi(granted(), "请先允许读取电话状态。", "Allow Phone access first.")
            requireUi(validateChanges(plan, readSimCards(app)),
                "SIM 卡或设置发生变化，请刷新并重新确认。", "SIM or settings changed. Refresh and confirm again.")
            requireUi(plan.first().edit == Edit.SAVE || LocalAdb.paired(app),
                "请先完成配对。", "Pair this phone first.")
            var logged = true
            val results = runSequential(plan,
                apply = { change -> execute(change, session) },
                remember = { change, outcome ->
                    if (!runCatching { records.append(change, outcome) }.getOrDefault(false)) logged = false
                },
                failure = ::explain,
                skipped = tr(Outcome.SKIPPED.zh, Outcome.SKIPPED.en)
            )
            val summary = results.joinToString("\n") { it.message } +
                if (logged) "" else tr("\n部分操作记录未保存。", "\nSome history could not be saved.")
            if (results.any { !it.outcome.ok }) throw Notice(summary)
            summary
        }
    }

    private fun checkSession(session: Long) {
        requireUi(session == actionSession, "已离开操作页面，请重新确认。", "You left the app. Confirm again.")
    }

    private fun checkTarget(change: Change, session: Long) {
        requireUi(granted() && change.stillCurrent(readSimCards(app)),
            "SIM 信息发生变化，请刷新后重新确认。", "SIM changed. Refresh and confirm again.")
        checkSession(session)
    }

    private suspend fun execute(change: Change, session: Long): ChangeResult {
        val sim = change.sim
        val choice = change.choice
        checkTarget(change, session)
        if (choice == null) {
            val result = write(change, session)
            if (result.outcome.ok) selections.clear(sim)
            return result
        }
        selections.save(sim, choice)
        if (choice.matches(sim)) return ChangeResult(Outcome.ALREADY, tr(
            "已保存，当前系统配置与选择一致。", "Saved. The current settings already match."))
        if (change.edit == Edit.SAVE) return ChangeResult(Outcome.SAVED, tr(
            "已保存到本机，尚未应用。", "Saved locally. Not applied yet."))
        return try {
            write(change, session)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            ChangeResult(Outcome.NOT_APPLIED, tr("已保存，", "Saved locally. ") + explain(failure))
        }
    }

    private suspend fun write(change: Change, session: Long): ChangeResult {
        val sim = change.sim
        val restoring = change.edit == Edit.RESTORE
        val progress = if (restoring) tr("正在查找本机，准备还原…", "Finding this phone to restore…")
            else tr("选择已保存，正在查找本机…", "Saved. Finding this phone…")
        val port = withContext(Dispatchers.Main.immediate) {
            checkSession(session)
            state = state.copy(message = "SIM ${sim.slot} · $progress")
            connection.awaitCurrent()
        } ?: throw Notice(if (restoring) tr("无线调试暂不可用，未还原。请重新开启无线调试后重试。",
            "Wireless debugging unavailable. Nothing restored. Turn it back on to retry.")
            else tr("尚未应用。请重新开启无线调试，再点「应用到系统」。",
                "Not applied. Turn wireless debugging back on and tap Apply."))
        checkTarget(change, session)
        withContext(Dispatchers.Main.immediate) {
            requireUi(connection.stillCurrent(port), "本机连接已变化，请重新确认操作。",
                "Connection changed. Confirm this action again.")
            state = state.copy(message = "SIM ${sim.slot} · " +
                if (restoring) tr("正在还原…", "Restoring…") else tr("正在应用设置…", "Applying…"))
        }
        val goal = change.country
        val preset = CarrierChoice.index(goal, change.choice?.carrierLabel)
        val expectedName = CarrierChoice.resolve(if (restoring) "restore" else "apply", goal, preset)
        val transport = Country.Transport { action, id, iso, operator ->
            requireUi(id == sim.id && operator == sim.operatorNumeric && iso.equals(goal, ignoreCase = true),
                "SIM 信息发生变化，请重新确认。", "SIM changed. Confirm again.")
            checkSession(session)
            LocalRequest.readResult(LocalAdb.exchange(app, port, action, id, iso, operator, preset))
        }
        val result = if (restoring) Country.restore(app, sim.id, transport)
            else Country.apply(app, sim.id, goal, transport)
        val observed = readSimCards(app).singleOrNull {
            it.ready && it.id == sim.id && it.slot == sim.slot && it.operatorNumeric == sim.operatorNumeric
        }
        if (observed == null || observed.country != goal ||
            (expectedName != null && observed.configuredName != expectedName)) {
            return ChangeResult(Outcome.UNCONFIRMED, tr("系统尚未确认，请先刷新核对。", "Unconfirmed. Refresh before retrying."))
        }
        val detail = when {
            expectedName != null && observed.spn != expectedName ->
                tr("，已配置 $expectedName，显示名称尚未同步。", ". $expectedName set. Display name not in sync yet.")
            expectedName != null -> " · $expectedName"
            else -> ""
        }
        val verb = if (restoring) tr("已还原", "Restored") else tr("已读回", "Confirmed")
        val extra = if (result == "PENDING") tr(" 请稍后刷新确认重载。", " Refresh to check reload.") else ""
        return ChangeResult(if (restoring) Outcome.RESTORED else Outcome.APPLIED, "$verb $goal$detail$extra")
    }

    private fun explain(error: Exception): String {
        val reason = error.message.orEmpty()
        return when {
            error is Notice -> reason
            reason == "DISPLAY_UNAVAILABLE" -> tr("无法确认运营商名称配置。请刷新核对或保留当前名称。",
                "Carrier name unconfirmed. Refresh or keep the current name.")
            reason == "DEVICE_REJECTED" -> tr("系统拒绝本次操作，当前固件可能不支持。",
                "The system rejected this change. Check firmware compatibility.")
            reason == "SIM_CHANGED" || reason.contains("SIM identity") ->
                tr("运营商信息变化，已停止操作以保护还原记录。", "Carrier details changed. Restore data was protected.")
            reason == "RELOAD_TIMEOUT" || reason.contains("did not become") ->
                tr("系统未确认完成。请先刷新 SIM 国家码，再决定是否重试。", "Unconfirmed. Refresh the SIM country before retrying.")
            reason.contains("snapshot", true) -> tr("还原记录不可用，请核对当前 SIM 信息。",
                "Restore record unavailable. Check SIM details.")
            reason == "NO_RESULT" || reason == "MULTIPLE_RESULTS" -> tr("未获得有效回执，请刷新状态并检查系统兼容性。",
                "No valid confirmation. Refresh and check device compatibility.")
            error is SecurityException -> tr("系统未授权，请检查电话权限和无线调试。", "Check Phone access and wireless debugging.")
            !english(app) && reason.any { it in '一'..'龥' } && reason.length <= 100 -> reason
            reason.contains("配对码") -> "Keep the system dialog open and try a new six-digit code."
            reason.contains("重新配对") -> "Check wireless debugging and pair again if authorization was revoked."
            reason.contains("保存选择") -> "Could not save the choice. Check your available storage."
            reason.contains("系统已还原") -> "Restored, but the local choice could not be removed."
            else -> tr("操作未完成，请检查无线调试、配对与 SIM 状态。",
                "Could not finish. Check wireless debugging, pairing and SIM status.")
        }
    }
}
