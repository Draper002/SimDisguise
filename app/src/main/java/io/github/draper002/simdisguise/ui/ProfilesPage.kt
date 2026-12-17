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

private val codes = Locale.getISOCountries().toSet()
private val quickRegions = listOf("US","JP","HK","SG","GB","CN")

private fun SaveAction.label(en: Boolean) = if (!en) caption else when (this) {
    SaveAction.CURRENT -> "Applied"
    SaveAction.WAIT_FOR_PAIRING -> "Saved"
    SaveAction.APPLY -> "Apply"
    SaveAction.SAVE_AND_APPLY -> "Save & apply"
    else -> "Save"
}

@Composable
internal fun ProfilesPage(state: ScreenState, sim: SimInfo?, en: Boolean, locked: Boolean, actions: Actions,
                          select: (SimInfo) -> Unit, review: (Review) -> Unit) {
    val focus = LocalFocusManager.current
    val saved = sim?.saved
    val identity = listOf(sim?.id, sim?.slot, sim?.operatorNumeric, saved)
    var country by rememberSaveable(identity) { mutableStateOf(saved?.country ?: "US") }
    var carrier by rememberSaveable(identity) { mutableStateOf(saved?.carrierLabel) }
    var naming by remember { mutableStateOf<SavedChoice?>(null) }
    var profileName by remember { mutableStateOf("") }
    val labels = remember(country) { CarrierCatalog.namesFor(country) }
    val choice = SavedChoice(country, carrier?.takeIf { it in labels })
    val both = state.sims.size == 2 && state.sims.all { it.ready }
    val scroll = rememberScrollState()
    var enterProfile by remember { mutableStateOf<Profile?>(null) }
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Title(en.t("地区与运营商","Country & carrier"), Modifier.weight(1f))
            TextButton(enabled = !locked && choice.valid && state.profiles.size < 30, onClick = {
                focus.clearFocus()
                profileName = ""
                naming = choice
            }) { Text(en.t("新建方案", "New profile")) }
        }
        if (sim != null) PickSlot(state, sim, locked, en, select)
        Row(Modifier.horizontalScroll(scroll), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            quickRegions.forEach { code ->
                FilterChip(selected = country == code, enabled = !locked, onClick = {
                    focus.clearFocus()
                    if (country != code) { country = code; carrier = null }
                }, label = { Text(if (code == "HK") en.t("香港", "Hong Kong") else region(code, en)) })
            }
        }
        OutlinedTextField(value = country, onValueChange = { text ->
            if (text.length <= 2 && text.all { it in 'a'..'z' || it in 'A'..'Z' }) {
                val value = text.uppercase(Locale.ROOT)
                if (value != country) { country = value; carrier = null }
            }
        }, singleLine = true, enabled = !locked, shape = RoundedCornerShape(13.dp),
            label = { Text(en.t("两位地区代码", "Country code")) }, modifier = Modifier.fillMaxWidth(),
            isError = country !in codes && country.length == 2,
            trailingIcon = {
                if (country in codes) Text(region(country, en), Modifier.widthIn(max = 148.dp).padding(end = 14.dp),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.primary)
            }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii,
                capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }))
        if (country in codes) {
            key(country, sim?.id) { CarrierPicker(labels, choice, en, !locked) { carrier = it } }
            Hint(when {
                labels.isEmpty() -> en.t("该地区暂无运营商预设，可单独修改国家码。","No carrier presets here. You can still change the country code.")
                choice.displayName != null -> en.t("显示名称将设为「${choice.displayName}」，实际网络不变。","Display name will be ${choice.displayName}. Your network stays the same.")
                else -> en.t("可只改国家码，保留当前运营商显示名称。","Change only the country code to keep your current name.")
            })
        } else Hint(en.t("请输入有效的两位地区代码，例如 US。","Enter a two-letter country code, e.g. US."))
        if (sim != null) {
            val act = choice.action(sim, state.paired)
            SavedSummary(sim, en)
            Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                OutlinedButton(modifier = Modifier.weight(1f).heightIn(min = 48.dp), enabled = !locked &&
                    state.paired && sim.ready && sim.restoreCountry != null,
                    onClick = { review(restoreReview(listOf(sim), actions, en)) }) {
                    Text(en.t("还原设置","Restore"))
                }
                Button(modifier = Modifier.weight(1f).heightIn(min = 48.dp), enabled = !locked && act.enabled,
                    onClick = {
                        focus.clearFocus()
                        review(applyReview(mapOf(sim to choice), actions, en, !act.applyNow, act.label(en)))
                    }) { Text(act.label(en)) }
            }
            if (state.paired && sim.ready && choice.valid && choice != sim.saved && !choice.matches(sim)) {
                TextButton(modifier = Modifier.fillMaxWidth(), enabled = !locked, onClick = {
                    review(applyReview(mapOf(sim to choice), actions, en, local = true,
                        caption = en.t("保存选择","Save")))
                }) { Text(en.t("仅保存到本机","Save locally only")) }
            }
            if (both && state.paired) {
                OutlinedButton(onClick = { review(applyReview(state.sims.associateWith { choice }, actions, en)) },
                    modifier = Modifier.fillMaxWidth(), enabled = !locked && choice.valid) {
                    Text(en.t("同时应用到两张卡","Apply to both SIMs"))
                }
            }
            if (!sim.ready) Hint(en.t("SIM 卡尚未就绪，请刷新后重试。","SIM not ready. Refresh and retry."))
            else if (!state.paired) Hint(en.t("可先保存选择，回到首页完成配对后应用。","Save now. Pair on Home before applying."))
        } else Hint(en.t("还没有读到可用的 SIM 卡，仍可创建方案。","No active SIM. You can still create a profile."))
    }
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Title(en.t("我的方案","My profiles"), Modifier.weight(1f))
            Hint("${state.profiles.size} / 30")
        }
        if (state.profiles.isEmpty()) Hint(en.t("在上方选好地区和运营商，点「新建方案」保存。不同卡可以共用同一套方案。",
            "Choose a country and carrier above, then tap New profile. Profiles can be shared across SIMs."))
        state.profiles.forEach { profile ->
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(profile.name, fontWeight = FontWeight.SemiBold)
                Hint(profile.choice.label(en))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(enabled = !locked, onClick = { enterProfile = profile }) {
                        Text(en.t("使用方案","Use profile"))
                    }
                    TextButton(enabled = !locked, onClick = {
                        review(Review(en.t("删除方案？","Delete profile?"),
                            "${profile.name}\n" + en.t("不会改变已保存的每卡选择或系统设置。","Saved SIM choices and system settings are kept."),
                            en.t("删除","Delete")) { actions.deleteProfile(profile.id) })
                    }) { Text(en.t("删除","Delete")) }
                }
            }
        }
    }
    naming?.let { draft ->
        val name = profileName.trim()
        val duplicate = state.profiles.any { it.name.equals(name, ignoreCase = true) }
        AlertDialog(onDismissRequest = { naming = null }, title = { Text(en.t("新建方案","New profile")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(draft.label(en))
                    OutlinedTextField(value = profileName, onValueChange = { if (it.length <= 32) profileName = it },
                        label = { Text(en.t("方案名称","Profile name")) }, singleLine = true, isError = duplicate)
                    if (duplicate) Hint(en.t("已有同名方案。","This name is in use."))
                }
            }, dismissButton = { TextButton(onClick = { naming = null }) { Text(en.t("取消","Cancel")) } },
            confirmButton = {
                Button(enabled = !locked && !duplicate && name.isNotEmpty(), onClick = {
                    naming = null
                    actions.addProfile(name, draft)
                }) { Text(en.t("保存方案","Save profile")) }
            })
    }
    enterProfile?.let { profile ->
        AlertDialog(onDismissRequest = { enterProfile = null }, title = { Text(profile.name) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(profile.choice.label(en))
                    state.sims.forEach { card ->
                        val local = !state.paired
                        OutlinedButton(enabled = !locked && card.ready, modifier = Modifier.fillMaxWidth(), onClick = {
                            enterProfile = null
                            review(applyReview(mapOf(card to profile.choice), actions, en, local,
                                if (local) en.t("保存选择","Save") else en.t("确认应用","Apply")))
                        }) {
                            Text((if (local) en.t("保存到","Save for") else en.t("应用到","Apply to")) + " SIM ${card.slot}")
                        }
                    }
                    if (both && state.paired) {
                        Button(enabled = !locked, modifier = Modifier.fillMaxWidth(), onClick = {
                            enterProfile = null
                            review(applyReview(state.sims.associateWith { profile.choice }, actions, en))
                        }) { Text(en.t("同时应用到两张卡","Apply to both SIMs")) }
                    }
                }
            }, dismissButton = { TextButton(onClick = { enterProfile = null }) { Text(en.t("取消","Cancel")) } },
            confirmButton = { TextButton(onClick = {
                enterProfile = null
                country = profile.choice.country
                carrier = profile.choice.carrierLabel
            }) { Text(en.t("填入编辑区","Load into editor")) } })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CarrierPicker(labels: List<String>, choice: SavedChoice, en: Boolean, enabled: Boolean, select: (String?) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val canOpen = enabled && labels.isNotEmpty()
    val focus = LocalFocusManager.current
    fun name(label: String?) = if (label == null) en.t("保持当前名称","Keep current name")
        else if (en) CarrierCatalog.displayNameFor(choice.country, label) ?: label else label
    ExposedDropdownMenuBox(expanded = canOpen && expanded, onExpandedChange = {
        focus.clearFocus()
        expanded = canOpen && it
    }) {
        OutlinedTextField(value = name(choice.carrierLabel), onValueChange = {}, readOnly = true,
            enabled = canOpen, singleLine = true, modifier = Modifier.fillMaxWidth()
                .menuAnchor(MenuAnchorType.PrimaryNotEditable, canOpen),
            label = { Text(en.t("选择运营商（可选）","Carrier (optional)")) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = canOpen && expanded) },
            shape = RoundedCornerShape(13.dp))
        ExposedDropdownMenu(expanded = canOpen && expanded, onDismissRequest = { expanded = false }) {
            (listOf<String?>(null) + labels).forEach { label ->
                DropdownMenuItem(text = { Text(name(label)) }, trailingIcon = {
                    if (label == choice.carrierLabel) Text("✓", color = MaterialTheme.colorScheme.primary)
                }, onClick = { expanded = false; select(label) })
            }
        }
    }
}
