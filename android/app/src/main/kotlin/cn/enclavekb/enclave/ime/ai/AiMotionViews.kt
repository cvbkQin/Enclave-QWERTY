package cn.enclavekb.enclave.ime.ai

import android.graphics.BlurMaskFilter
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.LongState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.SweepGradientShader
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cn.enclavekb.enclave.ai.AiMotion
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 * 执行中、成功时的动效（07-8，照 iOS 0.98：AIKeyEffects.swift、AIVisuals.swift、AIStopIcon、FlowingBorder、SweepBand、RunningLabel）。
 * 时间每帧更新，只在画的时候读（draw / graphicsLayer 的 lambda），不引起重组；不动的时候不跑帧（iOS 0.96 弹键盘发卡那次的教训）。
 * App 里关了「执行时的动画」或系统关了动画（AiController.fullMotion 为 false）时走简化版。
 */

/** 动着的时候每帧更新的现在时间（System.currentTimeMillis）；active 为 false 时不跑。 */
@Composable
fun rememberFrameTime(active: Boolean): LongState {
    val now = remember { mutableLongStateOf(System.currentTimeMillis()) }
    if (active) {
        LaunchedEffect(Unit) {
            while (true) withFrameMillis { now.longValue = System.currentTimeMillis() }
        }
    }
    return now
}

/** 键上成功动效这一刻的样子（没有成功或已经放完是 null）。 */
fun successFrame(successAt: Long?, now: Long, reduced: Boolean): AiMotion.SuccessFrame? =
    successAt?.let { AiMotion.SuccessFrame.at(now - it, reduced) }

private val Gold = Color(0xFFFDE68A)
private val CheckGreen = Color(0xFF4ADE80)

// MARK: 星星

/** 四角星（iOS FourPointStar）：四个尖，腰收到 22%。 */
private fun DrawScope.fourPointStar(center: Offset, radius: Float, color: Color, alpha: Float) {
    if (radius <= 0f || alpha <= 0f) return
    val k = 0.22f
    val (cx, cy) = center
    val path = Path().apply {
        moveTo(cx, cy - radius)
        quadraticTo(cx + radius * k, cy - radius * k, cx + radius, cy)
        quadraticTo(cx + radius * k, cy + radius * k, cx, cy + radius)
        quadraticTo(cx - radius * k, cy + radius * k, cx - radius, cy)
        quadraticTo(cx - radius * k, cy - radius * k, cx, cy - radius)
        close()
    }
    drawPath(path, color, alpha = alpha.coerceIn(0f, 1f))
}

/** 润色键的 ✨（三颗星，和 [AiIcons.sparkles] 同样的路径）：每颗单独画，好各自缩放、闪。 */
private object SparklesPaths {
    data class Star(val path: Path, val center: Offset, val phase: Double)

    private fun parse(d: String) = PathParser().parsePathString(d).toPath()

    val stars = listOf(
        Star(parse("M10 4 C10.6 8.4 12.6 10.4 17 11 C12.6 11.6 10.6 13.6 10 18 C9.4 13.6 7.4 11.6 3 11 C7.4 10.4 9.4 8.4 10 4 Z"), Offset(10f, 11f), 0.0),
        Star(parse("M18 2.5 C18.3 4.3 19.2 5.2 21 5.5 C19.2 5.8 18.3 6.7 18 8.5 C17.7 6.7 16.8 5.8 15 5.5 C16.8 5.2 17.7 4.3 18 2.5 Z"), Offset(18f, 5.5f), 0.35),
        Star(parse("M18 15 C18.25 16.5 19 17.25 20.5 17.5 C19 17.75 18.25 18.5 18 20 C17.75 18.5 17 17.75 15.5 17.5 C17 17.25 17.75 16.5 18 15 Z"), Offset(18f, 17.5f), 0.7),
    )
}

/**
 * 润色的 ✨（iOS PolishStars）：平时不动；执行中（和成功后 logo 还在动的那段）大星几乎不动（1.0↔1.08），
 * 小星错开闪（0.6↔1.4 倍、35%↔100%，带白色微光）；glowing 为 false 时小星只轻微闪（1↔0.8、100%↔70%）。
 * animating、bounce 在画的时候才读。
 */
@Composable
fun PolishStarsIcon(size: Dp, tint: Color, time: LongState, glowing: Boolean, animating: () -> Boolean, bounce: () -> Float = { 1f }) {
    Canvas(Modifier.size(size).graphicsLayer { val b = bounce(); scaleX = b; scaleY = b }) {
        val k = this.size.width / 24f
        val live = animating()
        val t = if (live) time.longValue else 0L
        SparklesPaths.stars.forEachIndexed { index, star ->
            val wave = if (live) AiMotion.wave(t, star.phase) else 0f
            val big = index == 0
            val scale = when {
                !live -> 1f
                big -> 1f + 0.08f * wave
                glowing -> 0.6f + 0.8f * wave
                else -> 1f - 0.2f * wave
            }
            val alpha = when {
                big || !live -> 1f
                glowing -> 0.35f + 0.65f * wave
                else -> 1f - 0.3f * wave
            }
            withTransform({
                scale(k, k, pivot = Offset.Zero)
                scale(scale, scale, pivot = star.center)
            }) {
                if (live && glowing && !big && wave > 0.05f) {
                    // 白色微光（iOS shadow radius 3）：同一颗星放大一圈、很淡。
                    withTransform({ scale(1.6f, 1.6f, pivot = star.center) }) { drawPath(star.path, Color.White, alpha = 0.3f * wave) }
                }
                drawPath(star.path, tint, alpha = alpha)
            }
        }
    }
}

/** 问答图标（和 [AiIcons.ask] 同样的线条）拆开画：气泡连问号、问号下的点。 */
private object AskPaths {
    private fun parse(d: String) = PathParser().parsePathString(d).toPath()
    val bubble = parse("M4 5.5 A2.5 2.5 0 0 1 6.5 3 H17.5 A2.5 2.5 0 0 1 20 5.5 V14 A2.5 2.5 0 0 1 17.5 16.5 H11 L6.5 20.5 V16.5 A2.5 2.5 0 0 1 4 14 Z")
    val question = parse("M9.8 7.8 A2.2 2.2 0 1 1 12.6 10 C12 10.3 12 10.8 12 11.4")
    val dot = parse("M11.1 13.4 a0.9 0.9 0 1 0 1.8 0 a0.9 0.9 0 1 0 -1.8 0")
    val pivot = Offset(12f, 11.5f)
}

/**
 * 问答图标（iOS AskIcon 执行中的动法，安卓保留自己的线条图标）：执行中气泡连问号 1→1.06 呼吸（1.6 秒）；问号下的点 .45↔1；
 * 左上偶尔冒一颗白色小星。glowing 为 false 时只让点轻微闪。
 */
@Composable
fun AskIconAnimated(size: Dp, tint: Color, time: LongState, glowing: Boolean, animating: () -> Boolean, bounce: () -> Float = { 1f }) {
    Canvas(Modifier.size(size).graphicsLayer { val b = bounce(); scaleX = b; scaleY = b }) {
        val k = this.size.width / 24f
        val live = animating()
        val t = if (live) time.longValue else 0L
        val w = if (live) AiMotion.wave(t, 0.0) else 0f
        val w2 = if (live) AiMotion.wave(t, 0.35) else 0f
        val w3 = if (live) AiMotion.wave(t, 0.7) else 0f
        val full = live && glowing
        val stroke = Stroke(width = 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        withTransform({ scale(k, k, pivot = Offset.Zero) }) {
            val breathe = if (full) 1f + 0.06f * w else 1f
            withTransform({ scale(breathe, breathe, pivot = AskPaths.pivot) }) {
                drawPath(AskPaths.bubble, tint, style = stroke)
                drawPath(AskPaths.question, tint, style = stroke)
                val dotAlpha = when {
                    full -> 0.45f + 0.55f * w3
                    live -> 1f - 0.3f * w3
                    else -> 1f
                }
                drawPath(AskPaths.dot, tint, alpha = dotAlpha)
            }
            if (full) fourPointStar(Offset(2.2f, 3f), 1.6f * (0.4f + 0.8f * w2), Color.White, 0.2f + 0.7f * w2)
        }
    }
}

// MARK: 停止图标

/**
 * 执行中键上的停止图标（iOS AIStopIcon，PS6）：26×15 胶囊，tint 18% 底、38% 细边；中间 6.4 的圆角方块；
 * 一段高光（周长 22%）沿边每 1.2 秒绕一圈；moving 为 false 时停在上边。开始时淡入（略放大），停止 / 完成后淡出。
 */
@Composable
fun StopIndicator(running: Boolean, moving: Boolean, tint: Color, modifier: Modifier = Modifier) {
    val shown by animateFloatAsState(if (running) 1f else 0f, tween(250), label = "stop")
    val time = rememberFrameTime(running && moving)
    if (shown <= 0f && !running) return
    Canvas(modifier.size(26.dp, 15.dp).graphicsLayer { alpha = shown; val s = 0.85f + 0.15f * shown; scaleX = s; scaleY = s }) {
        val w = size.width
        val h = size.height
        val r = h / 2
        drawRoundRect(tint.copy(alpha = 0.18f), cornerRadius = CornerRadius(r, r))
        val border = 1.4.dp.toPx()
        drawRoundRect(tint.copy(alpha = 0.38f), topLeft = Offset(border / 2, border / 2), size = Size(w - border, h - border),
            cornerRadius = CornerRadius(r - border / 2, r - border / 2), style = Stroke(border))
        // 高光：从上边正中顺时针，绕一圈。
        val inset = 0.8.dp.toPx()
        val ring = capsulePath(inset, inset, w - inset, h - inset)
        val measure = PathMeasure().apply { setPath(ring, false) }
        val length = measure.length
        val phase = if (moving && running) AiMotion.phase(time.longValue, 1200.0) else 0f
        val start = phase * length
        val end = start + 0.22f * length
        val lineWidth = 1.6.dp.toPx()
        val highlight = Stroke(lineWidth, cap = StrokeCap.Round)
        Path().also { measure.getSegment(start, minOf(end, length), it, true); drawPath(it, tint, style = highlight) }
        if (end > length) Path().also { measure.getSegment(0f, end - length, it, true); drawPath(it, tint, style = highlight) }
        val square = 6.4.dp.toPx()
        drawRoundRect(tint, topLeft = Offset((w - square) / 2, (h - square) / 2), size = Size(square, square), cornerRadius = CornerRadius(1.5.dp.toPx()))
    }
}

/** 胶囊的边，从上边正中开始顺时针。 */
private fun capsulePath(left: Float, top: Float, right: Float, bottom: Float): Path {
    val r = (bottom - top) / 2
    return Path().apply {
        moveTo((left + right) / 2, top)
        lineTo(right - r, top)
        arcTo(androidx.compose.ui.geometry.Rect(right - 2 * r, top, right, bottom), -90f, 180f, false)
        lineTo(left + r, bottom)
        arcTo(androidx.compose.ui.geometry.Rect(left, top, left + 2 * r, bottom), 90f, 180f, false)
        close()
    }
}

// MARK: 键上的几层

/** 执行中文字淡出、停止后淡回来（iOS runningFade），和停止图标交叉淡变。 */
@Composable
fun runningFadeAlpha(running: Boolean): Float {
    val a by animateFloatAsState(if (running) 0f else 1f, tween(250), label = "runningFade")
    return a
}

/**
 * 键上文字那块：执行中的淡出、成功时淡出回来（iOS successText）。文字模糊只在 Android 12 以上有。
 * frame 在画的时候才算。
 */
fun Modifier.keyText(runningAlpha: Float, frame: () -> AiMotion.SuccessFrame?): Modifier = graphicsLayer {
    val fx = frame()
    alpha = runningAlpha * (fx?.textAlpha ?: 1f)
    translationY = (fx?.textDrop ?: 0f) * density
    if (Build.VERSION.SDK_INT >= 31) {
        val blur = (fx?.textBlur ?: 0f) * density
        renderEffect = if (blur > 0.05f) androidx.compose.ui.graphics.BlurEffect(blur, blur) else null
    }
}

/**
 * 成功时盖在整颗键上的白光一闪和斜向扫光（宽 68、斜 35°，从键左边外扫到右边外）。要放在 clip 后面，扫光才剪在胶囊里。
 * 扫光的明暗照 iOS（0 → 28% 处 10% → 47%–53% 38% → 72% 处 10% → 0），只写左半边 4 个点、右半边镜像（TileMode.Mirror）：
 * #202 一层层单独放试出来：原来 6 个点（5 段）的扫光一出来，CI 模拟器的显卡模拟（SwiftShader）就整个崩掉；回答卡的扫光（3 个点）和流光边框（5 个点）一直没事。
 */
fun Modifier.successFlash(frame: () -> AiMotion.SuccessFrame?): Modifier = drawWithContent {
    drawContent()
    val fx = frame() ?: return@drawWithContent
    if (fx.flash > 0f) drawRect(Color.White.copy(alpha = fx.flash))
    val sweep = fx.sweep ?: return@drawWithContent
    val beam = 68.dp.toPx()
    val cx = -56.dp.toPx() + sweep * (size.width + 122.dp.toPx())
    val cy = size.height / 2
    val tall = 140.dp.toPx()
    rotate(35f, pivot = Offset(cx, cy)) {
        drawRect(
            Brush.horizontalGradient(
                0f to Color.White.copy(alpha = 0f), 0.56f to Color.White.copy(alpha = 0.10f), 0.94f to Color.White.copy(alpha = 0.38f),
                1f to Color.White.copy(alpha = 0.38f),
                startX = cx - beam / 2, endX = cx, tileMode = TileMode.Mirror,
            ),
            topLeft = Offset(cx - beam / 2, cy - tall / 2), size = Size(beam, tall),
        )
    }
}

/** 绿勾（24×20 画布 (3,10.5) → (9.5,16.5) → (21,3.5)），画在这一块正中，一笔画出来。 */
fun Modifier.successCheck(frame: () -> AiMotion.SuccessFrame?): Modifier = drawWithContent {
    drawContent()
    val fx = frame() ?: return@drawWithContent
    if (fx.checkAlpha <= 0f) return@drawWithContent
    val w = 24.dp.toPx()
    val h = 20.dp.toPx()
    val left = (size.width - w) / 2
    val top = (size.height - h) / 2
    val sx = w / 24f
    val sy = h / 20f
    val path = Path().apply {
        moveTo(left + 3 * sx, top + 10.5f * sy)
        lineTo(left + 9.5f * sx, top + 16.5f * sy)
        lineTo(left + 21 * sx, top + 3.5f * sy)
    }
    val measure = PathMeasure().apply { setPath(path, false) }
    val drawn = Path().also { measure.getSegment(0f, measure.length * fx.check.coerceIn(0f, 1f), it, true) }
    withTransform({ scale(fx.checkScale, fx.checkScale, pivot = Offset(size.width / 2, size.height / 2)) }) {
        // 微光 rgba(74,222,128,.55)：宽一圈、淡。
        drawPath(drawn, CheckGreen.copy(alpha = 0.3f * fx.checkAlpha), style = Stroke(7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawPath(drawn, CheckGreen, alpha = fx.checkAlpha, style = Stroke(4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/**
 * 执行中文字周围闪 7 颗小星（iOS KeySparkles，对齐清单第 63 条），放在文字那一块上：开始 250ms 淡入，成功后 300ms 淡出。
 * keyHeight：整颗键的高（星星的上下位置按键高算，会画到这一块外面，被键的胶囊剪掉）。只在完整动效时放。
 */
fun Modifier.keySparkles(
    time: LongState, running: Boolean, runStartedAt: Long, successAt: Long?, seed: Int, keyHeight: Dp,
): Modifier = drawWithContent {
    drawContent()
    val now = time.longValue
    val level = AiMotion.sparkLevel(running, now - runStartedAt, successAt?.let { now - it })
    if (level <= 0f) return@drawWithContent
    val d = density
    val top = (size.height - keyHeight.toPx()) / 2
    for (s in AiMotion.sparks(now - runStartedAt, level, seed, 0f, size.width / d, keyHeight.value)) {
        if (s.radius <= 0.2f) continue
        fourPointStar(Offset(s.x * d, top + s.y * d), s.radius * d, if (s.yellow) Gold else Color.White, 0.9f * s.alpha)
    }
}

/**
 * 执行中键下面的同色柔投影（iOS runningShadow）：AI 栏的键在左右滑动区里，上下只剩约 5dp，照样片画会被齐齐切掉，按剩下的地方收小。
 * 模糊要 Android 9 以上才画得出来，更早的不画（画出来是一块硬边）。放在 clip 前面。
 */
fun Modifier.runningGlow(on: Boolean, color: Color): Modifier =
    if (!on || Build.VERSION.SDK_INT < 28) this else drawBehind {
        val blur = 2.75.dp.toPx()
        val dy = 1.75.dp.toPx()
        drawIntoCanvas { canvas ->
            val paint = android.graphics.Paint().apply {
                isAntiAlias = true
                this.color = color.toArgb()
                maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
            }
            canvas.nativeCanvas.drawRoundRect(0f, dy, size.width, size.height + dy, size.height / 2, size.height / 2, paint)
        }
    }

/** 执行中投影：润色 rgba(124,77,240,.5)、问答 rgba(59,130,246,.5)、帮回 rgba(16,185,129,.55)。 */
object AiKeyGlow {
    val polish = Color(124, 77, 240).copy(alpha = 0.5f)
    val ask = Color(59, 130, 246).copy(alpha = 0.5f)
    val help = Color(16, 185, 129).copy(alpha = 0.55f)
}

/**
 * 没字时点 ✨、快速模式失败时被点那颗键（iOS EmptyTapShake，NC2）：按下缩到 96%，60ms 后回弹，同时左右 ±3dp 晃两下共 240ms。
 * 系统关了动画时不动。trigger 是 AiController.keyShakes 里这颗键的次数，变大才晃。
 */
fun Modifier.emptyTapShake(trigger: Int): Modifier = composed {
    val scale = remember { Animatable(1f) }
    val dx = remember { Animatable(0f) }
    val seen = remember { mutableIntStateOf(trigger) }
    LaunchedEffect(trigger) {
        if (trigger <= seen.intValue) { seen.intValue = trigger; return@LaunchedEffect }
        seen.intValue = trigger
        if (!systemAnimationsOn()) return@LaunchedEffect
        launch {
            scale.animateTo(0.96f, tween(60))
            scale.animateTo(1f, spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMediumLow))
        }
        delay(60)
        for (x in listOf(3f, -3f, 3f, -3f, 0f)) dx.animateTo(x, tween(48))
    }
    graphicsLayer {
        scaleX = scale.value
        scaleY = scale.value
        translationX = dx.value * density
    }
}

// MARK: 回答卡

/** 生成中流光边框的颜色：润色品牌渐变、问答天蓝、帮回绿（iOS Brand.gradient / answerRing / HelpStyle.flowRing）。 */
object FlowRing {
    val polish = listOf(Color(0xFF4F46E5), Color(0xFF7C3AED), Color(0xFFFDE68A), Color(0xFFA78BFA))
    val answer = listOf(Color(0xFF0284C7), Color(0xFF38BDF8), Color(0xFFBAE6FD), Color(0xFF7DD3FC))
    val help = listOf(Color(0xFF059669), Color(0xFF10B981), Color(0xFFA7F3D0), Color(0xFF34D399))

    fun of(tint: AiController.CardTint) = when (tint) {
        AiController.CardTint.POLISH -> polish
        AiController.CardTint.ANSWER -> answer
        AiController.CardTint.HELP -> help
    }
}

private val Violet = Color(0xFF7C3AED)

/** 外圈淡光（iOS FlowingBorder 的光晕，周期 1.6 秒轻微明暗）。放在 clip 前面。 */
fun Modifier.flowHalo(time: LongState, colors: List<Color>, corner: Dp): Modifier = drawBehind {
    val wave = AiMotion.wave(time.longValue)
    val alpha = 0.18f + 0.14f * wave
    val r = corner.toPx()
    // 没有模糊，用两圈不同宽的淡线叠出柔边。
    drawRoundRect(colors[1].copy(alpha = alpha * 0.5f), topLeft = Offset(-2.dp.toPx(), -2.dp.toPx()),
        size = Size(size.width + 4.dp.toPx(), size.height + 4.dp.toPx()), cornerRadius = CornerRadius(r + 2.dp.toPx()), style = Stroke(3.dp.toPx()))
    drawRoundRect(colors[1].copy(alpha = alpha), topLeft = Offset(-0.5.dp.toPx(), -0.5.dp.toPx()),
        size = Size(size.width + 1.dp.toPx(), size.height + 1.dp.toPx()), cornerRadius = CornerRadius(r + 0.5.dp.toPx()), style = Stroke(2.dp.toPx()))
}

/**
 * 生成中卡片里的两层（画在内容上面）：斜向扫光（约 300dp 宽，中间 #7C3AED 16%，斜 18°，一趟 1.6 秒，iOS SweepBand），
 * 和沿边框转圈的渐变描边（1.6dp，iOS FlowingBorder）。放在 clip 后面。
 */
fun Modifier.flowingCard(time: LongState, colors: List<Color>, corner: Dp): Modifier = drawWithContent {
    drawContent()
    val now = time.longValue
    val phase = AiMotion.phase(now)
    val band = 300.dp.toPx()
    val x = -band + (size.width + band) * phase
    rotate(18f, pivot = Offset(x + band / 2, size.height / 2)) {
        drawRect(
            Brush.horizontalGradient(listOf(Violet.copy(alpha = 0f), Violet.copy(alpha = 0.16f), Violet.copy(alpha = 0f)), startX = x, endX = x + band),
            topLeft = Offset(x, -size.height / 2), size = Size(band, size.height * 2),
        )
    }
    val line = 1.6.dp.toPx()
    val center = Offset(size.width / 2, size.height / 2)
    val shader = SweepGradientShader(center, colors + colors.first())
    shader.setLocalMatrix(android.graphics.Matrix().apply { setRotate(phase * 360f, center.x, center.y) })
    val r = corner.toPx() - line / 2
    drawRoundRect(ShaderBrush(shader), topLeft = Offset(line / 2, line / 2), size = Size(size.width - line, size.height - line),
        cornerRadius = CornerRadius(r, r), style = Stroke(line))
}

/** 生成中卡头那行小字的流光（iOS RunningLabel）：一道 40dp 宽的亮光从左扫到右，只亮在字上，一趟 1.6 秒。 */
fun Modifier.runningShimmer(time: LongState, on: Boolean): Modifier =
    if (!on) this else graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        val phase = AiMotion.phase(time.longValue)
        val band = 40.dp.toPx()
        val x = -band + (size.width + band) * phase
        drawRect(
            Brush.horizontalGradient(listOf(Color.White.copy(alpha = 0f), Color.White.copy(alpha = 0.75f), Color.White.copy(alpha = 0f)), startX = x, endX = x + band),
            topLeft = Offset(x, 0f), size = Size(band, size.height), blendMode = BlendMode.SrcAtop,
        )
    }
