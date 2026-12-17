package cn.enclavekb.enclave.ime.keyboard

import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 长按空格移光标（iOS bug #61，Tests/TrackpadCursorTests.swift 照搬）：手指走多远挪一个字要稳，起步、回头要快，停住不来回跳。 */
class TrackpadCursorTest {
    /** 匀速划 frames 帧（120Hz），返回每次挪了字时手指的位置和挪了几个。 */
    private fun drag(cursor: TrackpadCursor, x0: Float, t0: Double, speed: Float, frames: Int): List<Pair<Float, Int>> {
        val moves = ArrayList<Pair<Float, Int>>()
        for (i in 1..frames) {
            val x = x0 + speed * i / 120f
            val steps = cursor.move(x, t0 + i / 120.0)
            if (steps != 0) moves += x to steps
        }
        return moves
    }

    @Test
    fun stepWidth() {
        assertEquals(10f, TrackpadCursor.stepWidth(0f), 1e-4f)
        assertEquals(7f, TrackpadCursor.stepWidth(360f), 1e-4f)
        assertEquals(4f, TrackpadCursor.stepWidth(720f), 1e-4f)
        assertEquals(4f, TrackpadCursor.stepWidth(5000f), 1e-4f)
    }

    /** 慢慢匀速划：一次挪一个字，每个字划的距离一样。 */
    @Test
    fun slowDragStepsEvenly() {
        val cursor = TrackpadCursor(0f, 0.0)
        val moves = drag(cursor, 0f, 0.0, 60f, 120)
        assertEquals(listOf(1, 1, 1, 1, 1, 1), moves.map { it.second })
        assertEquals(6, cursor.moved)
        for (i in 1 until moves.size) assertEquals(9.5f, moves[i].first - moves[i - 1].first, 0.6f)
    }

    /** 起步不用划满一格（10 dp），八成左右就挪。 */
    @Test
    fun firstMoveBeforeFullStep() {
        val cursor = TrackpadCursor(0f, 0.0)
        val moves = drag(cursor, 0f, 0.0, 30f, 60)
        assertTrue("第一下在 ${moves.firstOrNull()?.first}", (moves.firstOrNull()?.first ?: Float.MAX_VALUE) < 9f)
    }

    /** 刚挪完一个字就往回划：六七 dp 就退回来。 */
    @Test
    fun reverseRightAfterStep() {
        val cursor = TrackpadCursor(0f, 0.0)
        var x = 0f
        var t = 0.0
        while (true) {
            x += 0.5f; t += 1.0 / 120
            if (cursor.move(x, t) != 0) break
        }
        val turn = x
        var back = 0
        while (back == 0 && turn - x < 20) {
            x -= 0.5f; t += 1.0 / 120
            back = cursor.move(x, t)
        }
        assertEquals(-1, back)
        assertTrue("往回划了 ${turn - x}", turn - x < 7.5f)
        assertEquals(0, cursor.moved)
    }

    /** 停住时手指左右抖几 dp：光标不来回跳。 */
    @Test
    fun tremorWhileHoldingDoesNotJitter() {
        for (amplitude in listOf(2f, 3f, 4f)) {
            val cursor = TrackpadCursor(0f, 0.0)
            var x = 0f
            var t = 0.0
            while (true) {
                x += 0.5f; t += 1.0 / 120
                if (cursor.move(x, t) != 0) break
            }
            val rest = x
            for (k in 0 until 120) {
                t += 1.0 / 120
                val steps = cursor.move(rest + if (k % 2 == 0) amplitude else -amplitude, t)
                assertEquals("抖 $amplitude 第 $k 下", 0, steps)
            }
            assertEquals(1, cursor.moved)
        }
    }

    /** 慢慢划了 7 dp 还没挪，忽然来一下很快的触摸（隔 1 毫秒走 2 dp）：只挪一个字，不一下跳两个。 */
    @Test
    fun suddenFastSampleDoesNotDoubleJump() {
        val cursor = TrackpadCursor(0f, 0.0)
        val moves = drag(cursor, 0f, 0.0, 30f, 28)
        assertTrue(moves.isEmpty())
        assertEquals(1, cursor.move(9f, 28.0 / 120 + 0.001))
    }

    /** 快划每个字只要 4 dp 左右，长距离不用来回搓；慢划每个字 10 dp 左右，好对准。 */
    @Test
    fun fastDragCoversMoreText() {
        val fast = TrackpadCursor(0f, 0.0)
        drag(fast, 0f, 0.0, 900f, 36)
        val slow = TrackpadCursor(0f, 0.0)
        drag(slow, 0f, 0.0, 60f, 540)
        assertTrue("快划挪了 ${fast.moved}", fast.moved >= 55)
        assertTrue("慢划挪了 ${slow.moved}", slow.moved <= 30)
    }

    /** 两次触摸时间一样：不除以零，距离照算。 */
    @Test
    fun sameTimestamp() {
        val cursor = TrackpadCursor(0f, 1.0)
        assertEquals(1, cursor.move(9f, 1.0))
        assertEquals(0f, cursor.velocity, 0f)
    }

    /** 返回的挪动加起来就是 moved。 */
    @Test
    fun movedMatchesReturnedSteps() {
        val cursor = TrackpadCursor(0f, 0.0)
        var total = 0
        var x = 0f
        for (i in 1..600) {
            x += 12 * sin(i / 20f)
            total += cursor.move(x, i / 120.0)
        }
        assertEquals(cursor.moved, total)
    }
}
