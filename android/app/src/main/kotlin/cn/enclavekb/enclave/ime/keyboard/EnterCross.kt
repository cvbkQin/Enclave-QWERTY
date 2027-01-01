package cn.enclavekb.enclave.ime.keyboard

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * 回答卡里按住回车弹出的十字（对齐清单第 70 条，EA2，iOS EnterCrossPopup）：中间是回车（识意），正上方「✨ 润色」，左边「问答」。
 * 两格和普通键一样大（宽同回车那一列、最宽 120，高 46）：上格离回车 7，左格离回车 6、和回车下沿对齐；贴屏幕边时往里收。
 * 选法和九宫格十字一样：离按下的地方 14 以内是中间，再远按偏得多的方向；离十字任何一格 20 以外松手是取消（null）。
 * 坐标都是按键区里的 dp；sidePadding 是按键区离屏幕边多远，topLimit 是上格最高能到哪（负数伸进候选栏）。
 */
data class EnterCrossPopup(
    val key: KeySpec,
    val containerWidth: Float,
    /** 润色 / 问答关掉或不能用：那一格不弹。 */
    val polish: Boolean,
    val ask: Boolean,
    val originX: Float,
    val originY: Float,
    val selected: Choice? = Choice.AUTO,
    val sidePadding: Float = 3.7f,
    val topLimit: Float = -44f,
) {
    enum class Choice { AUTO, POLISH, ASK }

    /** 离屏幕边 4。 */
    private val margin: Float get() = 4 - sidePadding
    val cellWidth: Float get() = min(key.cap.width, 120f)

    val upFrame: KRect
        get() {
            var x = key.cap.midX - cellWidth / 2
            x = min(max(x, margin), containerWidth - margin - cellWidth)
            val y = max(key.cap.y - UP_GAP - CELL_HEIGHT, topLimit + 2)
            return KRect(x, y, cellWidth, CELL_HEIGHT)
        }

    val leftFrame: KRect
        get() = KRect(max(key.cap.x - LEFT_GAP - cellWidth, margin), key.cap.maxY - CELL_HEIGHT, cellWidth, CELL_HEIGHT)

    fun choice(px: Float, py: Float): Choice? {
        val frames = buildList {
            add(key.cap)
            if (polish) add(upFrame)
            if (ask) add(leftFrame)
        }
        if (frames.none { it.inset(-OUTSIDE, -OUTSIDE).contains(px, py) }) return null
        if (polish && upFrame.inset(-SNAP, -SNAP).contains(px, py)) return Choice.POLISH
        if (ask && leftFrame.inset(-SNAP, -SNAP).contains(px, py)) return Choice.ASK
        val dx = px - originX
        val dy = py - originY
        if (hypot(dx, dy) <= CENTER) return Choice.AUTO
        if (abs(dy) > abs(dx) && dy < 0 && polish) return Choice.POLISH
        if (abs(dx) >= abs(dy) && dx < 0 && ask) return Choice.ASK
        return if (key.cap.contains(px, py)) Choice.AUTO else null
    }

    companion object {
        const val CELL_HEIGHT = 46f
        const val UP_GAP = 7f
        const val LEFT_GAP = 6f
        /** 离任何一格超过这么远松手算取消。 */
        const val OUTSIDE = 20f
        /** 进了格子四周这么宽就算选中那格。 */
        const val SNAP = 6f
        /** 离按下的地方这么近还是中间（识意）。 */
        const val CENTER = 14f
    }
}
