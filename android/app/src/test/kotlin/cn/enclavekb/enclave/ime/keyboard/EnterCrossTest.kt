package cn.enclavekb.enclave.ime.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 回答卡里按住回车弹出的识意十字（第 70 条，EA2，iOS EnterCrossPopup）。 */
class EnterCrossTest {
    /** 九宫格右边那列的回车：两行高。 */
    private val nineReturn = KeySpec("return", KeyKind.Return, KRect(300f, 104f, 60f, 104f), insetX = 3f, insetY = 3f)

    private fun cross(key: KeySpec = nineReturn, polish: Boolean = true, ask: Boolean = true, width: Float = 360f) =
        EnterCrossPopup(key, width, polish, ask, key.cap.midX, key.cap.midY, sidePadding = 4f, topLimit = -44f)

    @Test
    fun framesSitAboveAndLeftOfReturn() {
        val c = cross()
        val cap = nineReturn.cap
        assertEquals(cap.width, c.cellWidth, 0.01f)
        // 上格正上方、离回车 7；左格离回车 6、和回车下沿对齐，都是 46 高。
        assertEquals(cap.y - 7 - 46, c.upFrame.y, 0.01f)
        assertEquals(cap.midX, c.upFrame.midX, 0.01f)
        assertEquals(cap.x - 6, c.leftFrame.maxX, 0.01f)
        assertEquals(cap.maxY, c.leftFrame.maxY, 0.01f)
        assertEquals(46f, c.leftFrame.height, 0.01f)
    }

    @Test
    fun cellsStayOnScreen() {
        // 贴右边的宽回车：上格不出屏幕右边，最宽 120。
        val wide = KeySpec("return", KeyKind.Return, KRect(200f, 0f, 160f, 46f), insetX = 3f, insetY = 3f)
        val c = cross(wide)
        assertEquals(120f, c.cellWidth, 0.01f)
        assertTrue(c.upFrame.maxX <= 360f)
        // 第一行的键：上格最多伸进候选栏 44 - 2。
        assertEquals(-42f, c.upFrame.y, 0.01f)
    }

    @Test
    fun choiceFollowsFinger() {
        val c = cross()
        val cap = nineReturn.cap
        assertEquals(EnterCrossPopup.Choice.AUTO, c.choice(cap.midX + 5, cap.midY + 5))
        assertEquals(EnterCrossPopup.Choice.POLISH, c.choice(c.upFrame.midX, c.upFrame.midY))
        assertEquals(EnterCrossPopup.Choice.ASK, c.choice(c.leftFrame.midX, c.leftFrame.midY))
        // 还在回车上，但往上偏得多：润色；往左偏得多：问答。
        assertEquals(EnterCrossPopup.Choice.POLISH, c.choice(cap.midX, cap.midY - 30))
        assertEquals(EnterCrossPopup.Choice.ASK, c.choice(cap.midX - 20, cap.midY))
        // 往下、往右偏：还在回车上算识意，出了回车算取消。
        assertEquals(EnterCrossPopup.Choice.AUTO, c.choice(cap.midX, cap.midY + 30))
        assertNull(c.choice(cap.maxX + 15, cap.midY))
        // 离十字远了：取消。
        assertNull(c.choice(cap.midX, c.upFrame.y - 30))
        assertNull(c.choice(c.leftFrame.x - 30, c.leftFrame.midY))
    }

    @Test
    fun missingCellIsNotOffered() {
        val c = cross(polish = false)
        val cap = nineReturn.cap
        assertTrue(c.choice(cap.midX, cap.midY - 30) != EnterCrossPopup.Choice.POLISH)
        assertNull(c.choice(c.upFrame.midX, c.upFrame.midY))
        val noAsk = cross(ask = false)
        assertTrue(noAsk.choice(cap.midX - 20, cap.midY) != EnterCrossPopup.Choice.ASK)
    }
}
