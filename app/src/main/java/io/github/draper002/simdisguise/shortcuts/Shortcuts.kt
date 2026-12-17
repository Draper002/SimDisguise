// SPDX-License-Identifier: Apache-2.0
package io.github.draper002.simdisguise.shortcuts

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.text.format.DateFormat
import android.widget.RemoteViews
import io.github.draper002.simdisguise.R
import io.github.draper002.simdisguise.SimInfo
import io.github.draper002.simdisguise.adb.LocalAdb
import io.github.draper002.simdisguise.english
import io.github.draper002.simdisguise.readSimCards
import io.github.draper002.simdisguise.status
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** All components run in :ui. Serial delivery keeps the widget and reminder baselines in sync. */
object Shortcuts {
    const val CHANNEL = "sim_status_v1"
    private const val JOB = 6200
    private const val ENABLED = "enabled"
    private val serial = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + serial)

    private fun prefs(context: Context) = context.getSharedPreferences(CHANNEL, Context.MODE_PRIVATE)
    private fun phone(context: Context) = context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) ==
        PackageManager.PERMISSION_GRANTED

    fun alertsEnabled(context: Context) = prefs(context).getBoolean(ENABLED, false)

    fun canNotify(context: Context): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        return (Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED) && manager.areNotificationsEnabled() &&
            manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    fun setAlerts(context: Context, enabled: Boolean) {
        val app = context.applicationContext
        prefs(app).edit().putBoolean(ENABLED, enabled).apply()
        scope.launch {
            schedule(app)
            if (enabled) refresh(app) else clear(app)
        }
    }

    fun update(context: Context, cards: List<SimInfo>, paired: Boolean, permission: Boolean) {
        val app = context.applicationContext
        scope.launch {
            schedule(app)
            publish(app, cards, paired, permission && phone(app))
        }
    }

    internal suspend fun refresh(app: Context) = withContext(serial) {
        val cards = runCatching { readSimCards(app) }.getOrNull()
        publish(app, cards, LocalAdb.paired(app), phone(app))
    }

    private fun schedule(app: Context) {
        // Some vendors restrict scheduled work. Foreground refresh continues to work in that case.
        runCatching {
            val scheduler = app.getSystemService(JobScheduler::class.java) ?: return
            val pending = scheduler.getPendingJob(JOB)
            if (alertsEnabled(app)) {
                if (pending == null) scheduler.schedule(
                    JobInfo.Builder(JOB, ComponentName(app, CheckJob::class.java))
                        .setPeriodic(60 * 60_000L).setPersisted(true).build()
                )
            } else if (pending != null) scheduler.cancel(JOB)
        }
    }

    private fun publish(app: Context, cards: List<SimInfo>?, paired: Boolean, permission: Boolean) {
        val en = english(app)
        // Failure in one system service should not affect the other surface or foreground UI.
        runCatching { widget(app, cards, paired, permission, en) }
        if (alertsEnabled(app)) runCatching {
            if (!permission) clear(app)
            else if (cards != null) alerts(app, cards, en)
        }
    }

    private fun clear(app: Context) {
        val manager = app.getSystemService(NotificationManager::class.java)
        val editor = prefs(app).edit()
        for (slot in 1..2) {
            editor.remove("slot$slot")
            manager?.cancel(JOB + slot)
        }
        editor.apply()
    }

    private fun alerts(app: Context, cards: List<SimInfo>, en: Boolean) {
        val manager = app.getSystemService(NotificationManager::class.java) ?: return
        val storage = prefs(app)
        for (slot in 1..2) {
            val key = "slot$slot"
            val previous = storage.getString(key, null)
            val step = AlertRule.observe(previous, cards.firstOrNull { it.slot == slot })
            if (step.notifyUser) {
                if (!canNotify(app) || !alertsEnabled(app)) continue
                if (Build.VERSION.SDK_INT >= 33 &&
                    app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                    PackageManager.PERMISSION_GRANTED) continue
                manager.createNotificationChannel(NotificationChannel(CHANNEL,
                    if (en) "SIM changes" else "SIM 配置变化", NotificationManager.IMPORTANCE_DEFAULT))
                val notice = Notification.Builder(app, CHANNEL)
                    .setSmallIcon(R.drawable.ic_pair_notification)
                    .setContentTitle(if (en) "SIM $slot settings changed" else "SIM $slot 配置已变化")
                    .setContentText(if (en) "Tap to review your saved settings." else "当前配置与已保存的选择不一致，点按核对。")
                    .setContentIntent(reviewIntent(app))
                    .setVisibility(Notification.VISIBILITY_SECRET).setLocalOnly(true)
                    .setAutoCancel(true).setOnlyAlertOnce(true).build()
                manager.notify(JOB + slot, notice)
            } else if (step.cancel && previous?.startsWith("sent:") == true) {
                manager.cancel(JOB + slot)
            }
            if (previous != step.marker) storage.edit().putString(key, step.marker).apply()
        }
    }

    private fun widget(app: Context, cards: List<SimInfo>?, paired: Boolean, permission: Boolean, en: Boolean) {
        val manager = AppWidgetManager.getInstance(app)
        val ids = manager.getAppWidgetIds(ComponentName(app, StatusWidget::class.java))
        if (ids.isEmpty()) return
        val views = RemoteViews(app.packageName, R.layout.sd_short_widget)
        views.setOnClickPendingIntent(android.R.id.background, reviewIntent(app))
        val label = when {
            !permission -> if (en) "Allow access" else "请授权电话权限"
            cards == null -> if (en) "Check failed" else "读取失败"
            paired -> if (en) "Paired" else "已配对"
            else -> if (en) "Not paired" else "未配对"
        }
        val time = DateFormat.format("MM/dd HH:mm", System.currentTimeMillis())
        views.setTextViewText(R.id.sd_short_updated, "$label  ·  $time")
        for (slot in 1..2) {
            val card = cards?.firstOrNull { it.slot == slot && permission }
            val state = card?.status()
            val iso = card?.country?.takeIf { it.matches(Regex("[A-Z]{2}")) } ?: "—"
            val detail = when {
                card == null -> ""
                !card.ready -> if (en) "Not ready" else "未就绪"
                card.saved == null -> if (en) "No target" else "未配置"
                state?.matches == true -> if (en) "Matched" else "已生效"
                state?.mismatch == true -> if (en) "Pending" else "待应用"
                else -> if (en) "Unverified" else "待核对"
            }
            val color = when {
                state?.matches == true -> 0xFF83EED3
                state?.mismatch == true -> 0xFFFFD396
                else -> 0xFFBFDBD9
            }
            val id = if (slot == 1) R.id.sd_short_first else R.id.sd_short_second
            views.setTextViewText(id, "SIM $slot    $iso    $detail")
            views.setTextColor(id, color.toInt())
        }
        manager.updateAppWidget(ids, views)
    }
}
