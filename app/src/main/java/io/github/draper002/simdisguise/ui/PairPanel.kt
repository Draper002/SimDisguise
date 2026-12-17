// SPDX-License-Identifier: Apache-2.0
package io.github.draper002.simdisguise.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.draper002.simdisguise.Actions
import io.github.draper002.simdisguise.ConnectionStatus
import io.github.draper002.simdisguise.ScreenState
import io.github.draper002.simdisguise.adb.PairingReply

@Composable
internal fun PairPanel(state: ScreenState, actions: Actions, en: Boolean) {
    val active = state.pairingActive || state.pairingBusy
    var inApp by rememberSaveable(active) { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Title(when {
                state.pairingBusy -> if (en) "Pairing" else "正在配对"
                active -> if (en) "Waiting for your reply" else "等待通知回复"
                inApp -> if (en) "In-app pairing" else "应用内配对"
                else -> if (en) "First pairing" else "首次配对"
            }, Modifier.weight(1f))
            if (!active) {
                TextButton(enabled = !state.busy, onClick = {
                    focus.clearFocus()
                    inApp = !inApp
                }) {
                    Text(when {
                        inApp -> if (en) "Use notification" else "改用通知栏"
                        else -> if (en) "Pair in app" else "在应用内配对"
                    })
                }
            }
        }
        if (state.pairingBusy) {
            Hint(if (en) "Keep the wireless debugging dialog open until pairing finishes."
                else "请保持无线调试的配对弹窗打开，等待配对结果。")
        } else if (inApp && !active) {
            InAppPairing(state, actions, en)
        } else {
            Hint(if (en) "In Developer options, open Wireless debugging and tap Pair device with pairing code."
                else "在开发者选项中打开「无线调试」，点「使用配对码配对设备」。")
            Hint(if (en) "Keep the dialog open. Swipe down from the top left, expand the notification, tap Enter code and send all six digits."
                else "保留弹窗，从屏幕左上方下拉通知栏，展开本应用通知，点「输入配对码」，发送 6 位数字。")
            when {
                active -> {
                    Hint(if (en) "Return to Settings to continue. The notification expires after 2 minutes."
                        else "通知最多等待 2 分钟。可回到系统设置继续配对。")
                    Button(onClick = actions::openSettings, modifier = Modifier.fillMaxWidth()) {
                        Text(if (en) "Open Developer options" else "打开开发者选项")
                    }
                    TextButton(onClick = actions::stopNotificationPairing,
                        modifier = Modifier.align(Alignment.CenterHorizontally)) {
                        Text(if (en) "Cancel pairing" else "取消配对")
                    }
                }
                state.notificationBlocked -> {
                    Hint(if (en) "Enable app and pairing notifications, then return here. You can also tap Pair in app."
                        else "通知已关闭。开启应用通知及配对通知后，回到这里开始配对。也可选择「在应用内配对」。")
                    Button(onClick = actions::openNotificationSettings, enabled = !state.busy,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(if (en) "Enable notifications" else "开启通知权限")
                    }
                }
                else -> {
                    Hint(if (en) "Allow notifications to open Developer options. You have 2 minutes to reply."
                        else "允许通知后将打开开发者选项。通知最多等待 2 分钟。")
                    Button(onClick = {
                        focus.clearFocus()
                        actions.startNotificationPairing()
                    }, enabled = !state.busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(if (en) "Pair via notification" else "在通知栏配对")
                    }
                }
            }
        }
        if (!active) Hint(if (en) "Pairing grants this app debugging access. Use trusted Wi-Fi and keep your code private."
            else "配对会授予本应用调试权限。请连接可信 Wi-Fi，勿分享配对码。")
    }
}

@Composable
private fun InAppPairing(state: ScreenState, actions: Actions, en: Boolean) {
    DisposableEffect(Unit) {
        actions.watchPairing(true)
        onDispose { actions.watchPairing(false) }
    }
    // The one-time code never enters saved instance state.
    var code by remember { mutableStateOf("") }
    val focus = LocalFocusManager.current
    val canPair = PairingReply.canSubmit(code, state.busy)
    fun submit() {
        if (!canPair) return
        val currentCode = code
        code = ""
        focus.clearFocus()
        actions.pair(currentCode)
    }
    Hint(if (en) "Open Wireless debugging in split screen and tap Pair device with pairing code. Keep the dialog open, enter all six digits and tap Pair this phone."
        else "分屏打开「无线调试」，点「使用配对码配对设备」。保持系统弹窗打开，输入 6 位数字后点「配对此手机」。")
    OutlinedTextField(
        value = code, enabled = !state.busy, singleLine = true,
        onValueChange = { if (it.length <= 6 && it.all { c -> c in '0'..'9' }) code = it },
        shape = RoundedCornerShape(13.dp), label = { Text(if (en) "6-digit pairing code" else "6 位配对码") },
        modifier = Modifier.fillMaxWidth(), visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { submit() })
    )
    Button(onClick = { submit() }, enabled = canPair,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Text(when {
            state.inAppPairing && state.busy -> state.message
            en -> "Pair this phone"
            else -> "配对此手机"
        })
    }
    if (state.inAppPairing && state.error && code.isEmpty()) {
        Text(state.message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun DiscoveryActions(busy: Boolean, actions: Actions, en: Boolean) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedButton(enabled = !busy, onClick = actions::openSettings,
            modifier = Modifier.weight(1f)) { Text(if (en) "Developer options" else "开发者选项") }
        Button(enabled = !busy, onClick = actions::retryDiscovery,
            modifier = Modifier.weight(1f)) { Text(if (en) "Retry" else "重新查找") }
    }
}

@Composable
internal fun ConnectionPanel(connection: ConnectionStatus, busy: Boolean, actions: Actions, en: Boolean) {
    val colors = MaterialTheme.colorScheme
    val unavailable = connection == ConnectionStatus.UNAVAILABLE
    Panel {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.background(colors.primaryContainer, RoundedCornerShape(24.dp))
                .padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Canvas(Modifier.size(15.dp)) {
                    val u = size.width / 16f
                    drawLine(colors.primary, Offset(2*u, 8*u), Offset(6*u, 12*u), 2*u, StrokeCap.Round)
                    drawLine(colors.primary, Offset(6*u, 12*u), Offset(14*u, 4*u), 2*u, StrokeCap.Round)
                }
                Spacer(Modifier.width(5.dp))
                Text(if (en) "Paired" else "已配对", color = colors.onPrimaryContainer,
                    style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            }
            Text(when (connection) {
                ConnectionStatus.AVAILABLE -> if (en) "Wireless debugging found" else "已发现本机无线调试"
                ConnectionStatus.UNAVAILABLE -> if (en) "Wireless debugging unavailable" else "无线调试暂不可用"
                else -> if (en) "Finding wireless debugging…" else "正在查找无线调试…"
            }, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
        }
        if (unavailable) {
            Hint(if (en) "Your pairing is saved. You can save choices now. Connect to trusted Wi-Fi, switch wireless debugging off and on, then allow this network when prompted."
                else "无需重新配对。可以先保存选择。连接可信 Wi-Fi 后，关闭再打开无线调试，按系统提示允许当前网络。")
            DiscoveryActions(busy, actions, en)
        }
    }
}
