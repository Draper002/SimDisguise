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
import io.github.draper002.simdisguise.R
import java.util.Locale
import androidx.activity.compose.BackHandler
import io.github.draper002.simdisguise.online.DetectionPanel

private val day = lightColorScheme(
    primary = Color(0xFF00695F), onPrimary = Color.White,
    primaryContainer = Color(0xFFC1F4E5), onPrimaryContainer = Color(0xFF00463D),
    secondaryContainer = Color(0xFFD4F3EB), onSecondaryContainer = Color(0xFF004E43),
    background = Color(0xFFF2F6F6), onBackground = Color(0xFF142F33),
    surface = Color.White, surfaceContainer = Color(0xFFF4F8F8), surfaceVariant = Color(0xFFEAF1F1),
    onSurface = Color(0xFF142F33), onSurfaceVariant = Color(0xFF466164),
    outline = Color(0xFF708889), outlineVariant = Color(0xFFDAE5E5)
)
private val night = darkColorScheme(
    primary = Color(0xFF80E4C9), onPrimary = Color(0xFF00372F),
    primaryContainer = Color(0xFF16483F), onPrimaryContainer = Color(0xFFB2F8E3),
    secondaryContainer = Color(0xFF204C46), onSecondaryContainer = Color(0xFFB2F8E3),
    background = Color(0xFF0B151B), onBackground = Color(0xFFEAF4F5),
    surface = Color(0xFF15242C), surfaceContainer = Color(0xFF1C3037), surfaceVariant = Color(0xFF21353D),
    onSurface = Color(0xFFE6F1F3), onSurfaceVariant = Color(0xFFB2C5CA),
    outline = Color(0xFF82999E), outlineVariant = Color(0xFF2D4049)
)

internal fun Boolean.t(zh: String, en: String) = if (this) en else zh
internal fun region(iso: String, en: Boolean) = if (iso in Locale.getISOCountries()) {
    Locale.Builder().setRegion(iso).build().getDisplayCountry(if (en) Locale.ENGLISH else Locale.SIMPLIFIED_CHINESE)
} else "—"

internal fun SavedChoice.label(en: Boolean): String {
    val name = if (en) displayName else carrierLabel
    return country + "  ·  " + (name ?: en.t("保持当前名称", "Keep name"))
}

internal data class Review(
    val title: String, val body: String, val button: String,
    val cards: List<SimInfo> = emptyList(), val paired: Boolean = false,
    val accept: () -> Unit
)

@Composable
fun SimDisguiseScreen(state: ScreenState, actions: Actions, en: Boolean, quick: Int, language: (Boolean) -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) night else day) {
        val focus = LocalFocusManager.current
        var tab by rememberSaveable { mutableIntStateOf(0) }
        var selected by rememberSaveable { mutableStateOf<Int?>(null) }
        val sim = state.sims.firstOrNull { it.id == selected } ?: state.sims.firstOrNull { it.defaultData && it.ready }
            ?: state.sims.firstOrNull { it.ready } ?: state.sims.firstOrNull()
        val pairing = state.pairingActive || state.pairingBusy
        val locked = state.busy || pairing
        var review by remember { mutableStateOf<Review?>(null) }
        val snack = remember { SnackbarHostState() }
        val pages = listOf(en.t("首页", "Home"), en.t("配置", "Profiles"), en.t("检测", "Check"), en.t("设置", "Settings"))
        val scrolls = listOf(rememberScrollState(), rememberScrollState(), rememberScrollState(), rememberScrollState())
        fun go(target: Int) {
            focus.clearFocus()
            review = null
            tab = target
        }
        LaunchedEffect(quick, pairing) {
            if (pairing || quick > 0) {
                go(0)
                scrolls[0].scrollTo(0)
            }
        }
        BackHandler(enabled = tab != 0 && review == null && !locked) { go(0) }
        LaunchedEffect(state.busy, state.message, state.error) {
            if (!state.inAppPairing && !state.busy && state.message.isNotBlank()) {
                snack.showSnackbar(state.message, withDismissAction = true,
                    duration = if (state.error) SnackbarDuration.Long else SnackbarDuration.Short)
            }
        }
        Scaffold(
            modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing),
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            snackbarHost = { SnackbarHost(snack) },
            bottomBar = {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface, tonalElevation = 0.dp,
                    windowInsets = WindowInsets(0, 0, 0, 0)) {
                    pages.forEachIndexed { i, page ->
                        NavigationBarItem(selected = tab == i, enabled = !locked,
                            onClick = { go(i) }, icon = { NavIcon(i) },
                            label = { Text(page, maxLines = 1, overflow = TextOverflow.Ellipsis) })
                    }
                }
            }
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding), horizontalAlignment = Alignment.CenterHorizontally) {
                if (state.busy || state.pairingBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                key(tab) {
                    Column(Modifier.widthIn(max = 600.dp).fillMaxWidth().verticalScroll(scrolls[tab])
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            if (tab == 0) {
                                Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_sim), null,
                                    Modifier.size(36.dp), tint = Color.Unspecified)
                                Spacer(Modifier.width(9.dp))
                            }
                            Text(if (tab == 0) "SimDisguise" else pages[tab], Modifier.weight(1f),
                                fontSize = 24.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.6).sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (tab == 0 || tab == 2) {
                                TextButton(enabled = !locked, onClick = actions::refresh) {
                                    Text(en.t("刷新", "Refresh"))
                                }
                            } else if (tab == 3) {
                                TextButton(onClick = actions::about) { Text(en.t("关于", "About")) }
                            }
                        }
                        if (!state.inAppPairing && (state.error || state.busy) && state.message.isNotBlank()) {
                            Text(state.message, style = MaterialTheme.typography.bodyMedium,
                                color = if (state.error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                        }
                        when (tab) {
                            0 -> {
                                if (!state.phonePermission && !pairing) PermissionCard(actions, en, locked)
                                if (!state.paired && (state.phonePermission || pairing)) PairPanel(state, actions, en)
                                if (state.phonePermission) {
                                    if (state.paired) ConnectionPanel(state.connection, locked, actions, en)
                                    Dashboard(state, sim, en, locked, actions, { selected = it.id },
                                        { go(1) }, { review = it })
                                }
                                Hint(en.t("修改和还原需要本机无线调试，用完建议关闭。\n重启手机或系统重新加载 SIM 卡后，临时设置可能失效。重开 APP 或点「刷新」不会还原设置。",
                                    "Turn off wireless debugging after use. Restarting your phone or reloading the SIM may reset temporary settings. Reopening the app or tapping Refresh does not restore them."))
                                ProjectLink(actions, en, locked)
                            }
                            1 -> {
                                if (!state.phonePermission) PermissionCard(actions, en, locked)
                                key(sim?.id, sim?.slot, sim?.operatorNumeric) {
                                    ProfilesPage(state, sim, en, locked, actions, { selected = it.id }, { review = it })
                                }
                            }
                            2 -> {
                                if (!state.phonePermission) PermissionCard(actions, en, locked)
                                DetectionPanel(state, en)
                            }
                            else -> SettingsPage(state, actions, en, locked, language) { review = it }
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                }
            }
        }

        // Consent is one shot, main-thread only and is never saved across recreation.
        review?.takeUnless { locked }?.let { pending ->
            val stale = (pending.paired && !state.paired) || pending.cards.any { old ->
                !state.phonePermission || !old.sameTarget(state.sims.firstOrNull { it.id == old.id })
            }
            AlertDialog(onDismissRequest = { review = null },
                title = { Text(if (stale) en.t("SIM 信息已变化", "SIM changed") else pending.title) },
                text = { Text(if (stale) en.t("请刷新后再次核对。", "Refresh and review again.") else pending.body,
                    Modifier.verticalScroll(rememberScrollState())) },
                dismissButton = { TextButton(onClick = { review = null }) { Text(en.t("取消", "Cancel")) } },
                confirmButton = {
                    Button(onClick = {
                        if (review !== pending) return@Button
                        review = null
                        if (stale) actions.refresh() else pending.accept()
                    }) { Text(if (stale) en.t("刷新", "Refresh") else pending.button) }
                })
        }
    }
}

@Composable
private fun NavIcon(index: Int) {
    val ink = LocalContentColor.current
    Canvas(Modifier.size(24.dp)) {
        val u = size.width / 24
        fun line(x: Int, y: Int, xx: Int, yy: Int) =
            drawLine(ink, Offset(x*u,y*u), Offset(xx*u,yy*u), 1.9f*u, StrokeCap.Round)
        val stroke = androidx.compose.ui.graphics.drawscope.Stroke(1.9f*u)
        when (index) {
            0 -> {
                line(2,11,12,3); line(12,3,22,11); line(5,9,5,21); line(19,9,19,21)
                line(5,21,19,21); line(12,16,12,21)
            }
            1 -> {
                for ((y,x) in listOf(6 to 8, 12 to 16, 18 to 10)) {
                    line(3,y,x-3,y); line(x+3,y,21,y)
                    drawCircle(ink, 2.4f*u, Offset(x*u,y*u),style = stroke)
                }
            }
            2 -> {
                drawCircle(ink, 9.6f*u, center, style = stroke)
                line(5,13,9,13); line(9,13,11,8); line(11,8,14,16); line(14,16,16,12); line(16,12,19,12)
            }
            else -> {
                drawCircle(ink, 7.6f*u, center, style = stroke)
                drawCircle(ink, 2.7f*u, center, style = stroke)
                repeat(8) { i ->
                    val a = Math.PI * i / 4
                    val offset = Offset(kotlin.math.cos(a).toFloat(), kotlin.math.sin(a).toFloat())
                    drawLine(ink, center + offset * (7.7f*u), center + offset * (10*u), 2.2f*u, StrokeCap.Round)
                }
            }
        }
    }
}

@Composable
internal fun Panel(content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth(),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.padding(17.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

@Composable
internal fun Title(label: String, modifier: Modifier = Modifier) {
    Text(label, modifier, style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
}

@Composable
internal fun Hint(label: String) {
    Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun PermissionCard(actions: Actions, en: Boolean, locked: Boolean) {
    Panel {
        Title(en.t("管理 SIM 国家码和运营商显示名称", "Manage SIM countries and names"))
        Hint(en.t("允许电话权限后，可查看每张卡的国家码、运营商和网络地区。你可以在「配置」里保存方案，随时应用或还原。",
            "Allow phone access to check each SIM and its network region. Save reusable profiles, apply them or restore the originals."))
        Button(enabled = !locked, onClick = actions::requestPhone, modifier = Modifier.fillMaxWidth()) {
            Text(en.t("允许电话权限", "Allow phone access"))
        }
    }
}

@Composable
internal fun ProjectLink(actions: Actions, en: Boolean, locked: Boolean) {
    TextButton(onClick = actions::openProject, enabled = !locked, modifier = Modifier.fillMaxWidth()) {
        Text(en.t("在 GitHub 查看该项目", "View project on GitHub"))
        Spacer(Modifier.width(6.dp))
        Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_open_project), null, modifier = Modifier.size(16.dp))
    }
}
