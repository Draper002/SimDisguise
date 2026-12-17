// SPDX-License-Identifier: Apache-2.0
package io.github.draper002.simdisguise.online

import android.content.Intent
import android.content.res.Resources
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import io.github.draper002.simdisguise.BuildConfig
import io.github.draper002.simdisguise.ConnectionStatus
import io.github.draper002.simdisguise.ScreenState
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.launch

private fun Boolean.label(zh: String, english: String) = if (this) english else zh

private fun region(iso: String, en: Boolean): String {
    val code = countryCode(iso) ?: return en.label("未提供", "Unavailable")
    val locale = if (en) Locale.ENGLISH else Locale.SIMPLIFIED_CHINESE
    return Locale.Builder().setRegion(code).build().getDisplayCountry(locale) + " · " + code
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
private fun Reading(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(0.44f), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, Modifier.weight(0.56f), style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium, textAlign = TextAlign.End)
    }
}

@Composable
private fun Note(message: String) {
    Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
fun DetectionPanel(state: ScreenState, en: Boolean) {
    if (state.sims.isEmpty() || !state.phonePermission) {
        Section(en.label("SIM 卡与移动网络", "SIM & mobile network")) {
            Note(if (state.phonePermission) en.label("没有读到已启用的 SIM 卡。", "No active SIM found.")
                else en.label("请在首页允许电话权限，以读取卡片信息。", "Allow phone access on Home to read SIM details."))
        }
    } else {
        state.sims.forEach { card ->
            val suffix = if (card.defaultData) en.label(" · 上网卡", " · Mobile data") else ""
            Section("SIM " + card.slot + suffix) {
                Reading(en.label("SIM 国家码", "SIM country"), region(card.country, en))
                Reading(en.label("运营商显示名称", "Carrier display name"),
                    card.spn.ifBlank { en.label("未提供", "Unavailable") })
                card.configuredName?.takeIf { it.isNotBlank() && it != card.spn }?.let {
                    Reading(en.label("已配置名称", "Configured name"), it)
                }
                Reading(en.label("移动网络地区", "Mobile network"), region(card.network, en))
                if (!card.ready) Note(en.label("卡片尚未就绪，部分信息可能暂缺。", "SIM not ready. Some values may be unavailable."))
            }
        }
    }
    Section(en.label("系统环境", "System")) {
        // The system locale remains independent of SimDisguise's interface language.
        val locale = Resources.getSystem().configuration.locales[0] ?: Locale.getDefault()
        val display = if (en) Locale.ENGLISH else Locale.SIMPLIFIED_CHINESE
        val language = listOf(locale.getDisplayLanguage(display), locale.getDisplayScript(display))
            .filter { it.isNotBlank() }.joinToString(" · ")
        Reading(en.label("系统语言", "Language"), language.ifBlank { locale.toLanguageTag() })
        Reading(en.label("系统时区", "Time zone"), ZoneId.systemDefault().id)
        Reading(en.label("系统地区", "Region"), region(locale.country, en))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Reading(en.label("配对记录", "Pairing record"),
            if (state.paired) en.label("已保存", "Saved") else en.label("未配对", "Not paired"))
        Reading(en.label("无线调试", "Wireless debugging"), when (state.connection) {
            ConnectionStatus.AVAILABLE -> en.label("已发现本机服务", "Service detected")
            ConnectionStatus.SEARCHING -> en.label("正在查找…", "Checking…")
            ConnectionStatus.UNAVAILABLE -> en.label("暂未发现", "Not detected")
            ConnectionStatus.IDLE -> en.label("未检测", "Not checked")
        })
        Note(en.label("系统地区取自手机的语言与地区设置。无线调试仅显示本机服务的发现状态。",
            "Region follows the system locale. Wireless debugging shows local service discovery only."))
    }
    IpPanel(en)
}

@Composable
private fun IpPanel(en: Boolean) {
    val scope = rememberCoroutineScope()
    var consent by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Check?>(null) }
    var checked by remember { mutableStateOf("") }
    Section(en.label("公网 IP 归属地", "Public IP region")) {
        val code = result?.value
        if (code != null) {
            Text(region(code, en), style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.primary)
            Note(en.label("上次查询 $checked。网络变化后请重新查询。", "Last checked $checked. Check again after switching networks."))
        } else if (result != null) {
            Note(if (result?.notice == Notice.RETRY_LATER)
                en.label("服务暂时限制访问，请稍后重试。", "Temporarily limited. Try again later.")
            else en.label("未能查询归属地，请检查网络或稍后重试。", "Lookup unavailable. Check your network and try again."))
        }
        Note(en.label("仅确认后联网查询。归属地是对网络出口的估计，可能与手机所在地不同。",
            "Online only with your consent. Your network exit region may differ from your location."))
        OutlinedButton(onClick = { consent = true }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
            Text(if (busy) en.label("正在查询…", "Looking up…") else en.label("查询 IP 归属地", "Check IP region"))
        }
    }
    if (consent) {
        AlertDialog(
            onDismissRequest = { consent = false },
            title = { Text(en.label("允许本次联网查询？", "Allow this lookup?")) },
            text = { Text(en.label(
                "本次查询会连接 ipwho.is，该服务会看到你的公网 IP。应用只请求国家或地区代码，不会发送 SIM 卡信息、定位或配对资料，也不会保存查询记录。",
                "This request lets ipwho.is see your public IP. Only the country code is requested. SIM details, location and pairing data stay on this phone. The app keeps no lookup history."
            )) },
            confirmButton = {
                TextButton(onClick = {
                    if (!busy && consent) {
                        consent = false
                        busy = true
                        result = null
                        scope.launch {
                            try {
                                result = lookupCountry()
                                checked = ZonedDateTime.now().format(DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.ROOT))
                            } finally {
                                busy = false
                            }
                        }
                    }
                }) { Text(en.label("仅查询这一次", "Check once")) }
            },
            dismissButton = { TextButton(onClick = { consent = false }) { Text(en.label("取消", "Cancel")) } }
        )
    }
}

@Composable
fun UpdatePanel(en: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Check?>(null) }

    fun openGitHub(download: Boolean) {
        val uri = if (download) ReleasePolicy.APK else ReleasePolicy.LATEST
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri.toUri()).addCategory(Intent.CATEGORY_BROWSABLE))
        }.onFailure {
            Toast.makeText(context, en.label("请安装浏览器后重试。", "Install a browser and retry."), Toast.LENGTH_LONG).show()
        }
    }

    Section(en.label("版本更新", "App updates")) {
        Reading(en.label("当前版本", "Installed"), BuildConfig.VERSION_NAME)
        result?.value?.let { Reading(en.label("GitHub 最新版", "Latest release"), it) }
        Note(when (result?.notice) {
            Notice.NEWER -> en.label("有新版本可用。下载后打开 APK 覆盖安装。", "An update is available. Open the downloaded APK to install it.")
            Notice.CURRENT -> en.label("已是最新版本。", "Up to date.")
            Notice.AHEAD -> en.label("当前版本高于最新发布版。", "Installed version is newer than the latest release.")
            Notice.CHECK_MANUALLY -> en.label("未查到公开安装包。若仓库为私有，请在已登录且有访问权限的浏览器里查看或下载。",
                "No public APK found. For private releases, open GitHub in a browser signed in with access.")
            Notice.RETRY_LATER -> en.label("GitHub 暂时限制访问，请稍后重试或手动查看。", "GitHub is limiting requests. Retry later or check manually.")
            Notice.UNAVAILABLE -> en.label("检查失败，请检查网络或手动查看。", "Update check failed. Check your network or open GitHub.")
            null -> en.label("点「检查更新」才会访问 GitHub。私有仓库请在浏览器登录后下载。",
                "Check GitHub on demand. Sign in through your browser for private releases.")
        })
        Button(onClick = {
            if (!busy) {
                busy = true
                result = null
                scope.launch {
                    try {
                        result = lookupRelease()
                    } finally {
                        busy = false
                    }
                }
            }
        }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
            Text(if (busy) en.label("检查中…", "Checking…") else en.label("检查更新", "Check for updates"))
        }
        if (result?.notice != Notice.AHEAD) {
            OutlinedButton(onClick = { openGitHub(true) }, modifier = Modifier.fillMaxWidth()) {
                Text(en.label("下载最新版 APK", "Download latest APK"))
            }
        }
        TextButton(onClick = { openGitHub(false) }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text(en.label("在 GitHub 查看版本", "View release on GitHub"))
        }
    }
}
