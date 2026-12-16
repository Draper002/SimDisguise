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
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Lives in the UI process. Only the foreground activity starts a session. Neither
 * the paired key nor an earlier notification can start another session on its own.
 */
internal class PairingService : Service() {
    enum class Phase { IDLE, STARTING, LISTENING, PAIRING }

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
                val channel = NotificationChannel(CHANNEL, "无线调试配对", NotificationManager.IMPORTANCE_HIGH)
                channel.description = "仅在你发起配对后提示输入本机配对码和查看结果"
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
            if (phase == Phase.LISTENING) context.stopService(serviceIntent(context))
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var expiry: Job? = null
    private var discovery: LocalPorts? = null
    private var detected: Int? = null
    private var deadline = 0L
    private val session = UUID.randomUUID().toString()
    private var reply: PendingIntent? = null
    private var cancel: PendingIntent? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when {
            intent?.action == BEGIN && phase == Phase.STARTING -> begin()
            phase == Phase.IDLE -> stopSelf()
            intent == null || intent.identifier != session || phase != Phase.LISTENING -> Unit
            intent.action == CANCEL -> finish()
            intent.action == REPLY -> receive(intent)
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
            finish("无法打开配对通知", "请检查通知权限，或选择手动输入。")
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
            if (phase == Phase.LISTENING && detected != port) {
                detected = port
                replace(waiting(alert = port != null))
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
        val port = detected
        val title = when {
            problem != null -> "请检查输入"
            port != null -> "已找到本机配对端口 $port"
            else -> "等待配对"
        }
        val body = problem ?: if (port == null)
            "保持配对弹窗打开。未识别时请回复「配对端口 空格 六位码」。"
        else "请核对弹窗端口，点下方「输入配对码」发送六位数字。请勿关闭弹窗。"
        val input = RemoteInput.Builder(INPUT)
            .setLabel(if (port != null) "六位配对码" else "配对端口 空格 六位码")
            .setAllowFreeFormInput(true).build()
        return base(title, body)
            .setOnlyAlertOnce(!alert)
            .setDeleteIntent(cancel)
            .addAction(Notification.Action.Builder(null, "输入配对码", reply)
                .setAuthenticationRequired(true)
                .setAllowGeneratedReplies(false)
                .setSemanticAction(Notification.Action.SEMANTIC_ACTION_REPLY)
                .addRemoteInput(input).build())
            .addAction(Notification.Action.Builder(null, "取消", cancel).build())
            .build()
    }

    private fun receive(intent: Intent) {
        if (SystemClock.elapsedRealtime() >= deadline) return expired()
        if (!allowed(this) || LocalAdb.paired(this)) return finish()
        if (getSystemService(KeyguardManager::class.java)?.isDeviceLocked != false) {
            replace(waiting("请解锁手机后重新输入。"))
            return
        }
        val parsed = runCatching {
            PairingReply.parse(RemoteInput.getResultsFromIntent(intent)?.getCharSequence(INPUT), detected)
        }.getOrDefault(PairingReply.Invalid)
        intent.clipData = null
        when (parsed) {
            PairingReply.Invalid -> replace(waiting("请输入六位数字。手动填端口时，请用一个空格隔开端口和六位码。"))
            PairingReply.MissingPort -> replace(waiting("暂未识别端口，请回复「配对端口 空格 六位码」，使用弹窗里的端口。"))
            is PairingReply.Ready -> submit(parsed)
        }
    }

    private fun submit(request: PairingReply.Ready) {
        phase = Phase.PAIRING
        expiry?.cancel()
        discovery?.stop()
        detected = null
        if (!replace(base("正在配对", "请保持系统配对弹窗打开。").build())) return
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    LocalAdb.pair(applicationContext, request.port, request.code)
                    true
                } catch (_: Exception) {
                    false
                } catch (_: LinkageError) {
                    false
                }
            }
            if (ok) {
                finish("配对成功", "点此返回应用，核对无线调试主页的连接端口。")
            } else if (SystemClock.elapsedRealtime() < deadline) {
                phase = Phase.LISTENING
                if (replace(waiting("配对未成功。请重新打开系统配对弹窗，核对新端口和六位码后重试。"))) {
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

    private fun expired() = finish("配对等待已结束", "如需重新配对，请点此返回应用。")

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
