// SPDX-License-Identifier: Apache-2.0
package io.github.draper002.simdisguise.adb

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.draper002.simdisguise.MainActivity
import io.github.draper002.simdisguise.R
import io.github.draper002.simdisguise.english
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext

/**
 * Lives in the UI process. Only the foreground activity starts a session. Neither
 * the paired key nor an earlier notification can start another session on its own.
 */
internal class PairingService : Service() {
    enum class Phase { IDLE, STARTING, LISTENING, RESOLVING, PAIRING }

    companion object {
        const val CHANNEL = "local_pairing"
        private const val ACTIVE = 5601
        private const val RESULT = 5602
        private const val LIMIT = 120_000L
        private const val BEGIN = "local.pair.begin"
        private const val REPLY = "local.pair.reply"
        private const val CANCEL = "local.pair.stop"
        private const val INPUT = "local.pair.input"

        var phase by mutableStateOf(Phase.IDLE)
            private set

        private fun manager(context: Context) =
            checkNotNull(context.getSystemService(NotificationManager::class.java))

        fun channelBlocked(context: Context) =
            manager(context).getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE

        fun allowed(context: Context) =
            manager(context).areNotificationsEnabled() && !channelBlocked(context)

        private fun serviceIntent(context: Context) =
            Intent(context, PairingService::class.java).setAction(BEGIN)

        fun request(context: Context): Boolean {
            if (phase != Phase.IDLE || LocalAdb.paired(context)) return false
            phase = Phase.STARTING
            return runCatching {
                val en = english(context)
                val channel = NotificationChannel(CHANNEL,
                    if (en) "Wireless debugging pairing" else "无线调试配对", NotificationManager.IMPORTANCE_HIGH)
                channel.description = if (en) "Enter your code and see the result when you start pairing."
                    else "仅在你发起配对后提示输入本机配对码和查看结果"
                channel.setShowBadge(false)
                manager(context).createNotificationChannel(channel)
                check(allowed(context))
                manager(context).cancel(RESULT)
                checkNotNull(context.startForegroundService(serviceIntent(context)))
                true
            }.getOrElse {
                phase = Phase.IDLE
                false
            }
        }

        fun cancelWaiting(context: Context) {
            if (phase == Phase.LISTENING || phase == Phase.RESOLVING) context.stopService(serviceIntent(context))
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var expiry: Job? = null
    private var discovery: LocalPorts? = null
    private val detected = MutableStateFlow<Int?>(null)
    private var deadline = 0L
    private val session = UUID.randomUUID().toString()
    private var reply: PendingIntent? = null
    private var cancel: PendingIntent? = null

    private fun localized(zh: String, en: String) = if (english(this)) en else zh

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when {
            intent?.action == BEGIN && phase == Phase.STARTING -> begin()
            phase == Phase.IDLE -> stopSelf()
            intent == null || intent.identifier != session -> Unit
            intent.action == CANCEL && phase in listOf(Phase.LISTENING, Phase.RESOLVING) -> finish()
            intent.action == REPLY && phase == Phase.LISTENING -> receive(intent)
        }
        // Do not ask the system to redeliver input after process death.
        return START_NOT_STICKY
    }

    private fun actionIntent(action: String, flags: Int): PendingIntent =
        PendingIntent.getService(this, 0, Intent(this, PairingService::class.java)
            .setAction(action).setIdentifier(session), flags)

    private fun begin() {
        try {
            // Only the explicit, session-bound direct reply accepts RemoteInput.
            reply = actionIntent(REPLY, PendingIntent.FLAG_MUTABLE)
            cancel = actionIntent(CANCEL, PendingIntent.FLAG_IMMUTABLE)
            startForeground(ACTIVE, waiting())
        } catch (_: RuntimeException) {
            finish(localized("无法打开配对通知", "Could not show pairing notification"),
                localized("请检查通知权限，或选择应用内配对。", "Check notification permissions or use in-app pairing."))
            return
        }
        if (!allowed(this)) {
            finish()
            return
        }
        phase = Phase.LISTENING
        deadline = SystemClock.elapsedRealtime() + LIMIT
        expiry = scope.launch {
            delay(LIMIT)
            expired()
        }
        discovery = LocalPorts(this, pairing = true) { port ->
            if (detected.value != port) {
                detected.value = port
                if (phase == Phase.LISTENING) replace(waiting(alert = port != null))
            }
        }.also { it.start() }
    }

    private fun base(title: String, body: String) = Notification.Builder(this, CHANNEL)
        .setSmallIcon(R.drawable.ic_pair_notification)
        .setContentTitle(title)
        .setContentText(body)
        .setStyle(Notification.BigTextStyle().bigText(body))
        .setVisibility(Notification.VISIBILITY_SECRET)
        .setLocalOnly(true)
        .setAllowSystemGeneratedContextualActions(false)
        .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        .setCategory(Notification.CATEGORY_SERVICE)
        .setShowWhen(false)
        .setOnlyAlertOnce(true)
        .setOngoing(true)

    private fun waiting(problem: String? = null, alert: Boolean = false): Notification {
        val title = when {
            problem != null -> localized("请检查输入", "Check your code")
            detected.value != null -> localized("可以输入配对码了", "Ready for your code")
            else -> localized("等待配对", "Waiting for pairing")
        }
        val body = problem ?: if (detected.value == null)
            localized("打开无线调试，点「使用配对码配对设备」。保持弹窗打开，在此回复六位码。",
                "Open Wireless debugging and tap Pair device with pairing code. Keep the dialog open and reply here with all six digits.")
        else localized("保持配对弹窗打开，点「输入配对码」，发送六位数字。",
            "Keep the dialog open, tap Enter code and send all six digits.")
        val input = RemoteInput.Builder(INPUT)
            .setLabel(localized("六位配对码", "6-digit pairing code"))
            .setAllowFreeFormInput(true).build()
        return base(title, body)
            .setOnlyAlertOnce(!alert)
            .setDeleteIntent(cancel)
            .addAction(Notification.Action.Builder(null, localized("输入配对码", "Enter code"), reply)
                .setAuthenticationRequired(true)
                .setAllowGeneratedReplies(false)
                .setSemanticAction(Notification.Action.SEMANTIC_ACTION_REPLY)
                .addRemoteInput(input).build())
            .addAction(Notification.Action.Builder(null, localized("取消", "Cancel"), cancel).build())
            .build()
    }

    private fun receive(intent: Intent) {
        if (SystemClock.elapsedRealtime() >= deadline) return expired()
        if (!allowed(this) || LocalAdb.paired(this)) return finish()
        if (getSystemService(KeyguardManager::class.java)?.isDeviceLocked != false) {
            replace(waiting(localized("请解锁手机后重新输入。", "Unlock your phone and enter the code again.")))
            return
        }
        val code = runCatching {
            PairingReply.code(RemoteInput.getResultsFromIntent(intent)?.getCharSequence(INPUT))
        }.getOrNull()
        intent.clipData = null
        if (code == null) {
            replace(waiting(localized("请只输入系统弹窗中的 6 位数字。", "Enter only the six digits in the system dialog.")))
            return
        }
        submit(code)
    }

    private suspend fun awaitLocalService(): Int? {
        detected.value?.let { return it }
        // The user can reply before the system has finished announcing itself.
        // Allow one discovery restart, with no network request until a unique match.
        for (wait in listOf(4_000L, 8_000L)) {
            val timeout = minOf(wait, deadline - SystemClock.elapsedRealtime())
            if (timeout <= 0) return null
            val port = withTimeoutOrNull(timeout) { detected.filterNotNull().first() }
            if (port != null && detected.value == port) return port
            if (wait == 4_000L) {
                discovery?.stop()
                detected.value = null
                discovery?.start()
            }
        }
        return null
    }

    private fun submit(code: String) {
        phase = Phase.RESOLVING
        val looking = base(localized("正在查找本机", "Looking for this phone"),
            localized("请保持系统配对弹窗打开。", "Keep the system pairing dialog open."))
            .addAction(Notification.Action.Builder(null, localized("取消", "Cancel"), cancel).build()).build()
        if (!replace(looking)) return
        scope.launch {
            val port = awaitLocalService()
            if (SystemClock.elapsedRealtime() >= deadline) return@launch expired()
            if (port == null) {
                phase = Phase.LISTENING
                replace(waiting(localized("未找到本机配对请求。请确认已连接 Wi-Fi，重新打开配对弹窗并发送新六位码。",
                    "No pairing request found. Check Wi-Fi, reopen the pairing dialog and send the new six-digit code."), true))
                return@launch
            }
            if (getSystemService(KeyguardManager::class.java)?.isDeviceLocked != false) return@launch finish()
            phase = Phase.PAIRING
            expiry?.cancel()
            discovery?.stop()
            detected.value = null
            if (!replace(base(localized("正在配对", "Pairing"),
                    localized("请保持系统配对弹窗打开。", "Keep the system pairing dialog open.")).build())) return@launch
            val ok = withContext(Dispatchers.IO) {
                try {
                    LocalAdb.pair(applicationContext, port, code)
                    true
                } catch (_: Exception) {
                    false
                } catch (_: LinkageError) {
                    false
                }
            }
            if (ok) {
                finish(localized("配对成功", "Paired successfully"),
                    localized("点此返回应用，保持无线调试开启以便自动连接。", "Tap to return to the app. Keep wireless debugging on to connect automatically."))
            } else if (SystemClock.elapsedRealtime() < deadline) {
                phase = Phase.LISTENING
                if (replace(waiting(localized("配对未成功。请重新打开系统配对弹窗，发送新的六位码。",
                        "Pairing failed. Reopen the system pairing dialog and send the new six-digit code."), true))) {
                    discovery?.start()
                    expiry = scope.launch {
                        delay((deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0))
                        expired()
                    }
                }
            } else {
                expired()
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun replace(notification: Notification): Boolean {
        if (allowed(this) && runCatching { manager(this).notify(ACTIVE, notification) }.isSuccess) return true
        finish()
        return false
    }

    private fun expired() = finish(localized("配对等待已结束", "Pairing timed out"),
        localized("如需重新配对，请点此返回应用。", "Tap to return to the app and try again."))

    @SuppressLint("MissingPermission")
    private fun finish(title: String? = null, detail: String = "") {
        release()
        stopForeground(STOP_FOREGROUND_REMOVE)
        if (title != null && allowed(this)) {
            val open = Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val target = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE)
            val result = base(title, detail).setOngoing(false).setContentIntent(target)
                .setAutoCancel(true).setTimeoutAfter(120_000L).build()
            runCatching { manager(this).notify(RESULT, result) }
        }
        stopSelf()
    }

    private fun release() {
        expiry?.cancel()
        discovery?.stop()
        reply?.cancel()
        cancel?.cancel()
        scope.cancel()
        phase = Phase.IDLE
    }

    override fun onTimeout(startId: Int) = finish()
    override fun onTimeout(startId: Int, fgsType: Int) = finish()

    override fun onDestroy() {
        release()
        super.onDestroy()
    }
}
