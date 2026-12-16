// SPDX-License-Identifier: Apache-2.0
package io.github.draper002.simdisguise.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.draper002.simdisguise.Actions
import io.github.draper002.simdisguise.CarrierCatalog
import io.github.draper002.simdisguise.R
import io.github.draper002.simdisguise.ScreenState
import io.github.draper002.simdisguise.SimInfo
import java.util.Locale

private val day = lightColorScheme(
    primary = Color(0xFF006A60), onPrimary = Color.White,
    primaryContainer = Color(0xFFD1F4E9), onPrimaryContainer = Color(0xFF064F47),
    background = Color(0xFFF1F5F6), surface = Color.White,
    onSurface = Color(0xFF122A36), onSurfaceVariant = Color(0xFF526673),
    outline = Color(0xFF73868C), outlineVariant = Color(0xFFD4DFE2)
)
private val night = darkColorScheme(
    primary = Color(0xFF75DECA), onPrimary = Color(0xFF053C36),
    primaryContainer = Color(0xFF184840), onPrimaryContainer = Color(0xFFA8F1DC),
    background = Color(0xFF10191F), surface = Color(0xFF1B2931),
    onSurface = Color(0xFFE6F0F4), onSurfaceVariant = Color(0xFFB0C3CE),
    outline = Color(0xFF8297A2), outlineVariant = Color(0xFF354954)
)

private val isoCodes = Locale.getISOCountries().toSet()
private val presets = listOf("US", "JP", "HK", "SG", "GB", "CN")

private fun region(iso: String): String = if (iso in isoCodes) {
    Locale.Builder().setRegion(iso).build().getDisplayCountry(Locale.SIMPLIFIED_CHINESE)
} else "未知"

private fun portNumber(input: String) = input.toIntOrNull()?.takeIf { it in 1024..65535 }

private sealed interface Confirmation {
    data class Change(
        val sim: SimInfo,
        val port: Int,
        val country: String,
        val restore: Boolean,
        val carrierLabel: String? = null
    ) : Confirmation
    data object Forget : Confirmation
}

@Composable
fun SimDisguiseScreen(state: ScreenState, actions: Actions) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) night else day) {
        val focus = LocalFocusManager.current
        var selectedId by rememberSaveable { mutableStateOf<Int?>(null) }
        val sim = state.sims.firstOrNull { it.id == selectedId }
            ?: state.sims.firstOrNull { it.ready && it.defaultData }
            ?: state.sims.firstOrNull { it.ready }
            ?: state.sims.firstOrNull()
        // null follows live discovery. An empty draft is an explicit manual edit.
        // Never save a discovered port across a service loss or activity restart.
        var manualPort by rememberSaveable(state.paired) { mutableStateOf<String?>(null) }
        val detected = state.detectedPort?.takeIf { it in 1024..65535 }
        val connectionPort = manualPort ?: detected?.toString().orEmpty()
        val pairing = state.pairingActive || state.pairingBusy
        val actionsDisabled = state.busy || pairing
        var prompt by remember { mutableStateOf<Confirmation?>(null) }
        val port = portNumber(connectionPort)
        val snack = remember { SnackbarHostState() }
        LaunchedEffect(state.busy, state.message, state.error) {
            if (!state.busy && state.message.isNotBlank()) {
                snack.showSnackbar(state.message, withDismissAction = true,
                    duration = if (state.error) SnackbarDuration.Long else SnackbarDuration.Short)
            }
        }

        Scaffold(
            modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing),
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            snackbarHost = {
                SnackbarHost(snack) { data ->
                    val colors = MaterialTheme.colorScheme
                    Snackbar(
                        snackbarData = data,
                        containerColor = if (state.error) colors.errorContainer else colors.inverseSurface,
                        contentColor = if (state.error) colors.onErrorContainer else colors.inverseOnSurface,
                        dismissActionContentColor = if (state.error) colors.onErrorContainer else colors.inverseOnSurface
                    )
                }
            }
        ) { padding ->
            Column(
                Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Column(
                    Modifier.widthIn(max = 570.dp).fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Header(actions)
                    if (state.busy || state.pairingBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (!state.paired && (state.phonePermission || pairing)) {
                        PairPanel(state, actions)
                    }
                    if (!state.phonePermission) {
                        Panel {
                            Title(stringResource(R.string.intro_title))
                            Hint(stringResource(R.string.intro_purpose))
                            Hint(stringResource(R.string.phone_reason))
                            Button(onClick = actions::requestPhone, enabled = !actionsDisabled,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                                Text("允许电话权限")
                            }
                        }
                    } else {
                        SimPanel(state, sim, actions) { selectedId = it.id }
                        if (state.paired) {
                            ConnectionPanel(connectionPort, manualPort != null, detected, actionsDisabled, actions) {
                                manualPort = it
                            }
                        }
                        if (sim != null) {
                            // A draft belongs to the selected subscription and slot only.
                            key(sim.id, sim.slot) {
                                CountryPanel(sim, state.paired, port, actionsDisabled) {
                                    focus.clearFocus()
                                    prompt = it
                                }
                            }
                        }
                    }
                    if (state.busy || state.error) {
                        val message = state.message.ifBlank { if (state.busy) "正在处理，请稍候…" else "" }
                        if (message.isNotEmpty()) Text(
                            message, style = MaterialTheme.typography.bodyMedium,
                            color = if (state.error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                        )
                    }
                    if (state.phonePermission) {
                        Hint("修改和还原需要本机无线调试，用完建议关闭。重启或 SIM 刷新后，临时设置可能失效。")
                    } else {
                        Hint("仅查看无需配对。修改和还原需要本机无线调试。")
                    }
                    if (state.paired) {
                        TextButton(onClick = { prompt = Confirmation.Forget }, enabled = !actionsDisabled,
                            modifier = Modifier.align(Alignment.CenterHorizontally)) {
                            Text("删除本机配对密钥")
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                }
            }
        }

        // Never carry a confirmation or its consent across activity re-creation.
        val pending = prompt
        if (pending != null && state.paired && !actionsDisabled) {
            val change = pending as? Confirmation.Change
            val displayName = change?.let { draft ->
                draft.carrierLabel?.let { CarrierCatalog.displayNameFor(draft.country, it) }
            }
            val stale = change != null && (!state.phonePermission || sim != change.sim ||
                port != change.port || (change.carrierLabel != null && displayName == null))
            val title = when {
                stale -> "SIM 或连接信息已变化"
                change == null -> "删除配对密钥？"
                change.restore -> "还原 SIM ${change.sim.slot} 的设置？"
                else -> "保存 SIM ${change.sim.slot} 的设置？"
            }
            val description = when {
                stale -> "请刷新卡片状态，重新核对后操作。"
                change == null -> "删除后需要重新配对。已保存的设置和还原记录会保留。要撤销系统端授权，请在无线调试的已配对设备中取消对应配对。"
                else -> {
                    val from = change.sim.country.ifBlank { "未知" }
                    val to = "${region(change.country)}（${change.country}）"
                    val countryLine = if (from == change.country) "$to，保持不变" else "$from → $to"
                    val nameLine = when {
                        change.restore -> "如有本应用的名称修改记录，将一并还原"
                        displayName != null -> displayName
                        else -> "保持当前名称"
                    }
                    "${change.sim.name}\n国家码　$countryLine\n运营商显示名称　$nameLine\n\n" +
                        "将连接本机端口 ${change.port}。实际入网运营商不变，部分系统界面可能仍显示原名称。"
                }
            }
            AlertDialog(
                onDismissRequest = { prompt = null },
                title = { Text(title) }, text = { Text(description) },
                dismissButton = { TextButton(onClick = { prompt = null }) { Text("取消") } },
                confirmButton = {
                    Button(onClick = {
                        if (prompt == null) return@Button
                        prompt = null
                        when {
                            stale -> actions.refresh()
                            change == null -> actions.forget()
                            change.restore -> actions.restore(change.sim, change.port)
                            else -> actions.apply(change.sim, change.country, change.port, change.carrierLabel)
                        }
                    }) {
                        Text(when {
                            stale -> "刷新"
                            change == null -> "确认删除"
                            change.restore -> "确认还原"
                            else -> "确认修改"
                        })
                    }
                }
            )
        }
    }
}

@Composable
private fun Header(actions: Actions) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        val colors = MaterialTheme.colorScheme
        Canvas(Modifier.size(42.dp).background(colors.primary, RoundedCornerShape(13.dp))) {
            val u = size.width / 42f
            val card = Path().apply {
                moveTo(11*u, 8*u)
                lineTo(24*u, 8*u)
                lineTo(31*u, 15*u)
                lineTo(31*u, 34*u)
                lineTo(11*u, 34*u)
                close()
            }
            drawPath(card, colors.onPrimary)
            drawRoundRect(colors.primary, Offset(15*u, 18*u), Size(12*u, 12*u), CornerRadius(3*u))
            drawLine(colors.onPrimary, Offset(19*u, 24*u), Offset(23*u, 24*u), 2*u, StrokeCap.Round)
        }
        Spacer(Modifier.width(12.dp))
        Text(stringResource(R.string.app_name), Modifier.weight(1f), color = colors.onSurface, fontSize = 23.sp,
            fontWeight = FontWeight.Bold, letterSpacing = (-0.7).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        TextButton(onClick = actions::about) { Text("关于") }
    }
}

@Composable
private fun Panel(content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

@Composable
private fun Title(label: String, modifier: Modifier = Modifier) {
    Text(label, modifier, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurface)
}

@Composable
private fun Hint(label: String) {
    Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun SimPanel(state: ScreenState, sim: SimInfo?, actions: Actions, select: (SimInfo) -> Unit) {
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Title("选择 SIM 卡", Modifier.weight(1f))
            TextButton(onClick = actions::refresh, enabled = !state.busy) { Text("刷新") }
        }
        if (sim == null) {
            Hint("还没有读到可用的 SIM 卡。请确认 SIM 已启用，再点刷新。")
        } else {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                state.sims.forEach { item ->
                    FilterChip(selected = item.id == sim.id, enabled = !state.busy,
                        onClick = { select(item) },
                        label = { Text("SIM ${item.slot}" + if (item.defaultData) " · 上网卡" else "") })
                }
            }
            Text(sim.name.ifBlank { "未知运营商" }, fontWeight = FontWeight.Medium,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Hint("系统读回的名称　" + sim.spn.ifBlank { "暂未读到" })
            sim.configuredName?.takeIf { it.isNotBlank() && it != sim.spn }?.let {
                Hint("配置的显示名称　$it")
            }
            Row(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.primaryContainer,
                    RoundedCornerShape(14.dp)).padding(14.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                RegionStat("SIM 国家码", sim.country, Modifier.weight(1f))
                RegionStat("当前网络地区", sim.network, Modifier.weight(1f))
            }
            if (!sim.ready) Hint("该卡尚未就绪。请在 SIM 启用后刷新状态。")
        }
    }
}

@Composable
private fun RegionStat(label: String, iso: String, modifier: Modifier) {
    val ink = MaterialTheme.colorScheme.onPrimaryContainer
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(label, color = ink, style = MaterialTheme.typography.labelMedium)
        Text(iso.ifBlank { "—" }, color = ink, fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.headlineSmall)
        Text(region(iso), color = ink, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun PairPanel(state: ScreenState, actions: Actions) {
    val active = state.pairingActive || state.pairingBusy
    var manual by rememberSaveable(active) { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Title(when {
                state.pairingBusy -> "正在配对"
                active -> "等待通知回复"
                manual -> "手动配对"
                else -> "首次配对"
            }, Modifier.weight(1f))
            if (!active) {
                TextButton(enabled = !state.busy, onClick = {
                    focus.clearFocus()
                    manual = !manual
                }) { Text(if (manual) "改用通知栏" else "手动输入") }
            }
        }
        if (state.pairingBusy) {
            Hint("请保持无线调试的配对弹窗打开，等待配对结果。")
        } else if (manual && !active) {
            ManualPairing(state.busy, actions)
        } else {
            Hint("1. 打开「无线调试」，点「使用配对码配对设备」。")
            Hint("2. 保持弹窗打开，下拉通知栏，点本应用通知中的「输入配对码」，发送 6 位数字。")
            Hint("若未识别到端口，先填弹窗中冒号后的端口，再填配对码，中间留一个空格。")
            when {
                active -> {
                    Hint("通知最多等待 2 分钟。可回到系统设置继续配对。")
                    Button(onClick = actions::openSettings, modifier = Modifier.fillMaxWidth()) {
                        Text("打开开发者选项")
                    }
                    TextButton(onClick = actions::stopNotificationPairing,
                        modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("取消配对") }
                }
                state.notificationBlocked -> {
                    Hint("通知已关闭。开启应用通知及配对通知后，回到这里开始配对。也可以选择手动输入。")
                    Button(onClick = actions::openNotificationSettings, enabled = !state.busy,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("开启通知权限") }
                }
                else -> {
                    Hint("允许通知后将打开开发者选项。通知最多等待 2 分钟。")
                    Button(onClick = {
                        focus.clearFocus()
                        actions.startNotificationPairing()
                    }, enabled = !state.busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text("在通知栏配对")
                    }
                }
            }
        }
        if (!active) Hint("配对会授予本应用调试权限。请连接可信 Wi-Fi，勿分享配对码。")
    }
}

@Composable
private fun ManualPairing(busy: Boolean, actions: Actions) {
    // Discard both inputs when the manual panel closes.
    var port by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    val validPort = portNumber(port)
    val focus = LocalFocusManager.current
    Hint("将设置与本应用分屏，在「无线调试」点「使用配对码配对设备」。保持弹窗打开，填写弹窗中冒号后的端口和 6 位配对码。")
    OutlinedButton(enabled = !busy, onClick = actions::openSettings,
        modifier = Modifier.fillMaxWidth()) { Text("打开开发者选项") }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        NumericInput("配对端口", port, !busy, Modifier.weight(1f), next = true) { port = it }
        NumericInput("配对码", code, !busy, Modifier.weight(1f), secret = true) { code = it }
    }
    if (port.isNotEmpty() && validPort == null) Hint("端口范围为 1024 至 65535。")
    Button(onClick = {
        if (validPort != null && code.length == 6) {
            val currentCode = code
            code = ""
            port = ""
            focus.clearFocus()
            actions.pair(validPort, currentCode)
        }
    }, enabled = !busy && validPort != null && code.length == 6,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Text("配对此手机")
    }
}

@Composable
private fun NumericInput(
    label: String, value: String, enabled: Boolean, modifier: Modifier,
    secret: Boolean = false, next: Boolean = false, update: (String) -> Unit
) {
    val focus = LocalFocusManager.current
    val limit = if (secret) 6 else 5
    OutlinedTextField(
        value = value, enabled = enabled, singleLine = true,
        onValueChange = { if (it.length <= limit && it.all { c -> c in '0'..'9' }) update(it) },
        shape = RoundedCornerShape(13.dp), label = { Text(label) }, modifier = modifier,
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (secret) KeyboardType.NumberPassword else KeyboardType.Number,
            imeAction = if (next) ImeAction.Next else ImeAction.Done
        ),
        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() })
    )
}

@Composable
private fun ConnectionPanel(
    port: String, manual: Boolean, detected: Int?, busy: Boolean,
    actions: Actions, update: (String?) -> Unit
) {
    var showGuide by rememberSaveable { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Title("本机连接", Modifier.weight(1f))
            TextButton(onClick = { showGuide = !showGuide }) { Text(if (showGuide) "收起说明" else "查看说明") }
        }
        Hint("已保存配对密钥。仅在你确认修改或还原时连接本机。")
        if (showGuide) {
            Hint("连接端口取自无线调试首页「IP 地址和端口」中冒号后的数字。重新开启无线调试后可能变化，不能沿用弹窗中的配对端口。")
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val label = when {
                manual -> "连接端口 · 手动"
                detected != null -> "连接端口 · 自动"
                else -> "连接端口"
            }
            NumericInput(label, port, !busy, Modifier.weight(1f)) { update(it) }
            OutlinedButton(enabled = !busy, onClick = actions::openSettings) { Text("开发者选项") }
        }
        if (portNumber(port) == null) Hint(
            if (port.isBlank()) "可手动填写无线调试首页的端口，与弹窗配对端口不同。"
            else "请核对连接端口，范围为 1024 至 65535。"
        )
        if (manual || detected != null) {
            TextButton(enabled = !busy, onClick = {
                focus.clearFocus()
                update(if (manual) null else "")
            }) {
                Text(when {
                    !manual -> "改为手动输入"
                    detected != null -> "使用自动识别的端口 $detected"
                    else -> "恢复自动识别"
                })
            }
        }
    }
}

@Composable
private fun CountryPanel(
    sim: SimInfo, paired: Boolean, port: Int?, busy: Boolean, confirm: (Confirmation.Change) -> Unit
) {
    var country by rememberSaveable(sim.id, sim.slot) { mutableStateOf("US") }
    val focus = LocalFocusManager.current
    val valid = country in isoCodes
    val ready = paired && !busy && sim.ready && port != null
    val labels = remember(country) { CarrierCatalog.namesFor(country) }
    var selected by rememberSaveable(sim.id, sim.slot, country, sim.configuredName) {
        mutableStateOf<String?>(null)
    }
    val carrier = selected?.takeIf { it in labels }
    val display = carrier?.let { CarrierCatalog.displayNameFor(country, it) }
    val changed = sim.country != country || (display != null && display != sim.configuredName)
    Panel {
        Title("目标国家或地区")
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            presets.forEach { iso ->
                FilterChip(selected = country == iso, onClick = {
                    focus.clearFocus()
                    country = iso
                }, label = { Text(if (iso == "HK") "香港" else region(iso)) }, enabled = !busy)
            }
        }
        OutlinedTextField(
            value = country, onValueChange = { input ->
                if (input.length <= 2 && input.all { it in 'a'..'z' || it in 'A'..'Z' })
                    country = input.uppercase(Locale.ROOT)
            },
            singleLine = true, enabled = !busy, shape = RoundedCornerShape(13.dp),
            label = { Text("两位地区代码") }, modifier = Modifier.fillMaxWidth(),
            isError = !valid && country.length == 2,
            trailingIcon = {
                if (valid) Text(region(country), Modifier.widthIn(max = 150.dp).padding(end = 14.dp),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.primary)
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii,
                capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() })
        )
        if (!valid) Hint("请输入有效的两位国家或地区代码，例如 US。")
        if (valid) {
            key(country) {
                CarrierPicker(labels, carrier, !busy) { selected = it }
            }
            when {
                labels.isEmpty() -> Hint("该地区暂无运营商预设，仍可单独修改国家码。")
                display != null -> Hint("将使用显示名称「$display」，不会切换实际网络。")
                else -> Hint("可只改国家码，保留当前运营商显示名称。")
            }
        }
        val restore = sim.restoreCountry
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(enabled = ready && restore != null, modifier = Modifier.weight(1f).heightIn(min = 50.dp),
                onClick = {
                    if (ready && restore != null) {
                        confirm(Confirmation.Change(sim, port, restore, true))
                    }
                }) {
                Text("还原设置")
            }
            Button(enabled = ready && valid && changed, modifier = Modifier.weight(1f).heightIn(min = 50.dp),
                onClick = {
                    if (ready && valid && changed) {
                        confirm(Confirmation.Change(sim, port, country, false, carrier))
                    }
                }) {
                Text("保存生效")
            }
        }
        when {
            !paired -> Hint("请先在页面上方完成配对。")
            port == null -> Hint("请在上方确认本机连接端口。")
            valid && !changed -> Hint("所选设置没有变化，无需重复保存。")
            restore == null -> Hint("暂时没有可靠的还原记录。")
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CarrierPicker(
    labels: List<String>, selected: String?, enabled: Boolean, select: (String?) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val canOpen = enabled && labels.isNotEmpty()
    val focus = LocalFocusManager.current
    val keep = "保持当前名称"
    ExposedDropdownMenuBox(
        expanded = canOpen && expanded,
        onExpandedChange = {
            focus.clearFocus()
            expanded = canOpen && it
        }
    ) {
        OutlinedTextField(
            value = selected ?: keep, onValueChange = {}, readOnly = true,
            enabled = canOpen, singleLine = true,
            modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryNotEditable, canOpen),
            label = { Text("选择运营商（可选）") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = canOpen && expanded) },
            shape = RoundedCornerShape(13.dp)
        )
        ExposedDropdownMenu(expanded = canOpen && expanded, onDismissRequest = { expanded = false }) {
            (listOf<String?>(null) + labels).forEach { label ->
                DropdownMenuItem(
                    text = { Text(label ?: keep) },
                    trailingIcon = {
                        if (label == selected) Text("✓", color = MaterialTheme.colorScheme.primary)
                    },
                    onClick = {
                        expanded = false
                        select(label)
                    }
                )
            }
        }
    }
}
