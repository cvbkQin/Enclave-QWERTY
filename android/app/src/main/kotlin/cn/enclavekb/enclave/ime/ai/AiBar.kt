package cn.enclavekb.enclave.ime.ai

import androidx.compose.ui.res.stringResource
import cn.enclavekb.enclave.R
import cn.enclavekb.enclave.ime.keyboard.desc
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.unit.sp
import cn.enclavekb.enclave.ai.L
import cn.enclavekb.enclave.ai.StylePreset
import cn.enclavekb.enclave.ime.keyboard.KeyIcons
import cn.enclavekb.enclave.ime.keyboard.KeyboardModel
import cn.enclavekb.enclave.ime.keyboard.LocalKeyboardColors
import cn.enclavekb.enclave.ime.keyboard.dpSp
import kotlinx.coroutines.flow.first

/** AI 的配色（iOS Brand、NebulaFill、HelpStyle 里 AI 栏和回答卡用到的，浅色 / 深色）。 */
data class AiColors(
    val dark: Boolean,
    val panelFill: Color,
    val askInactiveFill: Color,
    val askActiveLine: Color,
    val hair: Color,
    val rewriteRing: Color,
    val answerBorder: Color,
    val helpRing: Color,
    val purpleText: Color,
    val answerText: Color,
    val helpText: Color,
    val cardBody: Color,
    val cardNote: Color,
    val toggleOpenFill: Color,
    val toggleOpenStroke: Color,
    val toggleOpenIcon: Color,
    val newDot: Color,
    val tagFill: Color,
    val skeleton: Color,
    val dropdownFill: Color,
    val selectedFill: Color,
    val gold: Color,
    val warning: Color,
) {
    companion object {
        val Light = AiColors(
            dark = false, panelFill = Color.White, askInactiveFill = Color(0xFFF2F2F5), askActiveLine = Color(0xFF8B7CF6),
            hair = Color(0x1F000000), rewriteRing = Color(0xFF8B7CF6), answerBorder = Color(0xFF38BDF8), helpRing = Color(0xFF22C08A),
            purpleText = Color(0xFF5B4BE8), answerText = Color(0xFF0284C7), helpText = Color(0xFF0E9F6E),
            cardBody = Color(0xFF3C3C43), cardNote = Color(0xFF8A8A8E), toggleOpenFill = Color(0xFFECEAFD),
            toggleOpenStroke = Color(0xFFC4B5FD), toggleOpenIcon = Color(0xFF5B4BE8), newDot = Color(0xFF7C3AED),
            tagFill = Color(0xFFF2F2F7), skeleton = Color(0xFFE9E9EE), dropdownFill = Color.White, selectedFill = Color(0xFFECEAFD),
            gold = Color(0xFFFFD66B), warning = Color(0xFFFF9F0A),
        )
        val Dark = AiColors(
            dark = true, panelFill = Color(0xFF2C2C2E), askInactiveFill = Color(0xFF232325), askActiveLine = Color(0xFF9D92FF),
            hair = Color(0x33FFFFFF), rewriteRing = Color(0xFF9D92FF), answerBorder = Color(0xFF7DD3FC), helpRing = Color(0xFF34D399),
            purpleText = Color(0xFFB4A9FF), answerText = Color(0xFF7DD3FC), helpText = Color(0xFF34D399),
            cardBody = Color(0xFFD1D1D6), cardNote = Color(0xFF98989D), toggleOpenFill = Color(0xFF3D3666),
            toggleOpenStroke = Color(0xFF8B7CF6), toggleOpenIcon = Color(0xFFC4B5FD), newDot = Color(0xFFA78BFA),
            tagFill = Color(0xFF3A3A3C), skeleton = Color(0xFF3A3A3C), dropdownFill = Color(0xFF3A3A3C), selectedFill = Color(0xFF3D3666),
            gold = Color(0xFFFFD66B), warning = Color(0xFFFF9F0A),
        )

        /** 润色键、问答键、帮回键的柔和混色底（iOS NebulaFill 的主色两端）。 */
        fun nebula(kind: CardKind): Brush = when (kind) {
            CardKind.POLISH -> Brush.linearGradient(listOf(Color(0xFF7C3AED), Color(0xFF6D5BF0)))
            CardKind.ANSWER -> Brush.linearGradient(listOf(Color(0xFF0284C7), Color(0xFF0B8FD8)))
            CardKind.HELP -> Brush.linearGradient(listOf(Color(0xFF22C08A), Color(0xFF0E9F6E)))
        }

        /** 快速模式失败的键底：左上 #F05A5A 到右下 #DC2626（A4，iOS AIKeyFX.failFill）。 */
        val failFill = Brush.linearGradient(listOf(Color(0xFFF05A5A), Color(0xFFDC2626)))

        /** 回车键里的识意：#8B5CF6 → #EC4899。 */
        val enterGradient = Brush.linearGradient(listOf(Color(0xFF8B5CF6), Color(0xFFEC4899)))
    }
}

enum class CardKind { POLISH, ANSWER, HELP }

@Composable
fun aiColors(): AiColors = if (LocalKeyboardColors.current.dark) AiColors.Dark else AiColors.Light

/** AI 栏的图标（照 SF Symbols 的意思自己画，24×24 线条图）。 */
object AiIcons {
    private fun icon(name: String, vararg strokes: String, fills: List<String> = emptyList(), width: Float = 1.8f): ImageVector {
        val builder = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        for (d in strokes) {
            builder.addPath(addPathNodes(d), stroke = SolidColor(Color.Black), strokeLineWidth = width, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
        }
        for (d in fills) builder.addPath(addPathNodes(d), fill = SolidColor(Color.Black))
        return builder.build()
    }

    private const val STAR = "M12 2.5 C12.8 8 16 11.2 21.5 12 C16 12.8 12.8 16 12 21.5 C11.2 16 8 12.8 2.5 12 C8 11.2 11.2 8 12 2.5 Z"
    val sparkle = icon("sparkle", fills = listOf(STAR))
    /** 搜索框里的放大镜（iOS magnifyingglass；02 复查：不用 🔍 emoji）。 */
    val search = icon("magnifyingglass", "M10.5 3.5 a7 7 0 1 0 0 14 a7 7 0 1 0 0 -14", "M15.6 15.6 L20.5 20.5", width = 2f)
    val sparkles = icon(
        "sparkles",
        fills = listOf(
            "M10 4 C10.6 8.4 12.6 10.4 17 11 C12.6 11.6 10.6 13.6 10 18 C9.4 13.6 7.4 11.6 3 11 C7.4 10.4 9.4 8.4 10 4 Z",
            "M18 2.5 C18.3 4.3 19.2 5.2 21 5.5 C19.2 5.8 18.3 6.7 18 8.5 C17.7 6.7 16.8 5.8 15 5.5 C16.8 5.2 17.7 4.3 18 2.5 Z",
            "M18 15 C18.25 16.5 19 17.25 20.5 17.5 C19 17.75 18.25 18.5 18 20 C17.75 18.5 17 17.75 15.5 17.5 C17 17.25 17.75 16.5 18 15 Z",
        ),
    )
    val ask = icon(
        "bubble.question", "M4 5.5 A2.5 2.5 0 0 1 6.5 3 H17.5 A2.5 2.5 0 0 1 20 5.5 V14 A2.5 2.5 0 0 1 17.5 16.5 H11 L6.5 20.5 V16.5 A2.5 2.5 0 0 1 4 14 Z",
        "M9.8 7.8 A2.2 2.2 0 1 1 12.6 10 C12 10.3 12 10.8 12 11.4", fills = listOf("M11.1 13.4 a0.9 0.9 0 1 0 1.8 0 a0.9 0.9 0 1 0 -1.8 0"),
    )
    val help = icon("arrowshape.turn.up.left", "M9.5 5 L3.5 10.5 L9.5 16", "M3.5 10.5 H14 A6.5 6.5 0 0 1 20.5 17 V19.5")
    val panel = icon(
        "rectangle.tophalf.inset.filled", "M3 5.5 A2 2 0 0 1 5 3.5 H19 A2 2 0 0 1 21 5.5 V18.5 A2 2 0 0 1 19 20.5 H5 A2 2 0 0 1 3 18.5 Z",
        fills = listOf("M5.5 6 H18.5 V11.5 H5.5 Z"),
    )
    val undo = icon("arrow.uturn.backward", "M8.5 5.5 L4.5 9.5 L8.5 13.5", "M4.5 9.5 H15 A4.5 4.5 0 0 1 15 18.5 H11")
    val redo = icon("arrow.uturn.forward", "M15.5 5.5 L19.5 9.5 L15.5 13.5", "M19.5 9.5 H9 A4.5 4.5 0 0 0 9 18.5 H13")
    val copy = icon("doc.on.doc", "M8 7.5 V5 A1.5 1.5 0 0 1 9.5 3.5 H18.5 A1.5 1.5 0 0 1 20 5 V15 A1.5 1.5 0 0 1 18.5 16.5 H16", "M4 9 A1.5 1.5 0 0 1 5.5 7.5 H14.5 A1.5 1.5 0 0 1 16 9 V19 A1.5 1.5 0 0 1 14.5 20.5 H5.5 A1.5 1.5 0 0 1 4 19 Z")
    val pencil = icon("pencil", "M15.5 4.5 L19.5 8.5 L8.5 19.5 H4.5 V15.5 Z", "M13 7 L17 11")
    val check = icon("checkmark", "M5 12.5 L10 17.5 L19 7", width = 2.2f)
    /** 「最近 20 次」页每行左边圆点里的粗 ✓ 和 !（iOS checkmark / exclamationmark，weight .heavy）。 */
    val checkHeavy = icon("checkmark.heavy", "M5 12.5 L10 17.5 L19 7", width = 3.6f)
    val exclamation = icon("exclamationmark", "M12 4.5 V13.5", fills = listOf("M10.1 19 a1.9 1.9 0 1 0 3.8 0 a1.9 1.9 0 1 0 -3.8 0"), width = 3.6f)
    val lock = icon("lock", "M8 10.5 V7.5 A4 4 0 0 1 16 7.5 V10.5", "M6.5 10.5 H17.5 A1.5 1.5 0 0 1 19 12 V19 A1.5 1.5 0 0 1 17.5 20.5 H6.5 A1.5 1.5 0 0 1 5 19 V12 A1.5 1.5 0 0 1 6.5 10.5 Z", width = 2.2f)
    val pin = icon("pin", "M9 3.5 H15 L14 9 L17.5 12.5 H6.5 L10 9 Z", "M12 12.5 V20.5")
    val globe = KeyIcons.globe
    val expand = icon("arrow.up.left.and.arrow.down.right", "M14 4 H20 V10", "M20 4 L13.5 10.5", "M10 20 H4 V14", "M4 20 L10.5 13.5")
    val collapse = icon("arrow.down.right.and.arrow.up.left", "M13.5 4.5 V10.5 H19.5", "M20 4 L13.5 10.5", "M10.5 19.5 V13.5 H4.5", "M4 20 L10.5 13.5")
    val stop = icon("stop.fill", fills = listOf("M7 7 H17 V17 H7 Z"))
    val retry = icon("arrow.clockwise", "M19 12 A7 7 0 1 1 16.5 6.6", "M17 3 V7 H13")
    /** 失败键上的 ↻（iOS arrow.clockwise 13pt bold）。 */
    val retryBold = icon("arrow.clockwise.bold", "M19 12 A7 7 0 1 1 16.5 6.6", "M17 3 V7 H13", width = 2.8f)
    val replace = icon("arrow.left.arrow.right", "M7 7.5 H19 M15 3.5 L19 7.5 L15 11.5", "M17 16.5 H5 M9 12.5 L5 16.5 L9 20.5")
    /** 插头（接口页「还没有接口配置」，iOS powerplug）。 */
    val plug = icon("powerplug", "M9 3.5 V7.5", "M15 3.5 V7.5", "M6.5 7.5 H17.5 V11 A5.5 5.5 0 0 1 6.5 11 Z", "M12 16.5 V20.5")
    val insert = icon("text.insert", "M12 3.5 V20.5", "M8.5 3.5 H15.5 M8.5 20.5 H15.5", "M3.5 12 H8.5")
}

/** AI 栏键的高（iOS chipHeight：竖屏 34、横屏 32）。 */
fun chipHeight(landscape: Boolean) = if (landscape) 32f else 34f

/**
 * AI 栏（iOS AIBar）：[抽屉] [润色 ⌄] [问答 ⌄] [帮回] | [固定的风格键…] … [话筒] [撤销|重做]。
 * 安卓多一颗话筒：按住说话（07-7 的离线语音 / 07-8 的云端语音）。语音有提示时提示代替中间这一段。
 */
@Composable
fun AiBar(
    ai: AiController,
    model: KeyboardModel,
    voiceStatus: String?,
    voiceStatusOpensApp: Boolean,
    mic: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    /** 左右留多少（dp）；默认和按键对齐。横屏九宫格放在中间那块里时是 0（iOS AIBar inset: 0）。 */
    inset: Float? = null,
    voiceActive: Boolean = false,
) {
    val colors = LocalKeyboardColors.current
    val c = aiColors()
    val m = model.metrics
    val h = chipHeight(model.landscape)
    val inset = inset ?: (m.sidePadding + m.keyInsetX)
    Row(
        // 记下 AI 栏整排的位置：横屏九宫格时就是中间那块，下拉框左右不出这块（02 复查 #215）。
        modifier.fillMaxSize().onGloballyPositioned { AiLayout.bar = AiLayout.rect(it) }.padding(horizontal = inset.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PanelToggle(ai, h)
        Spacer(Modifier.width(5.dp))
        if (voiceStatus != null) {
            Text(
                voiceStatus,
                Modifier.weight(1f).dimClick(enabled = voiceStatusOpensApp) { model.openApp() }.padding(horizontal = 6.dp),
                fontSize = dpSp(15f), color = if (voiceStatusOpensApp) c.warning else colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        } else {
            // 帮回键弹出、输入框还空着时才滑过去让它露出来；打了字（或帮回键收起）就滑回最左，润色键露出来。
            // 安卓 AI 栏多一颗话筒，竖屏放不下润色、问答、帮回三颗：原来一直停在右边，每打完一个词 AI 栏重新出来又滑一次，
            // 润色键被挤到屏外，只剩问答和帮回（0.1_5 真机，用户 12-08 反馈）。
            val revealHelp = ai.helpKeyShown && !ai.helpFieldHasText
            AiKeyStrip(Modifier.weight(1f), reveal = revealHelp) { strip ->
                if (ai.showsPolishKey) StyleKey(ai, answer = false, h)
                if (ai.showsAnswerKey) StyleKey(ai, answer = true, h)
                // 帮回键弹出、收回（B1，iOS HelpKeyPop）：后面的键 spring(0.42, 0.8) 让位，键从 0.6 倍放大、淡入 spring(0.42, 0.72)
                // （[HelpKeyPop]，在屏外时先滑过去再弹）；收回缩到 0.8、0.2 秒淡出，后面的键 spring(0.4, 0.9) 补位。系统关了动画时直接跳到头。
                androidx.compose.animation.AnimatedVisibility(
                    visible = ai.helpKeyShown,
                    enter = androidx.compose.animation.expandHorizontally(
                            swiftSpring(0.42f, 0.8f, androidx.compose.ui.unit.IntSize(1, 1)), expandFrom = Alignment.Start, clip = false,
                        ),
                    exit = androidx.compose.animation.scaleOut(androidx.compose.animation.core.tween(200, easing = androidx.compose.animation.core.EaseIn), targetScale = 0.8f) +
                        androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(200, easing = androidx.compose.animation.core.EaseIn)) +
                        androidx.compose.animation.shrinkHorizontally(
                            swiftSpring(0.4f, 0.9f, androidx.compose.ui.unit.IntSize(1, 1)), shrinkTowards = Alignment.Start, clip = false,
                        ),
                ) {
                    HelpKeyPop(ai, h, strip, revealHelp)
                }
                ai.voiceText?.let { VoicePolishKey(ai, h) }
                val pins = ai.settings.pinnedStyles.filter { (_, answer) -> if (answer) ai.showsAnswerKey else ai.showsPolishKey }
                if (pins.isNotEmpty()) {
                    if (ai.showsPolishKey || ai.showsAnswerKey || ai.helpKeyShown) Box(Modifier.size(1.dp, 20.dp).background(colors.separator))
                    pins.forEach { (style, answer) -> PinnedKey(ai, style, answer, h) }
                }
                if (ai.aiBlocked) {
                    Text(
                        stringResource(R.string.ime_ai_blocked),
                        Modifier.dimClick { ai.togglePanel() }.padding(horizontal = 4.dp),
                        fontSize = dpSp(13f), color = colors.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Spacer(Modifier.width(5.dp))
        mic()
        if (model.showsQuickEntry) {
            if (voiceActive || model.holdingMic) {
                // 保留原话筒触摸坐标，录音中不留可点击的入口。
                Spacer(Modifier.width(63.dp))
            } else {
                Spacer(Modifier.width(5.dp))
                QuickEntryKey(model)
            }
        }
        Spacer(Modifier.width(5.dp))
        UndoRedoPair(ai, h)
    }
}

/**
 * AI 栏中间能左右滑的一段（iOS AIKeyStrip）：哪边还有被遮住的键，哪边就渐隐（约这一段的 9%，最少 12）；
 * 滑到头那边收掉。[reveal] 变成 true 时（帮回键弹出、输入框空着）0.2 秒滑到让它露出来；变回 false 时 0.2 秒滑回最左。
 * 这一段占满 AI 栏整排的高（竖屏 44，键 34，上下各留 5；横屏 38、键 32，各留 3），渐隐用的离屏层按这个高裁：
 * 执行中键下的投影（往下偏 1.75、模糊 2.75，iOS runningShadow）才露得出来，不会齐着键的上下边被切掉（02 对照 12-07）。
 */
@Composable
private fun AiKeyStrip(
    modifier: Modifier,
    reveal: Boolean,
    content: @Composable androidx.compose.foundation.layout.RowScope.(strip: StripReveal) -> Unit,
) {
    val scroll = rememberScrollState()
    val density = LocalDensity.current
    val strip = remember(scroll) { StripReveal(scroll, with(density) { 8.dp.toPx() }) }
    // 帮回键弹出来以后（弹出前它自己先滑，见 [HelpKeyPop]）：输入框清空、位置变了时再滑到它露出来。
    androidx.compose.runtime.LaunchedEffect(reveal, strip.right, strip.width, strip.popped) {
        if (!reveal || !strip.popped || strip.width == 0 || strip.right <= 0f) return@LaunchedEffect
        val target = strip.target().coerceIn(0, scroll.maxValue)
        if (target > scroll.value) scroll.animateScrollTo(target, androidx.compose.animation.core.tween(200))
    }
    // 只在 reveal 变成 false 的那一下滑回去：之后手指滑到右边看固定键，不会被拉回来。
    androidx.compose.runtime.LaunchedEffect(reveal) {
        if (!reveal && scroll.value > 0) scroll.animateScrollTo(0, androidx.compose.animation.core.tween(200))
    }
    val left = scroll.value > 0
    val right = scroll.value < scroll.maxValue
    // 两头渐隐只在手指滑的时候 0.15 秒动画（B9，iOS AIKeyStrip animateFade）；键变多变少（冷启动、帮回键弹出）时直接换。
    var lastMax by remember { mutableStateOf(scroll.maxValue) }
    val fadeSpec: androidx.compose.animation.core.AnimationSpec<Float> =
        if (scroll.maxValue == lastMax) androidx.compose.animation.core.tween(150, easing = androidx.compose.animation.core.EaseOut)
        else androidx.compose.animation.core.snap()
    androidx.compose.runtime.SideEffect { lastMax = scroll.maxValue }
    val leftAlpha by androidx.compose.animation.core.animateFloatAsState(if (left) 1f else 0f, fadeSpec, label = "fadeL")
    val rightAlpha by androidx.compose.animation.core.animateFloatAsState(if (right) 1f else 0f, fadeSpec, label = "fadeR")
    Row(
        modifier
            .fillMaxHeight()
            .onGloballyPositioned { strip.width = it.size.width; AiLayout.strip = AiLayout.rect(it) }
            .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                val fade = maxOf(12.dp.toPx(), size.width * 0.09f)
                if (leftAlpha > 0f) drawRect(
                    Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 1f - leftAlpha), Color.Black), startX = 0f, endX = fade),
                    size = androidx.compose.ui.geometry.Size(fade, size.height), blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
                )
                if (rightAlpha > 0f) drawRect(
                    Brush.horizontalGradient(listOf(Color.Black, Color.Black.copy(alpha = 1f - rightAlpha)), startX = size.width - fade, endX = size.width),
                    topLeft = androidx.compose.ui.geometry.Offset(size.width - fade, 0f),
                    size = androidx.compose.ui.geometry.Size(fade, size.height), blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
                )
            }
            .horizontalScroll(scroll)
            .onGloballyPositioned { strip.inner = it },
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        content(strip)
    }
}

/**
 * AI 栏滑动区和帮回键之间传话：帮回键的位置；弹出前先滑到它露出来。
 * 位置按滑动区里内容（整排键，跟着滑）的坐标算：帮回键包在 AnimatedVisibility 里，positionInParent 量的是到动画层的距离。
 */
@androidx.compose.runtime.Stable
private class StripReveal(val scroll: androidx.compose.foundation.ScrollState, private val pad: Float) {
    var width by mutableStateOf(0)
    /** 帮回键右边在滑动区内容里的位置（px）；0 是还没量到。 */
    var right by mutableStateOf(0f)
    /** 帮回键已经开始弹：之后输入框清空等再要露出它，由滑动区自己滑。 */
    var popped by mutableStateOf(false)
    var inner: LayoutCoordinates? = null

    /** 帮回键整颗的位置（AnimatedVisibility 还在撑开时它已经是整宽，滑一次就到位）。 */
    fun report(key: LayoutCoordinates) {
        val row = inner
        if (row != null && row.isAttached && key.isAttached) right = row.localPositionOf(key, androidx.compose.ui.geometry.Offset.Zero).x + key.size.width
    }

    fun target(): Int = (right + pad - width).toInt()

    /** 帮回键要弹在看不见的地方：等量到位置、那块地方撑开（各最多 0.6 秒），0.2 秒滑过去；已经露着就不滑。 */
    suspend fun revealHelp() {
        kotlinx.coroutines.withTimeoutOrNull(600) {
            androidx.compose.runtime.snapshotFlow { right > 0f && width > 0 }.first { it }
        } ?: return
        val target = target()
        if (target <= scroll.value) return
        kotlinx.coroutines.withTimeoutOrNull(600) { androidx.compose.runtime.snapshotFlow { scroll.maxValue }.first { it >= target } }
        scroll.animateScrollTo(target.coerceAtMost(scroll.maxValue), androidx.compose.animation.core.tween(200))
    }
}

/**
 * 帮回键弹出（B1，iOS HelpKeyPop）：从 0.6 倍放大、淡入 spring(0.42, 0.72)，弹出后 0.32 秒 logo 跳一下。
 * 窄屏上（安卓 AI 栏多一颗话筒）帮回键常弹在 AI 栏外面：先 0.2 秒滑到它露出来，再弹（02 复查录屏 r1 第 1 条：原来边滑边弹，
 * 弹的那一下在屏外，看到的是键滑进来）。不用滑时马上弹。系统关了动画：直接出来，不弹不跳。
 */
@Composable
private fun HelpKeyPop(ai: AiController, h: Float, strip: StripReveal, revealWanted: Boolean) {
    val animate = remember { systemAnimationsOn() }
    val pop = remember { androidx.compose.animation.core.Animatable(if (animate) 0f else 1f) }
    var popping by remember { mutableStateOf(!animate) }
    val wanted by androidx.compose.runtime.rememberUpdatedState(revealWanted)
    androidx.compose.runtime.LaunchedEffect(Unit) {
        if (animate) {
            if (wanted) strip.revealHelp()
            popping = true
            strip.popped = true
            pop.animateTo(1f, swiftSpring(0.42f, 0.72f))
        } else {
            strip.popped = true
        }
    }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose {
            strip.popped = false
            strip.right = 0f
        }
    }
    Box(
        Modifier
            .onGloballyPositioned { strip.report(it) }
            .graphicsLayer {
                val p = pop.value
                val s = 0.6f + 0.4f * p
                scaleX = s
                scaleY = s
                alpha = p.coerceIn(0f, 1f)
            },
    ) { HelpKey(ai, h) { popping } }
}

/** 抽屉键：36 宽胶囊；展开时浅紫底紫描边；收着时有没看过的新结果，图标变紫、右上角紫点。 */
@Composable
private fun PanelToggle(ai: AiController, h: Float) {
    val colors = LocalKeyboardColors.current
    val c = aiColors()
    val open = ai.expanded
    Box(
        Modifier
            .size(36.dp, h.dp)
            .clip(CircleShape)
            .dimClick { ai.togglePanel() }
            .background(if (open) c.toggleOpenFill else colors.key, RoundedCornerShape(50))
            .border(if (open) 1.5.dp else 0.dp, if (open) c.toggleOpenStroke else Color.Transparent, RoundedCornerShape(50))
            .semantics { contentDescription = if (open) L("收起结果", "Hide result", "結果を隠す") else L("展开结果", "Show result", "結果を表示") },
        contentAlignment = Alignment.Center,
    ) {
        Icon(AiIcons.panel, null, Modifier.size(18.dp), tint = if (open) c.toggleOpenIcon else if (ai.showsNewResult) c.newDot else colors.text)
        if (ai.showsNewResult) Box(Modifier.align(Alignment.TopEnd).padding(3.dp).size(8.dp).background(c.newDot, CircleShape))
    }
}

/**
 * 润色键 / 问答键：左边是名字（点了执行，执行中点了停止），竖线右边 ⌄ 打开风格下拉框。
 * 润色键写当前风格名，问答键固定写「问答」。
 */
@Composable
private fun StyleKey(ai: AiController, answer: Boolean, h: Float) {
    val c = aiColors()
    val row = if (answer) AiController.AIRow.ANSWER_STYLES else AiController.AIRow.PROMPTS
    val keyName = if (answer) AiController.KEY_ASK else AiController.KEY_POLISH
    val open = ai.aiRow == row
    val running = ai.isRunning && ai.lastRunPin == null && ai.runOrigin == (if (answer) AiController.RunOrigin.ASK else AiController.RunOrigin.POLISH)
    val failed = !answer && !running && ai.quickStatus == AiController.QuickStatus.FAILED && ai.lastRunPin == null
    val successAt = ai.keySuccess?.takeIf { it.key == keyName }?.at
    val helpLogo = !answer && ai.polishKeyHelpLogo
    val title = if (answer) L("问答", "Ask", "質問") else ai.settings.selectedStyle?.displayName ?: L("润色", "Polish", "整える")
    val fill = if (failed) AiColors.failFill else AiColors.nebula(if (answer) CardKind.ANSWER else CardKind.POLISH)
    // AI 用不了（没配接口）时润色键的底变淡到 35%，字和图标不变（A9，iOS StyleKey faded）。
    val faded = !answer && !failed && ai.aiBlocked
    // 执行中、成功时的动效（07-8，照 iOS 0.98 AIRowViews）：logo 动、文字周围闪小星、停止图标高光绕圈、键下同色投影；
    // 成功时白光一闪、绿勾一笔画出、斜向扫光。关了「执行时的动画」走简化版。
    val full = ai.fullMotion
    val time = rememberFrameTime(running || successAt != null)
    val runStart = remember(running) { System.currentTimeMillis() }
    val frame = { successFrame(if (running) null else successAt, time.longValue, reduced = !full) }
    val logoMoving = { running || frame()?.logoAnimating == true }
    val logoBounce = { frame()?.logoScale ?: 1f }
    val fade = runningFadeAlpha(running)
    RowFrame(ai, row, h) {
        Row(
            Modifier
                .emptyTapShake(ai.keyShakes[keyName] ?: 0)
                .runningGlow(running, if (answer) AiKeyGlow.ask else AiKeyGlow.polish)
                .height(h.dp)
                .clip(RoundedCornerShape(50))
                .background(fill, alpha = if (faded) 0.35f else 1f)
                .successFlash(frame)
                .border(if (open) 1.5.dp else 0.dp, if (open) (if (answer) c.answerBorder else c.rewriteRing) else Color.Transparent, RoundedCornerShape(50)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier
                    .fillMaxHeight()
                    // 按下不变色（A1，iOS 点按区是几乎透明的底）。
                    .plainClick { if (answer) ai.askKeyTapped() else ai.polishKeyTapped() }
                    // 左内边 9、图标 16（17 的图标居中放）、间距 3（iOS StyleKey.layout：名字从 28 开始）。
                    .padding(start = 8.5.dp, end = 5.dp)
                    .desc(if (answer) stringResource(R.string.ime_ai_ask_desc) else stringResource(R.string.ime_ai_polish_desc)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                when {
                    failed -> Box(Modifier.size(17.dp), contentAlignment = Alignment.Center) { Icon(AiIcons.retryBold, null, Modifier.size(13.dp), tint = Color.White) }
                    answer -> AskIconAnimated(17.dp, Color.White, time, full, logoMoving, logoBounce)
                    else -> PolishOrHelpLogo(helpLogo, running, successAt, full, time, logoMoving, logoBounce)
                }
                Spacer(Modifier.width(2.5.dp))
                KeyLabel(
                    if (failed) L("重试", "Retry", "再試行") else title, Color.White, dpSp(14f),
                    running, fade, frame, full, time, runStart, successAt, seed = if (answer) 2 else 1, h,
                )
            }
            Box(Modifier.size(1.dp, 14.dp).background(Color.White.copy(alpha = 0.45f)))
            Box(
                Modifier
                    .fillMaxHeight()
                    .width(24.dp)
                    .plainClick { ai.toggleRow(row) }
                    .desc(if (answer) stringResource(R.string.ime_ai_answer_styles) else stringResource(R.string.ime_ai_polish_styles)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(if (open) KeyIcons.chevronUp else KeyIcons.chevronDown, null, Modifier.size(12.dp), tint = Color.White)
            }
        }
    }
}

/**
 * 润色键左边的图标：平时金色 ✨，「复制后弹出帮回键」关着、刚复制别人的话时换成彩色帮回 logo（iOS AIRowViews：HelpIcon(17)，执行中闪星、成功闪金）。
 * 两个之间交叉淡化 0.25 秒，同时 0.6 ↔ 1 缩放（B2，iOS easeInOut 0.25；关了「执行时的动画」只淡化，linear）。
 */
@Composable
private fun PolishOrHelpLogo(
    helpLogo: Boolean, running: Boolean, successAt: Long?, full: Boolean, time: androidx.compose.runtime.LongState,
    logoMoving: () -> Boolean, logoBounce: () -> Float,
) {
    val c = aiColors()
    val t by androidx.compose.animation.core.animateFloatAsState(
        if (helpLogo) 1f else 0f,
        androidx.compose.animation.core.tween(250, easing = if (full) androidx.compose.animation.core.EaseInOut else androidx.compose.animation.core.LinearEasing),
        label = "helpLogo",
    )
    Box(Modifier.size(17.dp).graphicsLayer { val b = logoBounce(); scaleX = b; scaleY = b }, contentAlignment = Alignment.Center) {
        if (t < 1f) {
            Box(Modifier.graphicsLayer { alpha = 1f - t; val k = if (full) 1f - 0.4f * t else 1f; scaleX = k; scaleY = k }) {
                PolishStarsIcon(17.dp, c.gold, time, full, { logoMoving() && !helpLogo })
            }
        }
        if (t > 0f) {
            Box(Modifier.graphicsLayer { alpha = t; val k = if (full) 0.6f + 0.4f * t else 1f; scaleX = k; scaleY = k }) {
                HelpIcon(17.dp, running = running && helpLogo && full, doneAt = successAt?.takeIf { full && helpLogo })
            }
        }
    }
}

/**
 * 键上的名字：执行中淡出、换成停止图标（宽度不变）；成功时淡出、绿勾画在名字正中，约 2 秒后名字回来；
 * 完整动效时名字周围闪 7 颗小星。
 */
@Composable
private fun KeyLabel(
    text: String, color: Color, fontSize: androidx.compose.ui.unit.TextUnit,
    running: Boolean, fade: Float, frame: () -> cn.enclavekb.enclave.ai.AiMotion.SuccessFrame?,
    full: Boolean, time: androidx.compose.runtime.LongState, runStart: Long, successAt: Long?, seed: Int, h: Float,
) {
    Box(
        (if (full) Modifier.keySparkles(time, running, runStart, successAt, seed, h.dp) else Modifier).successCheck(frame),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, Modifier.keyText(fade, frame), fontSize = fontSize, fontWeight = FontWeight.SemiBold, color = color, maxLines = 1)
        Box(Modifier.matchParentSize(), contentAlignment = Alignment.Center) {
            StopIndicator(running, full, color, Modifier.wrapContentSize(unbounded = true))
        }
    }
}

/** 记下风格键的位置，下拉框从它下面弹出来。 */
@Composable
private fun RowFrame(ai: AiController, row: AiController.AIRow, h: Float, content: @Composable () -> Unit) {
    Box(Modifier.onGloballyPositioned { AiLayout.chips[row] = AiLayout.rect(it) }) { content() }
}

/** 位置记录（按键盘根坐标）：下拉框、取消固定的小气泡跟着键走。 */
object AiLayout {
    val chips = HashMap<AiController.AIRow, Rect>()
    val pins = HashMap<String, Rect>()
    /** AI 栏整排（竖屏是键盘整宽，横屏九宫格是中间那块）。 */
    var bar: Rect? = null
    /** 中间能左右滑的那一段（看得见的范围）。仪器测试用它看润色键有没有被滑出去。 */
    var strip: Rect? = null

    /** 键在键盘里的位置。不用 boundsInRoot：键滑出 AI 栏、被栏裁掉时它是空框，下拉框就跑到键盘顶上了（横屏九宫格的 AI 栏窄，常见）。 */
    fun rect(it: LayoutCoordinates) = Rect(it.positionInRoot(), it.size.toSize())

    /** 回答卡修改中的正文：看得见的那块、光标、显示出来的第 i 个字（含光标那一格），都是屏幕坐标。仪器测试看光标滚没滚进来、点字落在哪。 */
    var cardEditor: Rect? = null
    var cardCaret: Rect? = null
    var cardShownChar: ((Int) -> Rect?)? = null

    fun screenRect(it: LayoutCoordinates) = Rect(it.positionOnScreen(), it.size.toSize())
}

/** 弹出的帮回键（复制别人的话后 1 分钟内）：绿色，点了帮回；长按「取消固定」（关掉「复制后弹出帮回键」）。 */
@Composable
private fun HelpKey(ai: AiController, h: Float, popped: () -> Boolean = { true }) {
    val running = ai.isRunning && ai.lastRunPin == AiController.HELP_KEY
    // 快速模式失败：红底「↻ 重试」，点它重来（A4，iOS HelpPopKey failed）。
    val failed = !running && ai.quickStatus == AiController.QuickStatus.FAILED && ai.lastRunPin == AiController.HELP_KEY
    val successAt = ai.keySuccess?.takeIf { it.key == AiController.HELP_KEY }?.at
    val full = ai.fullMotion
    val time = rememberFrameTime(running || successAt != null)
    val runStart = remember(running) { System.currentTimeMillis() }
    val frame = { successFrame(if (running) null else successAt, time.longValue, reduced = !full) }
    val fade = runningFadeAlpha(running)
    // 弹出后 0.32 秒 logo 轻轻一跳（1 → 1.12 → 1，B1，iOS HelpPopKey.popLogo）；系统关了动画不跳。
    val popBounce = remember { androidx.compose.animation.core.Animatable(1f) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        if (!systemAnimationsOn()) return@LaunchedEffect
        androidx.compose.runtime.snapshotFlow { popped() }.first { it }
        kotlinx.coroutines.delay(320)
        popBounce.animateTo(1.12f, androidx.compose.animation.core.tween(140, easing = androidx.compose.animation.core.EaseOut))
        popBounce.animateTo(1f, androidx.compose.animation.core.tween(220, easing = androidx.compose.animation.core.EaseInOut))
    }
    // 识意框里有还没用过的要求：键外一圈绿 + 柔光，0.2 秒淡入淡出（A3）。
    val ring by androidx.compose.animation.core.animateFloatAsState(
        if (ai.helpKeyRing) 1f else 0f, androidx.compose.animation.core.tween(200, easing = androidx.compose.animation.core.EaseOut), label = "helpRing",
    )
    Row(
        Modifier
            .onGloballyPositioned { AiLayout.pins[AiController.HELP_KEY] = AiLayout.rect(it) }
            .emptyTapShake(ai.keyShakes[AiController.HELP_KEY] ?: 0)
            .runningGlow(running, AiKeyGlow.help)
            .helpRing { ring }
            .height(h.dp)
            .clip(RoundedCornerShape(50))
            .background(if (failed) AiColors.failFill else AiColors.nebula(CardKind.HELP))
            .successFlash(frame)
            .pointerInput(Unit) {
                detectTapGestures(onTap = { ai.helpKeyTapped() }, onLongPress = { ai.pinMenu = AiController.HELP_KEY })
            }
            // 和润色键一样：左内边 9、图标 16（17 的 logo 居中放）、间距 3、名字 14；没有 ⌄，右内边 12（A2）。
            .padding(start = 8.5.dp, end = 12.dp)
            .desc(stringResource(R.string.ime_ai_reply_desc)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (failed) {
            Box(Modifier.size(17.dp), contentAlignment = Alignment.Center) { Icon(AiIcons.retryBold, null, Modifier.size(13.dp), tint = Color.White) }
        } else {
            // 共用帮回图标的白色版（iOS HelpReplyViews：HelpIcon(white: true)，执行中闪星、成功闪金）。
            HelpIcon(
                17.dp, white = true, running = running && full, doneAt = successAt?.takeIf { full },
                modifier = Modifier.graphicsLayer { val b = (frame()?.logoScale ?: 1f) * popBounce.value; scaleX = b; scaleY = b },
            )
        }
        Spacer(Modifier.width(2.5.dp))
        KeyLabel(if (failed) L("重试", "Retry", "再試行") else L("帮回", "Reply", "返信"), Color.White, dpSp(14f), running, fade, frame, full, time, runStart, successAt, seed = 7, h)
    }
}

/** 语音说完后的「润色这段」（07-8）：选中刚说的话，按现在的润色风格改。 */
@Composable
private fun VoicePolishKey(ai: AiController, h: Float) {
    Row(
        Modifier
            .height(h.dp)
            .clip(RoundedCornerShape(50))
            .background(AiColors.nebula(CardKind.POLISH))
            .plainClick { ai.polishVoice() }
            .padding(horizontal = 10.dp)
            .desc(stringResource(R.string.ime_ai_polish_voice)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(AiIcons.sparkle, null, Modifier.size(16.dp), tint = Color.White)
        Spacer(Modifier.width(3.dp))
        Text(L("润色这段", "Polish this", "これを整える"), fontSize = dpSp(14f), fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1)
    }
}

/** 固定在 AI 栏上的风格键：浅色底、功能色的字；点了按这个风格执行一次；长按「取消固定」。 */
@Composable
private fun PinnedKey(ai: AiController, style: StylePreset, answer: Boolean, h: Float) {
    val colors = LocalKeyboardColors.current
    val c = aiColors()
    val running = ai.isRunning && ai.lastRunPin == style.id
    // 快速模式失败（只有改写类会走快速模式）：红底白字「重试」，宽度不变（A4，iOS PinnedStyleKey failed）。
    val failed = !answer && !running && ai.quickStatus == AiController.QuickStatus.FAILED && ai.lastRunPin == style.id
    val successAt = ai.keySuccess?.takeIf { it.key == style.id }?.at
    val tint = if (answer) c.answerText else c.purpleText
    val full = ai.fullMotion
    val time = rememberFrameTime(running || successAt != null)
    val runStart = remember(running) { System.currentTimeMillis() }
    val frame = { successFrame(if (running) null else successAt, time.longValue, reduced = !full) }
    val fade = runningFadeAlpha(running)
    Row(
        Modifier
            .onGloballyPositioned { AiLayout.pins[style.id] = AiLayout.rect(it) }
            .emptyTapShake(ai.keyShakes[style.id] ?: 0)
            .runningGlow(running, if (answer) AiKeyGlow.ask else AiKeyGlow.polish)
            .height(h.dp)
            .clip(RoundedCornerShape(50))
            .background(if (failed) AiColors.failFill else SolidColor(colors.key))
            .successFlash(frame)
            .pointerInput(style.id) {
                detectTapGestures(onTap = { ai.pinTapped(style, answer) }, onLongPress = { ai.pinMenu = style.id })
            }
            .padding(horizontal = 11.dp)
            .semantics { contentDescription = style.displayName },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(contentAlignment = Alignment.Center) {
            // 失败时名字留着占宽（透明），「重试」叠在正中。
            Box(Modifier.graphicsLayer { alpha = if (failed) 0f else 1f }) {
                KeyLabel(style.displayName, tint, dpSp(14f), running, fade, frame, full, time, runStart, successAt, seed = 3 + kotlin.math.abs(style.id.hashCode() % 61), h)
            }
            if (failed) Text(L("重试", "Retry", "再試行"), fontSize = dpSp(14f), fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1)
        }
    }
}

/** 撤销和重做拼成一个 64 宽的胶囊，中间一条细线。 */
@Composable
private fun UndoRedoPair(ai: AiController, h: Float) {
    val colors = LocalKeyboardColors.current
    Row(
        Modifier.size(64.dp, h.dp).clip(RoundedCornerShape(50)).background(colors.key),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Half(AiIcons.undo, ai.canUndo, true, L("撤销", "Undo", "取り消す")) { ai.undo() }
        Box(Modifier.size(1.dp, 16.dp).background(colors.separator))
        Half(AiIcons.redo, ai.canRedo, false, L("重做", "Redo", "やり直す")) { ai.redo() }
    }
}

@Composable
private fun Half(icon: ImageVector, enabled: Boolean, leading: Boolean, label: String, action: () -> Unit) {
    val colors = LocalKeyboardColors.current
    Box(
        Modifier
            .width(31.5.dp)
            .fillMaxHeight()
            .dimClick(enabled = enabled, onClick = action)
            .padding(start = if (leading) 9.dp else 0.dp, end = if (leading) 0.dp else 9.dp)
            .semantics { contentDescription = label },
        contentAlignment = if (leading) Alignment.CenterStart else Alignment.CenterEnd,
    ) {
        Icon(icon, null, Modifier.size(16.dp), tint = if (enabled) colors.text else colors.secondary.copy(alpha = 0.4f))
    }
}

/** 在卡片里改字时，AI 栏换成这一条：说明 + 取消 + 完成。 */
@Composable
fun CardEditBar(ai: AiController, model: KeyboardModel, modifier: Modifier = Modifier, inset: Float? = null, barWidth: Float? = null) {
    val colors = LocalKeyboardColors.current
    val c = aiColors()
    val m = model.metrics
    val h = chipHeight(model.landscape)
    val inset = inset ?: (m.sidePadding + m.keyInsetX)
    // iOS CardEditHint（FE3）：左边浅紫胶囊「✎ 正在修改 AI 结果」，右边「取消修改」白胶囊 84 宽、「✓ 完成修改」紫色渐变 104 宽。
    Row(modifier.fillMaxSize().padding(horizontal = inset.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.weight(1f, fill = false).height(30.dp).clip(RoundedCornerShape(50)).background(c.selectedFill).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(AiIcons.pencil, null, Modifier.size(13.dp), tint = c.purpleText)
            Spacer(Modifier.width(4.dp))
            // 02：缩到 0.7 还放不下（320 宽）就换短的「正在修改」，不出省略号。可用宽 = 屏宽 − 两边 − 两颗按钮 − 间距 − 胶囊内边和笔。
            val full = stringResource(R.string.ime_ai_editing)
            val density = LocalDensity.current
            val measurer = androidx.compose.ui.text.rememberTextMeasurer()
            val screen = with(density) { androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width.toDp() }
            // barWidth：横屏九宫格中间那块的宽（这一条不占满屏宽）。
            val room = (barWidth?.dp ?: screen) - (inset * 2).dp - 84.dp - 104.dp - 16.dp - 20.dp - 17.dp
            val needed = with(density) {
                measurer.measure(full, androidx.compose.ui.text.TextStyle(fontSize = (13f * 0.7f).dp.toSp(), fontWeight = FontWeight.SemiBold), maxLines = 1).size.width.toDp()
            }
            ShrinkText(if (needed > room) stringResource(R.string.ime_ai_editing_short) else full, 13f, FontWeight.SemiBold, c.purpleText)
        }
        Spacer(Modifier.weight(0.001f))
        Box(
            Modifier.size(84.dp, h.dp).clip(RoundedCornerShape(50)).dimClick { ai.cancelCardEdit() }.background(colors.key),
            contentAlignment = Alignment.Center,
        ) { ShrinkText(stringResource(R.string.ime_ai_edit_cancel), 14f, FontWeight.SemiBold, colors.text) }
        Row(
            Modifier.size(104.dp, h.dp).clip(RoundedCornerShape(50))
                .dimClick { ai.finishCardEdit() }
                .background(Brush.horizontalGradient(listOf(Color(0xFF4F46E5), Color(0xFF7C3AED)))),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(AiIcons.check, null, Modifier.size(13.dp), tint = Color.White)
            Spacer(Modifier.width(4.dp))
            ShrinkText(stringResource(R.string.ime_ai_edit_done), 14f, FontWeight.SemiBold, Color.White)
        }
    }
}

/** 一行字，放不下先缩到 0.7（iOS minimumScaleFactor 0.7）。 */
@Composable
private fun ShrinkText(text: String, size: Float, weight: FontWeight, color: Color) {
    androidx.compose.foundation.text.BasicText(
        text, maxLines = 1, overflow = TextOverflow.Ellipsis,
        style = androidx.compose.ui.text.TextStyle(fontSize = dpSp(size), fontWeight = weight, color = color),
        autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = dpSp(size * 0.7f), maxFontSize = dpSp(size), stepSize = 0.5.sp),
    )
}

/**
 * 风格下拉框（iOS StyleDropdown，SD1 12-16 定版，design/style-dropdown/说明.md）：从被点的那颗风格键下面弹出来，盖在按键上；点框外收起。
 * 润色的最上面一行是帮回（不跟着滑），再是各风格（36 高，右边 ✓ 和图钉，图钉固定到 AI 栏，最多 5 个）、「＋ 添加润色风格」。
 * 宽按最宽那一行走（最多 224）；高度不超过 AI 栏下面剩下的，放不下在框里滚，两头 28 渐隐、右边一条细滚动条。
 * 不再有上面的小标题和底下「已固定 N / 5」两行；满 5 个再点空心图钉，被点的那一行变红 1.5 秒。
 * modifier：键盘那一层 Box 里的 matchParentSize（只盖住键盘这么大）。用 fillMaxSize 的话打开下拉时整个键盘窗口撑到满屏高，
 * 键盘跑到屏幕最上面（07-8 横屏截图里看到的，竖屏也一样）。
 */
@Composable
fun AiOverlays(ai: AiController, rootHeight: Float, modifier: Modifier) {
    if (ai.editMenu) TextEditMenu(ai, modifier)
    val row = ai.aiRow
    val pin = ai.pinMenu
    if (row == null && pin == null) return
    val density = LocalDensity.current
    Box(
        modifier
            .pointerInput(Unit) { detectTapGestures { ai.aiRow = null; ai.pinMenu = null } },
    ) {
        if (row != null) {
            val chip = AiLayout.chips[row]
            if (chip != null) {
                // 宽按内容（SD1 ②）：从键的左边往下弹；左右不出 AI 栏那一排（横屏九宫格是中间那块，润色键滑出去时贴着这块的左边放，
                // 不盖住左列的 123、#@¥，02 复查 #215），也不出屏，离边至少 4。
                val width = dropdownWidth(ai, row).dp
                val screenW = with(density) { androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width.toDp() }
                val bar = AiLayout.bar
                val minX = maxOf(4.dp, with(density) { (bar?.left ?: 0f).toDp() })
                val maxX = minOf(screenW - 4.dp, bar?.let { with(density) { it.right.toDp() } } ?: screenW) - width
                val x = with(density) { chip.left.toDp() }.coerceAtMost(maxX).coerceAtLeast(minX)
                // 照 iOS：从键下面往下弹，框最高到键盘底边上 6；键盘太矮、往下放不下最矮的框（帮回一行、一条风格）时整个往上挪，
                // 始终在键盘里面，不被键盘底边裁掉（02 复查 #207：横屏菜单要在键盘高度里面、能上下滑）。
                val lowest = rootHeight.dp - dropdownMinHeight(ai, row) - 6.dp
                val y = (with(density) { chip.bottom.toDp() } + 4.dp).coerceAtMost(lowest).coerceAtLeast(4.dp)
                val maxH = (rootHeight.dp - y - 6.dp).coerceAtLeast(dropdownMinHeight(ai, row))
                StyleDropdown(ai, row, Modifier.offset(x = x, y = y).width(width).heightIn(max = maxH))
            }
        }
        if (pin != null) {
            val frame = AiLayout.pins[pin]
            if (frame != null) {
                val x = with(density) { frame.left.toDp() }
                val y = with(density) { frame.bottom.toDp() } + 4.dp
                UnpinBubble(ai, pin, Modifier.offset(x = x, y = y))
            }
        }
    }
}

/** 下拉框的配色（iOS DropdownStyle 里 SD1 加的）：细滚动条，满 5 个那一行的浅红底、红字。 */
private class DropdownColors(val scrollBar: Color, val limitFill: Color, val limitText: Color)

private val LightDropdown = DropdownColors(Color(0x523C3C43), Color(0xFFFDE8E8), Color(0xFFD92D20))
private val DarkDropdown = DropdownColors(Color(0x61FFFFFF), Color(0xFF4A1F1F), Color(0xFFFF8A80))

private fun helpTitle() = L("帮回", "Help Reply", "返信アシスト")

private fun helpHint(ai: AiController): String {
    val name = ai.settings.selectedStyle?.displayName ?: L("润色", "Polish", "整える")
    return L("用「$name」", "in \"$name\"", "「$name」で")
}

@Composable
private fun addTitle(answer: Boolean) = stringResource(if (answer) R.string.ime_ai_add_answer_style else R.string.ime_ai_add_polish_style)

private fun showsHelp(ai: AiController, row: AiController.AIRow) = row != AiController.AIRow.ANSWER_STYLES && ai.helpReplyAvailable

/**
 * 框宽 = 最宽那一行 + 左右各 6，最多 224（SD1 ②，iOS StyleDropdown.width）。名字按半粗量（选中时变半粗，宽度不跳）；
 * 「最多固定 5 个」也算一行，提示出来时不被截。和下面画的字同一个字体（LocalTextStyle），多留 1 防止取整后被截成「…」。
 */
@Composable
private fun dropdownWidth(ai: AiController, row: AiController.AIRow): Float {
    val answer = row == AiController.AIRow.ANSWER_STYLES
    val names = (if (answer) ai.settings.answerStyles else ai.settings.styles).map { it.displayName }
    val add = addTitle(answer)
    val help = if (showsHelp(ai, row)) helpTitle() to helpHint(ai) else null
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val base = androidx.compose.material3.LocalTextStyle.current
    val density = LocalDensity.current
    val sizes = listOf(15f, 13f, 12.5f).associateWith { dpSp(it) }
    return remember(names, add, help, base, density) {
        fun w(text: String, size: Float, weight: FontWeight): Float {
            val px = measurer.measure(text, base.copy(fontSize = sizes.getValue(size), fontWeight = weight), maxLines = 1, softWrap = false).size.width
            return kotlin.math.ceil(px / density.density) + 1f
        }
        val rows = names.map { DropdownMetrics.itemWidth(w(it, 15f, FontWeight.SemiBold)) } +
            DropdownMetrics.itemWidth(w(AiController.pinLimitText, 13f, FontWeight.SemiBold)) +
            DropdownMetrics.addWidth(w(add, 15f, FontWeight.Normal)) +
            listOfNotNull(help?.let { DropdownMetrics.helpWidth(w(it.first, 15f, FontWeight.SemiBold), w(it.second, 12.5f, FontWeight.Normal)) })
        DropdownMetrics.boxWidth(rows)
    }
}

@Composable
private fun StyleDropdown(ai: AiController, row: AiController.AIRow, modifier: Modifier) {
    val colors = LocalKeyboardColors.current
    val c = aiColors()
    val d = if (c.dark) DarkDropdown else LightDropdown
    val answer = row == AiController.AIRow.ANSWER_STYLES
    val styles = if (answer) ai.settings.answerStyles else ai.settings.styles
    val selected = if (answer) ai.settings.selectedAnswerStyle?.id else ai.settings.selectedStyle?.id
    val accent = if (answer) c.answerText else c.purpleText
    val scroll = rememberScrollState()
    val density = LocalDensity.current
    // 列表那一块（帮回一行不算）能看到多高（px）：渐隐和滚动条跟着它和滚动位置。
    var region by remember { mutableStateOf(0) }
    // 打开时当前那条不在看得见的范围里，先滚到它，放在中间（iOS scrollTo anchor: .center）；放得下时 maxValue 是 0，不动。
    androidx.compose.runtime.LaunchedEffect(row, scroll.maxValue, region) {
        val index = styles.indexOfFirst { it.id == selected }
        if (index >= 0 && scroll.maxValue > 0 && region > 0) {
            val item = with(density) { DropdownMetrics.ITEM.dp.toPx() }
            scroll.scrollTo((item * index + item / 2 - region / 2f).toInt().coerceIn(0, scroll.maxValue))
        }
    }
    val toDp = { px: Float -> px / density.density }
    val regionDp = toDp(region.toFloat())
    val contentDp = toDp((region + scroll.maxValue).toFloat())
    val offsetDp = toDp(scroll.value.toFloat())
    val fades = DropdownMetrics.fades(regionDp, contentDp, offsetDp)
    val bar = if (region > 0) DropdownMetrics.scrollBar(regionDp, contentDp, offsetDp) else null
    // 两头渐隐只在手指滑的时候 0.15 秒动画；可见高或列表高刚变过（打开、键盘高度变了、换了问答 / 润色）那一下直接换（同 AI 栏）。
    var lastSize by remember { mutableStateOf(region to scroll.maxValue) }
    val fadeSpec: androidx.compose.animation.core.AnimationSpec<Float> =
        if (lastSize == (region to scroll.maxValue)) androidx.compose.animation.core.tween(150, easing = androidx.compose.animation.core.EaseOut)
        else androidx.compose.animation.core.snap()
    androidx.compose.runtime.SideEffect { lastSize = region to scroll.maxValue }
    val topAlpha by androidx.compose.animation.core.animateFloatAsState(if (fades.top) 1f else 0f, fadeSpec, label = "fadeTop")
    val bottomAlpha by androidx.compose.animation.core.animateFloatAsState(if (fades.bottom) 1f else 0f, fadeSpec, label = "fadeBottom")
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier
            .shadow(10.dp, shape)
            .background(c.dropdownFill, shape)
            .clip(shape)
            .pointerInput(Unit) { detectTapGestures { } }
            .semantics { paneTitle = if (answer) L("问答风格", "Answer style", "回答スタイル") else L("润色风格", "Polish style", "整えるスタイル") }
            .padding(DropdownMetrics.INSET.dp),
    ) {
        if (showsHelp(ai, row)) {
            HelpRow(ai)
            Box(Modifier.padding(vertical = 3.dp).fillMaxWidth().height(0.5.dp).background(colors.secondary.copy(alpha = 0.25f)))
        }
        // 右边一条 3 宽的细滚动条（SD1 ④）：放不下时一直在，离框右边 2（在图钉点按区外面），不接点按、不被渐隐盖。
        Box(
            Modifier.weight(1f, fill = false).drawWithContent {
                drawContent()
                if (bar != null) drawRoundRect(
                    d.scrollBar,
                    topLeft = androidx.compose.ui.geometry.Offset(size.width + (DropdownMetrics.INSET - 2f - 3f).dp.toPx(), bar.y.dp.toPx()),
                    size = androidx.compose.ui.geometry.Size(3.dp.toPx(), bar.height.dp.toPx()),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(1.5.dp.toPx()),
                )
            },
        ) {
            // 上面还有被遮住的就上面 28 渐隐，下面还有就下面渐隐；滑到头那边收掉（SD1 ③，做法同 AI 栏两头：遮罩）。
            Column(
                Modifier
                    .onSizeChanged { region = it.height }
                    .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
                    .drawWithContent {
                        drawContent()
                        val fade = DropdownMetrics.FADE.dp.toPx()
                        if (topAlpha > 0f) drawRect(
                            Brush.verticalGradient(listOf(Color.Black.copy(alpha = 1f - topAlpha), Color.Black), startY = 0f, endY = fade),
                            size = androidx.compose.ui.geometry.Size(size.width, fade), blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
                        )
                        if (bottomAlpha > 0f) drawRect(
                            Brush.verticalGradient(listOf(Color.Black, Color.Black.copy(alpha = 1f - bottomAlpha)), startY = size.height - fade, endY = size.height),
                            topLeft = androidx.compose.ui.geometry.Offset(0f, size.height - fade),
                            size = androidx.compose.ui.geometry.Size(size.width, fade), blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
                        )
                    }
                    .verticalScroll(scroll),
            ) {
                styles.forEach { style ->
                    StyleItem(
                        title = style.displayName, selected = style.id == selected, limit = ai.pinLimitHit == style.id,
                        accent = accent, colors = d, pinned = ai.settings.isPinned(style.id), shakes = ai.pinLimitShakes[style.id] ?: 0,
                        onPin = { ai.togglePin(style) },
                    ) { if (answer) ai.selectAnswerStyle(style) else ai.selectStyle(style) }
                }
                // 「＋ 添加润色风格」：打开 App 的提示词页。＋ 占 18 宽、和字之间 6。
                Row(
                    Modifier.fillMaxWidth().height(DropdownMetrics.ADD.dp).clip(RoundedCornerShape(8.dp)).dimClick { ai.openPrompts() }.padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("＋", Modifier.width(18.dp), fontSize = dpSp(15f), color = accent, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    Spacer(Modifier.width(6.dp))
                    Text(addTitle(answer), fontSize = dpSp(15f), color = accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** 最上面一行「↩ 帮回 用『正式』 📌」：点这一行用当前润色风格帮回；图钉是「复制后弹出帮回键」开关，框不收。有待回的复制时行底浅绿。 */
@Composable
private fun HelpRow(ai: AiController) {
    val colors = LocalKeyboardColors.current
    val c = aiColors()
    val pinned = ai.settings.helpAuto
    Row(
        Modifier.fillMaxWidth().height(DropdownMetrics.ITEM.dp).clip(RoundedCornerShape(8.dp))
            .background(if (ai.helpShowsPending) c.helpRing.copy(alpha = 0.12f) else Color.Transparent),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 字和图标之间 6，后面至少空 4 再到图钉（宽度按 DropdownMetrics.helpWidth 算）。
        Row(Modifier.weight(1f).fillMaxHeight().dimClick { ai.helpRowTapped() }.padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            HelpIcon(16.dp)
            Spacer(Modifier.width(6.dp))
            Text(helpTitle(), fontSize = dpSp(15f), fontWeight = FontWeight.SemiBold, color = c.helpText, maxLines = 1, softWrap = false)
            Spacer(Modifier.width(8.dp))
            Text(helpHint(ai), Modifier.weight(1f, fill = false), fontSize = dpSp(12.5f), color = colors.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.width(4.dp))
        }
        PinButton(pinned, tint = if (pinned) c.helpText else colors.secondary.copy(alpha = 0.5f), shakes = 0) { ai.toggleHelpPopup() }
    }
}

/**
 * 一条风格：名字、✓（没选中也留 13 宽）、图钉。满 5 个再点这一行的空心图钉（SD1 ⑤）：行底浅红、名字换成红字「最多固定 5 个」、
 * 图钉变红抖一下，1.5 秒后变回。名字那一格是读屏的实时区域：换成「最多固定 5 个」时 TalkBack 读一遍（iOS 的 announcement）。
 */
@Composable
private fun StyleItem(
    title: String, selected: Boolean, limit: Boolean, accent: Color, colors: DropdownColors, pinned: Boolean, shakes: Int,
    onPin: () -> Unit, onTap: () -> Unit,
) {
    val kb = LocalKeyboardColors.current
    val c = aiColors()
    Row(
        Modifier.fillMaxWidth().height(DropdownMetrics.ITEM.dp).clip(RoundedCornerShape(8.dp))
            .background(if (limit) colors.limitFill else if (selected) c.selectedFill else Color.Transparent),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).fillMaxHeight().dimClick(onClick = onTap)
                .semantics { if (selected) this.selected = true }
                .padding(start = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (limit) AiController.pinLimitText else title,
                Modifier.weight(1f).semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite },
                fontSize = dpSp(if (limit) 13f else 15f),
                fontWeight = if (limit || selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (limit) colors.limitText else if (selected) accent else kb.text,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(4.dp))
            Icon(AiIcons.check, null, Modifier.size(13.dp).alpha(if (selected) 1f else 0f), tint = accent)
            Spacer(Modifier.width(4.dp))
        }
        PinButton(
            pinned, tint = if (limit) colors.limitText else if (pinned) accent else kb.secondary.copy(alpha = 0.5f), shakes = shakes, onClick = onPin,
        )
    }
}

/** 最右一颗图钉（AK5）：点按区 36×36，空心灰没固定、主色已固定。 */
@Composable
private fun PinButton(pinned: Boolean, tint: Color, shakes: Int, onClick: () -> Unit) {
    Box(
        Modifier.size(36.dp).dimClick(onClick = onClick).desc(if (pinned) stringResource(R.string.ime_ai_unpin) else stringResource(R.string.ime_ai_pin)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(AiIcons.pin, null, Modifier.size(15.dp).emptyTapShake(shakes), tint = tint)
    }
}

/** 下拉框最矮能缩到多高（iOS StyleDropdown.minimumHeight）：帮回一行（有的话）、一条风格、上下内边距；「添加」不算，滑到底能看到。 */
private fun dropdownMinHeight(ai: AiController, row: AiController.AIRow) = DropdownMetrics.minimumHeight(showsHelp(ai, row)).dp

@Composable
private fun UnpinBubble(ai: AiController, id: String, modifier: Modifier) {
    val colors = LocalKeyboardColors.current
    val c = aiColors()
    Row(
        modifier
            .shadow(8.dp, RoundedCornerShape(10.dp))
            .clip(RoundedCornerShape(10.dp))
            .dimClick {
                if (id == AiController.HELP_KEY) ai.toggleHelpPopup()
                else (ai.settings.styles + ai.settings.answerStyles).firstOrNull { it.id == id }?.let(ai::togglePin)
            }
            .background(c.dropdownFill)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(AiIcons.pin, null, Modifier.size(14.dp), tint = colors.text)
        Spacer(Modifier.width(6.dp))
        Text(L("取消固定", "Unpin", "固定を解除"), fontSize = dpSp(14f), color = colors.text)
    }
}

/** AI 栏右边的话筒：按住说话（照 07-7 的 MicChip 手势：往下滑出按钮算取消）。 */
@Composable
fun AiMicKey(model: KeyboardModel, h: Float, cancelDp: Float) {
    val colors = LocalKeyboardColors.current
    var pressed by remember { mutableStateOf(false) }
    Box(
        Modifier
            .size(40.dp, h.dp)
            .clip(RoundedCornerShape(50))
            .background(if (pressed) colors.pressedKey else colors.key)
            .desc(stringResource(R.string.ime_hold_to_talk))
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    pressed = true
                    model.mic(true)
                    val threshold = cancelDp.dp.toPx()
                    var armed = false
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                change.consume()
                                break
                            }
                            val nowArmed = change.position.y > size.height + threshold
                            if (nowArmed != armed) {
                                armed = nowArmed
                                model.micSlide(armed)
                            }
                            change.consume()
                        }
                    } finally {
                        pressed = false
                        model.mic(false)
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(KeyIcons.mic, null, Modifier.size(19.dp), tint = colors.text)
    }
}
