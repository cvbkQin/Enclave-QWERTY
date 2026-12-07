package cn.enclavekb.enclave.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.enclavekb.enclave.R
import cn.enclavekb.enclave.diag.Diagnostics
import cn.enclavekb.enclave.diag.Feedback
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun dateText(time: Long) = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(time))

@Composable
private fun kindText(kind: Diagnostics.Kind) = stringResource(
    when (kind) {
        Diagnostics.Kind.CRASH -> R.string.diag_kind_crash
        Diagnostics.Kind.NATIVE_CRASH -> R.string.diag_kind_native
        Diagnostics.Kind.ANR -> R.string.diag_kind_anr
        Diagnostics.Kind.OTHER -> R.string.diag_kind_other
    },
)

/** 诊断记录（iOS DiagnosticsView）：闪退、无响应的记录只存在手机上；点一条看详情，可以附在反馈里发出去。 */
@Composable
fun DiagnosticsScreen(onBack: () -> Unit, push: (Route) -> Unit) {
    val entries by Diagnostics.entries.collectAsState()
    var confirmClear by remember { mutableStateOf(false) }
    Page(stringResource(R.string.diag_title), onBack) {
        Note(stringResource(R.string.diag_intro))
        if (entries.isEmpty()) {
            Group { CardText(stringResource(R.string.diag_empty)) }
        } else {
            Group {
                entries.forEachIndexed { i, e ->
                    if (i > 0) RowDivider()
                    SettingRow(kindText(e.kind) + " · " + dateText(e.time), subtitle = e.summary.take(140), onClick = { push(Route.DiagnosticDetail(e.id)) })
                }
            }
            Group {
                ActionRow(stringResource(R.string.feedback_title)) { push(Route.Feedback) }
                RowDivider()
                ActionRow(stringResource(R.string.diag_clear_all), destructive = true) { confirmClear = true }
            }
        }
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.diag_clear_confirm)) },
            confirmButton = { TextButton({ Diagnostics.clear(); confirmClear = false }) { Text(stringResource(R.string.diag_clear), color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton({ confirmClear = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@Composable
fun DiagnosticDetailScreen(id: String, onBack: () -> Unit, push: (Route) -> Unit) {
    val entries by Diagnostics.entries.collectAsState()
    val e = entries.firstOrNull { it.id == id }
    Page(stringResource(R.string.diag_detail), onBack) {
        if (e == null) return@Page
        Group {
            SettingRow(stringResource(R.string.diag_kind), value = kindText(e.kind))
            RowDivider()
            SettingRow(stringResource(R.string.diag_time), value = dateText(e.time))
            RowDivider()
            SettingRow(stringResource(R.string.diag_version), value = e.version)
            RowDivider()
            SettingRow(stringResource(R.string.diag_device), value = "${e.device} · ${e.os}")
        }
        Group(header = stringResource(R.string.diag_detail)) {
            SelectionContainer {
                Text(e.detail.take(20_000), Modifier.padding(16.dp), fontFamily = FontFamily.Monospace, fontSize = 11.sp)
            }
        }
        Group {
            ActionRow(stringResource(R.string.feedback_title)) { push(Route.Feedback) }
            RowDivider()
            ActionRow(stringResource(R.string.action_delete), destructive = true) { Diagnostics.delete(e.id); onBack() }
        }
    }
}

/** 反馈问题（iOS FeedbackFormView，FB3–FB8）：类别、内容、联系方式（可不填）、截图最多 3 张、可附诊断记录。 */
@Composable
fun FeedbackScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val entries by Diagnostics.entries.collectAsState()
    var category by remember { mutableStateOf(Feedback.Category.BUG) }
    var message by remember { mutableStateOf("") }
    var contact by remember { mutableStateOf("") }
    var images by remember { mutableStateOf<List<ByteArray>>(emptyList()) }
    var attachDiag by remember { mutableStateOf(entries.isNotEmpty()) }
    var sending by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    var sent by remember { mutableStateOf(false) }
    val pickImages = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(Feedback.MAX_IMAGES)) { uris: List<Uri> ->
        scope.launch {
            val compressed = withContext(Dispatchers.IO) { uris.mapNotNull { Feedback.compress(context, it) } }
            images = (images + compressed).take(Feedback.MAX_IMAGES)
        }
    }
    val failures = mapOf(
        Feedback.Failure.INVALID to stringResource(R.string.feedback_err_invalid),
        Feedback.Failure.TOO_LARGE to stringResource(R.string.feedback_err_too_large),
        Feedback.Failure.RATE_LIMITED to stringResource(R.string.feedback_err_rate),
        Feedback.Failure.SERVER to stringResource(R.string.feedback_err_server),
        Feedback.Failure.NETWORK to stringResource(R.string.feedback_err_network),
    )
    val thanks = stringResource(R.string.feedback_sent)
    Page(stringResource(R.string.feedback_title), onBack) {
        Group {
            SegmentedRow(null) {
                Segmented(Feedback.Category.entries, category, {
                    stringResource(if (it == Feedback.Category.BUG) R.string.feedback_bug else R.string.feedback_suggestion)
                }) { category = it }
            }
        }
        Group(footer = "${message.length} / ${Feedback.MAX_MESSAGE}") {
            OutlinedTextField(
                message, { if (it.length <= Feedback.MAX_MESSAGE) message = it },
                Modifier.fillMaxWidth().heightIn(min = 160.dp).padding(12.dp),
                placeholder = { Text(stringResource(if (category == Feedback.Category.BUG) R.string.feedback_bug_placeholder else R.string.feedback_suggestion_placeholder)) },
            )
        }
        Group(footer = stringResource(R.string.feedback_contact_footer)) {
            OutlinedTextField(contact, { contact = it }, Modifier.fillMaxWidth().padding(12.dp), label = { Text(stringResource(R.string.feedback_contact)) }, singleLine = true)
        }
        Group(footer = stringResource(R.string.feedback_screenshots_footer)) {
            SettingRow(stringResource(R.string.feedback_screenshots), value = "${images.size} / ${Feedback.MAX_IMAGES}", chevron = false)
            RowDivider()
            ActionRow(stringResource(R.string.feedback_add_screenshot), enabled = images.size < Feedback.MAX_IMAGES) {
                pickImages.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }
            if (images.isNotEmpty()) {
                RowDivider()
                ActionRow(stringResource(R.string.feedback_remove_screenshots), destructive = true) { images = emptyList() }
            }
        }
        if (entries.isNotEmpty()) {
            Group(footer = stringResource(R.string.feedback_diag_footer)) {
                SwitchRow(stringResource(R.string.feedback_attach_diag), attachDiag, subtitle = countText(entries.size)) { attachDiag = it }
            }
        }
        Group(header = stringResource(R.string.feedback_meta_header), footer = stringResource(R.string.feedback_meta_footer)) {
            val meta = Feedback.meta().filterValues { it.isNotEmpty() }
            meta.entries.forEachIndexed { i, (k, v) ->
                if (i > 0) RowDivider()
                SettingRow(k, value = v)
            }
        }
        run {
            Button(
                enabled = message.isNotBlank() && !sending && !sent,
                onClick = {
                    sending = true
                    scope.launch {
                        val r = withContext(Dispatchers.IO) {
                            runCatching {
                                Feedback.submit(category, message.trim(), contact.trim(), images, if (attachDiag) Diagnostics.attachment(entries) else null)
                            }
                        }
                        sending = false
                        r.onSuccess { sent = true; result = thanks }
                            .onFailure { result = (it as? Feedback.FeedbackException)?.let { e -> failures[e.failure] } ?: failures[Feedback.Failure.NETWORK] }
                    }
                },
                modifier = Modifier.fillMaxWidth().padding(16.dp),
            ) { Text(stringResource(R.string.feedback_send)) }
            if (sending) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp))
        }
    }
    result?.let { InfoDialog(it) { result = null; if (sent) onBack() } }
}
