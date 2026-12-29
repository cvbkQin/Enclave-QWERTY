package cn.enclavekb.enclave.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.enclavekb.enclave.Deploy
import cn.enclavekb.enclave.R
import cn.enclavekb.enclave.dicts.GrammarDownloader
import cn.enclavekb.enclave.rime.DeploymentStatus
import cn.enclavekb.enclave.rime.RimeDeployer
import cn.enclavekb.enclave.settings.FuzzyPinyin
import cn.enclavekb.enclave.settings.Prefs
import cn.enclavekb.enclave.logic.pinyin.FuzzyPinyin as LogicFuzzy

/**
 * 模糊拼音（iOS SettingsView 的 FuzzyPinyinView，对照清单第 9 条）：上面「快速选择」四个胶囊，声母、韵母两列小格子，
 * 一句例子，最下面「应用并重新部署词库」和状态。点格子只改这页上的选择，点按钮才存下来、重新部署（存下来后
 * EnclaveApplication 里看着模糊拼音的那段会排一次部署）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FuzzyScreen(onBack: () -> Unit) {
    val settings by Prefs.settings.collectAsState()
    val deploy by RimeDeployer.state.collectAsState()
    val statusKind = currentDeploymentStatus(deploy)
    val modelVerifying = GrammarDownloader.state.collectAsState().value.verifying
    val actions = statusKind.forActions(modelVerifying)
    val saved = settings.fuzzyPinyin
    var selection by remember { mutableStateOf(Prefs.settings.value.fuzzyPinyin) }
    val busy = statusKind == DeploymentStatus.BUSY
    val deployed = statusKind == DeploymentStatus.READY
    val unchanged = selection == saved
    Page(stringResource(R.string.fuzzy_title), onBack) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            FuzzyHeader(stringResource(R.string.fuzzy_presets))
            // 前三个一排，南方口音单独一排（照 iOS）。360dp 以上的手机三个排得下；更窄的屏（CI 模拟器 320dp）或英文、日文放不下才换行。
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(LogicFuzzy.Preset.OFF, LogicFuzzy.Preset.RETROFLEX, LogicFuzzy.Preset.NASAL).forEach { preset ->
                        PresetChip(preset, selection) { selection = it }
                    }
                }
                PresetChip(LogicFuzzy.Preset.SOUTHERN, selection) { selection = it }
            }
            FuzzyHeader(stringResource(R.string.fuzzy_initials))
            FuzzyGrid(listOf(FuzzyPinyin.ZH, FuzzyPinyin.CH, FuzzyPinyin.SH, FuzzyPinyin.NL, FuzzyPinyin.LR, FuzzyPinyin.FH), selection) { selection = it }
            FuzzyHeader(stringResource(R.string.fuzzy_finals))
            FuzzyGrid(listOf(FuzzyPinyin.ANG, FuzzyPinyin.ENG, FuzzyPinyin.ING, FuzzyPinyin.IANG, FuzzyPinyin.UANG), selection) { selection = it }
            Text(
                stringResource(R.string.fuzzy_footer), Modifier.padding(top = 4.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            PrimaryButton(
                stringResource(if (busy) R.string.deploy_running else R.string.fuzzy_apply),
                enabled = actions.canApplyFuzzy(changed = !unchanged),
            ) {
                val latest = Deploy.currentStatus()
                val changed = selection != Prefs.currentSettings().fuzzyPinyin
                if (latest.canApplyFuzzy(changed)) {
                    if (changed) Prefs.setSettingsFuzzy(selection) else Deploy.retryWhenIdle(latest)
                }
            }
            val failed = deploy as? RimeDeployer.State.Failed
            val (status, color) = when {
                busy -> statusKind.label() to MaterialTheme.colorScheme.onSurfaceVariant
                statusKind == DeploymentStatus.UNCONFIRMED || statusKind == DeploymentStatus.INTERRUPTED ->
                    statusKind.label() to DashColors.orangeText()
                failed != null -> deployFailureText(failed) to DashColors.redText()
                unchanged && !deployed -> statusKind.label() to MaterialTheme.colorScheme.onSurfaceVariant
                !busy && unchanged && deployed -> stringResource(R.string.fuzzy_applied) to DashColors.greenText()
                else -> stringResource(R.string.fuzzy_pending, durationText(Deploy.deployer.expectedSeconds)) to MaterialTheme.colorScheme.onSurfaceVariant
            }
            Text(status, Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodySmall, color = color, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun FuzzyHeader(text: String) {
    Text(text, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/**
 * 快速选择的一个胶囊（iOS presetChip）：高 32、左右各 12、字 15sp；这页上的选择正好等于这一组时选中。
 * 选中是紫底白字，深色、浅色都用 #5B4BE8（深色主题的 #8B80F9 配白字看不清，02 复查 r9）；没选时卡片底色、正文色。
 */
@Composable
private fun PresetChip(preset: LogicFuzzy.Preset, selection: Set<FuzzyPinyin>, onPick: (Set<FuzzyPinyin>) -> Unit) {
    val groups = preset.groups.mapNotNull { g -> FuzzyPinyin.entries.firstOrNull { it.raw == g.id } }.toSet()
    val on = selection == groups
    Box(
        Modifier
            .height(32.dp)
            .clip(RoundedCornerShape(50))
            .background(if (on) EnclaveColors.purple else MaterialTheme.colorScheme.surfaceContainer)
            .selectable(selected = on, role = Role.RadioButton) { onPick(groups) }
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            presetTitle(preset),
            fontSize = 15.sp,
            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
            color = if (on) Color.White else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
        )
    }
}

@Composable
private fun presetTitle(preset: LogicFuzzy.Preset) = stringResource(
    when (preset) {
        LogicFuzzy.Preset.OFF -> R.string.fuzzy_preset_off
        LogicFuzzy.Preset.RETROFLEX -> R.string.fuzzy_preset_retroflex
        LogicFuzzy.Preset.NASAL -> R.string.fuzzy_preset_nasal
        LogicFuzzy.Preset.SOUTHERN -> R.string.fuzzy_preset_southern
    },
)

/** 两列小格子：选中的紫框、紫字、浅紫底、带勾。 */
@Composable
private fun FuzzyGrid(items: List<FuzzyPinyin>, selection: Set<FuzzyPinyin>, onChange: (Set<FuzzyPinyin>) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { item ->
                    val on = item in selection
                    FuzzyCell(item.title, on, Modifier.weight(1f)) { onChange(if (on) selection - item else selection + item) }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun FuzzyCell(title: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val purple = MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier
            .height(44.dp)
            .clip(shape)
            .background(if (on) purple.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceContainer)
            .border(1.5.dp, if (on) purple else Color.Transparent, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title, Modifier.weight(1f), fontFamily = FontFamily.Monospace, maxLines = 1,
            color = if (on) purple else MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium,
        )
        CheckCircle(on)
    }
}

/** 勾选圈：选中紫色实心圆带白勾，没选灰圈（iOS checkmark.circle.fill / circle）。 */
@Composable
internal fun CheckCircle(on: Boolean) {
    if (on) {
        Box(Modifier.size(20.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_check), contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(14.dp))
        }
    } else {
        Box(Modifier.size(20.dp).border(1.5.dp, MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f), CircleShape))
    }
}
