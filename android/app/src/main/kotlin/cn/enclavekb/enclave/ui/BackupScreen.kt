package cn.enclavekb.enclave.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import cn.enclavekb.enclave.R
import cn.enclavekb.enclave.backup.BackupError
import cn.enclavekb.enclave.backup.BackupException
import cn.enclavekb.enclave.backup.BackupFile
import cn.enclavekb.enclave.backup.BackupFormat
import cn.enclavekb.enclave.backup.BackupItem
import cn.enclavekb.enclave.backup.BackupService
import cn.enclavekb.enclave.backup.MergeMode
import cn.enclavekb.enclave.backup.ReportRow
import cn.enclavekb.enclave.settings.Prefs
import cn.enclavekb.enclave.words.WordStore
import kotlinx.coroutines.launch

/** 截图脚本直接打开的几步（debug 包）：导出面板、导出面板开着 Key 且两次密码不一样、恢复带 Key 的示例文件。 */
enum class BackupDemo { EXPORT, EXPORT_KEYS, RESTORE_KEYS }

/**
 * 备份与恢复（iOS App/Backup/BackupViews.swift，BV0–BV4）：导出成 .enclave 文件、从文件恢复，和 iOS 互通。
 * 文件存到哪由系统的「存储到」选（可以存到网盘、发给自己）。学到的词交给拼音引擎导出、合并（LearnedWords）；
 * AI 历史和 iOS 一样是一项；接口 Key 在导出面板里选「同时带上接口 Key」、设两次密码才带（07-11，BV2、BV3）。
 */
@Composable
fun BackupScreen(onBack: () -> Unit, demo: BackupDemo? = null) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs by Prefs.data.collectAsState()
    val words by WordStore.words.collectAsState()
    val settings by Prefs.settings.collectAsState()
    var items by remember { mutableStateOf(BackupService.savedItems) }
    var busy by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var opened by remember { mutableStateOf<BackupFile?>(null) }
    var exporting by remember { mutableStateOf(demo == BackupDemo.EXPORT || demo == BackupDemo.EXPORT_KEYS) }
    if (demo == BackupDemo.RESTORE_KEYS) {
        // 用现在的数据和示例 Key 做一份带 Key 的备份（密码 demo），停在输密码那一步。
        androidx.compose.runtime.LaunchedEffect(Unit) {
            opened = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val data = BackupService.currentData().let { d -> if (d.keys.isEmpty()) d.copy(keys = mapOf("apiKey" to "sk-demo")) else d }
                BackupFormat.open(BackupFormat.makeArchive(data, BackupItem.defaultOn + BackupItem.HISTORY, "demo", BackupService.appVersion(), BackupService.deviceName(), System.currentTimeMillis() / 1000.0, iterations = 1000), "飞地输入法备份 示例.enclave")
            }
        }
    }
    /** 导出面板里设的密码，等系统「存储到」选好位置再用。 */
    var exportPassword by remember { mutableStateOf<String?>(null) }
    @Suppress("UNUSED_VARIABLE") val p = prefs
    val packing = stringResource(R.string.backup_packing)
    val exported = stringResource(R.string.backup_exported)
    val exportFailed = stringResource(R.string.backup_export_failed)
    val fileName = BackupService.defaultFileName(stringResource(R.string.backup_file_prefix))
    var done by remember { mutableStateOf<String?>(null) }
    val errorTexts = mapOf(
        BackupError.NOT_BACKUP to stringResource(R.string.backup_err_not_backup),
        BackupError.TOO_NEW to stringResource(R.string.backup_err_too_new),
        BackupError.DAMAGED to stringResource(R.string.backup_err_damaged),
        BackupError.WRONG_PASSWORD to stringResource(R.string.backup_err_password),
        BackupError.LEARNED_WORDS to stringResource(R.string.backup_err_learned),
    )
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        busy = packing
        scope.launch {
            runCatching { BackupService.export(context, uri, items, exportPassword) }
                .onSuccess { done = exported }
                .onFailure { error = (it as? BackupException)?.let { e -> errorTexts[e.error] } ?: exportFailed }
            busy = null
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            runCatching { BackupService.open(context, uri) }
                .onSuccess { opened = it }
                .onFailure { error = (it as? BackupException)?.let { e -> errorTexts[e.error] } ?: errorTexts[BackupError.DAMAGED] }
        }
    }

    // 导出面板、从文件恢复：从下面升上来盖住备份页（iOS sheet，T128）。
    val sheet: BackupSheet? = opened?.let { BackupSheet.Restore(it) } ?: if (exporting) BackupSheet.Export else null
    SheetHost(sheet, base = {
        Page(stringResource(R.string.backup_title), onBack) {
            Note(stringResource(R.string.backup_intro))
            Group(header = stringResource(R.string.backup_items_header), footer = stringResource(R.string.backup_items_footer)) {
                val styleCount = (settings.json["styles"] as? kotlinx.serialization.json.JsonArray)?.size ?: 0
                BackupItem.entries.forEachIndexed { i, item ->
                    if (i > 0) RowDivider()
                    SwitchRow(
                        itemTitle(item),
                        checked = item in items,
                        subtitle = when (item) {
                            BackupItem.COMMON_WORDS -> amountText(words.size)
                            BackupItem.STYLES -> amountText(styleCount)
                            else -> itemDetail(item)
                        },
                    ) { on -> items = if (on) items + item else items - item }
                }
            }
            // 「备份文件」一张卡（iOS fileCard，02 复查 r2 第 3 条）：绿色图标块、「本地备份文件」和上次导出，下面并排两颗浅紫按钮。
            Group(header = stringResource(R.string.backup_file_header)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconBlock(R.drawable.ic_archive)
                        Column(Modifier.padding(start = 14.dp)) {
                            Text(stringResource(R.string.backup_file_card), style = MaterialTheme.typography.titleMedium)
                            Text(
                                BackupService.lastExport?.let {
                                    stringResource(R.string.backup_last_export, java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(it)))
                                } ?: stringResource(R.string.backup_never_exported),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        SoftButton(stringResource(R.string.backup_export_short), R.drawable.ic_export, enabled = busy == null, modifier = Modifier.weight(1f)) { exporting = true }
                        SoftButton(stringResource(R.string.backup_restore_short), R.drawable.ic_import, enabled = busy == null, modifier = Modifier.weight(1f)) { pick.launch(arrayOf("*/*")) }
                    }
                    busy?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }) { shown ->
        when (shown) {
            is BackupSheet.Restore -> RestoreScreen(shown.file, errorTexts, onClose = { opened = null }, demoKeys = demo == BackupDemo.RESTORE_KEYS)
            BackupSheet.Export -> ExportScreen(items, words.size, onClose = { exporting = false }, demoKeys = demo == BackupDemo.EXPORT_KEYS) { password ->
                exportPassword = password
                exporting = false
                create.launch(fileName)
            }
        }
    }
    done?.let { InfoDialog(it) { done = null } }
    error?.let { InfoDialog(it) { error = null } }
}

/** 盖在备份页上面的一页。 */
private sealed interface BackupSheet {
    data object Export : BackupSheet
    data class Restore(val file: BackupFile) : BackupSheet
}

@Composable
private fun RestoreScreen(file: BackupFile, errorTexts: Map<BackupError, String>, onClose: () -> Unit, demoKeys: Boolean = false) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val available = file.items
    var items by remember { mutableStateOf(available.toSet()) }
    var withKeys by remember { mutableStateOf(demoKeys) }
    var mode by remember { mutableStateOf(MergeMode.MERGE) }
    var password by remember { mutableStateOf(if (demoKeys) "demo" else "") }
    var confirmReplace by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var wrongPassword by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf<BackupFormat.RestoreResult?>(null) }
    BackHandler(onBack = onClose)

    // 恢复的设置里 App 语言变了：AI 页的文字马上换，看完结果关掉时整页按新语言重建（iOS 恢复完 router.language 跟着换）。
    var languageChanged by remember { mutableStateOf(false) }

    fun restore() {
        busy = true
        val languageBefore = cn.enclavekb.enclave.settings.Prefs.snapshot[cn.enclavekb.enclave.settings.PrefKeys.appLanguage]
        scope.launch {
            runCatching { BackupService.restore(context, file, items, if (withKeys) password else null, mode) }
                .onSuccess {
                    report = it
                    // 看写回去的那份（DataStore 的快照要等一会儿才收到新值）。
                    val languageAfter = (it.data.defaults["appLanguage"] as? kotlinx.serialization.json.JsonPrimitive)?.content
                    if (languageAfter != languageBefore) {
                        cn.enclavekb.enclave.aiapp.AiServices.refreshLanguage(context)
                        languageChanged = true
                    }
                }
                .onFailure {
                    // 密码不对写在「文件里有」下面（iOS 一样），不弹窗。
                    if ((it as? BackupException)?.error == BackupError.WRONG_PASSWORD) wrongPassword = true
                    else error = (it as? BackupException)?.let { e -> errorTexts[e.error] } ?: it.message
                }
            busy = false
        }
    }

    // 恢复完换成「已恢复」那一屏：和进下一页一样左右滑（T128）。
    NextHost(report, base = {
        // 从文件恢复（iOS BackupRestoreSheet，02 复查 r2 第 4 条）：文件卡、「文件里有」（含接口 Key）、合并或替换、主按钮「恢复」。
        Page(stringResource(R.string.backup_restore_title), onClose) {
            Group {
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconBlock(R.drawable.ic_doc)
                    Column(Modifier.padding(start = 14.dp)) {
                        Text(file.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val time = // 和 iOS 一样只写月、日、时、分，不带年份（02 复查 r4）。
                            java.text.SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(java.util.Locale.getDefault(), "MMMdHm"), java.util.Locale.getDefault())
                            .format(java.util.Date((file.manifest.exportedAt * 1000).toLong()))
                        // 设备名太长时只截设备名，「· 时间」固定显示在后面（02 复查 r3）。按格式串里设备名的位置拆成前后两段，各语言语序都对。
                        val (head, tail) = stringResource(R.string.backup_from, "\u0000", time).split('\u0000', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
                        Row {
                            val style = MaterialTheme.typography.bodySmall
                            val color = MaterialTheme.colorScheme.onSurfaceVariant
                            Text(head + file.manifest.device, Modifier.weight(1f, fill = false), style = style, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(tail, style = style, color = color, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
            Group(
                header = stringResource(R.string.backup_in_file),
                footer = if (wrongPassword) stringResource(R.string.backup_wrong_password_inline) else null,
            ) {
                available.forEachIndexed { i, item ->
                    if (i > 0) RowDivider()
                    SwitchRow(
                        itemTitle(item),
                        checked = item in items,
                        subtitle = file.count(item)?.let(::countText) ?: if (item == BackupItem.STYLES) countText(file.polishStyles + file.answerStyles) else null,
                    ) { on -> items = if (on) items + item else items - item }
                }
                // 接口 Key（BV4）：一个开关，开了输导出时设的密码。
                if (file.keyCount > 0) {
                    if (available.isNotEmpty()) RowDivider()
                    SettingRow(
                        stringResource(R.string.backup_keys),
                        subtitle = stringResource(R.string.backup_keys_need_password),
                        chevron = false,
                        onClick = { withKeys = !withKeys },
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(countText(file.keyCount), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 12.dp))
                            androidx.compose.material3.Switch(checked = withKeys, onCheckedChange = { withKeys = it })
                        }
                    }
                    if (withKeys) {
                        OutlinedTextField(
                            password, { password = it; wrongPassword = false }, Modifier.fillMaxWidth().padding(12.dp),
                            label = { Text(stringResource(R.string.backup_password)) },
                            visualTransformation = PasswordVisualTransformation(), singleLine = true,
                            isError = wrongPassword,
                        )
                    }
                }
            }
            Group(footer = stringResource(if (mode == MergeMode.MERGE) R.string.backup_merge_footer else R.string.backup_replace_footer)) {
                SegmentedRow(null) {
                    Segmented(MergeMode.entries, mode, { stringResource(if (it == MergeMode.MERGE) R.string.backup_merge else R.string.backup_replace) }) { mode = it }
                }
            }
            // 主按钮「恢复」；选了「替换」先弹确认。
            Box(Modifier.padding(16.dp)) {
                PrimaryButton(
                    stringResource(if (busy) R.string.backup_restoring else R.string.backup_restore_short),
                    enabled = !busy && (items.isNotEmpty() || withKeys) && (!withKeys || password.isNotEmpty()),
                ) { if (mode == MergeMode.REPLACE) confirmReplace = true else restore() }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp))
        }
    }) { result ->
        val close = {
            onClose()
            if (languageChanged) (context as? android.app.Activity)?.recreate()
        }
        BackHandler(onBack = close)
        Page(stringResource(R.string.backup_restored), close) {
            if (result.keysRestored == false) Note(stringResource(R.string.backup_keys_not_restored_hint))
            Group(footer = stringResource(R.string.backup_takes_effect)) {
                result.report.forEachIndexed { i, row ->
                    if (i > 0) RowDivider()
                    val (title, value) = reportText(row)
                    SettingRow(title, value = value)
                }
            }
        }
    }
    if (confirmReplace) {
        AlertDialog(
            onDismissRequest = { confirmReplace = false },
            title = { Text(stringResource(R.string.backup_replace_confirm)) },
            text = { Text(stringResource(R.string.backup_replace_confirm_detail)) },
            confirmButton = { TextButton({ confirmReplace = false; restore() }) { Text(stringResource(R.string.backup_replace_action), color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton({ confirmReplace = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    error?.let { InfoDialog(stringResource(R.string.backup_restore_failed, it)) { error = null } }
}

@Composable
private fun itemTitle(item: BackupItem): String = stringResource(
    when (item) {
        BackupItem.SETTINGS -> R.string.backup_item_settings
        BackupItem.STYLES -> R.string.backup_item_styles
        BackupItem.COMMON_WORDS -> R.string.backup_item_words
        BackupItem.LEARNED_WORDS -> R.string.backup_item_learned
        BackupItem.HISTORY -> R.string.backup_item_history
    },
)

@Composable
private fun itemDetail(item: BackupItem): String? = when (item) {
    BackupItem.SETTINGS -> stringResource(R.string.backup_item_settings_detail)
    BackupItem.LEARNED_WORDS -> stringResource(R.string.backup_item_learned_detail)
    BackupItem.HISTORY -> stringResource(R.string.backup_item_history_detail)
    else -> null
}

@Composable
private fun reportText(row: ReportRow): Pair<String, String> = when (row.kind) {
    ReportRow.Kind.SETTINGS -> stringResource(R.string.backup_item_settings) to stringResource(R.string.backup_updated)
    ReportRow.Kind.POLISH_STYLES -> stringResource(R.string.backup_polish_styles) to stringResource(R.string.backup_plus_items, row.added.toString())
    ReportRow.Kind.ANSWER_STYLES -> stringResource(R.string.backup_answer_styles) to stringResource(R.string.backup_plus_items, row.added.toString())
    ReportRow.Kind.COMMON_WORDS -> stringResource(R.string.backup_item_words) to
        if (row.existing > 0) stringResource(R.string.backup_plus_words_existing, row.added.toString(), row.existing.toString())
        else stringResource(R.string.backup_plus_words, row.added.toString())
    ReportRow.Kind.KEYS_RESTORED -> stringResource(R.string.backup_keys) to stringResource(R.string.backup_keys_restored, row.added.toString())
    ReportRow.Kind.KEYS_NOT_RESTORED -> stringResource(R.string.backup_keys) to stringResource(R.string.backup_not_restored)
    ReportRow.Kind.KEYS_UNSUPPORTED -> stringResource(R.string.backup_keys) to stringResource(R.string.backup_not_on_android)
    ReportRow.Kind.LEARNED_WORDS -> stringResource(R.string.backup_item_learned) to stringResource(R.string.backup_plus_words, row.added.toString())
    ReportRow.Kind.HISTORY -> stringResource(R.string.backup_item_history) to stringResource(R.string.backup_plus_entries, row.added.toString())
}

@Composable
fun InfoDialog(text: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        text = { Text(text) },
        confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.action_ok)) } },
    )
}

/** 「3 个」，没有写「还没有」（和首页一样，02 意见）。 */
@Composable
private fun amountText(n: Int) = if (n == 0) stringResource(R.string.home_none_yet) else stringResource(R.string.amount_n, countText(n))

/**
 * 导出备份（iOS BackupExportSheet，BV2、BV3）：按「备份内容」导出的摘要；「同时带上接口 Key」开了要设两次密码，
 * 下面提醒「密码忘了只是 Key 恢复不了」；「导出」后交给系统的「存储到」选位置。
 */
@Composable
private fun ExportScreen(items: Set<BackupItem>, wordCount: Int, onClose: () -> Unit, demoKeys: Boolean = false, onExport: (String?) -> Unit) {
    BackHandler(onBack = onClose)
    val keys = remember { BackupService.keySummary() }
    var withKeys by remember { mutableStateOf(demoKeys) }
    var password by remember { mutableStateOf(if (demoKeys) "enclave" else "") }
    var confirm by remember { mutableStateOf(if (demoKeys) "encl" else "") }
    val canExport = (items.isNotEmpty() || withKeys) && (!withKeys || (password.isNotEmpty() && password == confirm))
    val styleCount = remember {
        val json = cn.enclavekb.enclave.settings.Prefs.currentSettings().json
        listOf("styles", "answerStyles").sumOf { (json[it] as? kotlinx.serialization.json.JsonArray)?.size ?: 0 }
    }
    val historyCount = remember { if (cn.enclavekb.enclave.aiapp.AiServices.isReady) cn.enclavekb.enclave.aiapp.AiServices.history.load().size else 0 }
    val parts = BackupItem.entries.filter { it in items }.map { item ->
        when (item) {
            BackupItem.STYLES -> stringResource(R.string.backup_summary_styles, countText(styleCount))
            BackupItem.COMMON_WORDS -> stringResource(R.string.backup_summary_words, countText(wordCount))
            BackupItem.HISTORY -> stringResource(R.string.backup_summary_history, countText(historyCount))
            else -> itemTitle(item)
        }
    }
    val keyParts = listOfNotNull(
        keys.polish?.let { stringResource(R.string.backup_key_polish, it) },
        keys.answer?.let { stringResource(R.string.backup_key_answer, it) },
        keys.saved.takeIf { it > 0 }?.let { stringResource(R.string.backup_key_saved, it.toString()) },
        if (keys.voice) stringResource(R.string.backup_key_voice) else null,
    )
    Page(stringResource(R.string.backup_export_title), onClose) {
        Group(header = stringResource(R.string.backup_export_by_items)) {
            CardText(if (parts.isEmpty()) stringResource(R.string.backup_nothing_selected) else parts.joinToString(" · "), color = MaterialTheme.colorScheme.onSurface)
        }
        Group {
            SwitchRow(
                stringResource(R.string.backup_with_keys),
                checked = withKeys,
                subtitle = if (keys.count == 0) stringResource(R.string.backup_no_keys)
                else stringResource(R.string.backup_keys_detail, keyParts.joinToString(" · ").ifEmpty { countText(keys.count) }),
                enabled = keys.count > 0,
            ) { withKeys = it }
            if (withKeys) {
                OutlinedTextField(
                    password, { password = it }, Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 4.dp),
                    label = { Text(stringResource(R.string.backup_set_password)) },
                    visualTransformation = PasswordVisualTransformation(), singleLine = true,
                )
                OutlinedTextField(
                    confirm, { confirm = it }, Modifier.fillMaxWidth().padding(12.dp),
                    label = { Text(stringResource(R.string.backup_password_again)) },
                    visualTransformation = PasswordVisualTransformation(), singleLine = true,
                    isError = confirm.isNotEmpty() && password != confirm,
                    supportingText = if (confirm.isNotEmpty() && password != confirm) ({ Text(stringResource(R.string.backup_password_mismatch)) }) else null,
                )
            }
        }
        if (withKeys) {
            Text(
                "⚠ " + stringResource(R.string.backup_forget_password),
                Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 4.dp),
                style = MaterialTheme.typography.bodySmall,
                color = androidx.compose.ui.graphics.Color(0xFFD97706),
            )
        }
        // 整宽的紫色主按钮，和反馈页「提交」一样；下面的脚注居中（02 复查第 4 条）。
        Box(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp)) {
            PrimaryButton(stringResource(R.string.backup_export_action), enabled = canExport) { onExport(if (withKeys) password else null) }
        }
        Text(
            stringResource(R.string.backup_export_next),
            Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 8.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** iOS 备份页的绿色：图标块是它的 14% 底色。 */
private val BackupGreen = androidx.compose.ui.graphics.Color(0xFF1F9D55)

@Composable
private fun IconBlock(@androidx.annotation.DrawableRes icon: Int) {
    Box(
        Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(BackupGreen.copy(alpha = 0.14f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), null, tint = BackupGreen, modifier = Modifier.size(22.dp))
    }
}

/** 浅紫按钮（iOS BackupSoftButtonStyle）：浅紫底、紫字，前面一个小图标。 */
@Composable
private fun SoftButton(text: String, @androidx.annotation.DrawableRes icon: Int, enabled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    androidx.compose.material3.FilledTonalButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = 44.dp),
        shape = RoundedCornerShape(12.dp),
        colors = androidx.compose.material3.ButtonDefaults.filledTonalButtonColors(
            containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
            contentColor = MaterialTheme.colorScheme.primary,
        ),
    ) {
        Icon(painterResource(icon), null, modifier = Modifier.size(18.dp))
        Text(text, Modifier.padding(start = 6.dp), fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
    }
}
