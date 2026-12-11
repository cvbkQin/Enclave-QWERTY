package cn.enclavekb.enclave.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 键上成功、执行中动效的时间表（照 iOS KeySuccessFrame / KeySparkles）。 */
class AiMotionTest {
    private val eps = 0.001f

    @Test
    fun fullSuccessTimeline() {
        val start = AiMotion.SuccessFrame.at(0, reduced = false)!!
        assertEquals(1f, start.textAlpha, eps)
        assertEquals(0f, start.checkAlpha, eps)
        assertTrue(start.logoAnimating)
        // 150ms 白光最亮 12%。
        assertEquals(0.12f, AiMotion.SuccessFrame.at(150, false)!!.flash, eps)
        // 680ms 绿勾画完；文字已经淡出。
        val drawn = AiMotion.SuccessFrame.at(680, false)!!
        assertEquals(1f, drawn.check, eps)
        assertEquals(1f, drawn.checkAlpha, eps)
        assertEquals(0f, drawn.textAlpha, eps)
        // 2.3 秒文字回来、绿勾没了。
        val back = AiMotion.SuccessFrame.at(2300, false)!!
        assertEquals(1f, back.textAlpha, eps)
        assertEquals(0f, back.checkAlpha, eps)
        assertEquals(0f, back.textDrop, eps)
        // 扫光：3 秒一趟、隔 0.8 秒。
        assertNotNull(AiMotion.SuccessFrame.at(1000, false)!!.sweep)
        assertNull(AiMotion.SuccessFrame.at(3400, false)!!.sweep)
        assertNotNull(AiMotion.SuccessFrame.at(3900, false)!!.sweep)
        // 18.2 秒结束。
        assertNotNull(AiMotion.SuccessFrame.at(18_199, false))
        assertNull(AiMotion.SuccessFrame.at(18_200, false))
        assertNull(AiMotion.SuccessFrame.at(-1, false))
    }

    @Test
    fun reducedSuccessOnlyFadesTheCheck() {
        val mid = AiMotion.SuccessFrame.at(800, reduced = true)!!
        assertEquals(1f, mid.check, eps)
        assertEquals(1f, mid.checkAlpha, eps)
        assertEquals(0f, mid.textAlpha, eps)
        assertNull(mid.sweep)
        assertFalse(mid.logoAnimating)
        assertEquals(1f, mid.logoScale, eps)
        assertNull(AiMotion.SuccessFrame.at(1600, reduced = true))
    }

    @Test
    fun logoBounce() {
        assertEquals(1f, AiMotion.bounce(0.0), eps)
        assertEquals(1.25f, AiMotion.bounce(0.25), eps)
        assertEquals(1.05f, AiMotion.bounce(0.6), eps)
        assertEquals(1f, AiMotion.bounce(1.0), eps)
    }

    @Test
    fun sparksStayAroundTheText() {
        for (t in 0L until 5000L step 37) {
            val list = AiMotion.sparks(t, level = 1f, seed = 1, textX = 28f, textWidth = 30f, keyHeight = 34f)
            assertEquals(7, list.size)
            for (s in list) {
                assertTrue(s.x in 24f..60f)
                assertTrue(s.y in 2f..32f)
                assertTrue(s.radius in 0f..2.31f)
                assertTrue(s.alpha in 0f..1f)
            }
        }
        // 同一刻、同样的输入，位置一样（伪随机，不跳）。
        assertEquals(AiMotion.sparks(1234, 1f, 2, 28f, 30f, 34f), AiMotion.sparks(1234, 1f, 2, 28f, 30f, 34f))
    }

    @Test
    fun sparkLevelFades() {
        assertEquals(0.5f, AiMotion.sparkLevel(true, 125, null), eps)
        assertEquals(1f, AiMotion.sparkLevel(true, 900, null), eps)
        assertEquals(0.5f, AiMotion.sparkLevel(false, 0, 150), eps)
        assertEquals(0f, AiMotion.sparkLevel(false, 0, null), eps)
    }
}
