package cn.enclavekb.enclave.ime.ai

import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.LinearGradientShader
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cn.enclavekb.enclave.ai.L
import cn.enclavekb.enclave.ime.keyboard.EnterCrossPopup
import cn.enclavekb.enclave.ime.keyboard.KRect
import cn.enclavekb.enclave.ime.keyboard.LocalKeyboardColors
import cn.enclavekb.enclave.ime.keyboard.dpSp

/** 回答卡展开、焦点在识意框时的回车（对齐清单第 70 条，EA1 / EA2，iOS EnterAskStyle）。 */
object EnterAskStyle {
    /** 整颗底色：识意渐变 #8B5CF6 → #EC4899，160°（从上偏左到下偏右）。 */
    val keyGradient: Brush = object : ShaderBrush() {
        override fun createShader(size: Size): Shader = LinearGradientShader(
            Offset(size.width * 0.33f, size.height * 0.03f), Offset(size.width * 0.67f, size.height * 0.97f),
            listOf(Color(0xFF8B5CF6), Color(0xFFEC4899)),
        )
    }
    /** 上段「↑ ✨ 润色」#6D4AE8，下段「← 问答」#2F6FEA。 */
    val polishSegment = Color(0xFF6D4AE8)
    val askSegment = Color(0xFF2F6FEA)
    /** 十字里的两格：润色紫渐变 #8B5CF6 → #6D4AE8，问答蓝渐变 #3B82F6 → #4F7FE8（左上到右下）。 */
    val polishCell = listOf(Color(0xFF8B5CF6), Color(0xFF6D4AE8))
    val askCell = listOf(Color(0xFF3B82F6), Color(0xFF4F7FE8))
    const val CORNER = 8.5f
    const val SEGMENT_HEIGHT = 22f
    /** 十字里选中那一段长到 40 高。 */
    const val SEGMENT_HIGHLIGHT_HEIGHT = 40f
    /** 上下两段 22 加中段至少 30 才画三段；全键盘的回车只有一行高，只画中段。 */
    const val SEGMENTED_MIN_HEIGHT = 76f

    val title: String get() = L("识意", "Smart Ask", "意図を読む")
    val polishTitle: String get() = L("润色", "Polish", "整える")
    val askTitle: String get() = L("问答", "Ask", "質問")
}

/**
 * 回车键本身（EA1）：三段式，上润色、中识意、下问答；执行中整颗换成停止图标；识意框空着是浅色「识意」。
 * 全键盘的回车放不下三段：只画中段，十字里选中哪个就写哪个。点哪儿都是识意，按住或拖动弹十字（[EnterCrossView]）。
 */
@Composable
fun EnterAiFace(
    ai: AiController.EnterAI,
    modifier: Modifier = Modifier,
    pressed: Boolean = false,
    /** 十字弹出时回车同步亮起对应的段。 */
    highlight: EnterCrossPopup.Choice? = null,
    crossShowing: Boolean = false,
) {
    val colors = LocalKeyboardColors.current
    val idle = ai.empty && !ai.running
    BoxWithConstraints(
        modifier
            .graphicsLayer { alpha = if (pressed && !crossShowing) 0.8f else 1f }
            .clip(RoundedCornerShape(EnterAskStyle.CORNER.dp))
            .background(if (idle) SolidColor(colors.returnSoft) else EnterAskStyle.keyGradient),
        contentAlignment = Alignment.Center,
    ) {
        val compact = maxHeight < EnterAskStyle.SEGMENTED_MIN_HEIGHT.dp
        when {
            idle -> MiddleLabel(colors.secondary.copy(alpha = colors.secondary.alpha * 0.6f))
            // 和 AI 栏的键同一个停止图标：高光沿边绕圈，关了「执行时的动画」停在上边。
            ai.running -> StopIndicator(running = true, moving = ai.moving, tint = Color.White)
            compact -> CompactLabel(highlight)
            else -> Segments(ai, highlight)
        }
    }
}

@Composable
private fun Segments(ai: AiController.EnterAI, highlight: EnterCrossPopup.Choice?) {
    // 拖到上 / 左格时，回车对应那段长高、亮着，其余两段 40% 透明；0.15 秒 easeOut。
    val dimmed = highlight == EnterCrossPopup.Choice.POLISH || highlight == EnterCrossPopup.Choice.ASK
    val spec = tween<Float>(150, easing = EaseOut)
    val dpSpec = tween<androidx.compose.ui.unit.Dp>(150, easing = EaseOut)
    val polishHeight by animateDpAsState(
        (if (highlight == EnterCrossPopup.Choice.POLISH) EnterAskStyle.SEGMENT_HIGHLIGHT_HEIGHT else EnterAskStyle.SEGMENT_HEIGHT).dp, dpSpec, label = "polish",
    )
    val askHeight by animateDpAsState(
        (if (highlight == EnterCrossPopup.Choice.ASK) EnterAskStyle.SEGMENT_HIGHLIGHT_HEIGHT else EnterAskStyle.SEGMENT_HEIGHT).dp, dpSpec, label = "ask",
    )
    val polishAlpha by animateFloatAsState(if (dimmed && highlight != EnterCrossPopup.Choice.POLISH) 0.4f else 1f, spec, label = "polishAlpha")
    val middleAlpha by animateFloatAsState(if (dimmed) 0.4f else 1f, spec, label = "middleAlpha")
    val askAlpha by animateFloatAsState(if (dimmed && highlight != EnterCrossPopup.Choice.ASK) 0.4f else 1f, spec, label = "askAlpha")
    Column(Modifier.fillMaxSize()) {
        if (ai.polish) {
            SegmentRow(polishHeight, polishAlpha, EnterAskStyle.polishSegment) {
                FitText("↑ ✨ " + EnterAskStyle.polishTitle, 10.5f, Modifier.weight(1f, fill = false))
            }
            SegmentDivider()
        }
        Box(Modifier.fillMaxWidth().weight(1f).graphicsLayer { alpha = middleAlpha }, contentAlignment = Alignment.Center) {
            MiddleLabel(Color.White)
        }
        if (ai.ask) {
            SegmentDivider()
            SegmentRow(askHeight, askAlpha, EnterAskStyle.askSegment) {
                FitText("←", 10.5f)
                Spacer(Modifier.width(2.dp))
                Icon(AiIcons.ask, null, Modifier.size(12.dp), tint = Color.White)
                Spacer(Modifier.width(2.dp))
                FitText(EnterAskStyle.askTitle, 10.5f, Modifier.weight(1f, fill = false))
            }
        }
    }
}

@Composable
private fun SegmentRow(height: androidx.compose.ui.unit.Dp, alpha: Float, fill: Color, content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(height).graphicsLayer { this.alpha = alpha }.background(fill).padding(horizontal = 2.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
private fun SegmentDivider() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.45f)))
}

/** 中段：放大镜 +「识意」，同一行。 */
@Composable
private fun MiddleLabel(tint: Color) {
    Row(Modifier.padding(horizontal = 4.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Icon(AiIcons.search, null, Modifier.size(17.dp), tint = tint)
        Spacer(Modifier.width(4.dp))
        FitText(EnterAskStyle.title, 15f, Modifier.weight(1f, fill = false), tint)
    }
}

/** 全键盘的一行高回车：十字里选中润色写「✨ 润色」，选中问答写问答图标加「问答」，否则是中段。 */
@Composable
private fun CompactLabel(highlight: EnterCrossPopup.Choice?) {
    when (highlight) {
        EnterCrossPopup.Choice.POLISH -> Box(Modifier.padding(horizontal = 4.dp)) { FitText("✨ " + EnterAskStyle.polishTitle, 15f) }
        EnterCrossPopup.Choice.ASK -> Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(AiIcons.ask, null, Modifier.size(14.dp), tint = Color.White)
            Spacer(Modifier.width(3.dp))
            FitText(EnterAskStyle.askTitle, 15f, Modifier.weight(1f, fill = false))
        }
        else -> MiddleLabel(Color.White)
    }
}

/** 一行粗体字，放不下就缩，最小到 0.7 倍（iOS minimumScaleFactor 0.7）。 */
@Composable
private fun FitText(text: String, size: Float, modifier: Modifier = Modifier, color: Color = Color.White) {
    BasicText(
        text, modifier,
        style = TextStyle(color = color, fontSize = dpSp(size), fontWeight = FontWeight.Bold),
        maxLines = 1, softWrap = false,
        autoSize = TextAutoSize.StepBased(minFontSize = dpSp(size * 0.7f), maxFontSize = dpSp(size), stepSize = dpSp(0.5f)),
    )
}

/**
 * 按住回车弹出的十字（EA2）：正上方「✨ 润色」、左边「问答」，中间回车照旧三段式、跟着选中的段亮起。
 * 坐标是按键区里的 dp，放在按键区的弹出层里。
 */
@Composable
fun EnterCrossView(popup: EnterCrossPopup, ai: AiController.EnterAI) {
    if (popup.polish) {
        CrossCell(popup.upFrame, popup.selected == EnterCrossPopup.Choice.POLISH, EnterAskStyle.polishCell) {
            FitText("✨ " + EnterAskStyle.polishTitle, 15f, Modifier.weight(1f, fill = false))
        }
    }
    if (popup.ask) {
        CrossCell(popup.leftFrame, popup.selected == EnterCrossPopup.Choice.ASK, EnterAskStyle.askCell) {
            Icon(AiIcons.ask, null, Modifier.size(15.dp), tint = Color.White)
            Spacer(Modifier.width(4.dp))
            FitText(EnterAskStyle.askTitle, 15f, Modifier.weight(1f, fill = false))
        }
    }
    // 回车盖在原来的键帽上，跟着选中的段亮起。
    val cap = popup.key.cap
    EnterAiFace(
        ai, Modifier.offset(cap.x.dp, cap.y.dp).size(cap.width.dp, cap.height.dp),
        highlight = popup.selected, crossShowing = true,
    )
}

/**
 * 十字的一格：白字 15 粗、圆角 8.5、投影 0 4 12 黑 25%；选中加 2 白内描边、放大 1.06、投影加深（0 6 16 黑 38%），
 * 没选中的饱和度 75%（不透明）。0.12 秒 easeOut。
 */
@Composable
private fun CrossCell(frame: KRect, selected: Boolean, fill: List<Color>, content: @Composable RowScope.() -> Unit) {
    val spec = tween<Float>(120, easing = EaseOut)
    val on by animateFloatAsState(if (selected) 1f else 0f, spec, label = "cell")
    val shape = RoundedCornerShape(EnterAskStyle.CORNER.dp)
    val muted = fill.map { saturation(it, 0.75f) }
    Box(
        Modifier
            .offset(frame.x.dp, frame.y.dp)
            .size(frame.width.dp, frame.height.dp)
            .graphicsLayer {
                val s = 1f + 0.06f * on
                scaleX = s
                scaleY = s
            }
            .cellShadow(on),
    ) {
        Box(Modifier.fillMaxSize().clip(shape).background(Brush.linearGradient(fill)))
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - on }.clip(shape).background(Brush.linearGradient(muted)))
        Box(
            Modifier.fillMaxSize().graphicsLayer { alpha = on }.drawBehind {
                val w = 2.dp.toPx()
                val r = EnterAskStyle.CORNER.dp.toPx()
                drawRoundRect(
                    Color.White, topLeft = Offset(w / 2, w / 2), size = Size(size.width - w, size.height - w),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(r - w / 2),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(w),
                )
            },
        )
        Row(
            Modifier.fillMaxSize().padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

/** 饱和度（SwiftUI saturation，按亮度往灰里收）。 */
private fun saturation(c: Color, amount: Float): Color {
    val gray = 0.2126f * c.red + 0.7152f * c.green + 0.0722f * c.blue
    return Color(gray + (c.red - gray) * amount, gray + (c.green - gray) * amount, gray + (c.blue - gray) * amount, c.alpha)
}

/** 格子下面的投影：没选中 0 4 模糊 6 黑 25%，选中 0 6 模糊 8 黑 38%（[on] 在两者间过渡）。 */
private fun Modifier.cellShadow(on: Float): Modifier =
    if (android.os.Build.VERSION.SDK_INT < 28) this else drawBehind {
        drawIntoCanvas { canvas ->
            val paint = android.graphics.Paint().apply {
                isAntiAlias = true
                color = android.graphics.Color.argb((255 * (0.25f + 0.13f * on)).toInt(), 0, 0, 0)
                maskFilter = android.graphics.BlurMaskFilter((6f + 2f * on).dp.toPx(), android.graphics.BlurMaskFilter.Blur.NORMAL)
            }
            val r = EnterAskStyle.CORNER.dp.toPx()
            val dy = (4f + 2f * on).dp.toPx()
            canvas.nativeCanvas.drawRoundRect(0f, dy, size.width, size.height + dy, r, r, paint)
        }
    }
