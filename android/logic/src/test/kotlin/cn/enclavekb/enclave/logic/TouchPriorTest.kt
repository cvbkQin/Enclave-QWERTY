package cn.enclavekb.enclave.logic

import cn.enclavekb.enclave.logic.pinyin.DoublePinyin
import cn.enclavekb.enclave.logic.pinyin.PinyinSyllables
import cn.enclavekb.enclave.logic.store.MemoryStore
import cn.enclavekb.enclave.logic.touch.KeyRect
import cn.enclavekb.enclave.logic.touch.TouchCalibration
import cn.enclavekb.enclave.logic.touch.TouchPrior
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchPriorTest {
    /** 10 × 3 的全键盘（键宽 10、高 14），和 iPhone 一样第二、三排错开。 */
    private val keys: List<KeyRect> = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm").flatMapIndexed { row, letters ->
        letters.mapIndexed { i, c -> KeyRect(KeyRect.Kind.LETTER, c.toString(), (i + listOf(0.0, 0.5, 1.5)[row]).toFloat() * 10, row * 14f, 10f, 14f) }
    }

    private fun key(c: Char) = keys.first { it.symbol == c.toString() }

    @Test
    fun centerAlwaysWins() {
        val prior = TouchPrior()
        val u = key('u')
        assertEquals(u, prior.resolve(u.centerX, u.centerY, u, keys, "zh"))
    }

    /** 打了 zh，落在 u 和 y 交界偏 y 一点：y 拼不下去，判给 u。没在打拼音时照落点。 */
    @Test
    fun boundaryLeansToPinyin() {
        val prior = TouchPrior()
        val y = key('y')
        val u = key('u')
        val x = (y.centerX + u.centerX) / 2 - 1f
        assertEquals(u, prior.resolve(x, y.centerY, y, keys, "zh"))
        assertEquals(y, prior.resolve(x, y.centerY, y, keys, null))
    }

    @Test
    fun doublePinyinPrefersFittingKey() {
        val prior = TouchPrior()
        val d = key('d')
        val s = key('s')
        // 小鹤：x 后面 s 是 xiong，d 拼不上。
        val x = (d.centerX + s.centerX) / 2 + 1f
        assertEquals(s, prior.resolve(x, d.centerY, d, keys, "x", DoublePinyin.FLYPY))
    }

    @Test
    fun trailEntryAndCalibration() {
        val store = MemoryStore()
        val calibration = TouchCalibration(store)
        calibration.reload()
        val prior = TouchPrior(calibration)
        val a = key('a')
        val (char, offset) = prior.trailEntry(a, a.centerX + 2.5f, a.centerY)!!
        assertEquals('a', char)
        assertEquals(0.25, offset.dx, 1e-6)
        assertEquals("q:a", prior.calibrationKey(a))
        repeat(40) { calibration.observe("q:a", 0.2, 0.0) }
        calibration.confirm()
        val shift = calibration.shift("q:a")
        assertTrue(shift.dx > 0.1 && shift.dx <= 0.2)
        calibration.flush()
        val again = TouchCalibration(store).apply { reload() }
        assertEquals(shift, again.shift("q:a"))
        // App「按键判定」页：每个键学了几次、学会了几个键。
        assertEquals(mapOf("q:a" to 40.0), again.counts)
        assertEquals(40 to 1, again.summary)
        again.reset()
        assertEquals(emptyMap<String, Double>(), again.counts)
        assertEquals(TouchCalibration.Shift.ZERO, again.shift("q:a"))
    }

    @Test
    fun syllableHelpers() {
        assertEquals(listOf("xian", "xi'an"), PinyinSyllables.segmentations("xian"))
        assertEquals("94426", PinyinSyllables.digits("zhian"))
        val options = PinyinSyllables.optionsForDigits("94")
        assertTrue(options.toString(), options.containsAll(listOf("xi", "zh", "w", "x", "y", "z")))
        assertTrue(TouchPrior.syllables.containsAll(listOf("jv", "gn".let { "agn" }, "hon", "b")))
    }
}
