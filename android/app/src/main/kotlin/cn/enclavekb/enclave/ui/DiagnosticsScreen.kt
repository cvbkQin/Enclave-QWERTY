package cn.enclavekb.enclave.ui

import android.net.Uri
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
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
import androidx.compose.material3.TextField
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
import androidx.compose.ui.draw.drawBehind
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

/**
 * 反馈问题（iOS FeedbackFormView，02 对照第 12 条）：类型、说明、截图（缩略图，最多 3 张）、联系方式、会一起发送（版本、机型、键盘、润色 / 问答、
 * 附上最近的诊断记录），境外传输同意（05 定：所有安卓用户都显示，默认不勾，每次提交都要勾上），提交按钮和隐私政策那句。
 * 提交成功后整页「收到了，谢谢」。
 */
/** 只给 debug 包截图用（enclave.demoFeedbackSent）：直接显示「收到了，谢谢」。 */
@Volatile internal var demoFeedbackSent = false

@Composable
fun FeedbackScreen(onBack: () -> Unit, push: (Route) -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val entries by Diagnostics.entries.collectAsState()
    var category by remember { mutableStateOf(Feedback.Category.BUG) }
    var message by remember { mutableStateOf("") }
    var contact by remember { mutableStateOf("") }
    var images by remember { mutableStateOf<List<ByteArray>>(emptyList()) }
    // 附上诊断记录：默认关（合规要求，同 iOS）。
    var attachDiag by remember { mutableStateOf(false) }
    var agreesOverseas by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    var sent by remember { mutableStateOf(demoFeedbackSent) }
    var sentWithContact by remember { mutableStateOf(false) }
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
    if (sent) {
        FeedbackSentPage(sentWithContact, onBack)
        return
    }
    val canSubmit = message.isNotBlank() && !sending && agreesOverseas
    Page(stringResource(R.string.feedback_title), onBack) {
        // 类型：分段按钮直接放在页面底色上，不包卡片、没有小标题（iOS，02 对照 07-10 第 9 条）。
        Segmented(
            Feedback.Category.entries, category, {
                stringResource(if (it == Feedback.Category.BUG) R.string.feedback_bug else R.string.feedback_suggestion)
            },
            Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        ) { category = it }
        // 说明：没有描边，字直接写在卡片里，「0 / 1000」在卡片右下角。
        Group(header = stringResource(R.string.feedback_description)) {
            androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().heightIn(min = 140.dp)) {
                TextField(
                    message, { if (it.length <= Feedback.MAX_MESSAGE) message = it },
                    Modifier.fillMaxWidth().heightIn(min = 140.dp).padding(bottom = 20.dp),
                    enabled = !sending,
                    colors = plainFieldColors(),
                    placeholder = { Text(stringResource(if (category == Feedback.Category.BUG) R.string.feedback_bug_placeholder else R.string.feedback_suggestion_placeholder)) },
                )
                Text(
                    "${message.length} / ${Feedback.MAX_MESSAGE}",
                    Modifier.align(androidx.compose.ui.Alignment.BottomEnd).padding(horizontal = 14.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Group(header = stringResource(R.string.feedback_screenshots_header)) {
            androidx.compose.foundation.layout.Row(
                Modifier.fillMaxWidth().padding(12.dp),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp),
            ) {
                images.forEachIndexed { i, bytes -> ScreenshotThumb(bytes) { images = images.filterIndexed { j, _ -> j != i } } }
                if (images.size < Feedback.MAX_IMAGES) {
                    AddScreenshotTile { pickImages.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                }
            }
        }
        // 联系方式：一行，标题后面接输入框，没有描边。
        Group(footer = stringResource(R.string.feedback_contact_footer)) {
            androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text(stringResource(R.string.feedback_contact_header), style = MaterialTheme.typography.bodyLarge)
                TextField(
                    contact, { contact = it }, Modifier.weight(1f), enabled = !sending, singleLine = true,
                    colors = plainFieldColors(),
                    placeholder = { Text(stringResource(R.string.feedback_contact_placeholder)) },
                )
            }
        }
        Group(header = stringResource(R.string.feedback_meta_header), footer = stringResource(R.string.feedback_meta_footer_ios)) {
            val meta = Feedback.meta()
            SettingRow(stringResource(R.string.feedback_meta_version), value = "${meta["version"]} (${meta["build"]})", chevron = false)
            RowDivider()
            SettingRow(stringResource(R.string.feedback_meta_device), value = "${meta["device"]} · ${meta["os"]}", chevron = false)
            RowDivider()
            SettingRow(stringResource(R.string.feedback_meta_keyboard), value = keyboardName(), chevron = false)
            RowDivider()
            SettingRow(stringResource(R.string.feedback_meta_providers), value = providersText(), chevron = false)
            if (entries.isNotEmpty()) {
                RowDivider()
                SwitchRow(
                    stringResource(R.string.feedback_attach_recent), attachDiag,
                    subtitle = stringResource(R.string.feedback_attach_detail, entries.size.toString()),
                ) { attachDiag = it }
            }
        }
        // 境外传输同意：必勾，每次提交都要勾（05 定，所有安卓用户都显示）。
        androidx.compose.foundation.layout.Row(
            Modifier.fillMaxWidth().clickable { agreesOverseas = !agreesOverseas }.padding(horizontal = 24.dp, vertical = 8.dp),
            verticalAlignment = androidx.compose.ui.Alignment.Top,
        ) {
            androidx.compose.material3.Checkbox(agreesOverseas, { agreesOverseas = it })
            Text(stringResource(R.string.feedback_overseas), Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodySmall)
        }
        failure?.let { Text(it, Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 4.dp), color = EnclaveColors.red, style = MaterialTheme.typography.bodyMedium) }
        Button(
            enabled = canSubmit,
            onClick = {
                sending = true
                failure = null
                scope.launch {
                    val r = withContext(Dispatchers.IO) {
                        runCatching {
                            Feedback.submit(category, message.trim(), contact.trim(), images, if (attachDiag) Diagnostics.attachment(entries) else null)
                        }
                    }
                    sending = false
                    r.onSuccess { sentWithContact = contact.isNotBlank(); sent = true }
                        .onFailure { failure = (it as? Feedback.FeedbackException)?.let { e -> failures[e.failure] } ?: failures[Feedback.Failure.NETWORK] }
                }
            },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            Text(stringResource(if (sending) R.string.feedback_sending else if (failure != null) R.string.feedback_send_again else R.string.feedback_send))
        }
        if (sending) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp))
        FeedbackPolicyLine { push(Route.PrivacyPolicy) }
    }
}

/** 没有描边、没有底色的输入框（iOS 表单里的输入框）。 */
@Composable
private fun plainFieldColors() = androidx.compose.material3.TextFieldDefaults.colors(
    focusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
    unfocusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
    disabledContainerColor = androidx.compose.ui.graphics.Color.Transparent,
    focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
    unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
    disabledIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
)

/** 「提交即表示你同意按《隐私政策》处理以上信息。」，《隐私政策》紫色可点。 */
@Composable
private fun FeedbackPolicyLine(openPolicy: () -> Unit) {
    val purple = MaterialTheme.colorScheme.primary
    val prefix = stringResource(R.string.feedback_policy_prefix)
    val link = stringResource(R.string.privacy_policy_line_link)
    val suffix = stringResource(R.string.feedback_policy_suffix)
    Text(
        androidx.compose.ui.text.buildAnnotatedString {
            append(prefix)
            if (prefix.lastOrNull()?.let { it in 'a'..'z' } == true) append(' ')
            pushStyle(androidx.compose.ui.text.SpanStyle(color = purple)); append(link); pop()
            append(suffix)
        },
        Modifier.fillMaxWidth().clickable(onClick = openPolicy).padding(horizontal = 32.dp, vertical = 8.dp),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
    )
}

@Composable
private fun ScreenshotThumb(bytes: ByteArray, onRemove: () -> Unit) {
    val bitmap = remember(bytes) { android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }
    androidx.compose.foundation.layout.Box(Modifier.size(60.dp)) {
        if (bitmap != null) {
            androidx.compose.foundation.Image(
                bitmap, null,
                Modifier.size(60.dp).clip(RoundedCornerShape(10.dp)),
                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
            )
        }
        val label = stringResource(R.string.feedback_remove_screenshot)
        androidx.compose.foundation.layout.Box(
            Modifier.align(androidx.compose.ui.Alignment.TopEnd).padding(3.dp).size(22.dp).clip(CircleShape)
                .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.55f)).clickable(onClickLabel = label, onClick = onRemove),
            contentAlignment = androidx.compose.ui.Alignment.Center,
        ) { Text("×", color = androidx.compose.ui.graphics.Color.White, fontSize = 15.sp) }
    }
}

@Composable
private fun AddScreenshotTile(onClick: () -> Unit) {
    // 60×60 灰色虚线框（线宽 1，虚线 4/3，半径 10），「+」和「添加」灰字（iOS，02 对照 07-10 第 9 条）。
    val gray = MaterialTheme.colorScheme.onSurfaceVariant
    androidx.compose.foundation.layout.Column(
        Modifier.size(60.dp).clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick)
            .drawBehind {
                val stroke = 1.dp.toPx()
                drawRoundRect(
                    gray.copy(alpha = 0.6f),
                    topLeft = androidx.compose.ui.geometry.Offset(stroke / 2, stroke / 2),
                    size = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(10.dp.toPx()),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(stroke, pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))),
                )
            },
        horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
    ) {
        androidx.compose.material3.Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_add), null, Modifier.size(20.dp), tint = gray)
        Text(stringResource(R.string.feedback_add), fontSize = 11.sp, color = gray)
    }
}

/** 提交成功后整页（iOS sentPage）：绿勾、「收到了，谢谢」，下面「完成」。 */
@Composable
private fun FeedbackSentPage(withContact: Boolean, onDone: () -> Unit) {
    Page(
        stringResource(R.string.feedback_title), onDone,
        bottomBar = {
            androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
                PrimaryButton(stringResource(R.string.feedback_done), onClick = onDone)
            }
        },
    ) {
        androidx.compose.foundation.layout.Column(
            Modifier.fillMaxWidth().padding(top = 80.dp, start = 32.dp, end = 32.dp),
            horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp),
        ) {
            androidx.compose.foundation.layout.Box(
                Modifier.size(72.dp).clip(CircleShape).background(EnclaveColors.green),
                contentAlignment = androidx.compose.ui.Alignment.Center,
            ) {
                androidx.compose.material3.Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_check), null, Modifier.size(40.dp), tint = androidx.compose.ui.graphics.Color.White)
            }
            Text(stringResource(R.string.feedback_thanks), fontSize = 22.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
            Text(
                stringResource(if (withContact) R.string.feedback_thanks_contact else R.string.feedback_thanks_plain),
                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
    }
}

@Composable
private fun keyboardName(): String = stringResource(
    if (cn.enclavekb.enclave.settings.Prefs.currentSettings().keyboardLayout == cn.enclavekb.enclave.settings.KeyboardLayout.NINE_KEY) R.string.layout_nine_short
    else R.string.layout_qwerty_short,
)

/** 「润色 / 问答」：服务商名，不写地址和 Key（iOS FeedbackForm.providers）。 */
@Composable
private fun providersText(): String {
    val ai = cn.enclavekb.enclave.aiapp.aiSettings()
    if (!ai.polish.isConfigured) return stringResource(R.string.home_not_set_up)
    return Feedback.providers(ai)
}
