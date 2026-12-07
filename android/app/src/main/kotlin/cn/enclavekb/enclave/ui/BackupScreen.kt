package cn.enclavekb.enclave.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.Modifier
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

/**
 * 备份与恢复（iOS App/Backup/BackupViews.swift，BV0–BV4）：导出成 .enclave 文件、从文件恢复，和 iOS 互通。
 * 文件存到哪由系统的「存储到」选（可以存到网盘、发给自己）。学到的词交给拼音引擎导出、合并（LearnedWords）；安卓这一版不带 AI 历史和接口 Key（见 BackupFormat）。
 */
@Composable
fun BackupScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs by Prefs.data.collectAsState()
    val words by WordStore.words.collectAsState()
    val settings by Prefs.settings.collectAsState()
    var items by remember { mutableStateOf(BackupService.savedItems) }
    var busy by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var opened by remember { mutableStateOf<BackupFile?>(null) }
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
            runCatching { BackupService.export(context, uri, items, null) }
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

    opened?.let { file ->
        RestoreScreen(file, errorTexts, onClose = { opened = null })
        return
    }

    Page(stringResource(R.string.backup_title), onBack) {
        Note(stringResource(R.string.backup_intro))
        Group(header = stringResource(R.string.backup_items_header), footer = stringResource(R.string.backup_items_footer)) {
            val styleCount = (settings.json["styles"] as? kotlinx.serialization.json.JsonArray)?.size ?: 0
            BackupItem.entries.forEachIndexed { i, item ->
                if (i > 0) RowDivider()
                SwitchRow(
                    itemTitle(item),
                    checked = item.supported && item in items,
                    subtitle = when {
                        !item.supported -> stringResource(R.string.backup_not_on_android)
                        item == BackupItem.COMMON_WORDS -> amountText(words.size)
                        item == BackupItem.STYLES -> amountText(styleCount)
                        else -> itemDetail(item)
                    },
                    enabled = item.supported,
                ) { on -> items = if (on) items + item else items - item }
            }
        }
        Group(
            header = stringResource(R.string.backup_file_header),
            footer = BackupService.lastExport?.let {
                stringResource(R.string.backup_last_export, java.text.DateFormat.getDateTimeInstance().format(java.util.Date(it)))
            } ?: stringResource(R.string.backup_never_exported),
        ) {
            ActionRow(stringResource(R.string.backup_export), enabled = busy == null && items.any { it.supported }) { create.launch(fileName) }
            RowDivider()
            ActionRow(stringResource(R.string.backup_restore), enabled = busy == null) { pick.launch(arrayOf("*/*")) }
            busy?.let {
                CardText(it)
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp))
            }
        }
    }
    done?.let { InfoDialog(it) { done = null } }
    error?.let { InfoDialog(it) { error = null } }
}

@Composable
private fun RestoreScreen(file: BackupFile, errorTexts: Map<BackupError, String>, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val available = file.items
    var items by remember { mutableStateOf(available.filter { it.supported }.toSet()) }
    var mode by remember { mutableStateOf(MergeMode.MERGE) }
    var password by remember { mutableStateOf("") }
    var confirmReplace by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var report by remember { mutableStateOf<BackupFormat.RestoreResult?>(null) }
    BackHandler(onBack = onClose)

    fun restore() {
        busy = true
        scope.launch {
            runCatching { BackupService.restore(context, file, items, password.ifEmpty { null }, mode) }
                .onSuccess { report = it }
                .onFailure { error = (it as? BackupException)?.let { e -> errorTexts[e.error] } ?: it.message }
            busy = false
        }
    }

    report?.let { result ->
        Page(stringResource(R.string.backup_restored), onClose) {
            Group(footer = stringResource(R.string.backup_takes_effect)) {
                result.report.forEachIndexed { i, row ->
                    if (i > 0) RowDivider()
                    val (title, value) = reportText(row)
                    SettingRow(title, value = value)
                }
            }
        }
        return
    }

    Page(file.name, onClose) {
        Group(header = stringResource(R.string.backup_in_file), footer = stringResource(R.string.backup_from, file.manifest.device, file.manifest.app)) {
            available.forEachIndexed { i, item ->
                if (i > 0) RowDivider()
                SwitchRow(
                    itemTitle(item),
                    checked = item.supported && item in items,
                    subtitle = if (!item.supported) stringResource(R.string.backup_not_on_android)
                    else file.count(item)?.let(::countText) ?: if (item == BackupItem.STYLES) countText(file.polishStyles + file.answerStyles) else null,
                    enabled = item.supported,
                ) { on -> items = if (on) items + item else items - item }
            }
        }
        if (file.keyCount > 0) {
            Group(header = stringResource(R.string.backup_keys), footer = stringResource(R.string.backup_keys_android)) {
                OutlinedTextField(
                    password, { password = it }, Modifier.fillMaxWidth().padding(12.dp),
                    label = { Text(stringResource(R.string.backup_password)) },
                    visualTransformation = PasswordVisualTransformation(), singleLine = true,
                )
            }
        }
        Group(footer = stringResource(if (mode == MergeMode.MERGE) R.string.backup_merge_footer else R.string.backup_replace_footer)) {
            SegmentedRow(null) {
                Segmented(MergeMode.entries, mode, { stringResource(if (it == MergeMode.MERGE) R.string.backup_merge else R.string.backup_replace) }) { mode = it }
            }
        }
        Group {
            ActionRow(stringResource(R.string.backup_restore), enabled = !busy && items.isNotEmpty()) {
                if (mode == MergeMode.REPLACE) confirmReplace = true else restore()
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp))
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
    ReportRow.Kind.HISTORY_SKIPPED -> stringResource(R.string.backup_item_history) to stringResource(R.string.backup_not_on_android)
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
