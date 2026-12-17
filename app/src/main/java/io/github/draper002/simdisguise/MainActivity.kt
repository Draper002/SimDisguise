package io.github.draper002.simdisguise

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.withResumed
import io.github.draper002.simdisguise.adb.LocalAdb
import io.github.draper002.simdisguise.adb.PairingService
import io.github.draper002.simdisguise.adb.PairingService.Phase
import io.github.draper002.simdisguise.ui.SimDisguiseScreen

private const val PREFERENCES = "display_v1"
internal fun english(context: Context): Boolean =
    context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getBoolean("en", false)

class MainActivity : ComponentActivity(), Actions {
    private val model: SimModel by viewModels()
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted -> model.permissionResult(granted)
    }

    private var quick by mutableStateOf(0)
    private var useEnglish by mutableStateOf(false)
    private var blocked by mutableStateOf(false)
    private var activityResumed by mutableStateOf(false)
    private var watchInApp = false
    private var pendingSettings = false
    private val notifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) beginPairing() else blocked = true
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        useEnglish = english(this)
        if (savedInstanceState == null) acceptShortcut(intent)
        enableEdgeToEdge()
        setContent {
            val phase = PairingService.phase
            val connection by model.connection.status.collectAsState()
            val state = model.state.copy(
                pairingActive = phase != Phase.IDLE, pairingBusy = phase == Phase.PAIRING,
                notificationBlocked = blocked,
                connection = connection
            )
            LaunchedEffect(phase) {
                if (phase == Phase.LISTENING && pendingSettings) {
                    // Wait for the reply action to be posted before switching tasks.
                    lifecycle.withResumed {
                        pendingSettings = false
                        openSettings()
                    }
                } else if (phase == Phase.IDLE) {
                    pendingSettings = false
                    if (LocalAdb.paired(applicationContext) != model.state.paired) model.refresh()
                }
            }
            if (activityResumed && state.phonePermission && state.paired && phase == Phase.IDLE) {
                DisposableEffect(model) {
                    model.connection.start()
                    onDispose { model.connection.stop() }
                }
            }
            // Protect the code while pairing. Other screens remain available for support.
            if (state.phonePermission && !state.paired) {
                DisposableEffect(window) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
                }
            }
            SimDisguiseScreen(state, this@MainActivity, useEnglish, quick) { en ->
                getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit().putBoolean("en", en).apply()
                useEnglish = en
                model.refresh()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        acceptShortcut(intent)
    }

    private fun acceptShortcut(source: Intent) {
        // A shortcut can only select the home page. Never accept an action or SIM data.
        if (source.getBooleanExtra("quick_apply", false)) quick++
    }

    // The system dialog can take focus while this activity is still visible in split screen.
    override fun onStart() {
        super.onStart()
        if (watchInApp) model.pairingSearch.start()
    }

    override fun onStop() {
        model.pairingSearch.stop()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        activityResumed = true
        if (model.state.paired && model.state.phonePermission) model.connection.start()
        blocked = PairingService.channelBlocked(this) ||
            ((!needsPermission() || blocked) && !PairingService.allowed(this))
        model.refresh()
    }

    override fun onPause() {
        model.pauseActions()
        activityResumed = false
        model.connection.stop()
        super.onPause()
    }

    private fun needsPermission() = Build.VERSION.SDK_INT >= 33 &&
        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED

    override fun startNotificationPairing() {
        if (model.state.busy || PairingService.phase != Phase.IDLE || model.state.paired) return
        if (Build.VERSION.SDK_INT >= 33 && needsPermission()) {
            notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            beginPairing()
        }
    }

    private fun beginPairing() {
        blocked = !PairingService.allowed(this)
        if (blocked) return
        pendingSettings = true
        if (!PairingService.request(this)) {
            pendingSettings = false
            model.refresh(if (useEnglish) "Allow notifications or use in-app pairing." else "无法启动配对通知，请检查通知权限，或改用应用内配对。", true)
        }
    }

    override fun stopNotificationPairing() {
        pendingSettings = false
        PairingService.cancelWaiting(this)
    }

    override fun openNotificationSettings() {
        val channelOnly = PairingService.channelBlocked(this) && !needsPermission()
        val action = if (channelOnly) Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS
                     else Settings.ACTION_APP_NOTIFICATION_SETTINGS
        val settings = Intent(action).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        if (channelOnly) settings.putExtra(Settings.EXTRA_CHANNEL_ID, PairingService.CHANNEL)
        runCatching { startActivity(settings) }.onFailure {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:$packageName".toUri()))
        }
    }

    override fun requestPhone() {
        val key = Manifest.permission.READ_PHONE_STATE
        when {
            checkSelfPermission(key) == PackageManager.PERMISSION_GRANTED -> model.refresh()
            model.denied && !shouldShowRequestPermissionRationale(key) -> {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:$packageName".toUri()))
            }
            else -> permission.launch(key)
        }
    }
    override fun openSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(":settings:fragment_args_key", "toggle_adb_wireless")
        runCatching { startActivity(intent) }.onFailure {
            startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
    override fun watchPairing(enabled: Boolean) {
        watchInApp = enabled
        if (enabled && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            model.pairingSearch.start()
        } else {
            model.pairingSearch.stop()
        }
    }

    override fun retryDiscovery() = model.connection.retry()

    override fun pair(code: String) {
        if (!watchInApp || model.state.paired || PairingService.phase != Phase.IDLE) return
        model.pair(code)
    }

    override fun forget() = model.forget()
    override fun refresh() = model.refresh()
    override fun save(sim: SimInfo, choice: SavedChoice, applyNow: Boolean) =
        model.save(sim, choice, applyNow)
    override fun restore(sim: SimInfo) = model.restore(sim)

    override fun addProfile(name: String, choice: SavedChoice) = model.addProfile(name, choice)
    override fun deleteProfile(id: String) = model.deleteProfile(id)
    override fun applyBatch(choices: Map<SimInfo, SavedChoice>) = model.applyBatch(choices)
    override fun restoreBatch(cards: List<SimInfo>) = model.restoreBatch(cards)
    override fun clearHistory() = model.clearHistory()

    override fun openProject() {
        val link = Intent(Intent.ACTION_VIEW, "https://github.com/Draper002/SimDisguise".toUri())
            .addCategory(Intent.CATEGORY_BROWSABLE)
        runCatching { startActivity(link) }.onFailure {
            android.widget.Toast.makeText(this, if (useEnglish) "Install a browser or GitHub and retry." else "请安装浏览器或 GitHub 后重试。", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    override fun about() {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.app_name) + " " + BuildConfig.VERSION_NAME)
            .setMessage(if (useEnglish) "Read SIM and network regions by slot. Temporarily change the SIM country code and carrier display name, then restore the originals. This does not change your network, IP address or GPS location." else getString(R.string.about_description))
            .setPositiveButton(if (useEnglish) "Close" else "关闭", null)
            .show()
    }
}
