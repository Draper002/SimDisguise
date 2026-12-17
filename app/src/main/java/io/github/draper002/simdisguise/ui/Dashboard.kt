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

@Composable
internal fun PickSlot(state: ScreenState, sim: SimInfo, locked: Boolean, en: Boolean, select: (SimInfo) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        state.sims.forEach { card ->
            FilterChip(selected = card.id == sim.id, enabled = !locked, onClick = { select(card) },
                label = { Text("SIM ${card.slot}" + if (card.defaultData) en.t(" · 上网卡", " · Data") else "") })
        }
    }
}

@Composable
internal fun Dashboard(state: ScreenState, sim: SimInfo?, en: Boolean, locked: Boolean,
                       actions: Actions, select: (SimInfo) -> Unit, edit: () -> Unit, review: (Review) -> Unit) {
    if (sim == null) {
        Panel {
            Title(en.t("没有可用的 SIM 卡", "No active SIM"))
            Hint(en.t("还没有读到可用的 SIM 卡。请启用手机卡后刷新。", "Enable a SIM and refresh the page."))
            TextButton(onClick = edit, enabled = !locked) { Text(en.t("管理方案", "Manage profiles")) }
        }
        return
    }
    Column {
        PickSlot(state, sim, locked, en, select)
        Box(Modifier.fillMaxWidth().background(
            Brush.linearGradient(listOf(Color(0xFF093545), Color(0xFF095A60), Color(0xFF037B6D))),
            RoundedCornerShape(24.dp))) {
            Canvas(Modifier.matchParentSize()) {
                repeat(10) { i ->
                    val w = size.width
                    val h = size.height
                    val shift = i * 0.029f
                    val edge = Path().apply {
                        moveTo((0.29f + shift) * w, h - 1)
                        cubicTo((0.72f + shift)*w, 0.73f*h, (0.58f + shift)*w, 0.18f*h, w - 1, (0.08f + shift)*h)
                    }
                    drawPath(edge, Color(0x257BF8E0), style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
                }
            }
            Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(sim.name, Modifier.weight(1f), color = Color.White, fontSize = 19.sp,
                        fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("SIM ${sim.slot}", Modifier.background(Color(0x2CFFFFFF), RoundedCornerShape(9.dp))
                        .padding(horizontal = 10.dp, vertical = 4.dp), color = Color.White, fontSize = 13.sp)
                }
                Spacer(Modifier.height(7.dp))
                Row {
                    listOf(en.t("SIM 国家码","SIM country") to sim.country, en.t("当前网络地区","Network") to sim.network)
                        .forEach { (title,iso) ->
                            Column(Modifier.weight(1f)) {
                                Text(title, color = Color(0xFFC0F0E5), fontSize = 13.sp)
                                Text(iso.ifBlank { "—" }, color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.Bold)
                                Text(region(iso, en), color = Color.White, fontSize = 14.sp, maxLines = 2,
                                    overflow = TextOverflow.Ellipsis)
                            }
                        }
                }
                Spacer(Modifier.height(6.dp))
                HorizontalDivider(color = Color(0x44FFFFFF))
                Text(en.t("系统读回名称　","Reported name   ") + sim.spn.ifBlank { "—" },
                    color = Color.White, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
    val saved = sim.saved
    val pending = state.sims.filter { it.ready && it.saved != null && !it.status().matches }
    val restore = state.sims.filter { it.ready && it.restoreCountry != null }
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Title(en.t("配置状态","Profile status"), Modifier.weight(1f))
            TextButton(onClick = edit, enabled = !locked) { Text(en.t("编辑配置","Edit profile")) }
        }
        if (!sim.ready) Hint(en.t("该卡尚未就绪。请稍后刷新。","SIM is not ready. Refresh later."))
        if (saved == null) {
            Hint(en.t("这张卡还没有保存配置。选择地区和运营商后，可在这里查看生效状态。",
                "Choose a country and carrier in Profiles to compare them with this SIM."))
        } else {
            SavedSummary(sim, en)
            val check = sim.status()
            StatusLine(en.t("国家码","Country"),sim.country,check.country,en)
            StatusLine(en.t("名称配置","Name override"),sim.configuredName,check.carrier,en)
            if (check.carrier == Match.MATCH && sim.spn != saved.displayName) {
                Hint(en.t("名称配置已更新，系统读回的名称暂未同步。","The override matches, but the reported name still differs."))
            }
        }
        if (pending.isNotEmpty()) {
            val targets = pending.joinToString(" / ") { "SIM ${it.slot}" }
            Hint(en.t("待核对或应用　","Needs attention   ") + targets)
            Button(enabled = !locked && state.paired && pending.size <= 2, modifier = Modifier.fillMaxWidth(),
                onClick = {
                    review(applyReview(pending.associateWith { requireNotNull(it.saved) }, actions, en))
                }) { Text(en.t("一键应用","Apply saved profiles")) }
            if (!state.paired) Hint(en.t("请先在上方完成配对。","Complete pairing above first."))
        }
        if (restore.isNotEmpty() && state.paired) {
            OutlinedButton(enabled = !locked && restore.size <= 2, modifier = Modifier.fillMaxWidth(),
                onClick = { review(restoreReview(restore, actions, en)) }) { Text(en.t("还原全部","Restore all")) }
        }
    }
}

@Composable
internal fun SavedSummary(sim: SimInfo, en: Boolean) {
    val saved = sim.saved ?: return
    val check = sim.status()
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().background(if (check.matches) colors.primaryContainer else colors.surfaceVariant,
        RoundedCornerShape(14.dp)).padding(13.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(when {
            check.matches -> en.t("已保存 · 系统配置一致","Saved · Settings match")
            check.mismatch -> en.t("已保存，待应用","Saved · Pending")
            else -> en.t("已保存，待核对","Saved · Unverified")
        }, color = if (check.matches) colors.onPrimaryContainer else colors.onSurface,
            style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        Text("SIM ${sim.slot}  ·  ${saved.label(en)}", color = colors.onSurface)
    }
}

@Composable
private fun StatusLine(title: String, value: String?, status: Match, en: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Hint(title)
        Text(value.orEmpty().ifBlank { "—" }, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
        val colors = MaterialTheme.colorScheme
        Text(when (status) {
            Match.MATCH -> en.t("一致","Matches")
            Match.MISMATCH -> en.t("不一致","Different")
            Match.UNKNOWN -> en.t("待核对","Unverified")
            Match.UNUSED -> en.t("保持原样","Unchanged")
        }, color = when (status) {
            Match.MATCH -> colors.primary
            Match.MISMATCH -> colors.error
            else -> colors.onSurfaceVariant
        }, fontWeight = FontWeight.Bold, fontSize = 13.sp)
    }
}

internal fun applyReview(choices: Map<SimInfo, SavedChoice>, actions: Actions, en: Boolean,
                         local: Boolean = false, caption: String? = null): Review {
    val cards = choices.keys.toList()
    val summary = choices.entries.joinToString("\n\n") { (card, choice) ->
        val name = choice.displayName ?: en.t("保持当前名称","Keep current name")
        "SIM ${card.slot}  ·  ${card.name}\n${card.country} → ${choice.country}  ·  $name"
    }
    val detail = if (local) en.t("只保存到本机，不修改系统设置。", "Only save on this phone. No system changes.")
        else en.t("先保存选择，再应用到系统。实际入网运营商保持不变。","Save and apply the selection. Your network provider stays the same.")
    val sequence = if (cards.size > 1) en.t("\n按卡槽依次执行，失败时停止。已完成的卡会保留更改。",
        "\nApplied in slot order. A failure stops the remaining changes without rolling back completed ones.") else ""
    return Review(if (local) en.t("保存选择？","Save selection?") else en.t("确认应用配置？","Apply settings?"),
        "$summary\n\n$detail$sequence", caption ?: en.t("确认应用","Apply"), cards, !local) {
        if (cards.size == 1) actions.save(cards.first(), choices.getValue(cards.first()), !local)
        else actions.applyBatch(choices)
    }
}

internal fun restoreReview(cards: List<SimInfo>, actions: Actions, en: Boolean): Review {
    val summary = cards.joinToString("\n") { "SIM ${it.slot}  ·  ${it.name}  ·  ${it.country} → ${it.restoreCountry}" }
    val detail = en.t("仅还原以上卡的国家码与原名称配置。每张卡还原成功后才会清除该卡保存的选择，方案库会保留。若中途失败，已完成的还原不会撤销。",
        "Only these SIMs will be restored. Each successful restore clears its saved selection but keeps named profiles. Completed restores remain if a later one fails.")
    return Review(en.t("确认还原？","Restore settings?"), "$summary\n\n$detail",
        en.t("确认还原","Restore"), cards, true) {
        if (cards.size == 1) actions.restore(cards.first()) else actions.restoreBatch(cards)
    }
}
