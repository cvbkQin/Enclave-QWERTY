package cn.enclavekb.enclave.ime.ai

import android.graphics.BlurMaskFilter
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.enclavekb.enclave.ai.CubicBezier
import cn.enclavekb.enclave.ai.HelpWait
import cn.enclavekb.enclave.ai.L
import cn.enclavekb.enclave.ime.keyboard.LocalKeyboardColors
import cn.enclavekb.enclave.ime.keyboard.dpSp
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/*
 * 帮回开始前的等待条（T128 B3，照 iOS HelpWaitViews.swift，逻辑稿二之二、二之三，HW1–HW5）：
 * - HelpWaitBrush：回答卡上半格的绿色干笔刷，一行行横向笔触长短不齐，前面跑着一层更淡更糊的墨晕；
 *   1.5 秒走满（接近右边放慢），走满时提亮一下再淡掉；点识意框打断时顿住、变灰、往回收 70、淡掉。
 * - helpWaitFlash：走满那一刻整张卡（含识意框）闪一下，卡边 0.11 秒变绿、外面一圈绿色柔光，再淡成生成中的流光。
 * - 关了「执行时的动画」或系统关了动画：不画笔刷，卡头写「1.5 秒后自动回」，走满时卡边绿色 0.2 秒淡入、0.2 秒淡出。
 * 状态在 AiController：helpWait、helpWaitLanded、helpWaitFlashing、helpWaitBrushOn。
 * 模糊（笔刷 1.4、墨晕 10）要 Android 12 以上，更早的不糊。
 */

private object HelpWaitInk {
    /** 帮回绿 #10B981，打断时褪成的中性灰 #8E8E93。 */
    val green = floatArrayOf(16f, 185f, 129f)
    val gray = floatArrayOf(142f, 142f, 147f)

    /** 笔刷：左边 18% 到右边 24%（深色 24% → 32%），前沿后面 250 再浓 16%（深色 20%）。 */
    fun brush(dark: Boolean) = if (dark) floatArrayOf(0.24f, 0.32f, 0.20f) else floatArrayOf(0.18f, 0.24f, 0.16f)

    /** 墨晕：浅色 #047857 11%，深色 #6EE7B7 9%。 */
    fun haze(dark: Boolean) = if (dark) Color(110, 231, 183).copy(alpha = 0.09f) else Color(4, 120, 87).copy(alpha = 0.11f)

    /** 帮回绿往中性灰靠：0 原色，1 是灰。 */
    fun tint(desaturated: Float): Color {
        val k = desaturated.coerceIn(0f, 1f)
        return Color(
            red = (green[0] + (gray[0] - green[0]) * k) / 255f,
            green = (green[1] + (gray[1] - green[1]) * k) / 255f,
            blue = (green[2] + (gray[2] - green[2]) * k) / 255f,
        )
    }
}

/** 这一帧笔刷什么样（长度都是 dp）。 */
private class BrushFrame(val front: Float, val alpha: Float, val desaturate: Float, val haze: Float, val lift: Float)

private fun clamp(x: Double) = x.coerceIn(0.0, 1.0)

/** 按状态算出笔刷前沿、透明度、灰度（iOS HelpWaitPainter.paint）。[width] 是这一块的宽（dp）。 */
private fun brushFrame(wait: HelpWait?, landed: Long?, now: Long, width: Float): BrushFrame? {
    if (landed != null) {
        // 到位：笔刷满格，亮度 1 → 1.45 → 1（0.26 秒），到位后 0.04 秒起 0.38 秒淡掉。
        val d = (now - landed) / 1000.0
        val fade = 1 - clamp((d - 0.04) / 0.38)
        if (fade <= 0) return null
        val lift = if (d < 0.26) 1 + 0.45 * sin(PI * max(d, 0.0) / 0.26) else 1.0
        return BrushFrame(width + 60f, fade.toFloat(), 0f, 0f, lift.toFloat())
    }
    wait ?: return null
    val stopped = wait.interruptedAt
    if (stopped != null) {
        // 打断：顿住，0.06 秒起 0.3 秒褪成灰，同时往回收 70（0.64 秒）；灰了再淡（0.3–0.76 秒）。
        val d = (now - stopped) / 1000.0 - 0.06
        val alpha = 1 - clamp((d - 0.3) / 0.46)
        if (alpha <= 0) return null
        val reached = (wait.interruptProgress ?: 0.0) * width
        val back = 70 * CubicBezier.RETRACT.value(clamp(d / 0.64))
        return BrushFrame((reached - back).toFloat(), alpha.toFloat(), clamp(d / 0.3).toFloat(), alpha.toFloat(), 1f)
    }
    // 等着：起步 0.16 秒淡入，前沿照曲线往右扫。
    val e = (now - wait.startedAt) / 1000.0
    val alpha = clamp(e / 0.16).toFloat()
    return BrushFrame((HelpWait.progress(e) * width).toFloat(), alpha, 0f, alpha, 1f)
}

/** 0…1 之间的固定伪随机数：同一行每帧一样（iOS HelpWaitPainter.hash）。 */
private fun hash(n: Int, salt: Int): Double {
    var x = n.toLong() * 374_761_393L + salt.toLong() * 668_265_263L
    x = (x xor (x ushr 13)) * 1_274_126_177L
    x = x xor (x ushr 16)
    return java.lang.Long.remainderUnsigned(x, 10_000L) / 10_000.0
}

/** 这一行比前沿落后多少（dp）：每行固定一截（0–46）加一截随前沿慢慢变的（0–28），像笔毛拖过纸面。 */
private fun lag(row: Int, front: Double): Double {
    val fixed = 46 * hash(row, 7).pow(1.6)
    val t = front / 70 + hash(row, 13) * 10
    val i = floor(t)
    val f = t - i
    val s = f * f * (3 - 2 * f)
    val wobble = hash(row * 131 + i.toInt(), 3) * (1 - s) + hash(row * 131 + i.toInt() + 1, 3) * s
    return fixed + 28 * wobble
}

private const val ROW = 1.5f

/** 墨晕：一行行（每 3 行一条），门槛低一些、比笔刷超前 40。 */
private fun DrawScope.paintHaze(frame: BrushFrame, dark: Boolean) {
    val d = density
    val width = size.width / d
    val rows = ceil(size.height / d / ROW).toInt()
    val shade = HelpWaitInk.haze(dark)
    var row = 0
    while (row < rows) {
        val end = frame.front + 40 - lag(row + 977, frame.front.toDouble()).toFloat() * 0.7f
        if (end > 0) {
            val w = min(end, width + 80)
            val fade = max(0f, (end - 60) / end)
            drawRect(
                Brush.horizontalGradient(0f to shade, fade to shade, 1f to shade.copy(alpha = 0f), startX = 0f, endX = w * d),
                topLeft = Offset(0f, row * ROW * d), size = Size(w * d, ROW * 3 * d),
            )
        }
        row += 3
    }
}

/** 笔刷：每一行笔触各自落后一截，前沿后面 250 更浓，尽头 22 羽化。lift：到位时提亮。 */
private fun DrawScope.paintBrush(frame: BrushFrame, dark: Boolean) {
    val d = density
    val width = size.width / d
    val rows = ceil(size.height / d / ROW).toInt()
    val ink = HelpWaitInk.brush(dark)
    val color = HelpWaitInk.tint(frame.desaturate)
    for (row in 0 until rows) {
        val end = min(frame.front - lag(row, frame.front.toDouble()).toFloat(), width + 40)
        if (end <= 2) continue
        // 笔刷里一丝丝深浅：66%–92%。
        val depth = 0.66f + 0.26f * hash(row, 31).toFloat()
        fun a(x: Float): Float {
            val base = ink[0] + (ink[1] - ink[0]) * (x / width).coerceIn(0f, 1f)
            val near = ink[2] * (1 - (end - x) / 250f).coerceIn(0f, 1f)
            return min((base + near) * depth * frame.lift, 1f)
        }
        val feather = min(22f, end / 2)
        val backStart = max(0f, end - 250)
        val stops = ArrayList<Pair<Float, Color>>(4)
        stops += 0f to color.copy(alpha = a(0f))
        if (backStart > 0) stops += backStart / end to color.copy(alpha = a(backStart))
        stops += (end - feather) / end to color.copy(alpha = a(end - feather))
        stops += 1f to color.copy(alpha = 0f)
        drawRect(
            Brush.horizontalGradient(*stops.toTypedArray(), startX = 0f, endX = end * d),
            topLeft = Offset(0f, row * ROW * d), size = Size(end * d, (ROW + 0.6f) * d),
        )
    }
}

/**
 * 回答卡上半格后面的绿色干笔刷。填满给它的大小；上面两个角圆 12，下边和识意框相接不圆。
 * 只在 App 里开着「执行时的动画」、系统也没关动画时画。
 */
@Composable
fun HelpWaitBrush(ai: AiController, modifier: Modifier = Modifier) {
    val on = ai.helpWaitBrushOn && ai.fullMotion
    val time = rememberFrameTime(on)
    if (!on) return
    val dark = LocalKeyboardColors.current.dark
    Box(modifier.clip(RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp))) {
        // 墨晕：糊 10。
        Canvas(
            Modifier.fillMaxSize().graphicsLayer {
                val f = brushFrame(ai.helpWait, ai.helpWaitLanded, time.longValue, size.width / density)
                alpha = f?.haze ?: 0f
                renderEffect = BlurEffect(10.dp.toPx(), 10.dp.toPx())
            },
        ) {
            val f = brushFrame(ai.helpWait, ai.helpWaitLanded, time.longValue, size.width / density) ?: return@Canvas
            if (f.haze > 0f && f.front > 0f) paintHaze(f, dark)
        }
        // 笔刷：糊 1.4。
        Canvas(
            Modifier.fillMaxSize().graphicsLayer {
                val f = brushFrame(ai.helpWait, ai.helpWaitLanded, time.longValue, size.width / density)
                alpha = f?.alpha ?: 0f
                renderEffect = BlurEffect(1.4.dp.toPx(), 1.4.dp.toPx())
            },
        ) {
            val f = brushFrame(ai.helpWait, ai.helpWaitLanded, time.longValue, size.width / density) ?: return@Canvas
            if (f.front > 0f) paintBrush(f, dark)
        }
    }
}

private object HelpWaitFlash {
    /** 整卡闪光的亮度：0.07 秒到顶，再按 cubic-bezier(.2,.7,.3,1) 退，0.42 秒退完。 */
    fun flash(d: Double): Float = when {
        d <= 0 || d >= 0.42 -> 0f
        d < 0.07 -> (d / 0.07).toFloat()
        else -> (1 - CubicBezier.FLASH_OUT.value((d - 0.07) / 0.35)).toFloat()
    }

    /** 卡边的绿：0.11 秒变绿，到位后 0.08 秒起 0.32 秒淡掉。 */
    fun edge(d: Double): Float = if (d <= 0) 0f else max(0.0, minOf(d / 0.11, 1.0, 1 - (d - 0.08) / 0.32)).toFloat()

    /** 外面的绿色柔光：和绿边一起亮，到位后 0.08 秒起 0.26 秒收掉。 */
    fun halo(d: Double): Float = if (d <= 0) 0f else max(0.0, minOf(d / 0.11, 1.0, 1 - (d - 0.08) / 0.26)).toFloat()

    /** 关了动画：卡边绿色 0.2 秒淡入、0.2 秒淡出。 */
    fun reducedPulse(d: Double): Float = when {
        d < 0 -> 0f
        d < 0.2 -> (d / 0.2).toFloat()
        d < 0.4 -> (1 - (d - 0.2) / 0.2).toFloat()
        else -> 0f
    }
}

/**
 * 走满那一刻整张卡（含识意框）闪一下（iOS helpWaitFlash）：一层亮光左淡右亮，0.07 秒到顶、0.42 秒退完；
 * 卡边 0.11 秒变绿，外面一圈 3 宽绿 30% 加 18 宽绿色柔光 34%，0.08 秒起淡掉，露出底下已经在转的生成中流光。
 * 放在 clip 前面（柔光、外圈画在卡外面）。[time] 是 helpWaitFlashing 时每帧更新的时间。
 */
fun Modifier.helpWaitFlash(ai: AiController, time: androidx.compose.runtime.LongState, corner: androidx.compose.ui.unit.Dp, dark: Boolean): Modifier = drawWithContent {
    val landed = ai.helpWaitLanded
    val on = ai.helpWaitFlashing && landed != null
    val reduced = !ai.fullMotion
    val d = if (on) (time.longValue - landed!!) / 1000.0 else 0.0
    val r = corner.toPx()
    if (on && !reduced && Build.VERSION.SDK_INT >= 28) {
        val k = HelpWaitFlash.halo(d)
        if (k > 0f) drawIntoCanvas { canvas ->
            val paint = android.graphics.Paint().apply {
                isAntiAlias = true
                style = android.graphics.Paint.Style.STROKE
                strokeWidth = 18.dp.toPx()
                color = HelpRingColor.copy(alpha = 0.34f * k).toArgb()
                maskFilter = BlurMaskFilter(9.dp.toPx(), BlurMaskFilter.Blur.NORMAL)
            }
            canvas.nativeCanvas.drawRoundRect(0f, 0f, size.width, size.height, r, r, paint)
        }
    }
    drawContent()
    if (!on) return@drawWithContent
    if (!reduced) {
        val k = HelpWaitFlash.flash(d)
        if (k > 0f) {
            val mint = Color(0xFFD1FAE5)
            val colors = if (dark) listOf(mint.copy(alpha = 0.10f), mint.copy(alpha = 0.22f), mint.copy(alpha = 0.38f))
            else listOf(Color.White.copy(alpha = 0.30f), Color.White.copy(alpha = 0.55f), Color(0xFFECFDF5).copy(alpha = 0.85f))
            drawRoundRect(Brush.horizontalGradient(colors), cornerRadius = CornerRadius(r), alpha = k)
        }
    }
    val k = if (reduced) HelpWaitFlash.reducedPulse(d) else HelpWaitFlash.edge(d)
    if (k <= 0f) return@drawWithContent
    if (!reduced) {
        // 外圈：往外 1.5 的那圈，3 宽，绿 30%。
        val o = 1.5.dp.toPx()
        drawRoundRect(
            HelpRingColor.copy(alpha = 0.3f * k), topLeft = Offset(-o, -o), size = Size(size.width + o * 2, size.height + o * 2),
            cornerRadius = CornerRadius(r + o), style = Stroke(3.dp.toPx()),
        )
    }
    // 卡边：1.5 宽，画在卡里面。
    val w = 1.5.dp.toPx()
    drawRoundRect(
        HelpRingColor.copy(alpha = k), topLeft = Offset(w / 2, w / 2), size = Size(size.width - w, size.height - w),
        cornerRadius = CornerRadius(r - w / 2), style = Stroke(w),
    )
}

/**
 * 等待时回答卡上半格（iOS HelpWaitCardBody，HW1 ①）：卡头「回 AI 帮回 · 正式」，正文是要回的那句原话，灰字、左边 2 宽绿竖线，最多两行。
 * 关了动画时不画笔刷，卡头右边写「1.5 秒后自动回」；停下来以后不写。
 */
@Composable
fun HelpWaitCardBody(ai: AiController, wait: HelpWait) {
    val colors = LocalKeyboardColors.current
    val c = aiColors()
    val head = L("AI 帮回", "AI reply", "AI 返信")
    val style = ai.settings.selectedStyle?.displayName
    Column(
        Modifier
            .fillMaxSize()
            .padding(start = 14.dp, end = 12.dp, top = 6.dp)
            .semantics { contentDescription = head + L("，回复：", ", replying to: ", "、返信先：") + wait.message },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(Modifier.height(14.dp), verticalAlignment = Alignment.CenterVertically) {
            ReplyBadge()
            Spacer(Modifier.width(5.dp))
            // 标题占掉右边小字以外的地方（按内容宽，放不下才截）；原来标题和空白各分一半，「AI 帮回 · 润色」被截成「AI 帮回 · …」（02 复查录屏 r1 第 4 条）。
            Text(
                if (style != null) "$head · $style" else head, Modifier.weight(1f),
                fontSize = dpSp(12f), fontWeight = FontWeight.Bold, color = c.helpText, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (!wait.interrupted && !ai.fullMotion) {
                Spacer(Modifier.width(6.dp))
                Text(L("1.5 秒后自动回", "Replies in 1.5 s", "1.5 秒後に自動で返信"), fontSize = dpSp(12f), color = colors.secondary, maxLines = 1)
            }
        }
        Row(Modifier.heightIn(max = 44.dp)) {
            Box(Modifier.width(2.dp).fillMaxHeight().background(Color(0xFF10B981), RoundedCornerShape(1.dp)))
            Spacer(Modifier.width(8.dp))
            Text(wait.message, Modifier.weight(1f), fontSize = dpSp(15f), lineHeight = dpSp(20f), color = colors.secondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** 「回」小标（iOS ReplyBadge，竖屏卡头 14×14、字 9.5）：底 #D1FAE5、字 #047857；深色底绿 18%、字 #6EE7B7。 */
@Composable
fun ReplyBadge() {
    val dark = LocalKeyboardColors.current.dark
    Box(
        Modifier.size(14.dp).background(if (dark) Color(0xFF10B981).copy(alpha = 0.18f) else Color(0xFFD1FAE5), RoundedCornerShape(4.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            L("回", "R", "返"), fontSize = dpSp(9.5f), fontWeight = FontWeight.Bold,
            color = if (dark) Color(0xFF6EE7B7) else Color(0xFF047857), maxLines = 1, lineHeight = dpSp(10f),
        )
    }
}
