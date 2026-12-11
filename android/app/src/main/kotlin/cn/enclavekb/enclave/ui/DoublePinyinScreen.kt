package cn.enclavekb.enclave.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import cn.enclavekb.enclave.R
import cn.enclavekb.enclave.rime.RimeDeployer
import cn.enclavekb.enclave.settings.DoublePinyin
import cn.enclavekb.enclave.settings.DoublePinyinHintMode
import cn.enclavekb.enclave.settings.PrefKeys
import cn.enclavekb.enclave.settings.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import cn.enclavekb.enclave.logic.pinyin.DoublePinyin as SchemeRules

/**
 * 双拼方案（iOS SettingsView.swift 的 DoublePinyinView，设计稿 SP5）：「打法」选了双拼，键盘页多一行进来。
 * 方案 → 键上提示 → 键盘预览 → 零声母 → 分享键位图（SP8，KeymapPoster）→ 练习（07-4 的双拼练习）→ 输入（也认全拼）。
 * 换方案、开关「也认全拼」由 EnclaveApplication 收设置变化自动重新部署词库；键上提示只是键盘怎么画
 * （键盘读同一个 doublePinyinHintMode），不用部署。
 */
@Composable
fun DoublePinyinScreen(onBack: () -> Unit, push: (Route) -> Unit) {
    val settings by Prefs.settings.collectAsState()
    Page(stringResource(R.string.kb_double_scheme), onBack) {
        val current = settings.doublePinyin
        val rules = current?.let { SchemeRules.fromId(it.raw) }
        if (current == null || rules == null) {
            // 页面开着时在别处换回了全拼（恢复备份之类）：这一页没东西可设。
            Note(stringResource(R.string.dp_off_note))
            return@Page
        }
        val mode = settings.doublePinyinHintMode

        Group(
            header = stringResource(R.string.dp_scheme_header),
            footer = listOfNotNull(stringResource(R.string.dp_scheme_footer), deployStatusLine()).joinToString("\n"),
        ) {
            DoublePinyin.entries.forEachIndexed { i, scheme ->
                if (i > 0) RowDivider()
                CheckRow(schemeTitle(scheme), checked = scheme == current) { chooseScheme(scheme) }
            }
        }

        Group(header = stringResource(R.string.dp_hints), footer = hintFooter(mode)) {
            SegmentedRow(null) {
                Segmented(DoublePinyinHintMode.entries, mode, { hintTitle(it) }) { Prefs.setSettings("doublePinyinHintMode", it) }
            }
        }

        Group(header = stringResource(R.string.dp_preview), footer = stringResource(R.string.dp_preview_footer)) {
            val description = stringResource(R.string.dp_preview_description, schemeTitle(current))
            DoublePinyinPreview(rules, mode, Modifier.clearAndSetSemantics { contentDescription = description })
        }

        Group {
            ZeroInitialCard(rules)
        }

        Group(footer = stringResource(R.string.dp_share_footer)) {
            ShareKeymapRow(rules, schemeTitle(current))
        }

        // 练习（iOS 放在分享键位图下面、输入上面）：这一行是 07-4 的，右边自己写最近一次的正确率。
        Group(header = stringResource(R.string.dp_practice_section)) {
            DoublePinyinPracticeRow { push(Route.DoublePinyinPractice) }
        }

        Group(header = stringResource(R.string.dp_input), footer = stringResource(R.string.dp_mix_footer)) {
            SwitchRow(stringResource(R.string.dp_mix), settings.doublePinyinMixFull, stringResource(R.string.dp_mix_sub)) {
                Prefs.setSettings("doublePinyinMixFull", it)
            }
        }
    }
}

/**
 * 「分享键位图」（iOS shareKeymap）：当前方案、当前深浅色的键位图在后台画好、存成 PNG，再弹系统分享面板。
 * 画图要零点几秒，画的时候这一行不能再点。画不出来（极少见，比如缓存满了）就不弹，和 iOS 一样不提示。
 */
@Composable
private fun ShareKeymapRow(rules: SchemeRules, title: String) {
    val context = LocalContext.current
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    val color = MaterialTheme.colorScheme.primary
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = !busy) {
                busy = true
                scope.launch {
                    val file = runCatching { withContext(Dispatchers.Default) { KeymapPoster.write(context, rules, title, dark) } }.getOrNull()
                    busy = false
                    if (file != null) runCatching { KeymapPoster.share(context, file) }
                }
            }
            .padding(horizontal = 16.dp, vertical = 15.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_share), contentDescription = null, Modifier.size(20.dp), tint = color)
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.dp_share_keymap), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = color)
    }
}

/** 换方案（iOS apply）：记成「最近选的」，再写设置；写了设置会自动重新部署。 */
private fun chooseScheme(scheme: DoublePinyin) {
    Prefs.launchEdit { it[PrefKeys.doublePinyinLastScheme] = scheme.raw }
    if (scheme != Prefs.currentSettings().doublePinyin) Prefs.setSettings("doublePinyin", scheme)
}

/** 「打法」切全拼 / 双拼（iOS doubleOn）：切回全拼前记下当前方案，再切双拼时还是它。 */
fun setDoublePinyinOn(on: Boolean) {
    val current = Prefs.currentSettings().doublePinyin
    val next = if (on) lastDoublePinyin() else null
    if (next == current) return
    current?.let { c -> Prefs.launchEdit { it[PrefKeys.doublePinyinLastScheme] = c.raw } }
    Prefs.setSettings("doublePinyin", next)
}

/** 最近选的双拼方案（iOS DoublePinyin.lastChosen），没选过是小鹤。界面传收着的 prefs，改了跟着变。 */
fun lastDoublePinyin(prefs: Preferences = Prefs.snapshot): DoublePinyin =
    DoublePinyin.entries.firstOrNull { it.raw == prefs[PrefKeys.doublePinyinLastScheme] } ?: DoublePinyin.FLYPY

/** 「你好」在这个方案里怎么打（「打法」脚注里的例子）。 */
fun niHaoCode(scheme: DoublePinyin): String =
    SchemeRules.fromId(scheme.raw)?.let { rules -> listOf("ni", "hao").mapNotNull(rules::code).joinToString("") }.orEmpty()

/** 部署失败的说明，按 App 语言（iOS RimeDeployer 失败时的文字：编译失败，或者带错误码、提醒看剩余空间）。 */
@Composable
fun deployFailureText(failed: RimeDeployer.State.Failed): String =
    failed.code?.let { stringResource(R.string.deploy_error_code, it) } ?: stringResource(R.string.deploy_compile_failed)

/** 换了打法或方案要重新部署词库：部署中、失败时在脚注里说一句（iOS DictionaryDeployStatus），平时没有。 */
@Composable
fun deployStatusLine(): String? {
    val deploy by RimeDeployer.state.collectAsState()
    return when (val d = deploy) {
        is RimeDeployer.State.Copying, RimeDeployer.State.Building -> stringResource(R.string.deploy_running)
        is RimeDeployer.State.Failed -> deployFailureText(d)
        else -> null
    }
}

/** 方案全名：小鹤双拼 / 自然码（iOS DoublePinyin.title）。 */
@Composable
fun schemeTitle(scheme: DoublePinyin) = stringResource(if (scheme == DoublePinyin.FLYPY) R.string.dp_flypy_title else R.string.dp_ziranma)

/** 方案短名：小鹤 / 自然码（iOS shortTitle）。 */
@Composable
fun schemeShortTitle(scheme: DoublePinyin) = stringResource(if (scheme == DoublePinyin.FLYPY) R.string.dp_flypy else R.string.dp_ziranma)

@Composable
private fun hintTitle(mode: DoublePinyinHintMode) = stringResource(
    when (mode) {
        DoublePinyinHintMode.OFF -> R.string.dp_hint_off
        DoublePinyinHintMode.FIXED -> R.string.dp_hint_fixed
        DoublePinyinHintMode.DYNAMIC -> R.string.dp_hint_dynamic
    },
)

/** 键上提示的脚注随档位变（SP5）。 */
@Composable
private fun hintFooter(mode: DoublePinyinHintMode) = stringResource(
    when (mode) {
        DoublePinyinHintMode.OFF -> R.string.dp_hint_footer_off
        DoublePinyinHintMode.FIXED -> R.string.dp_hint_footer_fixed
        DoublePinyinHintMode.DYNAMIC -> R.string.dp_hint_footer_dynamic
    },
)

private val PREVIEW_ROWS = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
private val RETROFLEX = setOf("zh", "ch", "sh")

/**
 * 键盘预览（iOS DoublePinyinPreview）：灰底上四排白键。开着提示时每个键都是「小字 + 贴下边的字母」，没有小字的键
 * （a、e）上面空着，和键盘里一样；「跟着按键变」画的是该按声母时的样子（只有 zh / ch / sh）。
 */
@Composable
private fun DoublePinyinPreview(rules: SchemeRules, mode: DoublePinyinHintMode, modifier: Modifier = Modifier) {
    val hints = when (mode) {
        DoublePinyinHintMode.OFF -> null
        DoublePinyinHintMode.FIXED -> rules.hints(SchemeRules.HintPhase.All)
        DoublePinyinHintMode.DYNAMIC -> rules.hints(SchemeRules.HintPhase.Initial)
    }
    // 照 iOS：键是 systemBackground、底是 systemGray4。浅色白键 #D1D1D6 底（02 复查 r6：用页面底色当键，键和底分不出来）；
    // 深色黑键灰底，用主题色就对。
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val keyFill = if (dark) MaterialTheme.colorScheme.surface else Color.White
    val board = if (dark) MaterialTheme.colorScheme.surfaceContainerHighest else Color(0xFFD1D1D6)
    Column(
        modifier
            .fillMaxWidth()
            .padding(12.dp)
            .background(board, RoundedCornerShape(12.dp))
            .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        for (row in PREVIEW_ROWS) {
            Row(
                Modifier.fillMaxWidth().height(44.dp).padding(horizontal = if (row.length == 9) 14.dp else 0.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (row.length == 7) PreviewKey("⇧", keyFill, Modifier.width(34.dp))
                for (letter in row) PreviewLetter(letter, hints?.let { it[letter].orEmpty() }, keyFill, Modifier.weight(1f))
                if (row.length == 7) PreviewKey("⌫", keyFill, Modifier.width(34.dp))
            }
        }
        Row(Modifier.fillMaxWidth().height(44.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            PreviewKey("123", keyFill, Modifier.width(40.dp))
            PreviewKey("中/英", keyFill, Modifier.width(40.dp))
            PreviewKey(stringResource(R.string.dp_preview_space), keyFill, Modifier.weight(1f))
            PreviewKey(stringResource(R.string.dp_preview_go), MaterialTheme.colorScheme.primary, Modifier.width(80.dp), MaterialTheme.colorScheme.onPrimary)
        }
    }
}

@Composable
private fun PreviewKey(label: String, fill: Color, modifier: Modifier, color: Color = MaterialTheme.colorScheme.onSurface) {
    Box(modifier.fillMaxHeight().background(fill, RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
        Text(label, fontSize = 14.sp, color = color, maxLines = 1)
    }
}

/** 一个字母键；lines 为 null 是没开提示（只写字母，居中）。 */
@Composable
private fun PreviewLetter(letter: Char, lines: List<String>?, fill: Color, modifier: Modifier) {
    Box(modifier.fillMaxHeight().background(fill, RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
        if (lines == null) {
            Text(letter.toString(), fontSize = 19.sp, color = MaterialTheme.colorScheme.onSurface)
            return@Box
        }
        Column(Modifier.fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.padding(top = 2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                for (line in lines) {
                    val initial = line in RETROFLEX
                    Text(
                        line,
                        fontSize = 7.sp,
                        lineHeight = 8.sp,
                        fontWeight = if (initial) FontWeight.Bold else FontWeight.Medium,
                        color = if (initial) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            Text(
                letter.toString(),
                Modifier.padding(bottom = 3.dp),
                fontSize = 17.sp,
                lineHeight = 18.sp,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

/**
 * 零声母卡（iOS ZeroInitialCard，SP5 ②）：12 个字排 4 列，每格「字 + 两颗小键帽」；
 * 分隔线下面灰字写另一种按法（首字母 + 韵母键）和 j q x y 后的 ü 打 v。
 */
@Composable
private fun ZeroInitialCard(rules: SchemeRules) {
    val examples = rules.zeroInitialExamples
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(stringResource(R.string.dp_zero_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.dp_zero_sub), style = MaterialTheme.typography.bodySmall, color = secondary)
        }
        // 一格要 66dp 左右（字 + 两颗键帽）：窄屏（320dp）排 4 列会把第二颗键帽挤掉，改排 3 列。
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = if ((maxWidth - 8.dp * 3) / 4 >= 66.dp) 4 else 3
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (chunk in examples.chunked(columns)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (example in chunk) {
                            Row(
                                Modifier
                                    .weight(1f)
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(8.dp))
                                    .padding(horizontal = 7.dp, vertical = 7.dp)
                                    .clearAndSetSemantics { contentDescription = "${example.example} ${example.code}" },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(example.example, fontSize = 16.sp, color = MaterialTheme.colorScheme.onSurface)
                                Spacer(Modifier.weight(1f).widthIn(min = 2.dp))
                                for (key in example.code) MiniKeycap(key)
                            }
                        }
                        repeat(columns - chunk.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        val separator = stringResource(R.string.dp_list_separator).let { if (it == ",") ", " else it }
        val alternates = examples.flatMap { e -> e.alternates.map { it to e.syllable } }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(pairsText(stringResource(R.string.dp_zero_alternates), alternates, separator), style = MaterialTheme.typography.bodySmall, color = secondary)
            Text(pairsText(stringResource(R.string.dp_zero_v), listOf("jv" to "ju", "xv" to "xu"), separator), style = MaterialTheme.typography.bodySmall, color = secondary)
        }
    }
}

/** 小键帽：浅底圆角、等宽粗体字母（iOS MiniKeycap）。 */
@Composable
private fun MiniKeycap(letter: Char) {
    Box(
        Modifier
            .padding(start = 2.dp)
            .widthIn(min = 14.dp)
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(4.dp))
            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(4.dp))
            .padding(horizontal = 2.dp, vertical = 1.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(letter.toString(), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurface)
    }
}

/**
 * 「也可以按「首字母 + 韵母键」：ad=ai、aj=an。」：template 里的 %1$s 换成一串「键=音节」，键加粗等宽、主文字色。
 * 句子整句放在一条字符串里（标点、空格跟着语言走），这里只拆开 %1$s 两边。
 */
@Composable
private fun pairsText(template: String, items: List<Pair<String, String>>, separator: String): AnnotatedString {
    val strong = SpanStyle(fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurface)
    val before = template.substringBefore("%1\$s")
    val after = template.substringAfter("%1\$s", "")
    return buildAnnotatedString {
        append(before)
        items.forEachIndexed { i, (keys, syllable) ->
            if (i > 0) append(separator)
            withStyle(strong) { append(keys) }
            append("=$syllable")
        }
        append(after)
    }
}
