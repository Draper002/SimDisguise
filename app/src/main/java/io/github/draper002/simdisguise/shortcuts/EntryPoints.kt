// SPDX-License-Identifier: Apache-2.0
package io.github.draper002.simdisguise.shortcuts

import android.app.PendingIntent
import android.app.job.JobParameters
import android.app.job.JobService
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import io.github.draper002.simdisguise.MainActivity
import io.github.draper002.simdisguise.english
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

// A shortcut only opens the review screen. There is no write action in any pending intent.
private fun review(context: Context) = Intent(context, MainActivity::class.java)
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    .putExtra("quick_apply", true)

internal fun reviewIntent(context: Context): PendingIntent = PendingIntent.getActivity(
    context, 6201, review(context), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
)

class QuickTile : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            subtitle = if (english(this@QuickTile)) "SIM settings" else "快捷应用"
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        if (isLocked) unlockAndRun { openReview() } else openReview()
    }

    private fun openReview() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(reviewIntent(this))
        } else {
            openLegacyReview()
        }
    }

    // Only Android 12–13. The PendingIntent overload was added in API 34.
    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    @Suppress("DEPRECATION")
    private fun openLegacyReview() {
        if (Build.VERSION.SDK_INT < 34) startActivityAndCollapse(review(this))
    }
}

class StatusWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val result = goAsync()
        val app = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                Shortcuts.refresh(app)
            } finally {
                result.finish()
            }
        }
    }
}

/** Restored by the OS after reboot only if reminders are enabled. No ADB or network activity. */
class CheckJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var check: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        check = scope.launch {
            try {
                if (Shortcuts.alertsEnabled(this@CheckJob)) Shortcuts.refresh(applicationContext)
            } finally {
                if (isActive) jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        check?.cancel()
        return false
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
