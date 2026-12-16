package io.github.draper002.simdisguise

import android.Manifest
import android.annotation.SuppressLint
import android.app.Application
import android.content.pm.PackageManager
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.draper002.simdisguise.adb.LocalAdb
import io.github.draper002.simdisguise.adb.LocalConnection
import io.github.draper002.simdisguise.adb.LocalPorts
import io.github.draper002.simdisguise.adb.PairingReply
import io.github.draper002.simdisguise.compat.CarrierDisplay
import io.github.draper002.simdisguise.compat.CountryOverrideCoordinator as Country
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Only user actions open a connection. Returning to the app is a local read. */
class SimModel(private val app: Application) : AndroidViewModel(app) {
    var state by mutableStateOf(ScreenState())
        private set
    var denied = false
        private set
    private var generation = 0
    private val selections = ChoiceStore(app)
    internal val connection = discovery(pairing = false)
    internal val pairingSearch = discovery(pairing = true)

    private fun discovery(pairing: Boolean) = LocalConnection(
        viewModelScope, settleMs = if (pairing) 8_000L else 6_000L
    ) { wifiOnly, onChange ->
        val listener = LocalPorts(app, pairing = pairing, wifiOnly = wifiOnly, onPort = onChange)
        listener.start()
        listener::stop
    }

    override fun onCleared() {
        connection.stop()
        pairingSearch.stop()
        super.onCleared()
    }

    private fun granted() = app.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) ==
            PackageManager.PERMISSION_GRANTED

    fun permissionResult(granted: Boolean) {
        denied = !granted
        refresh(if (granted) "" else "需要电话状态权限才能读取 SIM 信息", !granted)
    }

    @SuppressLint("MissingPermission")
    private fun listCards(): List<SimInfo> {
        if (!granted()) return emptyList()
        val manager = app.getSystemService(SubscriptionManager::class.java) ?: return emptyList()
        val phone = app.getSystemService(TelephonyManager::class.java) ?: return emptyList()
        val dataId = SubscriptionManager.getDefaultDataSubscriptionId()
        return manager.activeSubscriptionInfoList.orEmpty().mapNotNull { subscription ->
            val id = subscription.subscriptionId
            val slot = subscription.simSlotIndex
            if (!SubscriptionManager.isValidSubscriptionId(id) || slot < 0) return@mapNotNull null
            val telephony = phone.createForSubscriptionId(id)
            val iso = telephony.simCountryIso.orEmpty().uppercase(Locale.ROOT)
            val operator = telephony.simOperator.orEmpty()
            val restore = Country.restoreTarget(app, id, operator)?.uppercase(Locale.ROOT)
            val info = SimInfo(
                id, slot + 1, subscription.carrierName?.toString().orEmpty().ifBlank { "SIM " + (slot + 1) },
                iso, telephony.networkCountryIso.orEmpty().uppercase(Locale.ROOT),
                telephony.simState == TelephonyManager.SIM_STATE_READY &&
                    operator.matches(Regex("[0-9]{5,6}")) && iso.isNotEmpty(), id == dataId,
                restore?.takeIf { it != iso || Country.hasSnapshot(app, id) },
                runCatching { telephony.simOperatorName.orEmpty() }.getOrDefault(""),
                runCatching { CarrierDisplay.configuredName(app, id) }.getOrNull(), operator
            )
            info.copy(saved = selections.read(info))
        }.sortedBy { it.slot }
    }

    fun refresh(message: String = "", error: Boolean = false) {
        if (state.busy) return
        val request = ++generation
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { listCards() } }
            if (generation == request && !state.busy) {
                val ok = granted()
                state = ScreenState(ok, LocalAdb.paired(app), if (ok) result.getOrDefault(emptyList()) else emptyList(),
                    false, if (result.isFailure && message.isBlank()) "无法读取 SIM 信息，请稍后再试" else message,
                    error || result.isFailure)
            }
        }
    }

    private fun perform(inAppPairing: Boolean = false, operation: suspend () -> String) {
        if (state.busy) return
        ++generation
        state = state.copy(busy = true, error = false, inAppPairing = inAppPairing,
            message = if (inAppPairing) "正在查找…" else "")
        viewModelScope.launch {
            val result = try {
                withContext(Dispatchers.IO) { operation() } to false
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: LinkageError) {
                "本机无法加载配对组件，请核对系统和安装包版本" to true
            } catch (failure: Exception) {
                explain(failure) to true
            }
            // A missing reply need not imply a failed write. Always read Android again.
            val cards = withContext(Dispatchers.IO) { runCatching { listCards() } }
            val ok = granted()
            state = ScreenState(ok, LocalAdb.paired(app), if (ok) cards.getOrDefault(emptyList()) else emptyList(),
                false, result.first + if (cards.isFailure) "。请重新读取 SIM 信息" else "", result.second || cards.isFailure,
                inAppPairing = inAppPairing && result.second)
        }
    }

    fun pair(code: String) = perform(inAppPairing = true) {
        val digits = requireNotNull(PairingReply.code(code)) { "请输入六位数字配对码" }
        val port = withContext(Dispatchers.Main.immediate) {
            val current = pairingSearch.awaitCurrent()
            check(current != null && pairingSearch.stillCurrent(current)) {
                "未找到本机配对请求。请保持系统配对弹窗打开，重新输入六位码，或改用通知栏。"
            }
            state = state.copy(message = "正在配对…")
            current
        }
        LocalAdb.pair(app, port, digits)
        "配对成功，正在自动查找本机无线调试。"
    }

    fun forget() = perform {
        LocalAdb.forget(app)
        "已删除本机密钥。可在无线调试的已配对设备中移除对应记录"
    }

    fun save(sim: SimInfo, choice: SavedChoice, applyNow: Boolean) = perform {
        check(choice.valid) { "请重新选择地区和运营商" }
        checkTarget(sim)
        selections.save(sim, choice)
        if (!applyNow || choice.matches(sim)) {
            return@perform if (choice.matches(sim)) "已保存，当前系统配置与选择一致。"
                else "已保存到 SIM ${sim.slot} 的本机设置。配对后可应用到系统。"
        }
        change(sim, choice.country, choice.carrierLabel)
    }

    fun restore(sim: SimInfo) = perform {
        val message = change(sim, null, null)
        selections.clear(sim)
        message
    }

    private fun checkTarget(sim: SimInfo) {
        check(granted()) { "请先允许读取电话状态" }
        check(sim.sameTarget(listCards().firstOrNull { it.id == sim.id })) {
            "SIM 信息发生变化，请刷新后重新确认"
        }
    }

    private suspend fun change(sim: SimInfo, target: String?, carrierLabel: String?): String {
        val restoring = target == null
        val progress = if (restoring) "正在查找本机，准备还原…" else "选择已保存，正在查找本机…"
        val port = withContext(Dispatchers.Main.immediate) {
            state = state.copy(message = progress)
            connection.awaitCurrent()
        }
        checkNotNull(port) {
            if (restoring) "无线调试暂不可用，未还原。请重新开启无线调试后重试。"
            else "选择已保存在本机，尚未应用。请重新开启无线调试，再点「应用到系统」。"
        }
        checkTarget(sim)
        withContext(Dispatchers.Main.immediate) {
            check(connection.stillCurrent(port)) { "本机连接已变化，请重新确认操作。" }
            state = state.copy(message = if (restoring) "正在还原…" else "正在应用设置…")
        }
        val goal = target ?: checkNotNull(sim.restoreCountry) { "没有可靠的还原记录" }
        check(goal in Locale.getISOCountries()) { "请选择有效的两位国家码" }
        check(target != null || carrierLabel == null)
        val preset = CarrierChoice.index(goal, carrierLabel)
        val expectedName = CarrierChoice.resolve(if (target == null) "restore" else "apply", goal, preset)
        val transport = Country.Transport { action, id, iso, operator ->
            check(id == sim.id && operator == sim.operatorNumeric && iso.equals(goal, ignoreCase = true)) { "SIM 信息发生变化，请重新确认" }
            LocalRequest.readResult(LocalAdb.exchange(app, port, action, id, iso, operator, preset))
        }
        val result = if (target == null) Country.restore(app, sim.id, transport)
                     else Country.apply(app, sim.id, target, transport)
        val observed = listCards().firstOrNull { it.id == sim.id }
        check(observed?.country == goal) { "系统尚未确认国家码，请先刷新再决定是否重试" }
        val detail = when {
            expectedName != null && observed?.configuredName != expectedName ->
                "，名称配置尚未确认，请刷新后检查"
            expectedName != null && observed?.spn != expectedName ->
                "，已配置 $expectedName，系统读回的名称暂未同步"
            expectedName != null -> "，已读回 $expectedName"
            else -> ""
        }
        val verb = if (target == null) "已还原" else "已读回"
        return "SIM ${sim.slot} $verb $goal$detail" + if (result == "PENDING")
            "，未收到重载确认，请稍后刷新" else "。可关闭无线调试"
    }

    private fun explain(error: Exception): String {
        val reason = error.message.orEmpty()
        return when {
            reason == "DISPLAY_UNAVAILABLE" -> "无法确认运营商名称配置。请刷新核对两项设置，必要时还原。也可以选择保持当前名称。"
            reason == "DEVICE_REJECTED" -> "系统拒绝本次操作，当前固件可能不支持"
            reason == "SIM_CHANGED" || reason.contains("SIM identity") -> "运营商信息变化，已停止操作以保护还原记录"
            reason == "RELOAD_TIMEOUT" || reason.contains("did not become") ->
                "系统未确认完成。请先刷新 SIM 国家码，再决定是否重试"
            reason.contains("snapshot", true) -> "还原记录不可用，请核对当前 SIM 信息"
            reason == "NO_RESULT" || reason == "MULTIPLE_RESULTS" -> "未获得有效回执，请刷新状态并检查系统兼容性"
            reason.any { it in '一'..'龥' } && reason.length <= 100 -> reason
            error is SecurityException -> "系统未授权，请检查电话权限和无线调试"
            else -> "操作未完成，请检查无线调试、配对与 SIM 状态"
        }
    }
}
