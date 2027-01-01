package cn.enclavekb.enclave.aiapp

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.enclavekb.enclave.R
import cn.enclavekb.enclave.ai.AIHistory
import cn.enclavekb.enclave.ai.AIHistoryEntry
import cn.enclavekb.enclave.ai.HistoryBrowser
import cn.enclavekb.enclave.ai.StyleLibrary
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import cn.enclavekb.enclave.ai.AiConfig
import cn.enclavekb.enclave.ai.AiSettings
import cn.enclavekb.enclave.ai.ChatMessage
import cn.enclavekb.enclave.ai.ConsentStore
import cn.enclavekb.enclave.ai.KeyAccounts
import cn.enclavekb.enclave.ai.L
import cn.enclavekb.enclave.ai.LLMClient
import cn.enclavekb.enclave.ai.LLMFailure
import cn.enclavekb.enclave.ai.ModelList
import cn.enclavekb.enclave.ai.ResultKeyAction
import cn.enclavekb.enclave.ai.SavedApi
import cn.enclavekb.enclave.ai.StylePreset
import cn.enclavekb.enclave.ai.UsageStats
import cn.enclavekb.enclave.ai.WebSearch
import cn.enclavekb.enclave.ai.WebSearchMode
import cn.enclavekb.enclave.ai.WebSearchProbe
import cn.enclavekb.enclave.settings.Prefs
import cn.enclavekb.enclave.ui.ActionRow
import cn.enclavekb.enclave.ui.CardText
import cn.enclavekb.enclave.ui.CheckRow
import cn.enclavekb.enclave.ui.Dot
import cn.enclavekb.enclave.ui.Group
import cn.enclavekb.enclave.ui.Note
import cn.enclavekb.enclave.ui.Page
import cn.enclavekb.enclave.ui.RowDivider
import cn.enclavekb.enclave.ui.Segmented
import cn.enclavekb.enclave.ui.SegmentedRow
import cn.enclavekb.enclave.ui.SettingRow
import cn.enclavekb.enclave.ui.SwitchRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive

/** AI 相关的二级页（MainActivity 的 enclave.route 用同样的名字）。 */
sealed interface AiRoute {
    data class Api(val answer: Boolean) : AiRoute
    data class Recent(val answer: Boolean) : AiRoute
    data class Style(val id: String, val answer: Boolean) : AiRoute
    data class HistoryDetail(val id: String) : AiRoute
    /** 新建（id 为 null）或编辑一条接口配置；commonUrls：一进来就打开「常用 API 地址」（截图用）。 */
    data class Editor(val answer: Boolean, val id: String?, val commonUrls: Boolean = false) : AiRoute
    data object HistorySettings : AiRoute
}

/** 现在的 AI 设置，跟着存储变。 */
@Composable
fun aiSettings(): AiSettings {
    val settings by Prefs.settings.collectAsState()
    return remember(settings) { AiSettings(settings.json) }
}

internal fun providerName(config: AiConfig) = config.providerName(AiServices.savedApis.name(config.baseURL, config.model))

// MARK: 接口和提示词

/**
 * 「接口和提示词」标签（iOS AITab）：顶上分段「接口 | 提示词」。
 * 接口：润色、问答各一组（正在用的配置、最近 20 次、在键盘上显示开关）→ 联网搜索 → 键盘里的 AI。
 * 提示词：润色风格、问答风格两组，点进去改，图钉固定到 AI 栏。
 */
/** 键盘里点「＋ 添加润色风格」打开 App 时直接停在「提示词」（iOS showAppHint(.prompts)）。用过一次就归零。 */
var aiTabStartSegment = 0

@Composable
fun AiTabScreen(push: (AiRoute) -> Unit, bottomBar: @Composable () -> Unit) {
    var segment by rememberSaveable { mutableIntStateOf(aiTabStartSegment.also { aiTabStartSegment = 0 }) }
    val settings = aiSettings()
    // 大标题上面的灰字「润色 DeepSeek · 问答 Kimi」（iOS pinnedTabTitle caption，02 对照第 15 条），两栏都显示。
    Page(L("接口和提示词", "API & Prompts", "API とプロンプト"), onBack = null, caption = caption(settings), bottomBar = bottomBar) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
            Segmented(listOf(0, 1), segment, { if (it == 0) L("接口", "API", "API") else L("提示词", "Prompts", "プロンプト") }) { segment = it }
        }
        if (segment == 0) ApiSegment(settings, push) else PromptsSegment(settings, push)
    }
}

/** 开关关掉时收起来的几行（iOS 列表里的行跟着开关出现、消失）：撑开、淡入，收起、淡出，约 0.35 秒。 */
@Composable
private fun Drawer(open: Boolean, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    androidx.compose.animation.AnimatedVisibility(
        open,
        enter = androidx.compose.animation.expandVertically(androidx.compose.animation.core.tween(350, easing = androidx.compose.animation.core.EaseInOut)) +
            androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(350, easing = androidx.compose.animation.core.EaseInOut)),
        exit = androidx.compose.animation.shrinkVertically(androidx.compose.animation.core.tween(350, easing = androidx.compose.animation.core.EaseInOut)) +
            androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(350, easing = androidx.compose.animation.core.EaseInOut)),
    ) {
        Column(content = content)
    }
}

/** 关着时这一块变淡到 38%、变灰、点不了；0.45 秒 easeInOut 过去（iOS opacity 0.38 + saturation 0）。 */
@Composable
private fun Modifier.offWhen(off: Boolean): Modifier {
    val k = androidx.compose.animation.core.animateFloatAsState(
        if (off) 1f else 0f, androidx.compose.animation.core.tween(450, easing = androidx.compose.animation.core.EaseInOut), label = "off",
    )
    return this
        .then(
            if (off) Modifier.pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial).changes.forEach { it.consume() }
                }
            } else Modifier,
        )
        .graphicsLayer { alpha = 1f - 0.62f * k.value }
        .drawWithContent {
            val s = 1f - k.value
            if (s >= 1f) {
                drawContent()
                return@drawWithContent
            }
            val matrix = androidx.compose.ui.graphics.ColorMatrix().apply { setToSaturation(s) }
            drawIntoCanvas { canvas ->
                canvas.saveLayer(
                    androidx.compose.ui.geometry.Rect(androidx.compose.ui.geometry.Offset.Zero, size),
                    androidx.compose.ui.graphics.Paint().apply { colorFilter = androidx.compose.ui.graphics.ColorFilter.colorMatrix(matrix) },
                )
                drawContent()
                canvas.restore()
            }
        }
        .then(if (off) Modifier.clearAndSetSemantics { disabled() } else Modifier)
}

@Composable
private fun ApiSegment(settings: AiSettings, push: (AiRoute) -> Unit) {
    val store = AiServices.store
    // 润色。「在键盘上显示润色键」关掉时这一组只剩这一行，上下几行收起来（C3，iOS apiSection，QB、QD、QE 抽屉）。
    Group(
        header = L("润色", "Polish", "整える"),
        footer = if (settings.polishEnabled) null else L("键盘上不显示润色键和帮回。", "The Polish key and Help Reply are hidden on the keyboard.", "キーボードに整えるキーと返信アシストを表示しません。"),
    ) {
        Drawer(settings.polishEnabled) {
            ConfigLink(settings, answer = false, push)
            RowDivider()
            RecentRow(answer = false, push)
            RowDivider()
            TestRow(settings, answer = false)
            RowDivider()
        }
        SwitchRow(L("在键盘上显示润色键", "Show Polish on the keyboard", "キーボードに「整える」を表示"), settings.polishEnabled) { AiServices.setBool("polishEnabled", it) }
        Drawer(settings.polishEnabled) {
        RowDivider()
        SwitchRow(
            L("复制后弹出帮回键", "Show Help Reply key after copying", "コピー後に返信アシストキーを表示"), settings.helpAuto,
            subtitle = L("刚复制别人的话时，问答键右边弹出「帮回」。关掉后，润色键换成帮回图标，输入框空着时点润色就是帮回。",
                "Right after you copy someone's message, a Help Reply key pops up next to the Ask key. When off, the Polish key shows the Help Reply icon instead, and tapping it with an empty field starts Help Reply.",
                "相手のメッセージをコピーした直後、質問キーの右に「返信」キーが出ます。オフにすると、整えるキーが返信アシストのアイコンに変わり、入力欄が空のときにタップすると返信アシストになります。"),
        ) {
            AiServices.setBool("helpAuto", it)
            AiServices.setBool("helpPinned", null)
        }
        }
    }
    // 问答
    Group(
        header = L("问答", "Q&A", "質問"),
        footer = if (settings.answerEnabled) null else L("键盘上不显示问答键。", "The Ask key is hidden on the keyboard.", "キーボードに質問キーを表示しません。"),
    ) {
        Drawer(settings.answerEnabled) {
            SwitchRow(L("和润色用同一个配置", "Same setup as Polish", "整えると同じ設定"), !settings.separateAnswer) { AiServices.setBool("separateAnswer", !it) }
            if (settings.separateAnswer) {
                RowDivider()
                ConfigLink(settings, answer = true, push)
                RowDivider()
                RecentRow(answer = true, push)
                RowDivider()
                TestRow(settings, answer = true)
            }
            RowDivider()
        }
        SwitchRow(L("在键盘上显示问答键", "Show Ask on the keyboard", "キーボードに「質問」を表示"), settings.answerEnabled) { AiServices.setBool("answerEnabled", it) }
    }
    // 联网搜索。问答关着时整组变淡到 38%、变灰、点不了，0.45 秒 easeInOut（C3，iOS webSearchSection）。
    val provider = settings.answerSearch
    val snapshot by Prefs.data.collectAsState()
    val available = remember(settings.answer, snapshot, cn.enclavekb.enclave.ui.ResumeTick.value) {
        settings.availableAnswerSearch(store) != null
    }
    val canChangeSearch = settings.answerEnabled && available
    Group(
        header = L("联网搜索", "Web Search", "ウェブ検索"),
        footer = if (!settings.answerEnabled) L("问答已关闭：上面的联网设置先不生效，打开后照旧。", "Q&A is off: these web settings don't apply until you turn it back on.", "質問はオフです。上のウェブ設定はオンに戻すまで効きません。")
        else if (provider != null && !available) L("上次测试没有联网。问答仍可使用，点「联网测试」可重新检测。", "The last test found no web access. Q&A still works. Tap Web search test to check again.", "前回のテストではウェブ検索ができませんでした。質問は引き続き使えます。「ウェブ検索テスト」で再確認できます。")
        else provider?.let { WebSearch.consentNote(it) } ?: L("现在的问答接口不支持联网搜索（Kimi、千问、智谱、混元支持）。", "The current Q&A API can't search the web (Kimi, Qwen, Zhipu and Hunyuan can).", "現在の質問用 API はウェブ検索に対応していません（Kimi、Qwen、Zhipu、Hunyuan は対応）。"),
    ) {
      Column(Modifier.offWhen(!settings.answerEnabled)) {
        Column(Modifier.offWhen(settings.answerEnabled && !available)) {
            var pendingWebMode by remember(settings.answer, canChangeSearch) { mutableStateOf<WebSearchMode?>(null) }
            SegmentedRow(L("问题需要最新信息时", "When a question needs fresh info", "最新情報が必要なとき")) {
                Segmented(listOf(WebSearchMode.ON, WebSearchMode.ASK, WebSearchMode.OFF), settings.webSearchMode ?: WebSearchMode.OFF, { it.title }) { mode ->
                    if (!canChangeSearch) return@Segmented
                    // 中国大陆从「禁止」改成可以联网，先确认；改回「禁止」不用（iOS StylesView webSearchSection）。
                    if (cn.enclavekb.enclave.Region.isMainland && mode != WebSearchMode.OFF && (settings.webSearchMode ?: WebSearchMode.OFF) == WebSearchMode.OFF) {
                        pendingWebMode = mode
                    } else {
                        AiServices.setString("webSearchMode", mode.raw)
                    }
                }
            }
            pendingWebMode?.let { mode -> WebSearchConfirm(provider, onDismiss = { pendingWebMode = null }) { AiServices.setString("webSearchMode", mode.raw) } }
            RowDivider()
            SegmentedRow(L("联网倾向", "How often to search", "検索する頻度")) {
                Segmented((0..4).toList(), settings.tendency, { "$it" }) { if (canChangeSearch) AiServices.setNumber("searchTendency", it) }
            }
        }
        if (provider != null) {
            RowDivider()
            androidx.compose.runtime.key(settings.answer) { ProbeRow(settings) }
        }
      }
    }
    // 键盘里的 AI
    var confirmLong by remember { mutableStateOf(false) }
    if (confirmLong) {
        AlertDialog(
            onDismissRequest = { confirmLong = false },
            title = { Text(L("打开「处理长文本」？", "Turn on Handle long text?", "「長い文章を扱う」をオンにしますか？")) },
            text = { Text(L("光标前后加起来不超过 200 字时，AI 会全部读取，光标后的也算。更长时读光标前约 200 字。文字越长，生成越慢、越容易改错，替换的范围也越大。替换前请先看一遍结果，不对可以撤销。",
                   "AI will read everything around the cursor, including text after it, if it's 200 characters or fewer. If it's longer, AI reads about 200 characters before the cursor. Longer text is slower, more likely to be changed by mistake, and Replace changes more at once. Check the result before replacing; you can undo.",
                   "カーソルの前後を合わせて 200 字以内なら、カーソルの後ろも含めてすべて読みます。それより長いときは、カーソル前の約 200 字を読みます。長いほど時間がかかり、誤って書き換えられやすく、置き換える範囲も広くなります。置き換える前に結果を確認してください。取り消しもできます。")) },
            confirmButton = { TextButton(onClick = {
                confirmLong = false
                AiServices.setBool("longText", true)
            }) { Text(L("打开", "Turn On", "オンにする")) } },
            dismissButton = { TextButton(onClick = { confirmLong = false }) { Text(L("取消", "Cancel", "キャンセル")) } },
        )
    }
    Group(header = L("键盘里的 AI", "AI on the Keyboard", "キーボードの AI"),
        footer = L("没选中文字时，光标前后加起来不超过 100 字就全部处理，光标后的也算。更长时只处理光标前约 100 字，按整句截取。打开「处理长文本」后，两处都按 200 字算。选中了文字，就只处理选中的。\n文字越长越慢、越容易改错，替换前请看一遍结果。替换只换送去处理的那一段，其余不动。要处理整段，先全选再点 ✨。",
                   "With nothing selected, AI handles everything around the cursor, including text after it, if it's 100 characters or fewer in total. If it's longer, AI handles only about 100 characters before the cursor, cut at whole sentences. With Handle long text on, both limits are 200. With text selected, AI handles only the selection.\nLonger text is slower and easier to get wrong, so check the result first. Replace only changes the part that was sent. To handle a whole passage, select it first, then tap ✨.",
                   "何も選択していないとき、カーソルの前後を合わせて 100 字以内なら、カーソルの後ろも含めてすべて処理します。それより長いときは、カーソル前の約 100 字だけを文単位で処理します。「長い文章を扱う」がオンのときは、どちらも 200 字になります。選択しているときは、選択した部分だけを処理します。\n長いほど遅く、誤りやすいので、置き換える前に結果を確認してください。置き換えは送った部分だけで、残りはそのままです。全体を処理するには、すべて選択してから ✨ をタップしてください。"),
    ) {
        // 右边灰字照 iOS resultKeySummary：「替换 · 上滑插入」（滑动方式固定滚轮·上滑，P1-4a）。
        SegmentedRow(null) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(L("回答卡左边的键", "Key next to the result", "結果の横のキー"), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Text(
                    "${settings.resultKeyPrimary.title} · ${L("上滑", "up: ", "上へ")}${settings.resultKeyPrimary.other.title}",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Segmented(ResultKeyAction.entries.toList(), settings.resultKeyPrimary, { it.title }) { AiServices.setString("resultKeyPrimary", it.raw) }
        }
        RowDivider()
        SwitchRow(
            L("处理长文本", "Handle long text", "長い文章を扱う"), settings.longText,
            subtitle = L("关着时，100 字以内全部读，更长时只读光标前约 100 字", "When off, reads all of it up to 100 characters. If longer, only about 100 before the cursor", "オフのとき：100 字以内はすべて、それより長いとカーソル前の約 100 字だけを読みます"),
        ) { if (it) confirmLong = true else AiServices.setBool("longText", false) }
        RowDivider()
        // 02 清单第 13 条：名字、说明照 iOS KeyboardAISection；系统关了动画（开发者选项、无障碍「移除动画」）时键盘自动走简化版（AiController.fullMotion）。
        SwitchRow(
            L("润色时的发光动画", "Glow while polishing", "整えるときの光るアニメーション"), settings.polishAnimation,
            subtitle = L("系统关了动画时自动关闭", "Turns off automatically when system animations are off", "システムのアニメーションがオフのときは自動でオフ"),
        ) { AiServices.setBool("polishAnimation", it) }
    }
}

private fun caption(s: AiSettings): String {
    // 关了润色或问答：两边各写各的（iOS StylesView.caption）。
    if (!s.polishEnabled || !s.answerEnabled) {
        val notSet = L("未配置", "not set up", "未設定")
        val polish = if (s.polishEnabled) L("润色 ", "Polish ", "整える ") + (if (s.polish.isConfigured) providerName(s.polish) else notSet)
        else L("润色已关闭", "Polish off", "整えるはオフ")
        val ask = if (!s.answerEnabled) L("问答已关闭", "Q&A off", "質問はオフ")
        else {
            val c = if (s.usesAnswerEndpoint) s.answer else s.polish
            L("问答 ", "Q&A ", "質問 ") + (if (!(s.separateAnswer && !s.usesAnswerEndpoint) && c.isConfigured) providerName(c) else notSet)
        }
        return "$polish · $ask"
    }
    if (!s.polish.isConfigured) return L("还没有配置接口", "No API set up yet", "API はまだ設定されていません")
    val main = providerName(s.polish)
    if (s.separateAnswer && !s.usesAnswerEndpoint) return L("润色 $main · 问答未配置", "Polish $main · Q&A not set up", "整える $main・質問は未設定")
    if (!s.usesAnswerEndpoint) return L("润色、问答都用 $main", "Polish & Q&A: $main", "整える・質問とも $main")
    val ask = providerName(s.answer)
    return L("润色 $main · 问答 $ask", "Polish $main · Q&A $ask", "整える $main・質問 $ask")
}

@Composable
private fun RecentRow(answer: Boolean, push: (AiRoute) -> Unit) {
    val recent = remember { UsageStats.recent(AiServices.store, answer) }
    val ok = recent.filter { it.ok }
    // 照 iOS recentRow（StylesView.swift:344，02 复查第 3 条）：两行，下面灰字「19 次成功 · 平均 1.0 秒」或「还没有调用记录」，右边最近 12 次的小柱。
    val average = if (ok.isEmpty()) null else ok.sumOf { it.ms }.toDouble() / ok.size / 1000
    var detail = if (recent.isEmpty()) L("还没有调用记录", "No requests yet", "まだ呼び出しはありません")
    else L("${ok.size} 次成功", "${ok.size} OK", "${ok.size} 回成功")
    if (average != null) {
        val a = "%.1f".format(average)
        detail += " · " + L("平均 $a 秒", "avg $a s", "平均 $a 秒")
    }
    SettingRow(
        L("最近 20 次", "Last 20 requests", "直近 20 回"),
        subtitle = detail,
        onClick = { push(AiRoute.Recent(answer)) },
        // 有记录时右边是小柱再加 ›（SettingRow 放了 trailing 就不画 ›，这里自己画，和别的行一样）。
        trailing = if (recent.isEmpty()) null else recentBars(recent.takeLast(12)),
    )
}

private fun recentBars(requests: List<UsageStats.Request>): @Composable () -> Unit = {
    Row(verticalAlignment = Alignment.CenterVertically) {
        MiniBars(requests)
        Icon(
            painterResource(R.drawable.ic_chevron_right),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
            modifier = Modifier.padding(start = 4.dp).size(20.dp),
        )
    }
}

/** 最近几次的小柱（iOS MiniBars）：宽 3、间距 2、高 18；成功的按耗时高低（4 秒顶满，最矮 5），失败的顶满；绿 / 橙（慢）/ 红。 */
@Composable
private fun MiniBars(requests: List<UsageStats.Request>) {
    val colors = RecentColors.current()
    Row(
        Modifier.height(18.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        for (r in requests) {
            val h = if (r.ok) maxOf(5f, minOf(r.ms / 4000f, 1f) * 18f) else 18f
            Box(Modifier.width(3.dp).height(h.dp).background(colors.of(r), RoundedCornerShape(1.5.dp)))
        }
    }
}

/** 最近几次的颜色（iOS RecentBars.green / orange / red）：成功绿、超过 3 秒橙、失败红，浅色深色各一套。按 App 自己的深浅色。 */
private class RecentColors(val green: Color, val orange: Color, val red: Color) {
    fun of(r: UsageStats.Request): Color = if (!r.ok) red else if (r.slow) orange else green

    companion object {
        private val light = RecentColors(Color(0xFF22A45D), Color(0xFFF59E0B), Color(0xFFE5484D))
        private val dark = RecentColors(Color(0xFF30D158), Color(0xFFFFB340), Color(0xFFFF6369))

        @Composable
        fun current(): RecentColors = if (MaterialTheme.colorScheme.background.luminance() < 0.5f) dark else light
    }
}

/**
 * 正在用的配置（iOS configRow）：配好了是名称、灰字「模型 · 地址」，右边状态点和「正常」；
 * 没配是灰字「还没有配置」、紫字「去配置」。点进接口页。
 */
@Composable
private fun ConfigLink(settings: AiSettings, answer: Boolean, push: (AiRoute) -> Unit) {
    val own = answer && settings.separateAnswer
    val config = if (own) settings.answer else settings.polish
    val configured = config.isConfigured
    val (status, color) = testStatus(settings, answer)
    androidx.compose.foundation.layout.Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { push(AiRoute.Api(answer)) }.padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            if (configured) {
                Text(currentSavedApi(settings, own)?.name ?: providerName(config), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                ModelHostLine(config.model, cn.enclavekb.enclave.ai.AiConfig.host(config.baseURL) ?: config.baseURL)
            } else {
                Text(L("还没有配置", "Not set up yet", "まだ設定されていません"), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(L("去配置", "Set up", "設定する"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            }
        }
        if (configured) {
            Spacer(Modifier.width(8.dp))
            Dot(color)
            Spacer(Modifier.width(5.dp))
            Text(status, style = MaterialTheme.typography.bodyMedium, color = color, maxLines = 1)
        }
        Text(" ›", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f))
    }
}

/** 「测试连接」：一行紫色文字按钮，没配置时变灰；状态写在上面配置那一行的右边。 */
@Composable
private fun TestRow(settings: AiSettings, answer: Boolean) {
    val scope = rememberCoroutineScope()
    val own = answer && settings.separateAnswer
    val configured = ApiTest.current(settings, answer).first.isConfigured
    val running = ApiTest.states[own] == ApiTest.State.Running
    val sender = rememberAppSend()
    // 没配置时灰字、点不了（iOS testRow .disabled；02 复查第 2 条）：灰度照新建配置页里的「测试连接」，比 ActionRow 默认的次要色更淡，
    // 一眼看出点不了。测试中照旧用 ActionRow 的次要色。
    val enabled = configured && !running
    Text(
        L("测试连接", "Test Connection", "接続テスト") + if (running) " …" else "",
        Modifier.fillMaxWidth()
            .then(if (enabled) Modifier.clickable {
                if (!AiPrivacy.allows()) return@clickable
                val (config, key) = ApiTest.current(settings, answer)
                sender.test(config, key, own)
            } else Modifier)
            .padding(horizontal = 16.dp, vertical = 15.dp),
        style = MaterialTheme.typography.bodyLarge,
        color = when {
            enabled -> MaterialTheme.colorScheme.primary
            !configured -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        },
    )
}

@Composable
private fun ProbeRow(settings: AiSettings) {
    val sender = rememberAppSend()
    val config = settings.answer
    var result by remember(config) { mutableStateOf(WebSearchProbe.stored(AiServices.store, config.baseURL, config.model)?.let { probeText(it) }) }
    var running by remember { mutableStateOf(false) }
    SettingRow(
        L("联网测试", "Web search test", "ウェブ検索テスト"),
        value = if (running) L("测试中…", "Testing…", "テスト中…") else result ?: L("还没测试", "Not tested", "未テスト"),
        onClick = if (running) null else (probe@{
            if (!AiPrivacy.allows()) return@probe
            val key = AiServices.answerKey(settings)
            sender.request(config, AppSend.Use.SEARCH, {
                val now = AiServices.settings
                now.answer == config && key == AiServices.answerKey(now)
            }) { valid ->
                running = true
                try {
                    val verdict = WebSearchProbe.run(config, key, AiServices.store, canSend = valid)
                    if (valid()) result = probeText(verdict)
                } catch (e: Exception) {
                    if (valid()) result = LLMFailure.of(e).title(providerName(config))
                } finally {
                    running = false
                }
            }
        }),
    )
}

private fun probeText(v: WebSearchProbe.Verdict) = if (v == WebSearchProbe.Verdict.ONLINE) L("能联网", "Can search", "検索できます") else L("没有联网", "No web access", "検索できません")

// MARK: 最近 20 次

@Composable
fun RecentRequestsScreen(answer: Boolean, onBack: () -> Unit) {
    // 旧 → 新（和存的一样）；按天分组时倒过来，新的在上。
    var list by remember { mutableStateOf(UsageStats.recent(AiServices.store, answer)) }
    var confirmClear by remember { mutableStateOf(false) }
    val limit = UsageStats.RECENT_LIMIT
    // 照 iOS RecentRequestsView（App/AIPageViews.swift:95，02 复查 #254）。
    val title = (if (answer) L("问答", "Q&A", "質問") else L("润色", "Polish", "整える")) + " · " + L("最近 $limit 次", "Last $limit", "直近 $limit 回")
    Page(title, onBack) {
        // 最上面一张卡：「12/14 成功   平均 1.5 秒   最慢 4.2 秒」和 20 根大柱；没有记录时只写一句灰字。
        Group {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (list.isEmpty()) {
                    Text(L("还没有调用记录", "No requests yet", "まだ呼び出しはありません"), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    RecentStatsText(list)
                    RecentBars(list, 46f)
                }
            }
        }
        // 按天分组（今天 / 昨天 / 12 月 6 日，和历史页一样）。
        list.asReversed().groupBy { historyDay(it.atMillis / 1000.0) }.forEach { (day, rows) ->
            Group(header = day) {
                rows.forEachIndexed { i, r ->
                    if (i > 0) RowDivider()
                    RecentRequestRow(r)
                }
            }
        }
        // 最下面：说明文字，再一行红字「清空记录」（没记录时灰、点不了），点了先确认。
        Text(
            L("只记时间、成功或失败、耗时、用的提示词和模型，不记你打的字和 AI 的回答（那些在「历史」里）。只存在这台手机上，润色、问答各留最近 $limit 次。",
                "Only the time, success or failure, duration, prompt and model are kept, never what you typed or the AI's reply (those are in History). Stored only on this phone; the last $limit for Polish and for Q&A.",
                "時刻・成否・所要時間・プロンプトとモデルだけを記録し、入力した文や AI の回答は記録しません（それは「履歴」にあります）。この端末にだけ保存し、整える・質問それぞれ直近 $limit 回です。"),
            Modifier.padding(start = 32.dp, end = 32.dp, top = 12.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Group {
            val enabled = list.isNotEmpty()
            Text(
                L("清空记录", "Clear", "記録を消去"),
                Modifier.fillMaxWidth()
                    .then(if (enabled) Modifier.clickable { confirmClear = true } else Modifier)
                    .padding(horizontal = 16.dp, vertical = 15.dp),
                style = MaterialTheme.typography.bodyLarge,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                color = if (enabled) Color(0xFFFF3B30) else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
            )
        }
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(L("清空最近 $limit 次？", "Clear the last $limit?", "直近 $limit 回を消去しますか？")) },
            text = {
                Text(if (answer) L("问答卡的统计和小柱从零开始。", "The Q&A card's stats and bars start over.", "質問カードの統計とバーはゼロから始まります。")
                else L("润色卡的统计和小柱从零开始。", "The Polish card's stats and bars start over.", "整えるカードの統計とバーはゼロから始まります。"))
            },
            confirmButton = {
                TextButton(onClick = {
                    UsageStats.clear(AiServices.store, answer)
                    list = emptyList()
                    confirmClear = false
                }) { Text(L("清空", "Clear", "消去"), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(L("取消", "Cancel", "キャンセル")) } },
        )
    }
}

/** 「12/14 成功   平均 1.5 秒   最慢 4.2 秒」（iOS RecentStatsText slowest）：14sp 一行，数字粗、主文字色，其余灰。 */
@Composable
private fun RecentStatsText(requests: List<UsageStats.Request>) {
    val ok = requests.filter { it.ok }
    val primary = MaterialTheme.colorScheme.onSurface
    val gray = MaterialTheme.colorScheme.onSurfaceVariant
    val sec = L(" 秒", " s", " 秒")
    val text = androidx.compose.ui.text.buildAnnotatedString {
        fun bold(t: String) = withStyle(androidx.compose.ui.text.SpanStyle(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, color = primary)) { append(t) }
        fun plain(t: String) = withStyle(androidx.compose.ui.text.SpanStyle(color = gray)) { append(t) }
        bold("${ok.size}")
        plain("/${requests.size} " + L("成功", "OK", "成功"))
        if (ok.isNotEmpty()) {
            plain(L("   平均 ", "   avg ", "   平均 "))
            bold("%.1f".format(ok.sumOf { it.ms }.toDouble() / ok.size / 1000))
            plain(sec)
            plain(L("   最慢 ", "   max ", "   最長 "))
            bold("%.1f".format(ok.maxOf { it.ms } / 1000.0))
            plain(sec)
        }
    }
    Text(text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/**
 * 20 根大柱（iOS RecentBars）：左旧右新，间距 4、圆角 2.5；成功的按耗时（4 秒顶满，最矮 28%），失败的顶满；
 * 不满 20 次时左边留空。下面一行小灰字「20 次前」「最新」。
 */
@Composable
private fun RecentBars(requests: List<UsageStats.Request>, height: Float) {
    val colors = RecentColors.current()
    val slots = UsageStats.RECENT_LIMIT
    val shown = requests.takeLast(slots)
    Column(
        Modifier.semantics(mergeDescendants = true) {
            contentDescription = L("最近 ${requests.size} 次调用", "Last ${requests.size} requests", "直近 ${requests.size} 回の呼び出し")
        },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(Modifier.fillMaxWidth().height(height.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.Bottom) {
            for (slot in 0 until slots) {
                val r = shown.getOrNull(slot - (slots - shown.size))
                if (r == null) {
                    Spacer(Modifier.weight(1f))
                } else {
                    val h = if (r.ok) maxOf(height * 0.28f, height * minOf(r.ms / 4000f, 1f)) else height
                    Box(Modifier.weight(1f).height(h.dp).background(colors.of(r), RoundedCornerShape(2.5.dp)))
                }
            }
        }
        Row(Modifier.fillMaxWidth()) {
            val faint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
            Text(L("$slots 次前", "$slots ago", "$slots 回前"), fontSize = 11.5.sp, color = faint, modifier = Modifier.weight(1f))
            Text(L("最新", "Latest", "最新"), fontSize = 11.5.sp, color = faint)
        }
    }
}

/**
 * 一次调用（iOS RecentRequestRow）：左边 18 的圆点（绿 ✓、较慢橙 ✓、失败红 !）；第一行时间 16sp 等宽数字，
 * 第二行 13sp 灰字「提示词 · 模型」或失败原因；右边耗时「1.0 秒」（较慢橙色），失败是红字「失败」。
 */
@Composable
private fun RecentRequestRow(r: UsageStats.Request) {
    val colors = RecentColors.current()
    val tabular = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum")
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(18.dp).clip(androidx.compose.foundation.shape.CircleShape).background(colors.of(r)), contentAlignment = Alignment.Center) {
            Icon(if (r.ok) cn.enclavekb.enclave.ime.ai.AiIcons.checkHeavy else cn.enclavekb.enclave.ime.ai.AiIcons.exclamation, null, Modifier.size(11.dp), tint = Color.White)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(historyTime(r.atMillis / 1000.0), fontSize = 16.sp, style = tabular)
            recentDetail(r)?.let {
                Text(it, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.width(8.dp))
        if (r.ok) {
            Text("%.1f".format(r.ms / 1000.0) + L(" 秒", " s", " 秒"), fontSize = 16.sp, style = tabular, color = if (r.slow) colors.orange else MaterialTheme.colorScheme.onSurface)
        } else {
            Text(L("失败", "Failed", "失敗"), fontSize = 16.sp, color = colors.red)
        }
    }
}

/** 「正式 · deepseek-flash · 较慢」「联网 · 搜索 2.1 秒」「超时：太久没有回应」「测试连接 · kimi-k2」（iOS RecentRequestRow.detail）。旧数据什么都没有就不写这一行。 */
internal fun recentDetail(r: UsageStats.Request): String? {
    val test = L("测试连接", "Connection test", "接続テスト")
    val parts = mutableListOf<String>()
    if (!r.ok) {
        parts += r.failureText
        if (r.test == true) parts += test
    } else {
        if (r.test == true) parts += test
        r.styleName?.let { parts += it }
        r.model?.takeIf { it.isNotEmpty() }?.let { parts += it }
        if (r.slow) parts += L("较慢", "slow", "遅め")
        r.webSearchMs?.let { search ->
            parts += L("联网", "web", "ウェブ")
            parts += L("搜索 ", "search ", "検索 ") + "%.1f".format(search / 1000.0) + L(" 秒", " s", " 秒")
        }
    }
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

// MARK: 提示词

@Composable
private fun PromptsSegment(settings: AiSettings, push: (AiRoute) -> Unit) {
    var sorting by rememberSaveable { mutableStateOf<Boolean?>(null) }
    StyleGroup(settings, false, push, sorting) { sorting = it }
    StyleGroup(settings, true, push, sorting) { sorting = it }
    if (sorting == null) DeletedStyles(settings)
}

@Composable
private fun StyleGroup(settings: AiSettings, answer: Boolean, push: (AiRoute) -> Unit,
                       sorting: Boolean?, change: (Boolean?) -> Unit) {
    val styles = if (answer) settings.answerStyles else settings.styles
    val selected = if (answer) settings.selectedAnswerStyle?.id else settings.selectedStyle?.id
    val title = if (answer) L("问答风格", "Answer Styles", "回答スタイル") else L("润色风格", "Polish Styles", "整えるスタイル")
    if (sorting == answer) {
        OrderEditor(title, styles, { change(null) }, answer = answer) { saveOrder(answer, it) }
        return
    }
    Group(
        header = title,
        footer = L("点名字左边选用，点右边的图钉固定到 AI 栏（最多 5 个），点行进去改。", "Tap the circle to use a style, the pin to put it on the AI bar (up to 5), or the row to edit.", "丸で選択、ピンで AI バーに固定（最大 5 つ）、行をタップで編集します。"),
    ) {
        styles.forEachIndexed { i, style ->
            if (i > 0) RowDivider()
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable { push(AiRoute.Style(style.id, answer)) }.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { AiServices.setString(if (answer) "selectedAnswerStyleID" else "selectedStyleID", style.id) }) {
                    Text(if (style.id == selected) "●" else "○", color = MaterialTheme.colorScheme.primary)
                }
                Column(Modifier.weight(1f)) {
                    Text(style.displayName, style = MaterialTheme.typography.bodyLarge)
                    val count = remember(settings, style.id, answer, cn.enclavekb.enclave.ui.ResumeTick.value) {
                        StyleLibrary.weekly(AiServices.store, answer, style.id)
                    }
                    Text(StyleCopy.week(count), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(style.prompt, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                val pinned = settings.isPinned(style.id)
                TextButton(onClick = { settings.togglePin(style.id)?.let { AiServices.set("pinnedStyleIDs", AiSettings.idsJson(it)) } }) {
                    Text(if (pinned) L("已固定", "Pinned", "固定中") else L("固定", "Pin", "固定"), color = if (pinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        RowDivider()
        if (styles.size > 1 && sorting == null) {
            ActionRow(StyleCopy.reorder) { change(answer) }
            RowDivider()
        }
        NewStyleEntry(answer, push)
    }
}

/** 只保存新建操作的 ID。等待时防连点，写入失败留在原页，重进不会误报已删除。 */
@Composable
private fun NewStyleEntry(answer: Boolean, push: (AiRoute) -> Unit) {
    var pending by rememberSaveable(answer) { mutableStateOf<String?>(null) }
    var failed by rememberSaveable(answer) { mutableStateOf(false) }
    val open by androidx.compose.runtime.rememberUpdatedState(push)
    LaunchedEffect(pending, answer) {
        val id = pending ?: return@LaunchedEffect
        val name = if (answer) L("新问答风格", "New answer style", "新しい回答スタイル") else L("新风格", "New style", "新しいスタイル")
        val ready = addBeforeOpen(StylePreset(id, name, ""), answer)
        pending = null
        failed = !ready
        if (ready) open(AiRoute.Style(id, answer))
    }
    if (failed) Text(L("出错了", "Something went wrong", "エラーが発生しました"),
        Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.error)
    ActionRow(if (answer) L("添加问答风格", "Add Answer Style", "回答スタイルを追加") else L("添加润色风格", "Add Polish Style", "整えるスタイルを追加"),
        enabled = pending == null) {
        if (pending == null) {
            failed = false
            pending = cn.enclavekb.enclave.ai.newId()
        }
    }
}

/** 润色和问答各自绑定当前记录，确认采用前候选不写入编辑框。 */
@Composable
fun StyleEditorScreen(id: String, answer: Boolean, onBack: () -> Unit) {
    val owner = rememberStyleEditorOwner()
    val settings = aiSettings()
    val styles = if (answer) settings.answerStyles else settings.styles
    val style = styles.firstOrNull { it.id == id }
    val title = if (answer) L("问答风格", "Answer Style", "回答スタイル") else L("润色风格", "Polish Style", "整えるスタイル")
    if (style == null) {
        Page(title, onBack) { Note(L("这条风格已经删掉了。", "This style was deleted.", "このスタイルは削除されました。")) }
        return
    }
    val editor = remember(style, answer) { owner.open(style, answer) }
    PromptEditorPage(title, editor, canDelete = styles.size > 1, onFinish = { delete ->
        owner.finish(editor, delete) { saved -> if (saved) onBack() }
    })
}

// MARK: 历史

/**
 * 历史标签（iOS HistoryTab R3）：顶上灰字「只存在这台手机上 · 保留 30 天」、搜索框、一行图例；
 * 记录开关、保留时间、清空都在右上角菜单进去的「历史记录设置」页。
 */
@Composable
fun HistoryTabScreen(push: (AiRoute) -> Unit, bottomBar: @Composable () -> Unit) {
    val history = AiServices.history
    var entries by remember { mutableStateOf<List<AIHistoryEntry>?>(null) }
    var category by rememberSaveable { mutableStateOf<AIHistoryEntry.Kind?>(null) }
    var used by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(tick) { entries = withContext(Dispatchers.IO) { AiServices.sessions.recover(); history.prune(); history.load() } }
    Page(
        L("历史", "History", "履歴"), onBack = null, caption = historyCaption(history), bottomBar = bottomBar,
        scrollContent = false,
        actions = {
            Box {
                TextButton(onClick = { menu = true }) { Text("⋯", fontSize = 22.sp, color = MaterialTheme.colorScheme.primary) }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem(text = { Text(L("历史记录设置", "History Settings", "履歴の設定")) }, onClick = { menu = false; push(AiRoute.HistorySettings) })
                    DropdownMenuItem(
                        text = { Text(L("清空全部历史", "Clear All History", "履歴をすべて消去"), color = MaterialTheme.colorScheme.error) },
                        enabled = !entries.isNullOrEmpty(), onClick = { menu = false; confirmClear = true },
                    )
                }
            }
        },
    ) {
        Box(
            Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().height(36.dp).clip(RoundedCornerShape(10.dp))
                .background(fieldFill()).padding(horizontal = 10.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            androidx.compose.foundation.text.BasicTextField(
                query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                decorationBox = { inner ->
                    SearchDecoration(query.isEmpty(), L("搜索原文和结果", "Search originals and results", "元の文と結果を検索"), MaterialTheme.typography.bodyLarge, inner)
                },
            )
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(selected = category == null, onClick = { category = null }, label = { Text(HistoryCopy.all) })
            AIHistoryEntry.Kind.entries.forEach { k ->
                FilterChip(selected = category == k, onClick = { category = k }, label = { Text(kindTitle(k)) },
                    leadingIcon = { KindSquare(k, 18) })
            }
        }
        SwitchRow(HistoryCopy.used, used) { used = it }
        val loaded = entries
        if (loaded != null) {
            val filter = HistoryBrowser.Filter(query, category, used)
            androidx.compose.runtime.key(filter) {
                HistoryResults(loaded, filter, push)
            }
        }
    }
    val clear = rememberHistoryRemoval { tick++ }
    if (confirmClear) ClearHistoryDialog({ confirmClear = false }, clear)
}

@Composable
internal fun HistoryResults(
    entries: List<AIHistoryEntry>, filter: HistoryBrowser.Filter, push: (AiRoute) -> Unit,
) {
    var limit by rememberSaveable { mutableIntStateOf(HistoryBrowser.PAGE_SIZE) }
    val page = remember(entries, filter, limit) { HistoryBrowser.page(entries, filter, limit) }
    if (page.count == 0) {
        Note(if (entries.isEmpty()) L("还没有记录。在键盘上用过润色、问答或帮回后会出现在这里。", "Nothing yet. Polish, Q&A and replies from the keyboard show up here.", "まだありません。キーボードで使った「整える」「質問」「返信」がここに表示されます。")
            else L("没有找到", "No results", "見つかりません"))
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        page.days().forEach { (day, rows) ->
            item(key = "day-$day") { Text(historyDay(day), Modifier.padding(horizontal = 26.dp, vertical = 8.dp),
                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            itemsIndexed(rows, key = { _, entry -> entry.id }) { index, entry ->
                Column(Modifier.padding(horizontal = 16.dp).background(MaterialTheme.colorScheme.surface)) {
                    if (index > 0) RowDivider()
                    HistoryRow(entry) { push(AiRoute.HistoryDetail(entry.id)) }
                }
            }
        }
        if (page.hasMore) item {
            ActionRow(HistoryCopy.more) { limit += HistoryBrowser.PAGE_SIZE }
        }
    }
}

private fun historyCaption(history: AIHistory): String {
    val here = L("只存在这台手机上", "Only on this phone", "この端末にだけ保存")
    if (!history.isEnabled || history.retention == AIHistory.Retention.FOREVER) return here
    return here + L(" · 保留 ", " · Kept ", " · 保存 ") + history.retention.title
}

/** 功能小方块（iOS HistoryFeatureIcon）：功能色底、圆角 1/4，白色图标（润色 ✦、问答问号气泡、帮回回复箭头）。 */
@Composable
private fun KindSquare(kind: AIHistoryEntry.Kind, size: Int) {
    val dark = isSystemInDarkTheme()
    val (color, icon) = when (kind) {
        AIHistoryEntry.Kind.POLISH -> Color(if (dark) 0xFF7D70F5 else 0xFF5B4BE8) to cn.enclavekb.enclave.ime.ai.AiIcons.sparkles
        AIHistoryEntry.Kind.ANSWER -> Color(if (dark) 0xFF0A84FF else 0xFF007AFF) to cn.enclavekb.enclave.ime.ai.AiIcons.ask
        AIHistoryEntry.Kind.REPLY -> Color(if (dark) 0xFF30B158 else 0xFF34A853) to cn.enclavekb.enclave.ime.ai.AiIcons.help
    }
    Box(Modifier.size(size.dp).clip(RoundedCornerShape((size / 4f).dp)).background(color), contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size((size * 0.6f).dp), tint = Color.White)
    }
}

private fun historyDay(seconds: Double): String {
    val day = java.time.Instant.ofEpochMilli((seconds * 1000).toLong()).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
    return historyDay(day)
}

private fun historyDay(day: java.time.LocalDate): String {
    val today = java.time.LocalDate.now()
    return when (day) {
        today -> L("今天", "Today", "今日")
        today.minusDays(1) -> L("昨天", "Yesterday", "昨日")
        else -> if (day.year != today.year) L("${day.year} 年 ${day.monthValue} 月 ${day.dayOfMonth} 日",
            day.format(java.time.format.DateTimeFormatter.ofPattern("MMM d, yyyy", java.util.Locale.ENGLISH)),
            "${day.year}年${day.monthValue}月${day.dayOfMonth}日")
        else L("${day.monthValue} 月 ${day.dayOfMonth} 日", day.format(java.time.format.DateTimeFormatter.ofPattern("MMM d", java.util.Locale.ENGLISH)), "${day.monthValue}月${day.dayOfMonth}日")
    }
}

private fun historyTime(seconds: Double): String =
    java.time.Instant.ofEpochMilli((seconds * 1000).toLong()).atZone(java.time.ZoneId.systemDefault()).toLocalTime()
        .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))

/**
 * 一条记录两行（iOS R3 HistoryRow）：左边 28 功能方块；第一行结果 + 时间；第二行灰字原文（问答「问：」、帮回「回：」，
 * 联网过的前面一个地球），右边「风格 · N 版」和状态：已替换（绿 ⇄）、已插入（青 ＋）、改过后替换（橙 ✎）、没用（灰）。
 */
@Composable
private fun HistoryRow(e: AIHistoryEntry, onClick: () -> Unit) {
    val dark = isSystemInDarkTheme()
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    val feature = when {
        e.hasReply -> AIHistoryEntry.Kind.REPLY
        e.kind == AIHistoryEntry.Kind.ANSWER -> AIHistoryEntry.Kind.ANSWER
        else -> AIHistoryEntry.Kind.POLISH
    }
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 2.dp)) { KindSquare(feature, 28) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(e.shown.ifEmpty { e.original }.replace('\n', ' '), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.width(8.dp))
                Text(historyTime(e.date), style = MaterialTheme.typography.bodyMedium, color = secondary)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                val prefix = when {
                    e.kind == AIHistoryEntry.Kind.ANSWER -> L("问：", "Q: ", "問：")
                    e.hasReply -> L("回：", "Re: ", "返信先：")
                    else -> ""
                }
                Text(
                    (if (e.searched) "🌐 " else "") + prefix + e.original.replace('\n', ' '),
                    Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = secondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(8.dp))
                val shownVersion = e.versions.getOrNull(e.shownIndex)
                val meta = listOfNotNull(
                    shownVersion?.style?.takeIf { e.kind != AIHistoryEntry.Kind.ANSWER },
                    if (e.versions.size > 1) L("${e.versions.size} 版", "${e.versions.size} versions", "${e.versions.size} 版") else null,
                ).joinToString(" · ")
                if (meta.isNotEmpty()) {
                    Text(meta, style = MaterialTheme.typography.bodyMedium, color = secondary, maxLines = 1)
                    Spacer(Modifier.width(8.dp))
                }
                val used = e.usedIndex?.let { e.versions.getOrNull(it) }
                val (label, color) = when {
                    used == null -> L("没用", "Not used", "未使用") to secondary
                    used.use == AIHistoryEntry.Use.INSERTED -> ("＋ " + L("已插入", "Inserted", "挿入済み")) to Color(if (dark) 0xFF5AC8D8 else 0xFF0E7C8C)
                    used.edited || used.editedFrom != null -> ("✎ " + L("改过后替换", "Edited, replaced", "手直しして置き換え")) to Color(if (dark) 0xFFFF9F0A else 0xFFC93400)
                    else -> ("⇄ " + L("已替换", "Replaced", "置き換え済み")) to Color(if (dark) 0xFF30D158 else 0xFF248A3D)
                }
                Text(label, style = MaterialTheme.typography.bodyMedium, color = color, maxLines = 1)
            }
        }
    }
}

/** 中国大陆从「禁止」改成可以联网前的确认（iOS「打开联网调用？」）：问题发给谁、谁扣费、可以随时改回。 */
@Composable
private fun WebSearchConfirm(provider: cn.enclavekb.enclave.ai.SearchProvider?, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(L("打开联网调用？", "Turn on web search?", "ウェブ検索をオンにしますか？")) },
        text = if (provider == null) null else {
            {
                Text(
                    L("需要联网时，问题会发给 ${provider.title} 的搜索服务（${provider.company}）。每次约 0.01 元，从你的 ${provider.title} 账户扣。可以随时改回「禁止」。",
                        "When the web is needed, your question goes to ${provider.title} search (${provider.company}), billed to your ${provider.title} account. You can switch back to Off at any time.",
                        "ウェブが必要なとき、質問は ${provider.title} の検索サービス（${provider.company}）に送られ、${provider.title} のアカウントに課金されます。いつでも「オフ」に戻せます。"),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onConfirm()
                onDismiss()
            }) { Text(L("打开", "Turn On", "オンにする")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(L("取消", "Cancel", "キャンセル")) } },
    )
}

/** 失败后不切页、不刷新列表。重试闭包绑定原条目，无法确认结果时只提示核查。 */
@Composable
internal fun rememberHistoryRemoval(id: String? = null, onRemoved: () -> Unit): () -> Unit {
    val scope = rememberCoroutineScope()
    var busy by remember(id) { mutableStateOf(false) }
    var failure by remember(id) { mutableStateOf<AIHistory.Deletion?>(null) }
    val remove: () -> Unit = {
        if (!busy) {
            busy = true
            failure = null
            scope.launch {
                try {
                    val result = AiServices.removeHistory(id)
                    if (result == AIHistory.Deletion.DONE) onRemoved() else failure = result
                } finally {
                    busy = false
                }
            }
        }
    }
    failure?.let { result ->
        val unknown = result == AIHistory.Deletion.UNKNOWN
        val close = { failure = null }
        AlertDialog(
            onDismissRequest = close,
            title = { Text(when {
                unknown -> L("未能确认删除结果", "Couldn't confirm deletion", "削除結果を確認できませんでした")
                id != null -> L("没能删除这条记录", "Couldn't delete this record", "この記録を削除できませんでした")
                else -> L("没能清空历史", "Couldn't clear history", "履歴を消去できませんでした")
            }) },
            text = { Text(when {
                unknown -> L("请返回历史记录查看。", "Check your history to see what was deleted.", "履歴に戻ってご確認ください。")
                id != null -> L("这条记录还在历史里。请再试一次。如果仍然失败，请重启设备后再试。", "This record is still in your history. Try again. If that fails, restart your device and try again.", "この記録はまだ履歴に残っています。もう一度お試しください。解決しない場合は端末を再起動してからお試しください。")
                else -> L("历史记录都还在。请再试一次。如果仍然失败，请重启设备后再试。", "Your history is still here. Try again. If that fails, restart your device and try again.", "履歴はまだ残っています。もう一度お試しください。解決しない場合は端末を再起動してからお試しください。")
            }) },
            confirmButton = {
                if (!unknown) TextButton(onClick = remove) { Text(L("再试一次", "Try Again", "もう一度試す"), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = close) { Text(L("好", "OK", "OK")) } },
        )
    }
    return remove
}

@Composable
internal fun ClearHistoryDialog(onDismiss: () -> Unit, onCleared: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(L("清空全部历史？", "Clear all history?", "すべての履歴を消去しますか？")) },
        text = { Text(L("这台设备上的润色、问答和帮回记录都会删除。", "All Polish, Q&A and Help Reply records on this device will be deleted.", "この端末の「整える」「質問」「返信」の記録をすべて削除します。")) },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                onCleared()
            }) { Text(L("清空", "Clear", "消去"), color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(L("取消", "Cancel", "キャンセル")) } },
    )
}

/** 历史记录设置（iOS HistorySettingsView）：记录开关、保留时间（一列可勾选的行）、清空。 */
@Composable
fun HistorySettingsScreen(onBack: () -> Unit) {
    val history = AiServices.history
    var enabled by remember { mutableStateOf(history.isEnabled) }
    var retention by remember { mutableStateOf(history.retention) }
    var confirmClear by remember { mutableStateOf(false) }
    Page(L("历史记录设置", "History Settings", "履歴の設定"), onBack) {
        Group(footer = L("关掉后不再记录新的，已有的留着，可以手动清空。键盘里正在用的这一轮（结果卡上的几版）不受影响。",
            "When off, nothing new is recorded; existing records stay until you clear them. The round in use on the keyboard (the versions on the result card) isn't affected.",
            "オフにすると新しい記録はされません。既存の記録は残り、手動で消去できます。キーボードで使用中の回（結果カードの各版）には影響しません。")) {
            SwitchRow(L("记录润色和问答", "Keep Polish and Q&A History", "整える・質問を記録"), enabled) {
                history.isEnabled = it
                enabled = it
            }
        }
        Group(header = L("保留时间", "Keep For", "保存期間"),
            footer = L("超过时间的自动删除。最多存 1,000 条，满了先删最早的。", "Older records are deleted automatically. Up to 1,000 records are kept; when full, the oldest go first.", "期間を過ぎた記録は自動で削除されます。最大 1,000 件で、いっぱいになると古いものから削除されます。")) {
            AIHistory.Retention.entries.forEachIndexed { i, option ->
                if (i > 0) RowDivider()
                CheckRow(option.title, option == retention) {
                    history.retention = option
                    retention = option
                }
            }
        }
        Group(footer = L("历史只存在这台手机上，不上传，也不会发给 AI 服务商。删除 App 会一起删掉。", "History stays on this phone. It's never uploaded or sent to AI providers. Deleting the app deletes it too.", "履歴はこの端末にだけ保存され、アップロードも AI サービスへの送信もされません。アプリを削除すると一緒に削除されます。")) {
            ActionRow(L("清空全部历史", "Clear All History", "履歴をすべて消去"), destructive = true) { confirmClear = true }
        }
    }
    val clear = rememberHistoryRemoval {}
    if (confirmClear) ClearHistoryDialog({ confirmClear = false }, clear)
}

private fun kindTitle(kind: AIHistoryEntry.Kind) = when (kind) {
    AIHistoryEntry.Kind.POLISH -> L("润色", "Polish", "整える")
    AIHistoryEntry.Kind.ANSWER -> L("问答", "Q&A", "質問")
    AIHistoryEntry.Kind.REPLY -> L("帮回", "Reply", "返信")
}

@Composable
fun HistoryDetailScreen(id: String, onBack: () -> Unit) {
    val remove = rememberHistoryRemoval(id, onBack)
    val history = AiServices.history
    var entry by remember { mutableStateOf<AIHistoryEntry?>(null) }
    LaunchedEffect(id) { entry = withContext(Dispatchers.IO) { history.load().firstOrNull { it.id == id } } }
    val context = androidx.compose.ui.platform.LocalContext.current
    Page(L("历史", "History", "履歴"), onBack) {
        val e = entry ?: return@Page
        Group(header = when (e.kind) {
            AIHistoryEntry.Kind.POLISH -> L("原文", "Original", "原文")
            AIHistoryEntry.Kind.ANSWER -> L("问题", "Question", "質問")
            AIHistoryEntry.Kind.REPLY -> L("对方的话", "Their message", "相手のメッセージ")
        }) { CardText(e.original, MaterialTheme.colorScheme.onSurface) }
        if (e.context.isNotEmpty()) Group(header = L("一起发送的上下文", "Context sent", "一緒に送った文脈")) { CardText(e.context) }
        val timeline = HistoryBrowser.timeline(e)
        e.versions.forEachIndexed { i, v ->
            val label = buildString {
                append(L("第 ${i + 1} 版", "Version ${i + 1}", "第 ${i + 1} 版"))
                append(" · ").append(kindTitle(e.versionKind(i)))
                v.style?.let { append(" · ").append(it) }
                v.provider?.let { append(" · ").append(it) }
                if (v.edited) append(L(" · 改过", " · edited", "・編集済み"))
                v.use?.let { append(if (it == AIHistoryEntry.Use.REPLACED) L(" · 已替换", " · replaced", "・置換済み") else L(" · 已插入", " · inserted", "・挿入済み")) }
            }
            Group(header = label) {
                CardText(v.text, MaterialTheme.colorScheme.onSurface)
                VersionTimeline(timeline[i])
                RowDivider()
                ActionRow(L("复制", "Copy", "コピー")) {
                    val cm = context.getSystemService(android.content.ClipboardManager::class.java)
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("Enclave", v.text))
                }
            }
        }
        Group {
            ActionRow(L("删除这条", "Delete", "削除"), destructive = true) {
                remove()
            }
        }
    }
}

@Composable
private fun VersionTimeline(event: HistoryBrowser.Event) {
    fun time(seconds: Double?) = seconds?.takeIf { it.isFinite() && it > 0 }?.let {
        java.time.Instant.ofEpochMilli((it * 1000).toLong()).atZone(java.time.ZoneId.systemDefault())
            .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss"))
    }
    val elapsed = event.elapsedMs?.takeIf { it > 0 }?.let {
        val number = java.text.NumberFormat.getNumberInstance().apply { maximumFractionDigits = 3 }
        HistoryCopy.seconds(number.format(it / 1000.0))
    }
    val events = buildList {
        if (event.searchAt != null || event.searchedBy != null) add(listOfNotNull(time(event.searchAt), HistoryCopy.search, event.searchedBy))
        if (event.at != null || elapsed != null) add(listOfNotNull(time(event.at), HistoryCopy.result, elapsed))
        event.use?.let { add(listOfNotNull(time(event.usedAt), if (it == AIHistoryEntry.Use.REPLACED) HistoryCopy.replaced else HistoryCopy.inserted)) }
    }
    if (events.isNotEmpty()) Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (line in events) Text(line.joinToString(" · "), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** 配好后那一行的第二行：一行放得下写「模型 · 地址」；放不下时模型、地址各占一行，不要「·」，每行末尾省略（02 复查第三轮）。 */
@Composable
private fun ModelHostLine(model: String, host: String) {
    val style = MaterialTheme.typography.bodySmall
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    val parts = listOf(model, host).filter { it.isNotEmpty() }
    val one = parts.joinToString(" · ")
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
        val fits = measurer.measure(one, style, maxLines = 1).size.width <= constraints.maxWidth
        if (fits || parts.size < 2) Text(one, style = style, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
        else Column { parts.forEach { Text(it, style = style, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis) } }
    }
}
