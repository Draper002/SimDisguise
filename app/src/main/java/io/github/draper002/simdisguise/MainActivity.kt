package io.github.draper002.simdisguise

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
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
import androidx.lifecycle.withResumed
import io.github.draper002.simdisguise.adb.LocalAdb
import io.github.draper002.simdisguise.adb.LocalPorts
import io.github.draper002.simdisguise.adb.PairingService
import io.github.draper002.simdisguise.adb.PairingService.Phase
import io.github.draper002.simdisguise.ui.SimDisguiseScreen

class MainActivity : ComponentActivity(), Actions {
    private val model: SimModel by viewModels()
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted -> model.permissionResult(granted)
    }

    private var blocked by mutableStateOf(false)
    private var activityResumed by mutableStateOf(false)
    private var pairingPort by mutableStateOf<Int?>(null)
    private var watchInApp by mutableStateOf(false)
    private var discoveryGeneration by mutableStateOf(0)
    private var pendingSettings = false
    private val notifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) beginPairing() else blocked = true
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val phase = PairingService.phase
            val connection by model.connection.status.collectAsState()
            val state = model.state.copy(
                pairingActive = phase != Phase.IDLE, pairingBusy = phase == Phase.PAIRING,
                notificationBlocked = blocked,
                connection = connection,
                pairingReady = !model.state.paired && pairingPort != null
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
            if (activityResumed && state.phonePermission && phase == Phase.IDLE) {
                if (state.paired) {
                    DisposableEffect(model) {
                        model.connection.start()
                        onDispose { model.connection.stop() }
                    }
                } else if (watchInApp) {
                    DisposableEffect(discoveryGeneration) {
                        val ports = LocalPorts(applicationContext, pairing = true) { port ->
                            if (activityResumed && !model.state.paired) pairingPort = port
                        }
                        ports.start()
                        onDispose {
                            ports.stop()
                            pairingPort = null
                        }
                    }
                }
            }
            // Protect the code while pairing. Other screens remain available for support.
            if (state.phonePermission && !state.paired) {
                DisposableEffect(window) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
                }
            }
            SimDisguiseScreen(state, this@MainActivity)
        }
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
        activityResumed = false
        pairingPort = null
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
            model.refresh("无法启动配对通知，请检查通知权限，或改用应用内配对。", true)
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
        if (!enabled) pairingPort = null
    }

    override fun retryDiscovery() {
        pairingPort = null
        if (model.state.paired) model.connection.retry() else discoveryGeneration++
    }

    override fun pair(code: String) {
        if (!watchInApp || model.state.paired || PairingService.phase != Phase.IDLE) return
        val port = pairingPort ?: return model.refresh("正在查找本机，请保持系统配对弹窗打开。", true)
        model.pair(port, code)
    }
    override fun forget() = model.forget()
    override fun refresh() = model.refresh()
    override fun save(sim: SimInfo, choice: SavedChoice, applyNow: Boolean) =
        model.save(sim, choice, applyNow)
    override fun restore(sim: SimInfo) = model.restore(sim)

    override fun openProject() {
        val link = Intent(Intent.ACTION_VIEW, "https://github.com/Draper002/SimDisguise".toUri())
            .addCategory(Intent.CATEGORY_BROWSABLE)
        runCatching { startActivity(link) }.onFailure {
            android.widget.Toast.makeText(this, "请安装浏览器或 GitHub 后重试。", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    override fun about() {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.app_name) + " " + BuildConfig.VERSION_NAME)
            .setMessage(R.string.about_description)
            .setPositiveButton("关闭", null)
            .show()
    }
}
