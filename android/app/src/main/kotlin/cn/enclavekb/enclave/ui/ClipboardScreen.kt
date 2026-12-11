package cn.enclavekb.enclave.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import cn.enclavekb.enclave.R
import cn.enclavekb.enclave.clipboard.ClipboardHistory
import cn.enclavekb.enclave.clipboard.ClipboardRecords
import cn.enclavekb.enclave.settings.PrefKeys
import cn.enclavekb.enclave.settings.Prefs

/** 打开 App 时直接滚到剪贴板组（截图脚本的 Clipboard），或者再弹出自动保存的同意卡（ClipboardConsent）。 */
enum class ClipboardStart { SCROLL, CONSENT }

/** [AppRoot] 收到 Route.Clipboard 时设上，剪贴板组第一次画出来时取走。 */
internal var clipboardGroupStart: ClipboardStart? = null

/**
 * 「键盘」页里的「剪贴板」组（iOS App/ClipboardSettings.swift 的 ClipboardSettingsSection，B1、CB4、T97 CA3；02 对照 0.98 第 5 条，照 iOS 放在键盘页最下面）：
 * 开关「剪贴板记录」、「自动保存复制的内容」（每次从关拨到开都先弹同意卡）、「最多保存条数」10 / 20 / 50 / 100（改小会删记录，先确认）、
 * 红字「清除剪贴板记录」（右边条数，要确认）。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ClipboardSettingsGroup() {
    val prefs by Prefs.data.collectAsState()
    val count by ClipboardRecords.count.collectAsState()
    val enabled = prefs[PrefKeys.clipboardEnabled.key] ?: PrefKeys.clipboardEnabled.default
    val autoSave = enabled && (prefs[PrefKeys.clipboardAutoSave.key] ?: PrefKeys.clipboardAutoSave.default)
    val limit = ClipboardHistory.limit(prefs[PrefKeys.clipboardMaxCount])
    val start = remember { clipboardGroupStart.also { clipboardGroupStart = null } }
    var consent by remember { mutableStateOf(start == ClipboardStart.CONSENT) }
    var pendingLimit by remember { mutableStateOf<Int?>(null) }
    var confirmsClear by remember { mutableStateOf(false) }
    remember { ClipboardRecords.refreshCount() }
    val requester = remember { BringIntoViewRequester() }
    if (start != null) {
        LaunchedEffect(Unit) {
            // 等键盘页排好版再滚（第一帧还没有位置）。
            kotlinx.coroutines.delay(300)
            requester.bringIntoView()
        }
    }
    Box(Modifier.bringIntoViewRequester(requester)) {
        Group(
            header = stringResource(R.string.clip_title),
            footer = stringResource(
                when {
                    !enabled -> R.string.clip_footer_off
                    autoSave -> R.string.clip_footer_auto
                    else -> R.string.clip_footer_on
                },
                limit.toString(),
            ),
        ) {
            SwitchRow(stringResource(R.string.clip_history), enabled, stringResource(R.string.clip_history_sub)) {
                ClipboardRecords.setEnabled(it)
            }
            RowDivider()
            SettingRow(
                title = stringResource(R.string.clip_auto_save),
                subtitle = stringResource(if (enabled) R.string.clip_auto_save_sub else R.string.clip_auto_save_needs_history),
                chevron = false,
                titleColor = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.4f),
                onClick = if (enabled) ({ toggleAutoSave(autoSave, !autoSave) { consent = true } }) else null,
            ) {
                androidx.compose.material3.Switch(
                    checked = autoSave,
                    enabled = enabled,
                    onCheckedChange = { toggleAutoSave(autoSave, it) { consent = true } },
                )
            }
            RowDivider()
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val alpha = if (enabled) 1f else 0.4f
                Text(stringResource(R.string.clip_limit), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha))
                Segmented(ClipboardHistory.limitOptions, limit, { it.toString() }) { value ->
                    if (!enabled || value == limit) return@Segmented
                    if (ClipboardHistory.removedCount(ClipboardRecords.load().size, value) > 0) pendingLimit = value
                    else ClipboardRecords.setMaxItems(value)
                }
                Text(
                    stringResource(if (enabled) R.string.clip_limit_sub else R.string.clip_limit_off),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha),
                )
            }
            RowDivider()
            SettingRow(
                title = stringResource(R.string.clip_clear),
                titleColor = if (count == 0) MaterialTheme.colorScheme.onSurfaceVariant else Color(0xFFFF3B30),
                value = stringResource(R.string.clip_count, count.toString()),
                chevron = false,
                onClick = if (count > 0) ({ confirmsClear = true }) else null,
            )
        }
    }
    pendingLimit?.let { n ->
        val current = ClipboardRecords.load().size
        AlertDialog(
            onDismissRequest = { pendingLimit = null },
            title = { Text(stringResource(R.string.clip_shrink_title, n.toString())) },
            text = { Text(stringResource(R.string.clip_shrink_message, current.toString(), ClipboardHistory.removedCount(current, n).toString())) },
            confirmButton = {
                TextButton(onClick = { ClipboardRecords.setMaxItems(n); pendingLimit = null }) {
                    Text(stringResource(R.string.clip_shrink_button, n.toString()), color = Color(0xFFFF3B30))
                }
            },
            dismissButton = { TextButton(onClick = { pendingLimit = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    if (confirmsClear) {
        AlertDialog(
            onDismissRequest = { confirmsClear = false },
            title = { Text(stringResource(R.string.clip_clear_title)) },
            text = { Text(stringResource(R.string.clip_clear_message)) },
            confirmButton = {
                TextButton(onClick = { ClipboardRecords.clear(); confirmsClear = false }) {
                    Text(stringResource(R.string.clip_clear_button), color = Color(0xFFFF3B30))
                }
            },
            dismissButton = { TextButton(onClick = { confirmsClear = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    if (consent) {
        AutoSaveConsentCard { turnOn ->
            consent = false
            if (turnOn) ClipboardRecords.setAutoSave(true, consentAt = System.currentTimeMillis())
        }
    }
}

/** 每次从关拨到开都先弹同意卡（点「开启」才打开）；从开拨到关直接关。 */
private fun toggleAutoSave(wasOn: Boolean, turningOn: Boolean, ask: () -> Unit) {
    if (ClipboardHistory.needsAutoSaveConsent(wasOn, turningOn)) ask() else ClipboardRecords.setAutoSave(turningOn)
}

/**
 * 打开「自动保存复制的内容」的同意卡（iOS AutoSaveConsentCard，design/clipboard-autosave CA4）：屏幕中间的纯色卡片，底下压黑。
 * 宽 min(338, 屏宽 − 48)、居中（窄屏两边各留 24），圆角 32，白底（深色 #2C2C2E）。从上到下靠左：图标、标题、副标题、四行说明，底部「取消」「开启」两个胶囊按钮。
 * 点卡片外面不关（一定要选一个）；按系统返回键算「取消」（安卓习惯）。
 */
@Composable
fun AutoSaveConsentCard(finish: (Boolean) -> Unit) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val purple = Color(0xFF5B4BE8)
    Dialog(onDismissRequest = { finish(false) }, properties = DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false)) {
        // 底下压黑和 iOS 一样：浅色 0.22、深色 0.45（系统默认 0.6 太黑）。
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect { window?.setDimAmount(if (dark) 0.45f else 0.22f) }
        Box(Modifier.fillMaxWidth().padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .widthIn(max = 338.dp)
                .fillMaxWidth()
                .shadow(if (dark) 0.dp else 18.dp, RoundedCornerShape(32.dp))
                .clip(RoundedCornerShape(32.dp))
                .background(if (dark) Color(0xFF2C2C2E) else Color.White),
        ) {
            Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 24.dp)) {
                Box(
                    Modifier.size(40.dp).clip(RoundedCornerShape(11.dp)).background(if (dark) Color(0xFF2E2766) else Color(0xFFE4E0FC)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(R.drawable.ic_clipboard), null, Modifier.size(21.dp), tint = if (dark) Color(0xFFC4B5FD) else purple)
                }
                Text(
                    stringResource(R.string.clip_consent_title),
                    Modifier.padding(top = 14.dp).semantics { heading() },
                    fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    stringResource(R.string.clip_consent_sub),
                    Modifier.padding(top = 6.dp),
                    fontSize = 15.sp, lineHeight = 22.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            // 系统字号调大放不下时只有说明这一段滑动。
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, top = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val tint = if (dark) Color(0xFFB4A9FF) else purple
                ConsentRow(R.drawable.ic_keyboard, stringResource(R.string.clip_consent_row_read), tint)
                ConsentRow(R.drawable.ic_lock, stringResource(R.string.clip_consent_row_skip), tint)
                ConsentRow(R.drawable.ic_phone, stringResource(R.string.clip_consent_row_local), tint)
                ConsentRow(R.drawable.ic_toggle, stringResource(R.string.clip_consent_row_off), tint)
            }
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 22.dp, bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = { finish(false) },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (dark) Color(0xFF3A3A3C) else Color(0xFFEEEEF2),
                        contentColor = if (dark) Color.White else Color.Black,
                    ),
                    elevation = null,
                ) { Text(stringResource(R.string.action_cancel), fontSize = 17.sp, maxLines = 1) }
                Button(
                    onClick = { finish(true) },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = purple, contentColor = Color.White),
                    elevation = null,
                ) { Text(stringResource(R.string.clip_consent_on), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1) }
            }
        }
        }
    }
}

@Composable
private fun ConsentRow(@DrawableRes icon: Int, text: String, tint: Color) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(painterResource(icon), null, Modifier.padding(top = 2.dp).size(18.dp), tint = tint)
        Text(text, fontSize = 15.sp, lineHeight = 21.sp, color = MaterialTheme.colorScheme.onSurface)
    }
}
