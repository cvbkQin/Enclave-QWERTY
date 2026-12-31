package cn.enclavekb.enclave.ime.ai

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.border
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
import cn.enclavekb.enclave.aiapp.WithdrawalCopy as W
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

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
        is AiController.Gate.Stopped -> 112f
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
    // 2 行 ↔ 4 行（⤢）时高度 0.2 秒 easeOut 跟着变（B6，iOS）。
    val height by androidx.compose.animation.core.animateFloatAsState(
        AiPanelMetrics.panelHeight(model.landscape, ai.cardTall || ai.aiBlocked),
        androidx.compose.animation.core.tween(200, easing = androidx.compose.animation.core.EaseOut), label = "cardHeight",
    )
    Row(
        Modifier
            .padding(start = inset.dp, end = inset.dp, top = AiPanelMetrics.PANEL_TOP.dp)
            .fillMaxWidth()
            .height(height.dp),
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
                val maximum = if (gate is AiController.Gate.Consent) Modifier else Modifier.heightIn(max = AiPanelMetrics.gateNaturalMax(gate).dp)
                GateCard(ai, gate, Modifier.fillMaxWidth().then(maximum), scrollNote = false)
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
            Modifier.weight(1f).fillMaxWidth().clip(tag)
                .dimClick { if (ask) ai.focusHostAfterResult() else ai.focusAsk() }
                .background(c.askInactiveFill)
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
 * 替换 / 插入键（A5–A8、A10，照 iOS ResultKey 的滚轮·上滑；iOS P1-4a 起滑动方式和方向不能设，一律上滑）：
 * 宽 36（横屏九宫格 52），和卡片一样高，圆角 12。图标在上、字横排在下，卡片展开时一起放大。
 * 主功能（App 里选，默认替换）在正中，点一下就是它；另一个在下面露半截，按住往上滑像拨号盘一样跟着转，
 * 过 16dp 换过去、底色变、白描边加阴影、轻震，松手执行，再带一点过冲转回原位。没滑够 16dp 松手是取消。
 * 替换按这一版是谁写的上色（润色紫、问答天蓝、帮回绿），插入一直青蓝；还没有结果时灰底。生成中、出错时 45% 变淡不能点。
 * 用过的那个字的右下角加小绿圈勾；按住滑动时图标也换成勾，滑过去松手只轻震、不再执行。
 */
@Composable
private fun ResultKey(ai: AiController, modifier: Modifier) {
    val colors = LocalKeyboardColors.current
    val primary = ai.settings.resultKeyPrimary
    val other = primary.other
    val tall = ai.cardTall
    val blocked = ai.isRunning || ai.searchPrompt != null || ai.errorMessage != null || ai.partialResult != null
    val enabled = ai.hasResult && !blocked || ai.stoppedAnswer != null && !ai.isRunning
    val empty = !ai.hasResult && !ai.isRunning
    val scope = rememberCoroutineScope()
    // 滚轮往上滚了多远（dp），0 是原位；滚满一格是 step。
    val roll = remember { Animatable(0f) }
    var switched by remember { mutableStateOf(false) }
    var pressed by remember { mutableStateOf(false) }
    var moved by remember { mutableStateOf(false) }
    // 「图标 + 字」整块高：收起 13 + 1 + 12.5，展开 17 + 3 + 15；两个功能中心隔一格：收起 +8，展开 +16；细线在两块中间。
    val block = if (tall) 35f else 26.5f
    val step = block + if (tall) 16f else 8f
    val dividerGap = block / 2 + if (tall) 7f else 4f
    val shown = if (switched) other else primary
    val shape = RoundedCornerShape(12.dp)
    val dark = colors.dark
    fun used(action: ResultKeyAction) =
        (if (action == ResultKeyAction.REPLACE) AiController.ResultUse.REPLACED else AiController.ResultUse.INSERTED) in ai.resultUses
    fun perform(action: ResultKeyAction) {
        if (!enabled) return
        if (used(action)) {
            ai.keyFeedback()
            return
        }
        if (action == ResultKeyAction.REPLACE) ai.replace() else ai.insert()
    }
    fun fill(action: ResultKeyAction): Brush = when {
        empty -> SolidColor(if (dark) Color(0xFF3D3D3D) else Color(0xFFE5E5EA))
        action == ResultKeyAction.INSERT -> Brush.linearGradient(listOf(Color(0xFF0E7490), Color(0xFF2563EB)))
        else -> Brush.linearGradient(
            when (ai.cardTint) {
                AiController.CardTint.ANSWER -> listOf(Color(0xFF0284C7), Color(0xFF38BDF8))
                AiController.CardTint.HELP -> listOf(Color(0xFF22C08A), Color(0xFF0E9F6E))
                AiController.CardTint.POLISH -> listOf(Color(0xFF4F46E5), Color(0xFF7C3AED))
            },
        )
    }
    val fg = if (empty) Color(0xFF8E8E93) else Color.White
    val swiping = pressed && moved
    val label = run {
        val base = L("${primary.title}，按住上滑${other.title}", "${primary.title}. Hold and slide up to ${other.title.lowercase()}", "${primary.title}。長押しで上にスライドすると${other.title}")
        if (ai.resultUses.isEmpty()) base else base + L("（已用过）", " (used)", "（使用済み）")
    }
    Box(
        modifier
            .graphicsLayer {
                // 按下没滑：缩到 0.96（A8）。生成中、还没结果：45%。
                val k = if (pressed && !moved && !switched) 0.96f else 1f
                scaleX = k
                scaleY = k
                alpha = if (!enabled) 0.45f else 1f
            }
            .liftShadow(switched, 12.dp)
            .clip(shape)
            .background(fill(shown))
            .pointerInput(enabled, primary, tall) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    pressed = true
                    moved = false
                    val slop = 8.dp.toPx()
                    val flick = 16.dp.toPx()
                    var ended = false
                    // 跟手：弹簧还在走时接着往新目标走（不断开），停着时直接跟。
                    fun follow(target: Float, spring: androidx.compose.animation.core.AnimationSpec<Float>?) {
                        scope.launch { if (spring != null || roll.isRunning) roll.animateTo(target, spring ?: swiftSpring(0.22f, 0.75f)) else roll.snapTo(target) }
                    }
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                change.consume()
                                ended = true
                                break
                            }
                            change.consume()
                            val d = change.position - down.position
                            if (!moved && d.getDistance() > slop) moved = true
                            val pull = -d.y
                            if (pull > flick) {
                                // 滚满一格；再往上拖有阻尼（最多再多 8）。
                                val target = step + minOf((pull - flick) / density * 0.25f, 8f)
                                if (!switched) {
                                    switched = true
                                    ai.keyFeedback()
                                    follow(target, swiftSpring(0.22f, 0.75f))
                                } else {
                                    follow(target, null)
                                }
                            } else {
                                // 没过 16 跟着手指；往反方向几乎拖不动。
                                val target = (if (pull >= 0) minOf(pull, flick) else pull * 0.12f) / density
                                if (switched) {
                                    switched = false
                                    follow(target, swiftSpring(0.22f, 0.8f))
                                } else {
                                    follow(target, null)
                                }
                            }
                        }
                    } finally {
                        val tapped = !moved
                        val chosen = if (switched) other else if (tapped) primary else null
                        pressed = false
                        moved = false
                        switched = false
                        if (ended) chosen?.let(::perform)
                        // 松手后带一点过冲转回原位。
                        scope.launch { roll.animateTo(0f, swiftSpring(0.5f, 0.62f)) }
                    }
                }
            }
            .semantics {
                contentDescription = label
                customActions = listOf(androidx.compose.ui.semantics.CustomAccessibilityAction(other.title) { perform(other); true })
            },
        contentAlignment = Alignment.Center,
    ) {
        // 滚轮：上下两头渐隐（10% → 32% 处全显 → 68% → 10%），露在下面的只看得出半截。
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    drawRect(
                        Brush.verticalGradient(
                            0f to Color.Black.copy(alpha = 0.1f), 0.32f to Color.Black, 0.68f to Color.Black, 1f to Color.Black.copy(alpha = 0.1f),
                        ),
                        blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            // 另一个在主功能下面（上滑：往上推上来），滚动时整块往上挪。
            WheelFace(primary, used(primary), swiping, tall, fg, step) { -roll.value }
            Box(
                Modifier
                    .offset { IntOffset(0, ((dividerGap - roll.value) * density).roundToInt()) }
                    .size(22.dp, 1.dp)
                    .background(Color.White.copy(alpha = 0.5f)),
            )
            WheelFace(other, used(other), swiping, tall, fg, step) { step - roll.value }
        }
        if (switched) Box(Modifier.matchParentSize().border(2.dp, Color.White, shape))
    }
}

/** 滚轮上的一个功能：离正中越远越淡、越虚（在边上时 55%、模糊 0.9）。[y] 是离正中多远（dp），只在画的时候读。 */
@Composable
private fun WheelFace(action: ResultKeyAction, used: Boolean, swiping: Boolean, large: Boolean, color: Color, step: Float, y: () -> Float) {
    Box(
        Modifier
            .offset { IntOffset(0, (y() * density).roundToInt()) }
            .graphicsLayer {
                val distance = minOf(abs(y()) / step, 1f)
                alpha = 1f - 0.45f * distance
                val blur = 0.9f * distance * density
                renderEffect = if (blur > 0.05f) androidx.compose.ui.graphics.BlurEffect(blur, blur) else null
            },
    ) {
        ResultFace(action, color, large, tick = used, iconTick = used && swiping)
    }
}

/**
 * 图标在上、字在下（A5）：收起图标 13、字 10.5 粗（行高 12.5）、间距 1；展开图标 17、字 13（行高 15）、间距 3。太长就缩小（到 0.55）。
 * tick：字的右下角小绿圈勾（收起 6、展开 7），圆心对准字框右下角。iconTick：图标也换成勾。
 */
@Composable
private fun ResultFace(action: ResultKeyAction, color: Color, large: Boolean, tick: Boolean, iconTick: Boolean) {
    val icon = if (large) 17.dp else 13.dp
    Column(
        Modifier.padding(horizontal = 3.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (large) 3.dp else 1.dp),
    ) {
        Box(Modifier.height(icon), contentAlignment = Alignment.Center) {
            if (iconTick) UsedTick(Modifier.size(icon))
            else Icon(if (action == ResultKeyAction.REPLACE) AiIcons.replace else AiIcons.insert, null, Modifier.size(icon), tint = color)
        }
        Box(Modifier.height(if (large) 15.dp else 12.5.dp), contentAlignment = Alignment.Center) {
            val size = if (large) 13f else 10.5f
            androidx.compose.foundation.text.BasicText(
                action.title, maxLines = 1,
                style = androidx.compose.ui.text.TextStyle(fontSize = dpSp(size), fontWeight = FontWeight.Bold, color = color),
                autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = dpSp(size * 0.55f), maxFontSize = dpSp(size), stepSize = 0.5.sp),
            )
            if (tick) {
                val t = if (large) 7.dp else 6.dp
                // 收起：圆右边超出字框 2.5、底边低 1.5；展开：右边超出 2、底边低 2。
                UsedTick(Modifier.align(Alignment.BottomEnd).offset(x = if (large) 2.dp else 2.5.dp, y = if (large) 2.dp else 1.5.dp).size(t))
            }
        }
    }
}

/** 用过的小绿圈勾（iOS UsedTick）：圆 #34C759，白勾 M6.8 12.4 l3.6 3.6 6.8-7.2，线粗 3.4（24 网格）。 */
@Composable
private fun UsedTick(modifier: Modifier) {
    androidx.compose.foundation.Canvas(modifier) {
        val k = size.minDimension / 24f
        drawCircle(Color(0xFF34C759))
        val path = androidx.compose.ui.graphics.Path().apply {
            moveTo(6.8f * k, 12.4f * k)
            lineTo(10.4f * k, 16f * k)
            lineTo(17.2f * k, 8.8f * k)
        }
        drawPath(path, Color.White, style = androidx.compose.ui.graphics.drawscope.Stroke(3.4f * k, cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
    }
}

/** 滚过去时键的阴影（黑 18%、模糊 6、往下 2）。放在 clip 前面。 */
private fun Modifier.liftShadow(on: Boolean, corner: androidx.compose.ui.unit.Dp): Modifier =
    if (!on || android.os.Build.VERSION.SDK_INT < 28) this else drawBehind {
        drawIntoCanvas { canvas ->
            val paint = android.graphics.Paint().apply {
                isAntiAlias = true
                color = android.graphics.Color.argb(46, 0, 0, 0)
                maskFilter = android.graphics.BlurMaskFilter(6.dp.toPx(), android.graphics.BlurMaskFilter.Blur.NORMAL)
            }
            val r = corner.toPx()
            val dy = 2.dp.toPx()
            canvas.nativeCanvas.drawRoundRect(0f, dy, size.width, size.height + dy, r, r, paint)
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
    // 帮回等待条走满时整张卡闪一下（B3）。
    val flashTime = rememberFrameTime(ai.helpWaitFlashing)
    Column(
        modifier
            .then(if (flowing) Modifier.flowHalo(time, ring, 12.dp) else Modifier)
            .helpWaitFlash(ai, flashTime, 12.dp, c.dark)
            .clip(shape)
            .background(c.panelFill)
            .then(if (flowing) Modifier.flowingCard(time, ring, 12.dp) else Modifier.border(if (editing || ai.isRunning) 1.5.dp else 1.dp, border, shape)),
    ) {
        val body: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit = {
            // 帮回等待条的绿色笔刷画在上半格后面（B3）。
            HelpWaitBrush(ai, Modifier.matchParentSize())
            // 等待条走满（或再点帮回）时卡头 0.2 秒换成「AI 正在帮回…」、原话虚掉，不是一下跳过去（iOS 二之三第 4 条）。
            val waiting = !ai.aiBlocked && !editing && ai.helpWait != null
            val lastWait = remember { mutableStateOf(ai.helpWait) }
            ai.helpWait?.let { lastWait.value = it }
            androidx.compose.animation.Crossfade(
                waiting, Modifier.fillMaxSize(),
                androidx.compose.animation.core.tween(200, easing = androidx.compose.animation.core.EaseOut), label = "helpWait",
            ) { w ->
            if (w) {
                lastWait.value?.let { HelpWaitCardBody(ai, it) }
            } else when {
                ai.aiBlocked -> Checklist(ai)
                editing -> CardEditor(ai)
                ai.partialResult != null && !ai.isRunning -> PartialBody(ai)
                ai.errorMessage != null -> ErrorBody(ai)
                ai.searchPrompt != null -> SearchPromptBody(ai)
                ai.isRunning || ai.hasResult || ai.stoppedAnswer != null -> {
                    // 翻版本时 0.2 秒 easeOut 交叉淡化（B5，iOS turn）：各自画自己那一版的字。
                    androidx.compose.animation.Crossfade(
                        targetState = ai.session?.currentIndex?.takeIf { !ai.isRunning && ai.stoppedAnswer == null },
                        animationSpec = androidx.compose.animation.core.tween(200, easing = androidx.compose.animation.core.EaseOut),
                        label = "version",
                    ) { index -> ResultBody(ai, compact, index) }
                }
                else -> HintBody(ai)
            }
            }
            // 卡里的小提示淡入 0.15 秒、淡出 0.25 秒（B7，iOS .transition(.opacity)）。淡出时还写着刚才那句。
            val lastNote = remember { mutableStateOf(ai.replaceNote) }
            ai.replaceNote?.let { lastNote.value = it }
            androidx.compose.animation.AnimatedVisibility(
                ai.replaceNote != null, Modifier.align(Alignment.BottomCenter),
                enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(150)),
                exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(250)),
            ) {
                val note = lastNote.value ?: return@AnimatedVisibility
                Text(
                    note.message(),
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                        .padding(6.dp).background(Color.Black.copy(alpha = 0.75f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    fontSize = dpSp(12f), fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 2,
                )
            }
            androidx.compose.animation.AnimatedVisibility(
                ai.copied, Modifier.align(Alignment.Center),
                enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(150)),
                exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(250)),
            ) {
                Row(
                    Modifier.background(colors.purple, RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 5.dp),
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

/** 右边一列小图标：复制、展开 / 收起。compact（横屏）：卡片不展开，放大键透明、不能点（iOS opacity 0），位置留着。 */
@Composable
private fun IconColumn(ai: AiController, compact: Boolean = false) {
    val colors = LocalKeyboardColors.current
    Column(Modifier.width(30.dp).fillMaxHeight().padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceBetween) {
        SmallIcon(AiIcons.copy, L("复制", "Copy", "コピー"), colors.secondary) { ai.copyResult() }
        if (compact) {
            Spacer(Modifier.size(26.dp, 20.dp))
        } else {
            SmallIcon(if (ai.cardTall) AiIcons.collapse else AiIcons.expand, if (ai.cardTall) L("收起", "Collapse", "折りたたむ") else L("展开", "Expand", "展開"), colors.secondary) { ai.cardTall = !ai.cardTall }
        }
    }
}

@Composable
private fun SmallIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, tint: Color, action: () -> Unit) {
    Box(Modifier.size(26.dp, 20.dp).dimClick(onClick = action).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(15.dp), tint = tint)
    }
}

/**
 * 正文：出结果后上面一行「AI 改写 · 正式」/「AI 回答 · 直击要害」（AI 生成标识）；生成中是「AI 正在润色…」这类（[runningTitle]）。
 * compact：横屏九宫格（iOS 横屏结果卡）：没有放大键，正文铺满卡片（108 高，标题下 3 行，行高 21），放不下在卡里上下滑。
 */
/**
 * 生成中卡头那行（iOS KeyboardView runningTitle）：帮回、润色各一句；问答、改写看模型第一行判断出的类型，
 * 还没判断出来是「AI 正在理解…」；回车里的识意写「识意 · 判断中 / 判断为回答 / 判断为改写」。颜色跟 cardTint。
 */
private fun runningTitle(ai: AiController): String {
    if (ai.replyRunning) return L("AI 正在帮回…", "AI is writing a reply…", "AI が返信を作成しています…")
    if (!ai.askRunning) return L("AI 正在润色…", "AI is polishing…", "AI が整えています…")
    if (ai.askSearching) {
        val name = ai.settings.answerSearch?.title.orEmpty()
        return L("正在用 $name 联网搜索…", "Searching the web with $name…", "$name でウェブを検索しています…")
    }
    if (ai.askAuto) {
        return when (ai.askKind) {
            AskMode.ANSWER -> L("识意 · 判断为回答", "Smart Ask · Answering", "意図を読む・回答")
            AskMode.REWRITE -> L("识意 · 判断为改写", "Smart Ask · Rewriting", "意図を読む・書き換え")
            else -> L("识意 · 判断中", "Smart Ask · Deciding…", "意図を読む・判断中")
        }
    }
    return when (ai.askKind) {
        AskMode.ANSWER -> L("AI 正在回答…", "AI is answering…", "AI が回答しています…")
        AskMode.REWRITE -> L("AI 正在改写…", "AI is rewriting…", "AI が書き換えています…")
        else -> L("AI 正在理解…", "AI is reading…", "AI が考えています…")
    }
}

@Composable
private fun ResultBody(ai: AiController, compact: Boolean = false, index: Int? = null) {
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
        else -> (index?.let { ai.session?.versions?.getOrNull(it) } ?: ai.shownResultText).orEmpty()
    }
    Row(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).padding(start = 14.dp, top = 6.dp)) {
            val header = when {
                ai.isRunning -> runningTitle(ai)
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
                        Modifier.clip(RoundedCornerShape(50)).dimClick { ai.stop() }.background(c.tagFill).padding(horizontal = 10.dp, vertical = 1.dp),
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
                var resultLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
                val interactive = !ai.isRunning && display == ai.shownResultText
                val edit = L("修改结果", "Edit result", "結果を編集")
                val pick = L("分词", "Pick words", "単語を選択")
                val copy = L("复制全文", "Copy all", "全文をコピー")
                Box(if (fills) Modifier.fillMaxWidth() else Modifier.fillMaxWidth().heightIn(max = 40.dp)) {
                Text(
                    buildAnnotatedString {
                        append(display)
                        if (ai.isRunning) withStyle(SpanStyle(color = tint)) { append("▍") }
                    },
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(scroll)
                        .then(if (!interactive) Modifier else Modifier
                            .semantics {
                                customActions = listOf(
                                    CustomAccessibilityAction(edit) { ai.beginCardEdit(); true },
                                    CustomAccessibilityAction(pick) { ai.openWords(); true },
                                    CustomAccessibilityAction(copy) { ai.copyResult(); true },
                                )
                            }
                            .textGestures(display, onLong = { ai.openWords() }) { pos, taps ->
                                if (taps == 3) resultLayout?.let { ai.beginCardEdit(it.getOffsetForPosition(pos)) }
                            }),
                    onTextLayout = { resultLayout = it },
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
    Column(Modifier.width(26.dp).fillMaxHeight().pointerInput(index, count) {
        var dy = 0f
        detectDragGestures(onDragStart = { dy = 0f }, onDragEnd = {
            if (abs(dy) > 24.dp.toPx()) ai.showVersion(if (dy < 0) 1 else -1)
        }) { change, drag ->
            change.consume()
            dy += drag.y
        }
    }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceBetween) {
        Box(Modifier.size(26.dp, 20.dp).dimClick(enabled = index > 0) { ai.showVersion(-1) }, contentAlignment = Alignment.Center) {
            Icon(cn.enclavekb.enclave.ime.keyboard.KeyIcons.chevronUp, null, Modifier.size(12.dp), tint = if (index > 0) colors.text else colors.secondary.copy(alpha = 0.3f))
        }
        Text("${index + 1}/$count", fontSize = dpSp(10.5f), color = colors.secondary, maxLines = 1)
        Box(Modifier.size(26.dp, 20.dp).dimClick(enabled = index < count - 1) { ai.showVersion(1) }, contentAlignment = Alignment.Center) {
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
                    Modifier.dimClick { ai.failureDetailShown = !ai.failureDetailShown }.padding(horizontal = 6.dp),
                    fontSize = dpSp(12f), color = c.purpleText,
                )
            }
        }
        // 详情展开、收起 0.2 秒淡入淡出（B7，iOS）。
        androidx.compose.animation.Crossfade(
            ai.failureDetailShown && ai.failureDetail != null, Modifier.weight(1f).fillMaxWidth(),
            androidx.compose.animation.core.tween(200), label = "failureDetail",
        ) { detail ->
            if (detail) {
                Text(ai.failureDetail.orEmpty(), Modifier.fillMaxSize().verticalScroll(rememberScrollState()), fontSize = dpSp(11.5f), fontFamily = FontFamily.Monospace, color = c.cardBody)
            } else {
                Text(failure?.note(ai.failureProvider) ?: "", Modifier.fillMaxWidth(), fontSize = dpSp(12.5f), color = c.cardBody, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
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
                GateButton(L("直接回答", "Answer Anyway", "そのまま回答"), primary = true) { ai.resolveSearchPrompt(false, prompt) }
            } else {
                GateButton(L("拒绝", "Don't Allow", "許可しない"), primary = false) { ai.resolveSearchPrompt(false, prompt) }
                GateButton(L("允许", "Allow", "許可"), primary = true) { ai.resolveSearchPrompt(true, prompt) }
            }
        }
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
    val selected = ai.cardSelected
    val start = ai.cardStart.coerceIn(0, caret)
    val tint = tintText(c, ai.cardTint)
    val scroll = rememberScrollState()
    var origin by remember { mutableStateOf(Offset.Zero) }
    val shown = if (selected) draft else draft.substring(0, caret) + "|" + draft.substring(caret)
    EditMenuAnchor(ai, layout, origin, if (selected) start else caret, caret)
    androidx.compose.runtime.DisposableEffect(ai) {
        onDispose {
            AiLayout.cardShownChar = null
            AiLayout.cardCaret = null
            AiLayout.cardEditor = null
        }
    }
    val requester = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    val margin = with(androidx.compose.ui.platform.LocalDensity.current) { 8.dp.toPx() }
    // 打字、删除、挪光标时让光标留在看得见的地方（iOS CardEditText scrollToCaret）：进修改时光标在末尾，长文直接滚到底。
    // 只在光标或文字变了时滚，光标闪烁不滚，手动往上翻看不会被拉回来。等这一版文字排好版再算位置。
    LaunchedEffect(caret, draft, selected) {
        if (selected) return@LaunchedEffect
        val l = androidx.compose.runtime.snapshotFlow { layout }.first { it?.layoutInput?.text?.text == shown } ?: return@LaunchedEffect
        val box = l.getBoundingBox(caret)
        requester.bringIntoView(androidx.compose.ui.geometry.Rect(box.left, box.top - margin, box.right, box.bottom + margin))
    }
    Text(
        buildAnnotatedString {
            append(shown)
            if (selected) addStyle(SpanStyle(background = tint.copy(alpha = 0.22f)), start, caret)
            else addStyle(SpanStyle(color = if (blink) tint else Color.Transparent, fontWeight = FontWeight.Light), caret, caret + 1)
        },
        Modifier
            .fillMaxSize()
            .onGloballyPositioned { AiLayout.cardEditor = AiLayout.screenRect(it) }
            .verticalScroll(scroll)
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .bringIntoViewRequester(requester)
            .onGloballyPositioned { coords ->
                origin = coords.positionInRoot()
                val l = layout ?: return@onGloballyPositioned
                if (l.layoutInput.text.length <= caret) return@onGloballyPositioned
                val origin = coords.positionOnScreen()
                AiLayout.cardCaret = l.getBoundingBox(caret).translate(origin)
                AiLayout.cardShownChar = { i -> if (i in 0 until l.layoutInput.text.length) l.getBoundingBox(i).translate(origin) else null }
            }
            .selectionHandles(ai, tint, scroll) { layout }
            .textGestures(draft, onLong = { pos ->
                layout?.let { ai.tapInCard(cardOffset(it, pos, ai), select = true) }
            }) { pos, taps ->
                layout?.let { ai.tapInCard(cardOffset(it, pos, ai), select = taps == 2) }
            },
        onTextLayout = { layout = it },
        fontSize = dpSp(15f), lineHeight = dpSp(20f), color = colors.text,
    )
}

/** 排版里多了一个光标字符：光标后面的位置要减一。 */
private fun adjust(offset: Int, caret: Int) = if (offset > caret) offset - 1 else offset

private fun cardOffset(layout: TextLayoutResult, pos: Offset, ai: AiController): Int {
    val raw = layout.getOffsetForPosition(pos)
    return if (ai.cardSelected) raw else adjust(raw, ai.cardCaret)
}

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
    var origin by remember { mutableStateOf(Offset.Zero) }
    val text = ai.instruction
    if (active) EditMenuAnchor(ai, if (text.isEmpty()) null else layout, origin,
        if (ai.askSelected) 0 else ai.instructionCaret, ai.instructionCaret)
    fun tap(pos: Offset, long: Boolean) {
        val raw = if (ai.instruction.isEmpty()) 0 else layout?.getOffsetForPosition(pos) ?: 0
        val caret = if (ai.target == AiController.Target.INSTRUCTION && !ai.askSelected) adjust(raw, ai.instructionCaret) else raw
        ai.tapInInstruction(caret, long)
    }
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
                .onGloballyPositioned { origin = it.positionInRoot() }
                .textGestures(text, onLong = { tap(it, true) }) { pos, _ -> tap(pos, false) }
                .semantics {
                    customActions = listOf(CustomAccessibilityAction(L("编辑菜单", "Edit menu", "編集メニュー")) {
                        ai.focusAsk()
                        ai.showEditMenu()
                        true
                    })
                }
                .desc(stringResource(R.string.ime_ai_input_box)),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (ai.instruction.isEmpty()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (active) Box(Modifier.size(2.dp, 17.dp).background(if (blink) c.askActiveLine else Color.Transparent))
                    Spacer(Modifier.width(2.dp))
                    Text(
                        // 帮回时按情况换说法（iOS AIRowViews placeholder，HW1、T96、HR1）。
                        when {
                            ai.helpWait?.interrupted == true -> L("想怎么回？写好点「帮回」", "How should it reply? Tap Reply when ready", "どう返す？書けたら「返信」")
                            ai.helpWait != null -> L("先说要求？点这里，不点就自动回", "Add a request first? Tap here, or wait", "指示を書くならタップ。待つと自動で返信。")
                            ai.helpReplyHint -> L("想怎么回？可以留空", "How to reply? Can be left blank", "どう返す？空欄でも OK")
                            ai.helpAgainHint -> L("补充要求，再点「帮回」重写", "Add a request, then tap Reply again", "指示を書いて、もう一度「返信」")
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
                Modifier.clip(RoundedCornerShape(50)).dimClick { ai.forceWebSearch() }.background(c.tagFill).padding(horizontal = 9.dp, vertical = 3.dp),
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
            is AiController.Gate.Stopped -> {
                val app = systemAppName(androidx.compose.ui.platform.LocalContext.current)
                val (title, note) = when (gate) {
                    AiController.Gate.Stopped.CHECK -> W.checkTitle to W.checkNote(app)
                    AiController.Gate.Stopped.PAUSED -> W.pauseTitle to W.pauseNote(app)
                    AiController.Gate.Stopped.CLOSED -> W.closedTitle to W.closedNote(app)
                    AiController.Gate.Stopped.REMOVED -> W.removedTitle to W.removedNote
                }
                val body = if (scrollNote) Modifier.verticalScroll(rememberScrollState()) else Modifier
                Column(body.fillMaxWidth().dimClick { if (ai.gate === gate) ai.dismissGate() },
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(title, fontSize = dpSp(14f), fontWeight = FontWeight.SemiBold, color = colors.text)
                    Text(note, fontSize = dpSp(12.5f), color = c.cardBody, lineHeight = dpSp(16.5f))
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
                        if (gate.transfer) W.transferTitle else if (gate.classify) W.classifyTitle
                        else if (gate.previous != null) L("接口地址变了，再确认一次", "The API URL changed. Please confirm again", "API の URL が変わりました。もう一度確認してください")
                        else if (answer) L("问答前确认一下", "Before you ask", "質問の前に確認") else L("润色前确认一下", "Before you polish", "整える前に確認"),
                        fontSize = dpSp(14f), fontWeight = FontWeight.SemiBold, color = colors.text,
                    )
                }
                // 窄屏下不能让结尾的端口被同行标题挤掉。正文和两个地址一起滚，操作留在外面。
                // 横屏九宫格已有外层滚动容器，不能再套一个限高滚动区。
                androidx.compose.runtime.key(gate.endpoint, gate.previous) {
                    val body = if (scrollNote) Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()) else Modifier
                    Column(body.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(W.address, fontSize = dpSp(13f), color = c.cardBody)
                        Row(Modifier.background(colors.returnSoft, RoundedCornerShape(10.dp)).padding(horizontal = 9.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Icon(AiIcons.globe, null, Modifier.size(12.dp), tint = colors.deepPurple)
                            Spacer(Modifier.width(4.dp))
                            Text(gate.endpoint, Modifier.weight(1f, fill = false), fontSize = dpSp(12.5f), lineHeight = dpSp(16f),
                                fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace, color = colors.deepPurple)
                        }
                        gate.previous?.let { previous ->
                            Text(buildAnnotatedString {
                                append(L("原来是 ", "Was ", "以前は "))
                                withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { append(previous) }
                            }, fontSize = dpSp(12f), lineHeight = dpSp(16f), color = c.cardNote)
                        }
                        GateNote(
                            if (gate.transfer) (if (gate.selected) W.transferSelection else W.transferBody)
                            else if (gate.classify) (if (gate.selected) W.classifySelection else W.classifyBody)
                            else if (answer) L("只在你提问时发送：你写的问题和输入框里的文字（选中时只发选中的部分）。由这个接口处理后返回回答；无第三方中转，飞地输入法收不到你的文字。联网搜索会另外问你。", "Sent only when you ask: your question and the text in the field (just the selection, if any). This API processes it and returns the answer. No third-party relay; Enclave never receives your text. Web search asks you separately.", "質問したときだけ、質問と入力欄の文章（選択時はその部分だけ）を送ります。この API が処理して回答を返します。第三者の中継はなく、Enclave が文章を受け取ることはありません。ウェブ検索は別に確認します。")
                            else L("只在你点「润色」、润色风格或「帮回」时发送：输入框里的文字（选中时只发选中的部分）和你写的要求；帮回时还会发送你复制的那段文字。由这个接口处理后返回结果；无第三方中转，飞地输入法收不到你的文字。", "Sent only when you tap Polish, a polish style or Help Reply: the text in the field (just the selection, if any) and your prompt; Help Reply also sends the text you copied. This API processes it and returns the result. No third-party relay; Enclave never receives your text.", "「整える」、スタイル、「返信アシスト」をタップしたときだけ、入力欄の文章（選択時はその部分だけ）と指示を送ります。返信アシストではコピーした文章も送ります。この API が処理して結果を返します。第三者の中継はなく、Enclave が文章を受け取ることはありません。"),
                            fontSize = 12f, color = c.cardNote, fadeTo = c.panelFill, modifier = Modifier, scrollable = false,
                        )
                        Text(W.applies, fontSize = dpSp(12f), color = c.cardNote, lineHeight = dpSp(16f))
                        Text(L("隐私政策", "Privacy Policy", "プライバシーポリシー"), Modifier.dimClick { ai.openPrivacy() },
                            fontSize = dpSp(12f), color = c.purpleText)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Spacer(Modifier.weight(1f))
                    GateButton(W.cancel, primary = false) { ai.rejectConsent(gate) }
                    GateButton(if (gate.classify) W.proceed else if (answer) W.ask else W.polish, primary = true) { ai.acceptConsent(gate) }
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
            .dimClick(onClick = action)
            .background(if (primary) colors.purple else c.tagFill)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(title, fontSize = dpSp(13.5f), fontWeight = FontWeight.SemiBold, color = if (primary) Color.White else colors.text, maxLines = 1)
    }
}

