package cn.enclavekb.enclave.ime.ai

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * 帮回的图标（iOS Shared/HelpReplyVisuals.swift 的 HelpIcon，参考图 design/help-reply/HL1-帮回logo）：24×24 画布，
 * 左下一支回复箭头，周围 5 颗四角星。键盘、App 里出现帮回的地方共用（07-9 做，02 复查 #211 第三轮定）。
 *
 * - 彩色版（默认）：箭头绿色渐变 #4BE08A → #07C160，外面一圈白描边；星星金色 #FFD54F，描 #E89A00。剪贴板长按菜单、润色 ⌄ 里帮回那一行、App 里用。
 * - 白色版（[white]）：白箭头、淡金星 #FDE68A，都不描边。帮回键（绿底）上用。
 * - [running]：执行中，星星按各自的相位 1.6 秒一闪，箭头跟着轻轻往左推。
 * - [doneAt]：成功的时刻（System.currentTimeMillis()），之后 1.2 秒星星闪金、弹一下。
 * - [bounce]：整个图标的缩放（键上 logo 弹一下用）。
 * 系统关了动画（[systemAnimationsOn] 是 false）时，running、doneAt 都不动，照静止的样子画。
 */
@Composable
fun HelpIcon(
    size: Dp,
    white: Boolean = false,
    running: Boolean = false,
    bounce: Float = 1f,
    doneAt: Long? = null,
    modifier: Modifier = Modifier,
) {
    val animating = (running || doneAt != null) && systemAnimationsOn()
    // 动的时候每帧取一次时间（只在画的时候读，不引起重组）；成功的闪金放完、又不在执行中时停下。
    val now by produceState(System.currentTimeMillis(), animating, running, doneAt) {
        if (!animating) return@produceState
        while (true) {
            withFrameMillis { value = System.currentTimeMillis() }
            if (!running && (doneAt == null || value - doneAt > HelpIconDraw.DONE_MS)) break
        }
    }
    Canvas(
        modifier
            .size(size)
            .graphicsLayer {
                scaleX = bounce
                scaleY = bounce
            },
    ) {
        val time = if (animating && running) now / 1000.0 else null
        val done = if (animating) doneAt?.let { at -> ((now - at) / HelpIconDraw.DONE_MS.toDouble()).takeIf { it >= 0 && it < 1 } } else null
        HelpIconDraw.draw(this, white, time, done)
    }
}

/** 画法照 iOS HelpIcon 逐项搬（坐标都在 24×24 画布上）。 */
internal object HelpIconDraw {
    const val DONE_MS = 1200L

    private val arrowStart = Color(0xFF4BE08A)
    private val arrowEnd = Color(0xFF07C160)
    private val lightGold = Color(0xFFFDE68A)
    private val gold = Color(0xFFFFD54F)
    private val goldEdge = Color(0xFFE89A00)

    /** 圆心、半径、执行中的相位。 */
    private val stars = listOf(
        Star(19.6f, 4.6f, 3.1f, 0.0),
        Star(22.2f, 13.4f, 1.55f, 0.35),
        Star(4.2f, 4.0f, 1.5f, 0.6),
        Star(17.4f, 21.8f, 1.3f, 0.2),
        Star(2.4f, 21.2f, 1.1f, 0.8),
    )

    private data class Star(val x: Float, val y: Float, val r: Float, val phase: Double)

    /** 箭头缩到 0.78，(2.6, 4.8) 挪到 (2.4, 7.6)，给一圈星星让出地方。 */
    private const val ARROW_SCALE = 0.78f

    private fun wave(time: Double, phase: Double): Float = ((1 - cos(2 * PI * (time / 1.6 + phase))) / 2).toFloat()

    fun draw(scope: DrawScope, white: Boolean, time: Double?, done: Double?) = with(scope) {
        val k = min(size.width, size.height) / 24f
        fun p(x: Float, y: Float) = Offset(x * k, y * k)
        val w = time?.let { wave(it, 0.0) } ?: 0f
        val goldAmount = done?.let { if (it < 0.6) 1f else (1 - (it - 0.6) / 0.4).toFloat() } ?: 0f

        // 箭头：执行中放大 5%（以 (11, 13) 为中心）、往左推 1.2。
        val shaft = shaft(k)
        val head = head(k)
        val fill = if (white) SolidColor(Color.White) else Brush.linearGradient(listOf(arrowStart, arrowEnd), start = p(2f, 7f), end = p(18f, 19f))
        withTransform({
            translate(left = -1.2f * k * w)
            scale(1 + 0.05f * w, 1 + 0.05f * w, pivot = p(11f, 13f))
        }) {
            if (!white) {
                val arrow = Path().apply {
                    addPath(shaft)
                    addPath(head)
                }
                drawPath(arrow, Color.White, style = Stroke(2 * ARROW_SCALE * k, join = StrokeJoin.Round))
                drawPath(arrow, Color.White)
            }
            drawPath(shaft, fill)
            drawPath(head, fill)
            drawPath(head, fill, style = Stroke(0.8f * ARROW_SCALE * k, join = StrokeJoin.Round))
        }

        // 星星：执行中各按相位一闪（缩放 0.6–1.4、透明度 0.35–1，带白光）；成功后闪金、弹一下。
        for (star in stars) {
            val ww = time?.let { wave(it, star.phase) } ?: 0f
            val live = time != null
            val pop = done?.let { 1 + 0.3f * sin(PI * min(1.0, it * 1.2 / 0.7)).toFloat() } ?: 1f
            val scale = (if (live) 0.6f + 0.8f * ww else 1f) * pop
            val alpha = if (live) 0.35f + 0.65f * ww else 1f
            val center = p(star.x, star.y)
            // iOS 的 shadow 用一圈径向渐变代替。
            val glow = when {
                done != null -> lightGold.copy(alpha = 0.9f * goldAmount)
                live -> Color.White.copy(alpha = 0.9f * ww)
                else -> Color.Transparent
            }
            if (glow.alpha > 0f) {
                val radius = (star.r * scale + 1.2f + 1.5f * goldAmount) * k
                drawCircle(Brush.radialGradient(listOf(glow, glow.copy(alpha = 0f)), center = center, radius = radius), radius = radius, center = center)
            }
            val path = sparkle(star.x, star.y, star.r, k)
            withTransform({ scale(scale, scale, pivot = center) }) {
                drawPath(path, if (white) lightGold else gold, alpha = alpha)
                if (!white) drawPath(path, goldEdge, alpha = alpha, style = Stroke(0.45f * k, join = StrokeJoin.Round))
            }
        }
    }

    private fun arrowPoint(k: Float, x: Float, y: Float) = Offset((2.4f + (x - 2.6f) * ARROW_SCALE) * k, (7.6f + (y - 4.8f) * ARROW_SCALE) * k)

    /** 箭身：前段粗 4.4（y 8.8–13.2），往右下弯到尾巴，尾巴圆头（圆心 20.2, 16.6，半径 1.7）。 */
    private fun shaft(k: Float) = Path().apply {
        fun a(x: Float, y: Float) = arrowPoint(k, x, y)
        a(8.6f, 13.2f).let { moveTo(it.x, it.y) }
        a(12.6f, 13.2f).let { lineTo(it.x, it.y) }
        cubic(a(15.4f, 13.02f), a(18.0f, 14.2f), a(18.51f, 16.81f))
        // 尾巴的圆头从 172.9° 经下面绕到 -7.1°（iOS clockwise: true，在 y 朝下的画布上是往角度变小的方向画）。
        arcTo(Rect(a(20.2f, 16.6f), 1.7f * ARROW_SCALE * k), 172.9f, -180f, false)
        cubic(a(21.65f, 13.4f), a(20.0f, 11.0f), a(17.71f, 9.79f))
        cubic(a(16.2f, 9.05f), a(14.1f, 8.86f), a(12.6f, 8.81f))
        a(8.6f, 8.8f).let { lineTo(it.x, it.y) }
        close()
    }

    /** 箭头三角：(2.6, 11)、(9.6, 4.8)、(9.6, 17.2)。 */
    private fun head(k: Float) = Path().apply {
        arrowPoint(k, 2.6f, 11f).let { moveTo(it.x, it.y) }
        arrowPoint(k, 9.6f, 4.8f).let { lineTo(it.x, it.y) }
        arrowPoint(k, 9.6f, 17.2f).let { lineTo(it.x, it.y) }
        close()
    }

    /** 四角星：上下左右四个尖，腰收到半径的 22%。 */
    private fun sparkle(cx: Float, cy: Float, r: Float, k: Float) = Path().apply {
        val w = r * 0.22f
        fun q(x: Float, y: Float) = Offset(x * k, y * k)
        q(cx, cy - r).let { moveTo(it.x, it.y) }
        cubic(q(cx + w, cy - w), q(cx + w, cy - w), q(cx + r, cy))
        cubic(q(cx + w, cy + w), q(cx + w, cy + w), q(cx, cy + r))
        cubic(q(cx - w, cy + w), q(cx - w, cy + w), q(cx - r, cy))
        cubic(q(cx - w, cy - w), q(cx - w, cy - w), q(cx, cy - r))
        close()
    }

    private fun Path.cubic(c1: Offset, c2: Offset, to: Offset) = cubicTo(c1.x, c1.y, c2.x, c2.y, to.x, to.y)
}
