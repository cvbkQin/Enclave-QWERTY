package cn.enclavekb.enclave.ai

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * AI 栏键和回答卡的动效（照 iOS 0.98 `Shared/AIKeyEffects.swift`、`AIVisuals.swift`，对齐清单第 61、63 条）：
 * 只是算每一刻的样子（纯数），画在键盘里（:app 的 ime/ai/AiMotionViews.kt）。时间都按毫秒。
 * App 里「执行时的动画」关掉、或系统关了动画时走 reduced（iOS 的 reduceMotion || !polishAnimation）。
 */
object AiMotion {
    /** 流光边框、扫光、星星闪的周期。 */
    const val CYCLE_MS = 1600.0

    /** 1.6 秒一个周期的 0…1 波（0 → 1 → 0），phase 错开（0…1）。 */
    fun wave(timeMs: Long, phase: Double = 0.0, periodMs: Double = CYCLE_MS): Float =
        ((1 - cos(2 * PI * (timeMs / periodMs + phase))) / 2).toFloat()

    /** 周期里走到哪（0…1）。 */
    fun phase(timeMs: Long, periodMs: Double = CYCLE_MS): Float = ((timeMs % periodMs.toLong()) / periodMs).toFloat()

    fun easeInOut(x: Double): Double = if (x < 0.5) 2 * x * x else 1 - (-2 * x + 2).pow(2) / 2

    private fun clamp(x: Double) = min(max(x, 0.0), 1.0)

    /** 0.7 秒的轻弹：25% 到 1.25，60% 回到 1.05，结束回 1。 */
    fun bounce(p: Double): Float {
        if (p < 0 || p >= 1) return 1f
        if (p < 0.25) return (1 + 0.25 * p / 0.25).toFloat()
        if (p < 0.6) return (1.25 - 0.2 * (p - 0.25) / 0.35).toFloat()
        return (1.05 - 0.05 * (p - 0.6) / 0.4).toFloat()
    }

    /**
     * 成功后某一刻按钮上各层的样子（iOS KeySuccessFrame）。
     * 完整版：白光一闪、文字淡出模糊、绿勾一笔画出，停约 1 秒后文字回来；斜向扫光 5 次，logo 一直动，18.2 秒结束。
     * reduced：不扫光、不画线，绿勾淡入停 1.2 秒再淡出，文字跟着让开，logo 不动，1.6 秒结束。
     */
    data class SuccessFrame(
        val flash: Float = 0f,
        val textAlpha: Float = 1f,
        /** 文字模糊半径（dp）。 */
        val textBlur: Float = 0f,
        /** 文字回来时从下往上，这一刻还差几 dp。 */
        val textDrop: Float = 0f,
        /** 绿勾画到哪（0…1）。 */
        val check: Float = 0f,
        val checkAlpha: Float = 0f,
        val checkScale: Float = 1f,
        /** 扫光进度（已按 ease-in-out），null：两次扫光之间。 */
        val sweep: Float? = null,
        val logoScale: Float = 1f,
        val logoAnimating: Boolean = false,
    ) {
        companion object {
            const val DURATION_MS = 18_200L
            const val REDUCED_MS = 1_600L

            fun duration(reduced: Boolean) = if (reduced) REDUCED_MS else DURATION_MS

            /** 成功后过了 elapsed 毫秒的样子；还没开始或已经结束返回 null。 */
            fun at(elapsedMs: Long, reduced: Boolean): SuccessFrame? {
                if (elapsedMs < 0) return null
                val ms = elapsedMs.toDouble()
                if (reduced) {
                    if (elapsedMs >= REDUCED_MS) return null
                    val shown = clamp(ms / 200) * (1 - clamp((ms - 1400) / 200))
                    return SuccessFrame(check = 1f, checkAlpha = shown.toFloat(), textAlpha = (1 - shown).toFloat())
                }
                if (elapsedMs >= DURATION_MS) return null
                // 0–150 白光 0 → 12%，150–600 退回 0。
                val flash = if (ms < 150) 0.12 * ms / 150 else 0.12 * (1 - clamp((ms - 150) / 450))
                // 0–300 文字淡出、模糊 0 → 3。
                val out = easeInOut(clamp(ms / 300))
                var textAlpha = 1 - out
                var textBlur = 3 * out
                var textDrop = 0.0
                // 80–680 绿勾从左到右一笔画出。
                var check = 0.0
                var checkAlpha = 0.0
                if (ms >= 80) {
                    check = max(0.001, easeInOut(clamp((ms - 80) / 600)))
                    checkAlpha = 1.0
                }
                // 扫光 5 次：每次 3 秒，隔 0.8 秒。
                val cycle = ms % 3800
                val sweep = if (cycle < 3000) easeInOut(cycle / 3000).toFloat() else null
                // 绿勾画完停约 1 秒：1680–2080 淡出并缩到 0.92；1880–2280 文字淡回、模糊 3 → 0、从下 3 回到原位。
                var checkScale = 1.0
                if (ms >= 1680) {
                    val k = easeInOut(clamp((ms - 1680) / 400))
                    checkAlpha = 1 - k
                    checkScale = 1 - 0.08 * k
                }
                if (ms >= 1880) {
                    val k = easeInOut(clamp((ms - 1880) / 400))
                    textAlpha = k
                    textBlur = 3 * (1 - k)
                    textDrop = 3 * (1 - k)
                }
                return SuccessFrame(
                    flash = flash.toFloat(), textAlpha = textAlpha.toFloat(), textBlur = textBlur.toFloat(), textDrop = textDrop.toFloat(),
                    check = check.toFloat(), checkAlpha = checkAlpha.toFloat(), checkScale = checkScale.toFloat(),
                    sweep = sweep, logoScale = bounce(ms / 700), logoAnimating = true,
                )
            }
        }
    }

    /** 和样片一样的伪随机：同一组输入总给同一个 0…1。 */
    fun hash(a: Double, b: Double): Double {
        val x = sin(a * 127.1 + b * 311.7) * 43758.5453
        return x - floor(x)
    }

    /** 一颗星：在键里的位置（dp，键自己的坐标）、半径（dp）、透明度、是不是淡黄。 */
    data class Spark(val x: Float, val y: Float, val radius: Float, val alpha: Float, val yellow: Boolean)

    /**
     * 执行中围着键上文字闪的 7 颗小四角星（iOS KeySparkles，样片 ps3.html 的 sparks()）：每颗周期 650–1300ms，
     * 大小 0 → 最大 → 0、透明 0 → 90% → 0，每个周期换一个位置；约 60% 淡黄，其余白。5 颗在文字外沿（上、下、左），2 颗在文字里面。
     * elapsedMs：开始执行后过了多久；level：整体透明度（开始 250ms 淡入、成功后 300ms 淡出）；keyHeight：键高（dp）。
     */
    fun sparks(elapsedMs: Long, level: Float, seed: Int, textX: Float, textWidth: Float, keyHeight: Float): List<Spark> {
        val u = elapsedMs.toDouble()
        val s = seed.toDouble()
        val tx = textX.toDouble()
        val tw = textWidth.toDouble()
        // 样片的键高 34：上沿 y 5、下沿 y 29、里面 12…23、左沿 8…26，按实际高度换算。
        val ky = keyHeight / 34.0
        return (0 until 7).map { index ->
            val i = index.toDouble()
            val period = 650 + hash(i, s) * 650
            val t = u + hash(s, i) * period
            val k = floor(t / period)
            val f = (t % period) / period
            val h1 = hash(i * 7 + s, k)
            val h2 = hash(k, i * 3 + s)
            val h3 = hash(i + s * 5, k * 2 + 1)
            val jitter = (h3 - 0.5) * 3
            val x: Double
            val y: Double
            when {
                index < 2 -> { x = tx + 3 + h1 * max(tw - 8, 4.0); y = 12 + h2 * 11 }
                h2 < 0.4 -> { x = tx - 1 + h1 * (tw - 1); y = 5 + jitter }
                h2 < 0.8 -> { x = tx - 1 + h1 * (tw - 1); y = 29 + jitter }
                else -> { x = tx - 2 + jitter * 0.6; y = 8 + h1 * 18 }
            }
            val wave = sin(PI * f)
            val radius = (1 + hash(i, k + s) * 1.3) * wave.pow(1.2)
            Spark(x.toFloat(), (y * ky).toFloat(), radius.toFloat(), (wave.pow(1.5) * level).toFloat(), hash(k, i) < 0.6)
        }
    }

    /** 星星的整体透明度：执行中 250ms 淡入；成功后 300ms 淡出；别的时候 0。 */
    fun sparkLevel(running: Boolean, sinceStartMs: Long, sinceSuccessMs: Long?): Float = when {
        running -> clamp(sinceStartMs / 250.0).toFloat()
        sinceSuccessMs != null -> (1 - clamp(sinceSuccessMs / 300.0)).toFloat()
        else -> 0f
    }
}
