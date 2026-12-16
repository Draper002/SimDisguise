package io.github.draper002.simdisguise

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.DisposableEffect
import io.github.draper002.simdisguise.ui.SimDisguiseScreen

class MainActivity : ComponentActivity(), Actions {
    private val model: SimModel by viewModels()
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted -> model.permissionResult(granted)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val state = model.state
            // Protect the code while pairing. Other screens remain available for support.
            if (state.phonePermission && state.sims.isNotEmpty() && !state.paired) {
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
        model.refresh()
    }

    override fun requestPhone() {
        val key = Manifest.permission.READ_PHONE_STATE
        when {
            checkSelfPermission(key) == PackageManager.PERMISSION_GRANTED -> model.refresh()
            model.denied && !shouldShowRequestPermissionRationale(key) -> {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + packageName)))
            }
            else -> permission.launch(key)
        }
    }
    override fun openSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
        runCatching { startActivity(intent) }.onFailure { startActivity(Intent(Settings.ACTION_SETTINGS)) }
    }
    override fun pair(port: Int, code: String) = model.pair(port, code)
    override fun forget() = model.forget()
    override fun refresh() = model.refresh()
    override fun apply(sim: SimInfo, country: String, port: Int) = model.change(sim, country, port)
    override fun restore(sim: SimInfo, port: Int) = model.change(sim, null, port)
    override fun about() {
        val files = listOf("NOTICE", "LICENSE", "SamsungRegionOverride-MIT.txt", "BoringSSL-LICENSE.txt")
        val text = files.joinToString("\n\n") { name ->
            assets.open(name).bufferedReader().use { it.readText() }
        }
        AlertDialog.Builder(this).setTitle("SimDisguise " + BuildConfig.VERSION_NAME)
            .setMessage("仅连接本机无线调试。配对仅保留本机密钥，配对码不写入磁盘。还原信息按 SIM 订阅保存在应用内。离开前请关闭不用的调试开关。\n\n" + text)
            .setPositiveButton("关闭", null).show()
    }
}
