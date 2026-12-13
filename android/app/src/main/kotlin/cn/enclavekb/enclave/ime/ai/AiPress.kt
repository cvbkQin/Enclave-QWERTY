package cn.enclavekb.enclave.ime.ai

import android.graphics.BlurMaskFilter
import android.os.Build
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp

/*
 * AI 栏、回答卡上的按下样子（T128 A1，照 iOS，02 12-13 定：去掉安卓默认的灰块）：
 * - 润色键、问答键、帮回键、固定的风格键：按下不变色（iOS 点按区是 0.001 透明的底，按下看不出）→ [plainClick]。
 * - ▭、撤销重做、回答卡上的小按钮、提示卡按钮：按下整颗暗 12%（iOS KeyPressStyle：brightness −0.12），松手回来 → [dimClick]。
 *   是把每个颜色通道减 0.12（和 iOS 一样），透明的地方不变：小图标按钮只暗图标，不出一块灰。
 */

/** brightness −0.12：每个通道减 0.12×255，透明度不变。 */
private val PressedFilter = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            1f, 0f, 0f, 0f, -0.12f * 255f,
            0f, 1f, 0f, 0f, -0.12f * 255f,
            0f, 0f, 1f, 0f, -0.12f * 255f,
            0f, 0f, 0f, 1f, 0f,
        ),
    ),
)

/** 按下时把这一块（这个修饰符后面画的所有东西，含底色）暗 12%。按下与否只在画的时候读，不引起重组。 */
fun Modifier.pressDim(pressed: State<Boolean>): Modifier = drawWithContent {
    if (!pressed.value) {
        drawContent()
        return@drawWithContent
    }
    drawIntoCanvas { canvas ->
        canvas.saveLayer(Rect(Offset.Zero, size), Paint().apply { colorFilter = PressedFilter })
        drawContent()
        canvas.restore()
    }
}

/**
 * 点了执行、按下暗 12%（iOS KeyPressStyle）。放在 background 前面，底色一起暗；点按区就是这个修饰符所在的大小。
 */
@Composable
fun Modifier.dimClick(enabled: Boolean = true, label: String? = null, onClick: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed = source.collectIsPressedAsState()
    return pressDim(pressed).clickable(source, indication = null, enabled = enabled, onClickLabel = label, onClick = onClick)
}

/** 点了执行、按下不变色（iOS 润色键、问答键的点按区）。 */
@Composable
fun Modifier.plainClick(enabled: Boolean = true, onClick: () -> Unit): Modifier =
    clickable(remember { MutableInteractionSource() }, indication = null, enabled = enabled, onClick = onClick)

/** 按下的状态（自己处理手势的键用：按住时整颗暗 12%）。 */
@Composable
fun rememberPressed(source: InteractionSource): State<Boolean> = source.collectIsPressedAsState()

/**
 * SwiftUI 的 spring(response:dampingFraction:) 换成 Compose 的弹簧：阻尼比一样，刚度 = (2π / response)²。
 * 例如 spring(0.42, 0.72) → dampingRatio 0.72、stiffness 约 224。
 */
fun <T> swiftSpring(response: Float, damping: Float, visibilityThreshold: T? = null): SpringSpec<T> {
    val omega = (2 * Math.PI / response).toFloat()
    return spring(dampingRatio = damping, stiffness = omega * omega, visibilityThreshold = visibilityThreshold)
}

/**
 * 帮回键外面的亮圈（iOS HelpPopKey：识意框里有还没用过的要求时，键外 3 一圈 2 宽 #34D399，加 4 的柔光 60%，0.2 秒淡入淡出）。
 * [alpha] 是淡入淡出到哪了（0 不画）。放在 clip 前面，画在键外面。
 */
fun Modifier.helpRing(alpha: () -> Float): Modifier = drawWithContent {
    drawContent()
    val a = alpha()
    if (a <= 0f) return@drawWithContent
    val out = 3.dp.toPx()
    val line = 2.dp.toPx()
    // 描边画在往外 3 的那圈里面（strokeBorder）：中线在往外 3 − 1 的地方。
    val inset = out - line / 2
    val topLeft = Offset(-inset, -inset)
    val ringSize = Size(size.width + inset * 2, size.height + inset * 2)
    val radius = ringSize.height / 2
    val ring = HelpRingColor
    if (Build.VERSION.SDK_INT >= 28) {
        drawIntoCanvas { canvas ->
            val paint = android.graphics.Paint().apply {
                isAntiAlias = true
                style = android.graphics.Paint.Style.STROKE
                strokeWidth = line
                color = ring.copy(alpha = 0.6f * a).toArgb()
                maskFilter = BlurMaskFilter(4.dp.toPx(), BlurMaskFilter.Blur.NORMAL)
            }
            canvas.nativeCanvas.drawRoundRect(
                topLeft.x, topLeft.y, topLeft.x + ringSize.width, topLeft.y + ringSize.height, radius, radius, paint,
            )
        }
    }
    drawRoundRect(ring.copy(alpha = a), topLeft = topLeft, size = ringSize, cornerRadius = CornerRadius(radius), style = Stroke(line))
}

/** #34D399（iOS HelpStyle.hex(0x34D399)，浅色、深色一样）。 */
val HelpRingColor = Color(0xFF34D399)
