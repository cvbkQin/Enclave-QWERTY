package cn.enclavekb.enclave.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.enclavekb.enclave.R
import cn.enclavekb.enclave.ime.InputLogic
import cn.enclavekb.enclave.logic.store.Lines
import cn.enclavekb.enclave.logic.touch.TouchCalibration
import cn.enclavekb.enclave.settings.DataStoreKeyValueStore
import cn.enclavekb.enclave.settings.InputLanguage
import cn.enclavekb.enclave.settings.KeyboardLayout
import cn.enclavekb.enclave.settings.PrefKeys
import cn.enclavekb.enclave.settings.Prefs

/**
 * 键盘 › 按键判定（iOS TouchCalibrationView、TouchCalibrationSection，PB7）：学了多少次、每个键学得多深的格子、开关、重置。
 * 数据是 :logic 的手指校准（键盘记、存在 DataStore 的 touch.calibration），键盘收起时才写进去，所以这里看到的是上次收起时的。
 */
@Composable
fun TouchCalibrationScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val calibration = remember { InputLogic.get(context).calibration }
    val prefs by Prefs.data.collectAsState()
    val settings by Prefs.settings.collectAsState()
    val counts = remember(prefs) { calibration.counts }
    val summary = remember(prefs) { calibration.summary }
    val enabled = prefs[PrefKeys.touchCalibration.key] ?: PrefKeys.touchCalibration.default
    // 只用英文时只有全键盘（iOS 同）。
    val nineKey = settings.inputLanguage != InputLanguage.ENGLISH_ONLY && settings.keyboardLayout == KeyboardLayout.NINE_KEY
    var confirmReset by remember { mutableStateOf(false) }
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    Page(stringResource(R.string.touch_title), onBack) {
        Column(
            Modifier
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(16.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // 卡片头：蓝色图标 + 标题，右边灰字附注（iOS DashCardHeader）。
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_keyboard), contentDescription = null, tint = TouchColors.input, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.touch_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = TouchColors.input)
                Spacer(Modifier.weight(1f).padding(start = 8.dp))
                Text(stringResource(R.string.touch_note), style = MaterialTheme.typography.bodySmall, color = secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            // 大数字：学了多少次按键，后面「次按键 · N 个键已校准」（iOS DashBigNumber）。
            Row(verticalAlignment = Alignment.Bottom) {
                Text(countText(summary.first), fontSize = 40.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.alignByBaseline())
                Spacer(Modifier.width(6.dp))
                Text(
                    stringResource(R.string.touch_taps, summary.second.toString()),
                    Modifier.alignByBaseline(),
                    style = MaterialTheme.typography.bodyMedium, color = secondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            CalibrationGrid(counts, nineKey)
            Text(stringResource(R.string.touch_footer), style = MaterialTheme.typography.bodySmall, color = secondary)
            HorizontalDivider(Modifier.padding(vertical = 2.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            Row(
                Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable { Prefs.setBool(PrefKeys.touchCalibration, !enabled) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.touch_toggle), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                Switch(checked = enabled, onCheckedChange = { Prefs.setBool(PrefKeys.touchCalibration, it) })
            }
            val canReset = summary.first > 0
            Text(
                stringResource(R.string.touch_reset),
                Modifier
                    .fillMaxWidth()
                    .then(if (canReset) Modifier.clickable { confirmReset = true } else Modifier)
                    .padding(vertical = 8.dp),
                style = MaterialTheme.typography.bodyLarge,
                color = if (canReset) MaterialTheme.colorScheme.error else secondary,
            )
        }
    }
    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text(stringResource(R.string.touch_reset_title)) },
            confirmButton = {
                TextButton(onClick = { calibration.reset(); confirmReset = false }) {
                    Text(stringResource(R.string.touch_reset_confirm), color = Color(0xFFFF3B30))
                }
            },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

/**
 * 键盘页「按键和外观」里的那一行（iOS SettingsView「按键判定 ›」）：右边「按手指习惯 · N 个键」，关着时「未开启」。
 * 放进键盘页的是 07-6；点了打开 [TouchCalibrationScreen]（Route.TouchCalibration）。
 */
@Composable
fun TouchCalibrationRow(onClick: () -> Unit) {
    val context = LocalContext.current
    val prefs by Prefs.data.collectAsState()
    val keys = remember(prefs) { InputLogic.get(context).calibration.summary.second }
    val enabled = prefs[PrefKeys.touchCalibration.key] ?: PrefKeys.touchCalibration.default
    SettingRow(
        stringResource(R.string.touch_title),
        value = if (enabled) stringResource(R.string.touch_row_on, keys.toString()) else stringResource(R.string.state_off),
        onClick = onClick,
    )
}

/** 现在用的布局，一个键一格，按键盘上的行排；没学过是灰的，学满一个窗口最深（iOS TouchCalibrationSection.grid）。 */
@Composable
private fun CalibrationGrid(counts: Map<String, Double>, nineKey: Boolean) {
    val rows = if (nineKey) listOf((2..9).map { "9:$it" }) else listOf("qwertyuiop", "asdfghjkl", "zxcvbnm").map { r -> r.map { "q:$it" } }
    val columns = if (nineKey) 8 else 10
    val empty = if (isSystemInDarkTheme()) Color(0xFF2C2C2E) else Color(0xFFE5E5EA)
    Column(Modifier.fillMaxWidth().clearAndSetSemantics { }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (row in rows) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (index in 0 until columns) {
                    val key = row.getOrNull(index)
                    val level = key?.let { counts[it] }?.let { (it / TouchCalibration.FULL_COUNT).coerceAtMost(1.0).toFloat() } ?: 0f
                    val fill = when {
                        key == null -> Color.Transparent
                        level == 0f -> empty
                        else -> TouchColors.input.copy(alpha = 0.2f + 0.8f * level)
                    }
                    Box(Modifier.weight(1f).height(22.dp).background(fill, RoundedCornerShape(4.dp)))
                }
            }
        }
    }
}

/** iOS DashColor.input。 */
private object TouchColors {
    val input = Color(0xFF007AFF)
}

/** 只有 debug 包：截图脚本放一份假的手指习惯（enclave.demoTouch），看格子深浅。 */
fun seedDemoTouchCalibration() {
    val letters = "qwertyuiopasdfghjklzxcvbnm"
    val stats = letters.mapIndexed { i, c ->
        val count = listOf(150, 120, 90, 60, 30, 12, 0)[i % 7].toDouble()
        "q:$c" to count
    }.filter { it.second > 0 } + (2..9).map { "9:$it" to (it * 15).toDouble() }
    DataStoreKeyValueStore.putString(TouchCalibration.STORE_KEY, Lines.encodeMap(stats.associate { (k, n) -> k to "$n 0.05 -0.02" }))
}
