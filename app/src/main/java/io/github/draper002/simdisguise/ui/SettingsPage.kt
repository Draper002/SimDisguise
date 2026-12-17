// SPDX-License-Identifier: Apache-2.0
package io.github.draper002.simdisguise.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.draper002.simdisguise.*
import java.util.Locale
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import io.github.draper002.simdisguise.online.UpdatePanel
import io.github.draper002.simdisguise.shortcuts.Shortcuts
import java.text.SimpleDateFormat
import java.util.Date

@Composable
internal fun SettingsPage(state: ScreenState, actions: Actions, en: Boolean, locked: Boolean,
                          language: (Boolean) -> Unit, review: (Review) -> Unit) {
    val context = LocalContext.current
    var alerts by remember { mutableStateOf(Shortcuts.alertsEnabled(context)) }
    var notice by remember { mutableStateOf(false) }
    var history by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted && Shortcuts.canNotify(context)) {
            Shortcuts.setAlerts(context, true)
            alerts = true
            notice = false
        } else notice = true
    }
    Panel {
        Title(en.t("语言", "Language"))
        Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            FilterChip(selected = !en, onClick = { language(false) }, label = { Text("中文") }, enabled = !locked)
            FilterChip(selected = en, onClick = { language(true) }, label = { Text("English") }, enabled = !locked)
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Title(en.t("配置失效提醒","Change alerts"), Modifier.weight(1f))
            Switch(checked = alerts, enabled = !locked && (alerts || state.phonePermission), onCheckedChange = { next ->
                when {
                    !next -> { Shortcuts.setAlerts(context, false); alerts = false; notice = false }
                    Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                        PackageManager.PERMISSION_GRANTED -> permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    Shortcuts.canNotify(context) -> { Shortcuts.setAlerts(context, true); alerts = true; notice = false }
                    else -> notice = true
                }
            })
        }
        Hint(if (!state.phonePermission) en.t("请先在首页允许电话权限。","Allow phone access on Home first.")
            else en.t("当已生效的配置出现差异时通知你。系统约每小时检查一次，省电策略可能延迟提醒。不会自动修改。",
                "Get an alert if a previously matching profile changes. Hourly checks may be delayed by battery controls. No automatic writes."))
        if ((alerts || notice) && !Shortcuts.canNotify(context)) {
            TextButton(onClick = {
                runCatching { context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)) }
            }) { Text(en.t("打开通知权限设置","Open notification settings")) }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Title(en.t("操作记录","History"), Modifier.weight(1f))
            TextButton(onClick = { history = true }) { Text(en.t("查看记录","View history") + " (${state.history.size})") }
        }
    }
    UpdatePanel(en)
    Panel {
        Title(en.t("桌面与快捷入口","Home screen & Quick Settings"))
        Hint(en.t("长按桌面添加 SimDisguise 小组件，或在下拉控制中心的编辑菜单添加同名磁贴。点按可打开首页核对配置。",
            "Add the SimDisguise widget from your launcher or add its tile in Quick Settings. Tap either to review your SIMs."))
        Title(en.t("隐私说明","Privacy"))
        Hint(en.t("方案和最近 50 条操作记录只存本机。配对仅连接本机，不保存配对码。查询公网 IP 归属地时，ipwho.is 会看到本次出口 IP。手动检查更新会连接 GitHub。这两项请求都不上传 SIM 信息。",
            "Profiles and the last 50 actions stay on this phone. Pairing uses a local connection. Codes are never saved. On request, ipwho.is sees your public IP and GitHub handles update checks. No SIM details are sent to either service."))
        if (state.paired) {
            TextButton(enabled = !locked, onClick = {
                review(Review(en.t("删除配对密钥？","Delete pairing key?"),
                    en.t("删除后需要重新配对。已保存的选择和还原记录会保留。要撤销系统授权，请在无线调试的已配对设备中移除本应用。",
                        "You will need to pair again. Saved selections and restore records will remain. Also remove this app from paired devices in Wireless debugging to revoke system access."),
                    en.t("确认删除","Delete")) { actions.forget() })
            }) { Text(en.t("删除本机配对密钥","Delete local pairing key"), color = MaterialTheme.colorScheme.error) }
        }
    }
    ProjectLink(actions, en, locked)
    if (history) {
        val date = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT) }
        AlertDialog(onDismissRequest = { history = false }, title = { Text(en.t("操作记录","History")) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.history.isEmpty()) Hint(en.t("还没有 SIM 操作记录。","No SIM actions yet."))
                    state.history.forEach {
                        Text("SIM ${it.slot}  ·  ${it.action}", fontWeight = FontWeight.Bold)
                        Hint(date.format(Date(it.time)))
                        Text(it.detail, color = if (it.success) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
            }, dismissButton = {
                if (state.history.isNotEmpty()) TextButton(onClick = {
                    history = false
                    review(Review(en.t("清空操作记录？","Clear history?"), en.t("只删除本机操作记录。方案和还原数据会保留。",
                        "Only history will be deleted. Profiles and restore records are kept."), en.t("清空","Clear")) {
                        actions.clearHistory()
                    })
                }) { Text(en.t("清空记录","Clear history")) }
            }, confirmButton = { TextButton(onClick = { history = false }) { Text(en.t("关闭","Close")) } })
    }
}
