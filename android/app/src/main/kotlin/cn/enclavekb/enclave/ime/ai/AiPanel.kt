package cn.enclavekb.enclave.ime.ai

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import cn.enclavekb.enclave.R
import cn.enclavekb.enclave.ai.AskMode
import cn.enclavekb.enclave.ai.L
import cn.enclavekb.enclave.ai.ModelOutput
import cn.enclavekb.enclave.ai.Prompts
import cn.enclavekb.enclave.ai.ResultKeyAction
import cn.enclavekb.enclave.ai.WebSearch
import cn.enclavekb.enclave.ime.keyboard.KeyboardModel
import cn.enclavekb.enclave.ime.keyboard.LocalKeyboardColors
import cn.enclavekb.enclave.ime.keyboard.desc
import cn.enclavekb.enclave.ime.keyboard.dpSp
import cn.enclavekb.enclave.ime.keyboard.systemAppName
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/** 回答卡那一块的尺寸（iOS KeyboardMetrics）：竖屏紧凑版卡 70 / 110 + 识意框 30；横屏 60 / 100 + 40。 */
object AiPanelMetrics {
    fun cardHeight(landscape: Boolean, tall: Boolean) = if (landscape) (if (tall) 100f else 60f) else (if (tall) 110f else 70f)
    fun askHeight(landscape: Boolean) = if (landscape) 40f else 30f
    fun panelHeight(landscape: Boolean, tall: Boolean) = cardHeight(landscape, tall) + askHeight(landscape)
    const val PANEL_TOP = 6f
    const val RESULT_KEY_WIDTH = 36f
    const val RESULT_KEY_GAP = 6f
    fun gateHeight(gate: AiController.Gate) = when (gate) {
        // 没配接口卡用回答卡展开后的 5 行高（iOS cardTall：卡 110 + 识意框 30），整张放得下；
        // 同意卡字多，照 iOS 178 / 196 再留几点给安卓字体。字号调大还放不下时只滚说明文字（GateNote）。
        // 隐私卡只有图标、标题和两行说明（iOS 76），安卓字体高一点。
        AiController.Gate.Privacy -> 80f
        is AiController.Gate.NoKey -> TALL_PANEL
        is AiController.Gate.Consent -> if (gate.previous == null) 182f else 200f
    }
    private const val TALL_PANEL = 140f

    /**
     * 提示卡按内容定高时最多多高：竖屏卡片还多用盖住的拼音行和 AI 栏（约 80），横屏九宫格放进中间那块时也给到这么高，
     * 说明整段放得下，这块放不下再上下滑。
     */
    fun gateNaturalMax(gate: AiController.Gate) = gateHeight(gate) + 80f
}

/**
 * 键盘最上面那一块：提示卡（没配接口、第一次发送前确认），或展开时的回答卡 + 识意框，左边替换 / 插入键。
 * 收着、没提示卡时什么都不画。
 */
@Composable
fun AiPanelArea(ai: AiController, model: KeyboardModel, covered: Float = 0f) {
    val m = model.metrics
    val inset = m.sidePadding + m.keyInsetX
    val gate = ai.gate
    if (gate != null) {
        // covered：盖住的拼音行 + AI 栏的高度，卡片连这块一起用，底下留 6 和按键隔开。
        val bottom = if (covered > 0f) AiPanelMetrics.PANEL_TOP else 0f
        GateCard(
            ai, gate,
            Modifier.padding(start = inset.dp, end = inset.dp, top = AiPanelMetrics.PANEL_TOP.dp, bottom = bottom.dp)
                // 02 复查第三轮：高度按内容来，最少是盖住的那块，最多是原来的高度，再放不下才滚说明。
                .fillMaxWidth().heightIn(min = (covered - bottom).coerceAtLeast(0f).dp, max = (AiPanelMetrics.gateHeight(gate) + covered - bottom).dp),
        )
        return
    }
    if (!ai.expanded) return
    val editing = ai.target == AiController.Target.CARD
    Row(
        Modifier
            .padding(start = inset.dp, end = inset.dp, top = AiPanelMetrics.PANEL_TOP.dp)
            .fillMaxWidth()
            .height(AiPanelMetrics.panelHeight(model.landscape, ai.cardTall || ai.aiBlocked).dp),
    ) {
        if (!editing) {
            ResultKey(ai, Modifier.width(AiPanelMetrics.RESULT_KEY_WIDTH.dp).fillMaxHeight())
            Spacer(Modifier.width(AiPanelMetrics.RESULT_KEY_GAP.dp))
        }
        ResultCard(ai, model, Modifier.weight(1f).fillMaxHeight())
    }
}

/** 横屏九宫格的替换 / 插入键宽（iOS LandscapeNineMiddle 52）。 */
private const val LANDSCAPE_RESULT_KEY = 52f

/** 横屏提示卡下面还有内容时底部的渐隐高度（和联想面板一样 22）。 */
private const val LANDSCAPE_GATE_FADE = 22f

/**
 * 横屏九宫格中间那块 AI 栏下面三行那么高的一块（iOS LandscapeNineMiddle.lower，LN1 ④）：
 * 提示卡比这块高，放进去上下滑；展开时左边替换键 52 宽，右边是回答卡（不带识意框）或识意框——
 * 两个在同一个位置，在识意框里打字时一直显示识意框，点左边模式列的「切换」换过去。改卡片时卡片占满。
 */
@Composable
fun LandscapeAiPanel(ai: AiController, model: KeyboardModel, modifier: Modifier) {
    val gate = ai.gate
    if (gate != null) {
        // 提示卡按本来的高度放（竖屏它还多用拼音行和 AI 栏那一块，这里也给到那么高，说明整段放得下），这块放不下就上下滑；
        // 没滑到底时底下 22 渐隐，看得出下面还有按钮（02 复查 #207）。
        val scroll = rememberScrollState()
        val c = aiColors()
        Box(modifier.clip(RoundedCornerShape(10.dp))) {
            Box(Modifier.fillMaxSize().verticalScroll(scroll)) {
                // 只有这一层滚：说明文字照原样排，不再自己套一层滚动。
                GateCard(ai, gate, Modifier.fillMaxWidth().heightIn(max = AiPanelMetrics.gateNaturalMax(gate).dp), scrollNote = false)
            }
            if (scroll.value < scroll.maxValue) {
                Box(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(LANDSCAPE_GATE_FADE.dp)
                        .background(Brush.verticalGradient(listOf(c.panelFill.copy(alpha = 0f), c.panelFill))),
                )
            }
        }
        return
    }
    val editing = ai.target == AiController.Target.CARD
    Row(modifier) {
        if (!editing) {
            ResultKey(ai, Modifier.width(LANDSCAPE_RESULT_KEY.dp).fillMaxHeight())
            Spacer(Modifier.width(AiPanelMetrics.RESULT_KEY_GAP.dp))
        }
        if (ai.target == AiController.Target.INSTRUCTION) {
            LandscapeAskCard(ai, model, Modifier.weight(1f).fillMaxHeight())
        } else {
            ResultCard(ai, model, Modifier.weight(1f).fillMaxHeight(), compact = true)
        }
    }
}

/** 横屏的识意框（和回答卡同一个位置）：左边模式列写「识意」，「切换」回到卡片；紫色细边。 */
@Composable
private fun LandscapeAskCard(ai: AiController, model: KeyboardModel, modifier: Modifier) {
    val c = aiColors()
    val shape = RoundedCornerShape(12.dp)
    Row(modifier.clip(shape).background(c.panelFill).border(1.dp, c.askActiveLine, shape)) {
        LandscapeModeColumn(ai, ask = true)
        AskField(ai, model, Modifier.weight(1f).fillMaxHeight())
    }
}

/** 模式列的颜色（iOS Brand.modeRewriteFill、modeRewriteText、modeAnswerFill、modeAnswerText）。 */
private fun modeFill(c: AiColors, answer: Boolean) =
    if (answer) (if (c.dark) Color(0xFF0C4A6E) else Color(0xFFE0F2FE)) else (if (c.dark) Color(0xFF4E4875) else Color(0xFFECEAFD))

private fun modeText(c: AiColors, answer: Boolean) =
    if (answer) (if (c.dark) Color(0xFFBAE6FD) else Color(0xFF0369A1)) else (if (c.dark) Color(0xFFE4DFFF) else Color(0xFF4A3BD6))

/**
 * 横屏结果卡最左边 34 宽的模式列（iOS LandscapeModeColumn，LN1 ④）：上面写现在是什么（AI 改写 / AI 回答 / 识意），
 * 下面「⇄ 切换」在卡片和识意框之间换。
 */
@Composable
private fun LandscapeModeColumn(ai: AiController, ask: Boolean) {
    val c = aiColors()
    val answer = !ask && ai.session?.currentIsAnswer == true
    val tag = RoundedCornerShape(7.dp)
    Column(Modifier.width(34.dp).fillMaxHeight().padding(4.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Box(Modifier.weight(1f).fillMaxWidth().clip(tag).background(modeFill(c, answer)), contentAlignment = Alignment.Center) {
            Text(
                if (ask) L("识意", "Ask", "たずねる") else if (answer) L("AI回答", "Answer", "回答") else L("AI改写", "Rewrite", "書換え"),
                fontSize = dpSp(9.5f), fontWeight = FontWeight.SemiBold, color = modeText(c, answer),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center, lineHeight = dpSp(11f), maxLines = 2,
            )
        }
        val switchDesc = if (ask) L("回到结果", "Back to result", "結果に戻る") else L("换成识意框", "Switch to Ask", "たずねる欄に切り替え")
        Column(
            Modifier.weight(1f).fillMaxWidth().clip(tag).background(c.askInactiveFill)
                .clickable { if (ask) ai.focusHostAfterResult() else ai.focusAsk() }
                .semantics { contentDescription = switchDesc },
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
        ) {
            Icon(AiIcons.replace, null, Modifier.size(10.dp), tint = c.purpleText)
            Spacer(Modifier.height(1.dp))
            Text(L("切换", "Switch", "切替"), fontSize = dpSp(9.5f), color = c.purpleText, maxLines = 1)
        }
    }
}

private fun tintColor(c: AiColors, tint: AiController.CardTint) = when (tint) {
    AiController.CardTint.POLISH -> c.rewriteRing
    AiController.CardTint.ANSWER -> c.answerBorder
    AiController.CardTint.HELP -> c.helpRing
}

private fun tintText(c: AiColors, tint: AiController.CardTint) = when (tint) {
    AiController.CardTint.POLISH -> c.purpleText
    AiController.CardTint.ANSWER -> c.answerText
    AiController.CardTint.HELP -> c.helpText
}

/**
 * 替换 / 插入键（iOS ResultKey 的「弹出」方式）：主功能（设置里选，默认替换）在中间，点了就是它；
 * 往下划过 16 dp 换成另一个，松手执行。生成中、出错时变淡不能点；改卡片时没有这颗键（AI 栏换成「完成修改」）。
 */
@Composable
private fun ResultKey(ai: AiController, modifier: Modifier) {
    val colors = LocalKeyboardColors.current
    val primary = ai.settings.resultKeyPrimary
    var swapped by remember { mutableStateOf(false) }
    val shown = if (swapped) primary.other else primary
    val blocked = ai.isRunning || ai.searchPrompt != null || ai.errorMessage != null || ai.partialResult != null
    val enabled = ai.hasResult && !blocked || ai.stoppedAnswer != null && !ai.isRunning
    val fill = when {
        !enabled -> Brush.linearGradient(listOf(colors.key, colors.key))
        shown == ResultKeyAction.REPLACE -> Brush.linearGradient(listOf(Color(0xFF4F46E5), Color(0xFF7C3AED)))
        else -> Brush.linearGradient(listOf(Color(0xFF0E7490), Color(0xFF2563EB)))
    }
    val fg = if (enabled) Color.White else colors.secondary
    // 替换过又插入过，两样都算用过（iOS resultUses）。
    val used = (shown == ResultKeyAction.REPLACE && AiController.ResultUse.REPLACED in ai.resultUses) ||
        (shown == ResultKeyAction.INSERT && AiController.ResultUse.INSERTED in ai.resultUses)
    Box(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(fill)
            .pointerInput(enabled, primary) {
                if (!enabled) return@pointerInput
                var dy = 0f
                detectDragGestures(
                    onDragStart = { dy = 0f },
                    onDragEnd = {
                        val action = if (swapped) primary.other else null
                        swapped = false
                        action?.let { if (it == ResultKeyAction.REPLACE) ai.replace() else ai.insert() }
                    },
                    onDragCancel = { swapped = false },
                ) { change, drag ->
                    change.consume()
                    dy += drag.y
                    val next = dy > 16.dp.toPx()
                    if (next != swapped) {
                        swapped = next
                    }
                }
            }
            .pointerInput(enabled, primary) {
                if (!enabled) return@pointerInput
                detectTapGestures { if (primary == ResultKeyAction.REPLACE) ai.replace() else ai.insert() }
            }
            // 读屏：用过就在后面加「已用过」（iOS ResultKey accessibilityLabel）。
            .semantics { contentDescription = if (ai.resultUses.isEmpty()) shown.title else shown.title + L("（已用过）", " (used)", "（使用済み）") },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(if (shown == ResultKeyAction.REPLACE) AiIcons.replace else AiIcons.insert, null, Modifier.size(if (ai.cardTall) 17.dp else 14.dp), tint = fg)
            Spacer(Modifier.height(3.dp))
            shown.title.forEach { ch ->
                Text(ch.toString(), fontSize = dpSp(if (ai.cardTall) 12.5f else 11f), fontWeight = FontWeight.SemiBold, color = fg, lineHeight = dpSp(13f))
            }
            if (used) {
                Spacer(Modifier.height(2.dp))
                Box(Modifier.size(12.dp).background(Color(0xFF22C55E), CircleShape), contentAlignment = Alignment.Center) {
                    Icon(AiIcons.check, null, Modifier.size(9.dp), tint = Color.White)
                }
            }
            if (!swapped && enabled) {
                Spacer(Modifier.height(4.dp))
                Box(Modifier.size(18.dp, 1.dp).background(Color.White.copy(alpha = 0.5f)))
            }
        }
    }
}

/**
 * 回答卡（上半格）+ 识意框（下半格）。
 * compact：横屏九宫格（LN1 ④，iOS ResultCard compact）放在按键中间那块，不带下半格的识意框，左边一条 34 宽的模式列，点「切换」换成识意框。
 */
@Composable
private fun ResultCard(ai: AiController, model: KeyboardModel, modifier: Modifier, compact: Boolean = false) {
    val colors = LocalKeyboardColors.current
    val c = aiColors()
    val shape = RoundedCornerShape(12.dp)
    val editing = ai.target == AiController.Target.CARD
    val tint = ai.cardTint
    val askActive = ai.target == AiController.Target.INSTRUCTION && !ai.helpWaiting
    val border = when {
        editing -> tintColor(c, tint)
        ai.isRunning -> tintColor(c, tint)
        ai.errorMessage != null && ai.failure == null -> Color(0xFFE5484D).copy(alpha = 0.5f)
        else -> tintColor(c, tint).copy(alpha = if (ai.hasResult) 0.55f else 0.25f)
    }
    // 生成中（iOS 方案 A）：边框上品牌渐变转圈、外圈淡光明暗、卡里斜向扫光，周期 1.6 秒。关了「执行时的动画」照旧一圈实线。
    val flowing = ai.isRunning && ai.searchPrompt == null && ai.fullMotion
    val time = rememberFrameTime(flowing)
    val ring = FlowRing.of(tint)
    Column(
        modifier
            .then(if (flowing) Modifier.flowHalo(time, ring, 12.dp) else Modifier)
            .clip(shape)
            .background(c.panelFill)
            .then(if (flowing) Modifier.flowingCard(time, ring, 12.dp) else Modifier.border(if (editing || ai.isRunning) 1.5.dp else 1.dp, border, shape)),
    ) {
        val body: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit = {
            when {
                ai.aiBlocked -> Checklist(ai)
                editing -> CardEditor(ai)
                ai.helpWait != null -> HelpWaitBody(ai)
                ai.partialResult != null && !ai.isRunning -> PartialBody(ai)
                ai.errorMessage != null -> ErrorBody(ai)
                ai.searchPrompt != null -> SearchPromptBody(ai)
                ai.isRunning || ai.hasResult || ai.stoppedAnswer != null -> ResultBody(ai, compact)
                else -> HintBody(ai)
            }
            ai.replaceNote?.let { note ->
                Text(
                    if (note == AiController.ReplaceNote.PARTIAL) L("只替换了读到的一段，整段请先全选", "Only the part read was replaced. Select all for the whole text", "読んだ部分だけ置き換えました。全体は全選択から")
                    else L("输入框改过了，没有替换，可以改用插入", "The text changed, so nothing was replaced. Try Insert instead", "入力欄が変わったため置き換えていません。挿入をお使いください"),
                    Modifier.align(Alignment.BottomCenter).padding(6.dp).background(Color.Black.copy(alpha = 0.75f), RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 5.dp),
                    fontSize = dpSp(12f), fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1,
                )
            }
            if (ai.copied) {
                Row(
                    Modifier.align(Alignment.Center).background(colors.purple, RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(AiIcons.check, null, Modifier.size(12.dp), tint = Color.White)
                    Spacer(Modifier.width(4.dp))
                    Text(L("已复制", "Copied", "コピーしました"), fontSize = dpSp(12f), fontWeight = FontWeight.SemiBold, color = Color.White)
                }
            }
        }
        if (compact && !editing) {
            Row(Modifier.weight(1f).fillMaxWidth()) {
                LandscapeModeColumn(ai, ask = false)
                Box(Modifier.weight(1f).fillMaxHeight(), content = body)
            }
        } else {
            Box(Modifier.weight(1f).fillMaxWidth(), content = body)
        }
        if (!editing && !compact) {
            Box(Modifier.fillMaxWidth().height(if (askActive) 1.dp else 0.5.dp).background(if (askActive) c.askActiveLine else c.hair))
            AskField(ai, model, Modifier.fillMaxWidth().height((AiPanelMetrics.askHeight(model.landscape) - 1).dp).background(if (askActive) c.panelFill else c.askInactiveFill))
        }
    }
}

/** 右边一列小图标：复制、展开 / 收起、改字。compact（横屏）：卡片不展开，放大键透明、不能点（iOS opacity 0），位置留着。 */
@Composable
private fun IconColumn(ai: AiController, compact: Boolean = false) {
    val colors = LocalKeyboardColors.current
    Column(Modifier.width(30.dp).fillMaxHeight().padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceBetween) {
        SmallIcon(AiIcons.copy, L("复制", "Copy", "コピー"), colors.secondary) { ai.copyResult() }
        if (ai.cardTall && !compact) SmallIcon(AiIcons.pencil, L("改字", "Edit", "編集"), colors.secondary) { ai.beginCardEdit() }
        if (compact) {
            Spacer(Modifier.size(26.dp, 20.dp))
        } else {
            SmallIcon(if (ai.cardTall) AiIcons.collapse else AiIcons.expand, if (ai.cardTall) L("收起", "Collapse", "折りたたむ") else L("展开", "Expand", "展開"), colors.secondary) { ai.cardTall = !ai.cardTall }
        }
    }
}

@Composable
private fun SmallIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, tint: Color, action: () -> Unit) {
    Box(Modifier.size(26.dp, 20.dp).clickable(onClick = action).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(15.dp), tint = tint)
    }
}

/**
 * 正文：出结果后上面一行「AI 改写 · 正式」/「AI 回答 · 直击要害」（AI 生成标识）；生成中是「AI 正在改写…」。
 * compact：横屏九宫格（iOS 横屏结果卡）：没有放大键，正文铺满卡片（108 高，标题下 3 行，行高 21），放不下在卡里上下滑。
 */
@Composable
private fun ResultBody(ai: AiController, compact: Boolean = false) {
    val colors = LocalKeyboardColors.current
    val c = aiColors()
    val session = ai.session
    val tint = tintText(c, ai.cardTint)
    val faded = ai.resultUse != null || ai.resultStale
    val display = when {
        ai.isRunning -> {
            val cleaned = ModelOutput.clean(ai.streamingText)
            if (ai.askRunning) Prompts.splitAsk(cleaned, final = false, fallback = ai.askKind == AskMode.ANSWER)?.body ?: "" else cleaned
        }
        else -> ai.shownResultText.orEmpty()
    }
    Row(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).padding(start = 14.dp, top = 6.dp)) {
            val header = when {
                ai.isRunning -> when {
                    ai.askSearching -> L("正在联网搜索…", "Searching the web…", "ウェブを検索中…")
                    ai.replyRunning -> L("AI 正在帮回…", "AI is replying…", "AI が返信を作成中…")
                    ai.askRunning && ai.askKind == AskMode.ANSWER -> L("AI 正在回答…", "AI is answering…", "AI が回答中…")
                    ai.askRunning && ai.askAuto && ai.askKind == null -> L("AI 正在理解你的意思…", "AI is reading your request…", "AI が意図を読み取り中…")
                    else -> L("AI 正在改写…", "AI is rewriting…", "AI が書き換え中…")
                }
                ai.stoppedAnswer != null -> L("AI 回答 · 已停止", "AI answer · Stopped", "AI の回答・停止")
                session != null -> {
                    val style = session.versionInfo?.get(session.currentIndex.toString())?.style
                    val head = when {
                        session.currentIsReply -> L("AI 帮回", "AI reply", "AI 返信")
                        session.currentIsAnswer -> L("AI 回答", "AI answer", "AI の回答")
                        session.currentIsEdited -> L("AI 改写 · 改过", "AI rewrite · edited", "AI 書き換え・編集済み")
                        else -> L("AI 改写", "AI rewrite", "AI 書き換え")
                    }
                    if (style != null && !session.currentIsEdited) "$head · $style" else head
                }
                else -> ""
            }
            // 生成中这行小字带流光（iOS RunningLabel）：一道亮光从左扫到右，只亮在图标和字上。
            val shimmer = ai.isRunning && ai.searchPrompt == null && ai.fullMotion
            val shimmerTime = rememberFrameTime(shimmer)
            Row(Modifier.height(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f, fill = false).runningShimmer(shimmerTime, shimmer), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (ai.cardTint == AiController.CardTint.ANSWER) AiIcons.ask else if (ai.cardTint == AiController.CardTint.HELP) AiIcons.help else AiIcons.sparkle, null, Modifier.size(12.dp), tint = tint)
                    Spacer(Modifier.width(4.dp))
                    Text(header, fontSize = dpSp(12f), fontWeight = FontWeight.Bold, color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (session?.currentSearchedBy != null && !ai.isRunning) {
                    Spacer(Modifier.width(6.dp))
                    Text(L("已联网 · ${session.currentSearchedBy}", "Web · ${session.currentSearchedBy}", "ウェブ・${session.currentSearchedBy}"), fontSize = dpSp(11f), color = c.answerText, maxLines = 1)
                }
                if (ai.responseSlow) {
                    Spacer(Modifier.width(6.dp))
                    Text(L("模型响应较慢", "Slow to respond", "応答が遅れています"), fontSize = dpSp(12f), color = colors.secondary, maxLines = 1)
                    Spacer(Modifier.weight(1f))
                    Text(
                        L("取消", "Cancel", "キャンセル"),
                        Modifier.clip(RoundedCornerShape(50)).background(c.tagFill).clickable { ai.stop() }.padding(horizontal = 10.dp, vertical = 1.dp),
                        fontSize = dpSp(12.5f), fontWeight = FontWeight.SemiBold, color = colors.text,
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
            if (ai.isRunning && display.isEmpty()) {
                Box(Modifier.padding(top = 6.dp, end = 30.dp).fillMaxWidth().height(12.dp).background(c.skeleton, RoundedCornerShape(50)))
            } else {
                val scroll = rememberScrollState()
                LaunchedEffect(display, ai.isRunning) { if (ai.isRunning) scroll.scrollTo(scroll.maxValue) }
                // iOS AC3 定稿 A：收起时正文正好两整行（行高 20），最下面 7 渐隐到卡片底色，不露半截字；多的在卡片里上下滑。
                // 横屏（compact）像展开时一样占满卡片、上下滑，不用上下拖翻版本（翻版本用右边的 ▲▼）。
                val fills = ai.cardTall || compact
                Box(if (fills) Modifier.fillMaxWidth() else Modifier.fillMaxWidth().heightIn(max = 40.dp)) {
                Text(
                    buildAnnotatedString {
                        append(display)
                        if (ai.isRunning) withStyle(SpanStyle(color = tint)) { append("▍") }
                    },
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(scroll)
                        .pointerInput(ai.session?.currentIndex) {
                            detectTapGestures(onDoubleTap = { ai.beginCardEdit() }, onLongPress = { ai.copyResult() })
                        }
                        .pointerInput(ai.session?.currentIndex, fills) {
                            if (fills) return@pointerInput
                            var dy = 0f
                            detectDragGestures(onDragStart = { dy = 0f }, onDragEnd = {
                                if (abs(dy) > 24.dp.toPx()) ai.showVersion(if (dy < 0) 1 else -1)
                            }) { change, drag ->
                                change.consume()
                                dy += drag.y
                            }
                        },
                    fontSize = dpSp(15f), lineHeight = dpSp(if (compact) 21f else 20f), color = if (faded) colors.secondary else colors.text,
                )
                if (scroll.value < scroll.maxValue) {
                    Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(7.dp).background(Brush.verticalGradient(listOf(c.panelFill.copy(alpha = 0f), c.panelFill))))
                }
                }
            }
        }
        if (!ai.isRunning && (ai.hasResult || ai.stoppedAnswer != null)) {
            Column(Modifier.fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                IconColumn(ai, compact)
            }
            session?.let { s ->
                if (s.versions.size > 1 && ai.stoppedAnswer == null) Pager(ai, s.currentIndex, s.versions.size)
            }
        }
    }
}

/** 翻版本：▲ 1/3 ▼。 */
@Composable
private fun Pager(ai: AiController, index: Int, count: Int) {
    val colors = LocalKeyboardColors.current
    Column(Modifier.width(26.dp).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceBetween) {
        Box(Modifier.size(26.dp, 20.dp).clickable(enabled = index > 0) { ai.showVersion(-1) }, contentAlignment = Alignment.Center) {
            Icon(cn.enclavekb.enclave.ime.keyboard.KeyIcons.chevronUp, null, Modifier.size(12.dp), tint = if (index > 0) colors.text else colors.secondary.copy(alpha = 0.3f))
        }
        Text("${index + 1}/$count", fontSize = dpSp(10.5f), color = colors.secondary, maxLines = 1)
        Box(Modifier.size(26.dp, 20.dp).clickable(enabled = index < count - 1) { ai.showVersion(1) }, contentAlignment = Alignment.Center) {
            Icon(cn.enclavekb.enclave.ime.keyboard.KeyIcons.chevronDown, null, Modifier.size(12.dp), tint = if (index < count - 1) colors.text else colors.secondary.copy(alpha = 0.3f))
        }
    }
}

@Composable
private fun HintBody(ai: AiController) {
    val colors = LocalKeyboardColors.current
    val text = ai.notice ?: when {
        ai.helpShowsPending && !ai.helpFieldHasText -> stringResource(R.string.ime_ai_hint_copied)
        else -> stringResource(R.string.ime_ai_hint_empty)
    }
    Text(text, Modifier.padding(horizontal = 14.dp, vertical = 8.dp), fontSize = dpSp(13.5f), color = colors.secondary, lineHeight = dpSp(18f))
}

/** 没配接口（iOS checklist 的意思）：写明去 App 的哪里配，安卓键盘能直接打开 App。 */
@Composable
private fun Checklist(ai: AiController) {
    val colors = LocalKeyboardColors.current
    val c = aiColors()
    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.ime_ai_nokey_title), fontSize = dpSp(14f), fontWeight = FontWeight.SemiBold, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        GateNote(
            stringResource(R.string.ime_ai_nokey_note),
            fontSize = 12.5f, color = c.cardBody, fadeTo = c.panelFill, modifier = Modifier.weight(1f, fill = false),
        )
        Row {
            Spacer(Modifier.weight(1f))
            GateButton(L("去配置", "Set Up", "設定"), primary = true) { ai.openApiSettings() }
        }
    }
}

@Composable
private fun ErrorBody(ai: AiController) {
    val colors = LocalKeyboardColors.current
    val c = aiColors()
    val failure = ai.failure
    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(Color(0xFFE5484D), CircleShape))
            Spacer(Modifier.width(6.dp))
            Text(ai.errorMessage.orEmpty(), Modifier.weight(1f), fontSize = dpSp(14f), fontWeight = FontWeight.SemiBold, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (ai.failureDetail != null) {
                Text(
                    L("详情", "Details", "詳細"),
                    Modifier.clickable { ai.failureDetailShown = !ai.failureDetailShown }.padding(horizontal = 6.dp),
                    fontSize = dpSp(12f), color = c.purpleText,
                )
            }
        }
        if (ai.failureDetailShown && ai.failureDetail != null) {
            Text(ai.failureDetail!!, Modifier.weight(1f).verticalScroll(rememberScrollState()), fontSize = dpSp(11.5f), fontFamily = FontFamily.Monospace, color = c.cardBody)
        } else {
            Text(failure?.note(ai.failureProvider) ?: "", fontSize = dpSp(12.5f), color = c.cardBody, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.weight(1f))
            if (failure?.needsSettings == true) GateButton(L("去设置", "Settings", "設定"), primary = false) { ai.openApiSettings() }
            else GateButton(L("关闭", "Close", "閉じる"), primary = false) { ai.dismissError() }
            GateButton(L("重试", "Retry", "再試行"), primary = true) { ai.retryLastRun() }
        }
    }
}

@Composable
private fun PartialBody(ai: AiController) {
    val colors = LocalKeyboardColors.current
    val c = aiColors()
    val (text, _) = ai.partialResult ?: return
    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 6.dp)) {
        Text(text, Modifier.weight(1f).verticalScroll(rememberScrollState()), fontSize = dpSp(15f), color = colors.text)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(L("没写完：${ai.errorMessage.orEmpty()}", "Incomplete: ${ai.errorMessage.orEmpty()}", "途中で止まりました：${ai.errorMessage.orEmpty()}"), Modifier.weight(1f), fontSize = dpSp(12f), color = c.warning, maxLines = 1, overflow = TextOverflow.Ellipsis)
            GateButton(L("重试", "Retry", "再試行"), primary = true) { ai.retryLastRun() }
        }
    }
}

/** 模型说要联网：允许 / 拒绝（禁止时是「直接回答」，写明去哪里打开）。 */
@Composable
private fun SearchPromptBody(ai: AiController) {
    val c = aiColors()
    val prompt = ai.searchPrompt ?: return
    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(AiIcons.globe, null, Modifier.size(14.dp), tint = c.answerText)
            Spacer(Modifier.width(5.dp))
            Text(
                if (prompt.disabled) L("这个问题需要联网，联网已关闭", "This needs the web, which is off", "ウェブが必要ですが、オフになっています")
                else L("这个问题需要联网查一下", "This question needs a web search", "ウェブ検索が必要です"),
                fontSize = dpSp(14f), fontWeight = FontWeight.SemiBold, color = c.answerText, maxLines = 1,
            )
        }
        Text(
            if (prompt.disabled) L("可以在 App 的「接口 › 联网搜索」里打开。", "Turn it on under API › Web Search in the app.", "アプリの「API › ウェブ検索」でオンにできます。")
            else WebSearch.consentNote(prompt.provider),
            Modifier.weight(1f), fontSize = dpSp(12f), color = c.cardBody, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Spacer(Modifier.weight(1f))
            if (prompt.disabled) {
                GateButton(L("直接回答", "Answer Anyway", "そのまま回答"), primary = true) { ai.resolveSearchPrompt(false) }
            } else {
                GateButton(L("拒绝", "Don't Allow", "許可しない"), primary = false) { ai.resolveSearchPrompt(false) }
                GateButton(L("允许", "Allow", "許可"), primary = true) { ai.resolveSearchPrompt(true) }
            }
        }
    }
}

/** 帮回开始前等 1.5 秒：卡上是要回的那句话，底下一条绿色进度；点识意框就停下，等写要求。 */
@Composable
private fun HelpWaitBody(ai: AiController) {
    val colors = LocalKeyboardColors.current
    val c = aiColors()
    val wait = ai.helpWait ?: return
    var progress by remember(wait.startedAt) { mutableStateOf(0f) }
    LaunchedEffect(wait.startedAt, wait.interrupted) {
        while (!wait.interrupted) {
            progress = cn.enclavekb.enclave.ai.HelpWait.progress((System.currentTimeMillis() - wait.startedAt) / 1000.0).toFloat()
            if (progress >= 1f) break
            delay(16)
        }
    }
    Column(Modifier.fillMaxSize().padding(start = 14.dp, end = 10.dp, top = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(AiIcons.help, null, Modifier.size(12.dp), tint = c.helpText)
            Spacer(Modifier.width(4.dp))
            Text(
                if (wait.interrupted) L("写好要求，再点「帮回」或回车", "Write your request, then tap Reply or return", "指示を書いて「返信」か改行キーを押してください")
                else L("马上帮回…点下面的框可以先写要求", "Replying… tap the box below to add a request", "まもなく返信…下の欄で指示を追加できます"),
                fontSize = dpSp(12f), fontWeight = FontWeight.Bold, color = c.helpText, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Text("「${wait.message}」", Modifier.weight(1f).padding(top = 2.dp), fontSize = dpSp(14.5f), color = colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Box(Modifier.fillMaxWidth().height(3.dp).background(c.skeleton, RoundedCornerShape(50))) {
            Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(3.dp).background(if (wait.interrupted) colors.secondary else c.helpRing, RoundedCornerShape(50)))
        }
        Spacer(Modifier.height(5.dp))
    }
}

/** 在卡片里改字：点字放光标，双击选一个词（光标放到词尾）。打字、退格、空格滑动都进这里。 */
@Composable
private fun CardEditor(ai: AiController) {
    val colors = LocalKeyboardColors.current
    val c = aiColors()
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    var blink by remember { mutableStateOf(true) }
    LaunchedEffect(ai.cardCaret, ai.cardDraft) {
        blink = true
        while (true) {
            delay(530)
            blink = !blink
        }
    }
    val caret = ai.cardCaret.coerceIn(0, ai.cardDraft.length)
    val draft = ai.cardDraft
    val requester = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    val margin = with(androidx.compose.ui.platform.LocalDensity.current) { 8.dp.toPx() }
    // 打字、删除、挪光标时让光标留在看得见的地方（iOS CardEditText scrollToCaret）：进修改时光标在末尾，长文直接滚到底。
    // 只在光标或文字变了时滚，光标闪烁不滚，手动往上翻看不会被拉回来。等这一版文字排好版再算位置。
    LaunchedEffect(caret, draft) {
        val shown = draft.substring(0, caret) + "|" + draft.substring(caret)
        val l = androidx.compose.runtime.snapshotFlow { layout }.first { it?.layoutInput?.text?.text == shown } ?: return@LaunchedEffect
        val box = l.getBoundingBox(caret)
        requester.bringIntoView(androidx.compose.ui.geometry.Rect(box.left, box.top - margin, box.right, box.bottom + margin))
    }
    Text(
        buildAnnotatedString {
            append(draft.substring(0, caret))
            withStyle(SpanStyle(color = if (blink) tintText(c, ai.cardTint) else Color.Transparent, fontWeight = FontWeight.Light)) { append("|") }
            append(draft.substring(caret))
        },
        Modifier
            .fillMaxSize()
            .onGloballyPositioned { AiLayout.cardEditor = AiLayout.screenRect(it) }
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .bringIntoViewRequester(requester)
            .onGloballyPositioned { coords ->
                val l = layout ?: return@onGloballyPositioned
                if (l.layoutInput.text.length <= caret) return@onGloballyPositioned
                val origin = coords.positionOnScreen()
                AiLayout.cardCaret = l.getBoundingBox(caret).translate(origin)
                AiLayout.cardShownChar = { i -> if (i in 0 until l.layoutInput.text.length) l.getBoundingBox(i).translate(origin) else null }
            }
            .pointerInput(Unit) {
                // 光标在哪按点的那一刻读：原来用进修改时记下的光标，挪过光标以后点光标后面的字，落点往右偏一个字。
                detectTapGestures(
                    onTap = { pos -> layout?.let { l -> ai.updateCardCaret(adjust(l.getOffsetForPosition(pos), ai.cardCaret)) } },
                    onDoubleTap = { pos -> layout?.let { l -> ai.selectWordInCard(adjust(l.getOffsetForPosition(pos), ai.cardCaret)) } },
                )
            },
        onTextLayout = { layout = it },
        fontSize = dpSp(15f), lineHeight = dpSp(20f), color = colors.text,
    )
}

/** 排版里多了一个光标字符：光标后面的位置要减一。 */
private fun adjust(offset: Int, caret: Int) = if (offset > caret) offset - 1 else offset

/**
 * 识意框（下半格）：点一下打字进框；框空时灰字提示。右边：正在显示没联网的问答时「使用联网查询」。
 */
@Composable
private fun AskField(ai: AiController, model: KeyboardModel, modifier: Modifier) {
    val colors = LocalKeyboardColors.current
    val c = aiColors()
    val active = ai.target == AiController.Target.INSTRUCTION && !ai.helpWaiting
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    var blink by remember { mutableStateOf(true) }
    LaunchedEffect(active, ai.instructionCaret, ai.instruction) {
        blink = true
        while (active) {
            delay(530)
            blink = !blink
        }
    }
    Row(modifier.padding(start = 14.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .pointerInput(Unit) {
                    detectTapGestures { pos ->
                        val l = layout
                        val caret = if (l != null && ai.instruction.isNotEmpty()) {
                            val raw = l.getOffsetForPosition(pos)
                            if (ai.target == AiController.Target.INSTRUCTION && !ai.askSelected && raw > ai.instructionCaret) raw - 1 else raw
                        } else null
                        ai.focusAsk(caret)
                    }
                }
                .desc(stringResource(R.string.ime_ai_input_box)),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (ai.instruction.isEmpty()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (active) Box(Modifier.size(2.dp, 17.dp).background(if (blink) c.askActiveLine else Color.Transparent))
                    Spacer(Modifier.width(2.dp))
                    Text(
                        when {
                            ai.helpWait != null || ai.session?.currentIsReply == true -> L("补充要求，再点「帮回」重写", "Add a request, then tap Reply again", "指示を足して「返信」で書き直し")
                            else -> stringResource(R.string.ime_ai_ask_placeholder)
                        },
                        Modifier.weight(1f, fill = false),
                        fontSize = dpSp(14f), color = colors.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (!active) {
                        Spacer(Modifier.weight(1f))
                        Text(stringResource(R.string.ime_ai_ask_tap), Modifier.padding(start = 6.dp), fontSize = dpSp(11.5f), color = colors.secondary, maxLines = 1)
                    }
                }
            } else {
                val caret = ai.instructionCaret.coerceIn(0, ai.instruction.length)
                Text(
                    buildAnnotatedString {
                        if (ai.askSelected) {
                            withStyle(SpanStyle(background = c.selectedFill)) { append(ai.instruction) }
                        } else {
                            append(ai.instruction.substring(0, caret))
                            if (active) withStyle(SpanStyle(color = if (blink) c.askActiveLine else Color.Transparent)) { append("|") }
                            append(ai.instruction.substring(caret))
                        }
                    },
                    // 写长了照 iOS：光标在末尾（或全选）时从开头省略，光标那头总露着；光标在中间才省略后面。
                    maxLines = 1,
                    overflow = if (ai.askSelected || caret == ai.instruction.length) TextOverflow.StartEllipsis else TextOverflow.Ellipsis,
                    onTextLayout = { layout = it },
                    fontSize = dpSp(15f), color = colors.text,
                )
            }
        }
        val s = ai.session
        if (ai.canForceSearch) {
            Text(
                L("使用联网查询", "Search the web", "ウェブで調べる"),
                Modifier.clip(RoundedCornerShape(50)).background(c.tagFill).clickable { ai.forceWebSearch() }.padding(horizontal = 9.dp, vertical = 3.dp),
                fontSize = dpSp(12f), fontWeight = FontWeight.SemiBold, color = c.answerText, maxLines = 1,
            )
        } else if (s?.currentSearchedBy != null && s.currentIsAnswer && !ai.isRunning) {
            Text("🌐 " + L("已联网", "Web", "ウェブ"), fontSize = dpSp(11.5f), color = c.answerText, maxLines = 1)
        }
    }
}

/** 提示卡：没配接口 / 第一次发给这个接口前确认（写明发到哪、发什么）。 */
@Composable
private fun GateCard(ai: AiController, gate: AiController.Gate, modifier: Modifier, scrollNote: Boolean = true) {
    val colors = LocalKeyboardColors.current
    val c = aiColors()
    Column(
        modifier
            .shadow(6.dp, RoundedCornerShape(12.dp))
            .background(c.panelFill, RoundedCornerShape(12.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        when (gate) {
            // 没同意隐私政策（iOS GateCard.privacy）：锁图标、标题、两行说明，没有按钮，点卡片收起。
            AiController.Gate.Privacy -> {
                Row(
                    Modifier.fillMaxWidth().pointerInput(Unit) { detectTapGestures { ai.dismissGate() } },
                    verticalAlignment = Alignment.Top,
                ) {
                    Box(Modifier.size(30.dp).background(colors.returnSoft, RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
                        Icon(AiIcons.lock, null, Modifier.size(15.dp), tint = colors.deepPurple)
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            L("用 AI 之前，先同意隐私政策", "Agree to the Privacy Policy to use AI", "AI を使う前にプライバシーポリシーに同意してください"),
                            fontSize = dpSp(14f), fontWeight = FontWeight.SemiBold, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            // App 名写桌面上的名字，跟手机语言（iOS bug #58，和 #36 同一个办法）；其余跟 App 语言。
                            systemAppName(androidx.compose.ui.platform.LocalContext.current).let { app ->
                                L(
                                    "打开「$app」App，在「设置 › 隐私」里点「阅读并同意」。拼音输入不受影响。",
                                    "Open the $app app and tap Read and Agree in Settings › Privacy. Pinyin input still works.",
                                    "$app アプリの「設定 › プライバシー」で「読んで同意する」をタップしてください。ピンイン入力はそのまま使えます。",
                                )
                            },
                            fontSize = dpSp(12.5f), color = c.cardBody, lineHeight = dpSp(16.5f), maxLines = 3, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            is AiController.Gate.NoKey -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(30.dp).background(Brush.linearGradient(listOf(Color(0xFF8A7BFF), Color(0xFF5B4BE8))), RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
                        Icon(AiIcons.sparkle, null, Modifier.size(14.dp), tint = Color(0xFFFFE9A8))
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(stringResource(R.string.ime_ai_nokey_title), Modifier.weight(1f), fontSize = dpSp(14f), fontWeight = FontWeight.SemiBold, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                GateNote(
                    stringResource(R.string.ime_ai_nokey_note),
                    fontSize = 12.5f, color = c.cardBody, fadeTo = c.panelFill, scrollable = scrollNote, modifier = Modifier.weight(1f, fill = false).padding(start = 40.dp),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Spacer(Modifier.weight(1f))
                    GateButton(L("取消", "Cancel", "キャンセル"), primary = false) { ai.dismissGate() }
                    GateButton(L("打开 App", "Open App", "アプリを開く"), primary = true) { ai.openApiSettings() }
                }
            }
            is AiController.Gate.Consent -> {
                val answer = gate.purpose == AiController.Purpose.ANSWER
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(AiIcons.sparkle, null, Modifier.size(14.dp), tint = c.purpleText)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (gate.previous != null) L("接口地址变了，再确认一次", "The API URL changed. Please confirm again", "API の URL が変わりました。もう一度確認してください")
                        else if (answer) L("问答前确认一下", "Before you ask", "質問の前に確認") else L("润色前确认一下", "Before you polish", "整える前に確認"),
                        fontSize = dpSp(14f), fontWeight = FontWeight.SemiBold, color = colors.text,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(L("文字会发送到", "Text will be sent to", "文章の送信先"), fontSize = dpSp(13f), color = c.cardBody)
                    Spacer(Modifier.width(6.dp))
                    Row(Modifier.background(colors.returnSoft, RoundedCornerShape(50)).padding(horizontal = 9.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(AiIcons.globe, null, Modifier.size(12.dp), tint = colors.deepPurple)
                        Spacer(Modifier.width(4.dp))
                        Text(gate.endpoint, fontSize = dpSp(12.5f), fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace, color = colors.deepPurple, maxLines = 1)
                    }
                }
                gate.previous?.let {
                    Text(
                        buildAnnotatedString {
                            append(L("原来是 ", "Was ", "以前は "))
                            withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { append(it) }
                        },
                        fontSize = dpSp(12f), color = c.cardNote,
                    )
                }
                GateNote(
                    if (answer) L("只在你提问时发送：你写的问题和输入框里的文字（选中时只发选中的部分）。由这个接口处理后返回回答；无第三方中转，飞地输入法收不到你的文字。联网搜索会另外问你。", "Sent only when you ask: your question and the text in the field (just the selection, if any). This API processes it and returns the answer. No third-party relay; Enclave never receives your text. Web search asks you separately.", "質問したときだけ、質問と入力欄の文章（選択時はその部分だけ）を送ります。この API が処理して回答を返します。第三者の中継はなく、Enclave が文章を受け取ることはありません。ウェブ検索は別に確認します。")
                    else L("只在你点「润色」、润色风格或「帮回」时发送：输入框里的文字（选中时只发选中的部分）和你写的要求；帮回时还会发送你复制的那段文字。由这个接口处理后返回结果；无第三方中转，飞地输入法收不到你的文字。", "Sent only when you tap Polish, a polish style or Help Reply: the text in the field (just the selection, if any) and your prompt; Help Reply also sends the text you copied. This API processes it and returns the result. No third-party relay; Enclave never receives your text.", "「整える」、スタイル、「返信アシスト」をタップしたときだけ、入力欄の文章（選択時はその部分だけ）と指示を送ります。返信アシストではコピーした文章も送ります。この API が処理して結果を返します。第三者の中継はなく、Enclave が文章を受け取ることはありません。"),
                    fontSize = 12f, color = c.cardNote, fadeTo = c.panelFill, scrollable = scrollNote, modifier = Modifier.weight(1f, fill = false),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(L("隐私政策", "Privacy Policy", "プライバシーポリシー"), Modifier.clickable { ai.openPrivacy() }, fontSize = dpSp(12f), color = c.purpleText)
                    Spacer(Modifier.weight(1f))
                    GateButton(L("取消", "Cancel", "キャンセル"), primary = false) { ai.dismissGate() }
                    GateButton(if (answer) L("同意并提问", "Agree and Ask", "同意して質問") else L("同意并润色", "Agree and Polish", "同意して整える"), primary = true) { ai.acceptConsent() }
                }
            }
        }
    }
}

/**
 * 提示卡的说明文字：占标题和按钮之间剩下的高度。放不下（320 宽、字号调大）时只有这几行上下滑：
 * 可见高度按整行算，不露半行，底下 7 渐隐到卡片底色。
 */
@Composable
private fun GateNote(text: String, fontSize: Float, color: Color, fadeTo: Color, modifier: Modifier, scrollable: Boolean = true) {
    // 横屏九宫格：整张卡放在会滚的那块里，说明照原样排，不再套一层滚动。
    if (!scrollable) {
        Text(text, modifier.fillMaxWidth(), fontSize = dpSp(fontSize), color = color, lineHeight = dpSp(fontSize + 4f))
        return
    }
    val scroll = rememberScrollState()
    androidx.compose.foundation.layout.BoxWithConstraints(modifier.fillMaxWidth()) {
        val line = (fontSize + 4f).dp
        val lines = (maxHeight / line).toInt().coerceAtLeast(1)
        // 内容少时按内容高（不撑满），放不下时可见高度按整行算。
        Box(Modifier.fillMaxWidth().heightIn(max = line * lines)) {
            Text(text, Modifier.fillMaxWidth().verticalScroll(scroll), fontSize = dpSp(fontSize), color = color, lineHeight = dpSp(fontSize + 4f))
            if (scroll.value < scroll.maxValue) {
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(7.dp).background(Brush.verticalGradient(listOf(fadeTo.copy(alpha = 0f), fadeTo))))
            }
        }
    }
}

@Composable
fun GateButton(title: String, primary: Boolean, action: () -> Unit) {
    val colors = LocalKeyboardColors.current
    val c = aiColors()
    Box(
        Modifier
            .height(30.dp)
            .clip(RoundedCornerShape(50))
            .background(if (primary) colors.purple else c.tagFill)
            .clickable(onClick = action)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(title, fontSize = dpSp(13.5f), fontWeight = FontWeight.SemiBold, color = if (primary) Color.White else colors.text, maxLines = 1)
    }
}

/** 回车键里的识意（第 70 条）：渐变底「识意」，右上小字「↑润色 ←问答」；空着时浅灰。 */
@Composable
fun EnterAiFace(ai: AiController.EnterAI, nineKey: Boolean, modifier: Modifier = Modifier) {
    val colors = LocalKeyboardColors.current
    Box(
        modifier
            .clip(RoundedCornerShape(8.5.dp))
            .background(if (ai.empty) Brush.linearGradient(listOf(colors.key, colors.key)) else AiColors.enterGradient),
        contentAlignment = Alignment.Center,
    ) {
        val fg = if (ai.empty) colors.secondary else Color.White
        if (ai.running) {
            // 和 AI 栏的键同一个停止图标（iOS AIStopIcon）：高光沿边绕圈，关了「执行时的动画」停在上边。
            StopIndicator(running = true, moving = ai.moving, tint = fg)
        } else if (nineKey) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                if (ai.polish) Text("↑ " + L("润色", "Polish", "整える"), fontSize = dpSp(11f), color = fg.copy(alpha = 0.85f))
                Text(L("识意", "AI", "AI"), fontSize = dpSp(17f), fontWeight = FontWeight.SemiBold, color = fg)
                if (ai.ask) Text("← " + L("问答", "Ask", "質問"), fontSize = dpSp(11f), color = fg.copy(alpha = 0.85f))
            }
        } else {
            Text(L("识意", "AI", "AI"), fontSize = dpSp(16f), fontWeight = FontWeight.SemiBold, color = fg)
            if (!ai.empty) {
                Text(
                    listOfNotNull(if (ai.polish) "↑" else null, if (ai.ask) "←" else null).joinToString(" "),
                    Modifier.align(Alignment.TopEnd).offset(x = (-4).dp, y = 1.dp), fontSize = dpSp(9.5f), color = fg.copy(alpha = 0.8f),
                )
            }
        }
    }
}
