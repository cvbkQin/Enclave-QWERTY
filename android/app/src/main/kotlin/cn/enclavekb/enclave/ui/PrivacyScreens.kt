package cn.enclavekb.enclave.ui

import android.content.Context
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.enclavekb.enclave.R
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import cn.enclavekb.enclave.ai.L
import cn.enclavekb.enclave.ai.ConsentStore
import cn.enclavekb.enclave.aiapp.ClearHistoryDialog
import cn.enclavekb.enclave.aiapp.rememberHistoryRemoval
import cn.enclavekb.enclave.aiapp.AiServices
import cn.enclavekb.enclave.clipboard.ClipboardRecords
import cn.enclavekb.enclave.settings.PrivacyConsent
import cn.enclavekb.enclave.settings.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.util.Date

// MARK: 第一次打开的隐私说明（iOS PrivacyWelcomeView，CP1、CP2）

/**
 * 第一次打开 App 时整页显示：三行说明（iOS 的第四行讲「允许完全访问」，安卓没有，不搬）、《隐私政策》链接、「同意」和「不同意」。
 * 点「不同意」弹框，可以「同意并继续」或「仅使用基础功能」；不同意也能打字。
 */
/** 只给 debug 包截图用（enclave.demoAskBasic）：一打开就是点了「不同意」后的提示框。 */
@Volatile internal var demoAskBasic = false

@Composable
fun PrivacyWelcomeScreen(onDone: () -> Unit, openPolicy: () -> Unit, onAgree: () -> Unit = {}) {
    val policy = cn.enclavekb.enclave.settings.SendAccess.policy
    val stamp = remember { policy.stamp() }
    fun agree() {
        if (!policy.valid(stamp)) return
        PrivacyConsent.agree(stamp)
        onAgree()
        onDone()
    }
    var asksAgain by remember { mutableStateOf(demoAskBasic) }
    val prefs by Prefs.data.collectAsState()
    val updated = remember { PrivacyConsent.isUpdate(prefs) }
    // 整页不在 Scaffold 里：包一层 Surface，没写颜色的字才跟着深浅色变（02：深色下标题黑字黑底看不见）。
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background, contentColor = MaterialTheme.colorScheme.onBackground) {
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 28.dp).padding(top = 56.dp, bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (updated) {
                Text(
                    stringResource(R.string.privacy_welcome_updated),
                    Modifier.padding(bottom = 20.dp).clip(RoundedCornerShape(8.dp)).background(EnclaveColors.purple.copy(alpha = 0.12f)).padding(horizontal = 10.dp, vertical = 8.dp),
                    fontSize = 13.sp, color = MaterialTheme.colorScheme.primary,
                )
            }
            // iOS 这里给图标加了一层淡紫的投影（PrivacyWelcome.swift：purple 25%，半径 12，下移 6）。
            AppIcon(Modifier.shadow(10.dp, RoundedCornerShape(18.dp), ambientColor = EnclaveColors.purple, spotColor = EnclaveColors.purple))
            Text(
                stringResource(R.string.privacy_welcome_title), Modifier.padding(top = 22.dp),
                fontSize = 26.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
            )
            Text(
                stringResource(R.string.privacy_welcome_subtitle), Modifier.padding(top = 12.dp),
                fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
            )
            Column(Modifier.padding(top = 28.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                WelcomePoint(R.drawable.ic_phone, Color(0xFF007AFF), stringResource(R.string.privacy_point_local), stringResource(R.string.privacy_point_local_detail))
                WelcomePoint(R.drawable.ic_link, EnclaveColors.purple, stringResource(R.string.privacy_point_own_api), stringResource(R.string.privacy_point_own_api_detail))
                WelcomePoint(R.drawable.ic_server_off, EnclaveColors.green, stringResource(R.string.privacy_point_no_relay), stringResource(R.string.privacy_point_no_relay_detail))
            }
        }
        Column(Modifier.padding(horizontal = 28.dp).padding(bottom = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            PolicyLine(openPolicy)
            Spacer(Modifier.height(20.dp))
            Box(
                Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(14.dp)).background(EnclaveColors.purple)
                    .clickable { agree() },
                contentAlignment = Alignment.Center,
            ) { Text(stringResource(R.string.privacy_agree), color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold) }
            Box(Modifier.fillMaxWidth().height(48.dp).clickable { asksAgain = true }, contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.privacy_disagree), color = MaterialTheme.colorScheme.primary, fontSize = 17.sp)
            }
        }
    }
    }
    if (asksAgain) {
        AlertDialog(
            onDismissRequest = { asksAgain = false },
            title = { Text(stringResource(R.string.privacy_basic_title)) },
            text = { Text(stringResource(R.string.privacy_basic_message)) },
            confirmButton = { TextButton(onClick = { asksAgain = false; agree() }) { Text(stringResource(R.string.privacy_agree_continue)) } },
            dismissButton = { TextButton(onClick = { asksAgain = false; PrivacyConsent.useBasicOnly(); onDone() }) { Text(stringResource(R.string.privacy_basic_only)) } },
        )
    }
}

/** 中文、日文：字和字之间插 U+2060，让「隐私政策」整块换行，不拆在两行（02，同 07-11「字⁠母」）。 */
internal fun noBreak(text: String): String =
    if (text.any { it.code >= 0x3000 }) text.toList().joinToString("\u2060") else text

/** 「点「同意」即表示你已阅读并同意《隐私政策》」，《隐私政策》紫色可点。 */
@Composable
private fun PolicyLine(openPolicy: () -> Unit) {
    val purple = MaterialTheme.colorScheme.primary
    val prefix = stringResource(R.string.privacy_policy_line_prefix)
    val link = noBreak(stringResource(R.string.privacy_policy_line_link))
    // iOS 中文版句末没有「。」（02）。
    val suffix = stringResource(R.string.privacy_policy_line_suffix).let { if (it == "。") "" else it }
    Text(
        buildAnnotatedString {
            append(prefix)
            // strings.xml 会去掉行尾空格：英文在链接前补一个。
            if (prefix.lastOrNull()?.let { it in 'a'..'z' } == true) append(' ')
            withStyle(SpanStyle(color = purple)) { append(link) }
            append(suffix)
        },
        Modifier.clickable(onClick = openPolicy),
        fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
    )
}

@Composable
private fun WelcomePoint(@DrawableRes icon: Int, color: Color, title: String, detail: String) {
    Row(verticalAlignment = Alignment.Top) {
        Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(color.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
            Icon(painterResource(icon), null, Modifier.size(20.dp), tint = color)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text(detail, fontSize = 14.sp, lineHeight = 20.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// MARK: 设置 › 隐私（iOS PrivacyView，CP4、CP5）

private enum class ClearTarget { STATS, HISTORY, LEARNING, CLIPBOARD }

/** 隐私政策（离线全文）、同意情况和撤回 / 阅读并同意，已同意的接口地址和撤回，本机数据的清除。 */
@Composable
fun PrivacyScreen(onBack: () -> Unit, push: (Route) -> Unit) {
    val prefs by Prefs.data.collectAsState()
    val agreed = PrivacyConsent.isAgreed(prefs)
    var consentRevision by remember { mutableStateOf(0) }
    val records = remember(prefs, ResumeTick.value, consentRevision) {
        if (AiServices.isReady) ConsentStore.rows(AiServices.store, AiServices.settings) else emptyList()
    }
    var confirmRevoke by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf<ClearTarget?>(null) }
    var cleared by rememberSaveable { mutableStateOf(setOf<String>()) }
    var welcome by remember { mutableStateOf(false) }
    val context = LocalContext.current
    Page(stringResource(R.string.privacy_title), onBack) {
        Group(footer = stringResource(R.string.privacy_policy_offline_footer)) {
            SettingRow(stringResource(R.string.privacy_policy), onClick = { push(Route.PrivacyPolicy) })
        }
        Group(header = stringResource(R.string.privacy_consent_header)) {
            SettingRow(
                stringResource(R.string.privacy_status), chevron = false,
                value = stringResource(if (agreed) R.string.privacy_agreed else R.string.privacy_not_agreed_basic),
            )
            if (agreed) {
                RowDivider()
                SettingRow(stringResource(R.string.privacy_agreed_version), chevron = false, value = agreedVersionText(prefs))
            }
        }
        if (agreed) {
            Group(footer = stringResource(R.string.privacy_revoke_footer)) {
                ActionRow(stringResource(R.string.privacy_revoke), destructive = true) { confirmRevoke = true }
            }
        } else {
            Group(footer = stringResource(R.string.privacy_read_agree_footer)) {
                ActionRow(stringResource(R.string.privacy_read_agree), bold = true) { welcome = true }
            }
        }
        // 按接口地址的发送确认（键盘里首次发送前那张卡、测试连接后的确认框），隐私政策写了可以在这里撤回。
        if (agreed || records.isNotEmpty()) {
            Group(header = stringResource(R.string.privacy_ai_sending),
                footer = if (records.isEmpty()) L("文字只会发送到你同意的地址。下次用 AI 时会先问你。", "Text is only sent to addresses you've allowed. You'll be asked the next time you use AI.", "文章は許可したアドレスにだけ送信されます。次に AI を使うときに確認します。")
                    else L("文字只会发送到你同意的地址。撤回后，下次用到它时会先问你。", "Text is only sent to addresses you've allowed. After you withdraw one, you'll be asked before it's used again.", "文章は許可したアドレスにだけ送信されます。撤回すると、次に使うときに確認します。"),
            ) {
                if (records.isEmpty()) SettingRow(L("没有已同意的地址", "No allowed addresses", "許可したアドレスはありません"), chevron = false)
                records.forEachIndexed { index, record ->
                    if (index > 0) RowDivider()
                    val endpoint = record.endpoint
                    val use = when (record.use) {
                        ConsentStore.Use.POLISH -> L("用于润色", "Used for Polish", "「整える」で使用")
                        ConsentStore.Use.ANSWER -> L("用于问答", "Used for Q&A", "「質問」で使用")
                        ConsentStore.Use.BOTH -> L("用于润色和问答", "Used for Polish and Q&A", "「整える」と「質問」で使用")
                        ConsentStore.Use.UNUSED -> L("现在没在用", "Not in use", "現在は未使用")
                    }
                    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
                    val date = record.date?.let {
                        val style = if (locale.language == "en") java.text.DateFormat.MEDIUM else java.text.DateFormat.LONG
                        val day = java.text.DateFormat.getDateInstance(style, locale).format(Date((it * 1000).toLong()))
                        L("${day}同意", day, "${day}に許可")
                    }
                    androidx.compose.foundation.layout.BoxWithConstraints(
                        Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                    ) {
                        val stack = maxWidth < 300.dp || androidx.compose.ui.platform.LocalDensity.current.fontScale >= 1.3f ||
                            endpoint.length > 28
                        val address: @Composable (Modifier) -> Unit = { modifier ->
                            Column(modifier) {
                                Text(endpoint, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                    style = MaterialTheme.typography.bodyMedium)
                                Text(listOfNotNull(use, date).joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        val withdraw: @Composable () -> Unit = {
                            TextButton(
                                modifier = Modifier.semantics { contentDescription = L("撤回 $endpoint", "Withdraw $endpoint", "撤回 $endpoint") },
                                onClick = { ConsentStore.revoke(AiServices.store, endpoint); consentRevision++ },
                            ) { Text(L("撤回", "Withdraw", "撤回"), color = EnclaveColors.red) }
                        }
                        if (stack) {
                            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
                                address(Modifier.fillMaxWidth().padding(end = 10.dp))
                                withdraw()
                            }
                        } else {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                address(Modifier.weight(1f))
                                withdraw()
                            }
                        }
                    }
                }
            }
        }
        Group(header = stringResource(R.string.privacy_local_data), footer = stringResource(R.string.privacy_local_data_footer)) {
            ClearTarget.entries.forEachIndexed { i, target ->
                if (i > 0) RowDivider()
                val done = target.name in cleared
                SettingRow(
                    stringResource(clearTitle(target)), chevron = false,
                    titleColor = if (done) MaterialTheme.colorScheme.onSurfaceVariant else EnclaveColors.red,
                    value = if (done) stringResource(R.string.privacy_cleared) else null,
                    onClick = if (done) null else ({ confirmClear = target }),
                )
            }
        }
    }
    if (confirmRevoke) {
        AlertDialog(
            onDismissRequest = { confirmRevoke = false },
            title = { Text(stringResource(R.string.privacy_revoke_confirm_title)) },
            text = { Text(stringResource(R.string.privacy_revoke_confirm_message)) },
            confirmButton = { TextButton(onClick = { PrivacyConsent.revoke(); confirmRevoke = false }) { Text(stringResource(R.string.privacy_revoke), color = EnclaveColors.red) } },
            dismissButton = { TextButton(onClick = { confirmRevoke = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    val clearHistory = rememberHistoryRemoval { cleared = cleared + ClearTarget.HISTORY.name }
    confirmClear?.let { target ->
        if (target == ClearTarget.HISTORY) {
            ClearHistoryDialog({ confirmClear = null }, clearHistory)
            return@let
        }
        AlertDialog(
            onDismissRequest = { confirmClear = null },
            text = { Text(stringResource(clearConfirm(target))) },
            confirmButton = {
                TextButton(onClick = {
                    clearData(context, target)
                    cleared = cleared + target.name
                    confirmClear = null
                }) { Text(stringResource(R.string.privacy_clear), color = EnclaveColors.red) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    if (welcome) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { welcome = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
        ) {
            PrivacyWelcomeScreen(onDone = { welcome = false }, openPolicy = { welcome = false; push(Route.PrivacyPolicy) })
        }
    }
}

private fun clearTitle(target: ClearTarget) = when (target) {
    ClearTarget.STATS -> R.string.privacy_clear_stats
    ClearTarget.HISTORY -> R.string.privacy_clear_history
    ClearTarget.LEARNING -> R.string.privacy_clear_learning
    ClearTarget.CLIPBOARD -> R.string.privacy_clear_clipboard
}

private fun clearConfirm(target: ClearTarget) = when (target) {
    ClearTarget.STATS -> R.string.privacy_clear_stats_confirm
    ClearTarget.HISTORY -> R.string.privacy_clear_history_confirm
    ClearTarget.LEARNING -> R.string.privacy_clear_learning_confirm
    ClearTarget.CLIPBOARD -> R.string.privacy_clear_clipboard_confirm
}

private val clearScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/** 清除本机的一类记录（iOS PrivacyView 的四个红字按钮）。 */
private fun clearData(context: Context, target: ClearTarget) {
    when (target) {
        ClearTarget.STATS -> {
            // 常用词「本周上屏」的次数也是使用统计（iOS clearStats 清的 DailyStats 里有 word.commit、word.text.*）。
            cn.enclavekb.enclave.words.WordUsage.clear()
            // 首页的每天次数和接口页的「最近 20 次」一起清（iOS UsageStats.clearStats）。
            if (AiServices.isReady) cn.enclavekb.enclave.ai.UsageStats.clearStats(AiServices.store)
        }
        ClearTarget.HISTORY -> return // 等待独立历史删除回执。
        ClearTarget.LEARNING -> clearScope.launch { clearLearning() }
        ClearTarget.CLIPBOARD -> ClipboardRecords.clear()
    }
}

/** 拼音学习记录是用户目录里的 *.userdb（LevelDB 文件夹），删掉后引擎下次启动重新建；先停引擎，部署、备份恢复期间等它们做完。 */
private suspend fun clearLearning() = cn.enclavekb.enclave.backup.LearnedWords.clear(cn.enclavekb.enclave.Deploy.deployer)

@Composable
private fun agreedVersionText(prefs: androidx.datastore.preferences.core.Preferences): String {
    val version = stringResource(R.string.privacy_version_n, PrivacyConsent.agreedVersion(prefs).toString())
    val at = PrivacyConsent.agreedAt(prefs) ?: return version
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    // 只写月和日，同 iOS Loc.monthDay：「安卓第 1 版 · 12月8日」。
    val pattern = android.text.format.DateFormat.getBestDateTimePattern(locale, "MMMd")
    return version + " · " + java.text.SimpleDateFormat(pattern, locale).format(Date(at))
}

// MARK: 隐私政策全文（iOS PrivacyPolicyView）

/** 隐私政策的离线全文（iOS PrivacyPolicyView）：顶上中文 / English / 日本語切换，默认跟 App 语言；正文在 assets/privacy/policy-<语言>.md（05 定稿的安卓第 1 版，以中文为准）。 */
@Composable
fun PrivacyPolicyScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val appLanguage = androidx.compose.ui.platform.LocalConfiguration.current.locales[0].language
    var language by rememberSaveable { mutableStateOf(if (appLanguage in PrivacyPolicyText.languages) appLanguage else "zh") }
    val blocks = remember(language) { PolicyBlock.parse(PrivacyPolicyText.load(context, language)) }
    Page(stringResource(R.string.privacy_policy), onBack) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
            Segmented(PrivacyPolicyText.languages, language, {
                when (it) {
                    "en" -> "English"
                    "ja" -> "日本語"
                    else -> "中文"
                }
            }) { language = it }
        }
        Surface(Modifier.fillMaxWidth().padding(16.dp), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(PrivacyPolicyText.title(language), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text(PrivacyPolicyText.versionLine(language), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                blocks.forEach { it.Content() }
            }
        }
    }
}

object PrivacyPolicyText {
    val languages = listOf("zh", "en", "ja")

    /** 和 iOS LegalInfo 同一份：中文政策写中文姓名。 */
    private const val DEVELOPER_ZH = "秦耕耘"
    private const val DEVELOPER = "Gengyun Qin"
    const val EMAIL = "cvbk.qin@gmail.com"

    fun load(context: Context, language: String): String {
        val lang = if (language in languages) language else "zh"
        val text = runCatching { context.assets.open("privacy/policy-$lang.md").bufferedReader().use { it.readText() } }.getOrDefault("")
        return text.replace("{developer}", if (lang == "zh") DEVELOPER_ZH else DEVELOPER).replace("{email}", EMAIL)
    }

    fun title(language: String) = when (language) {
        "en" -> "Enclave (Android) Privacy Policy"
        "ja" -> "Enclave（Android 版）プライバシーポリシー"
        else -> "飞地输入法（安卓版）" + noBreak("隐私政策")
    }

    /** 「安卓第 1 版」；生效日期发布时由 05 填进正文。 */
    fun versionLine(language: String) = when (language) {
        "en" -> "Version: Android ${PrivacyConsent.CURRENT_VERSION}"
        "ja" -> "バージョン：Android 第 ${PrivacyConsent.CURRENT_VERSION} 版"
        else -> "版本：安卓第 ${PrivacyConsent.CURRENT_VERSION} 版"
    }
}

/** 把隐私政策的 Markdown 拆成标题和段落；段落里的 **加粗** 照样加粗。 */
private sealed interface PolicyBlock {
    data class Heading(val text: String) : PolicyBlock
    data class Subheading(val text: String) : PolicyBlock
    data class Paragraph(val text: AnnotatedString) : PolicyBlock

    @Composable
    fun Content() {
        when (this) {
            is Heading -> Text(text, Modifier.padding(top = 6.dp), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            is Subheading -> Text(text, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
            is Paragraph -> Text(text, fontSize = 14.sp, lineHeight = 21.sp)
        }
    }

    companion object {
        fun parse(markdown: String): List<PolicyBlock> = markdown.split(Regex("\n\\s*\n")).mapNotNull { chunk ->
            val trimmed = chunk.trim()
            when {
                trimmed.isEmpty() -> null
                trimmed.startsWith("### ") -> Subheading(trimmed.removePrefix("### "))
                trimmed.startsWith("## ") -> Heading(trimmed.removePrefix("## "))
                trimmed.startsWith("# ") -> Heading(trimmed.removePrefix("# "))
                else -> Paragraph(bold(trimmed))
            }
        }

        private fun bold(text: String): AnnotatedString = buildAnnotatedString {
            text.split("**").forEachIndexed { i, part ->
                if (i % 2 == 1) withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(part) } else append(part)
            }
        }
    }
}
