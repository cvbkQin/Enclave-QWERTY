package cn.enclavekb.enclave.logic

import cn.enclavekb.enclave.logic.engine.ComposingEngine
import cn.enclavekb.enclave.logic.engine.EngineSession
import cn.enclavekb.enclave.logic.engine.NineKeySpelling
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * 九宫格显示、回车上屏的拼写只有按了的键（iOS bug #60，Tests/NineKeySpellingTests.swift 照搬）：
 * 划 GHI 选 G 再按「确认」，上屏「g」，不是首选的整拼「gao」。
 */
class NineKeySpellingTest {
    /** 用户录屏里的情形：划出字母（raw 里是字母）再确认。 */
    @Test
    fun swipedLetterCommitsItself() {
        assertEquals("g", NineKeySpelling.committed("gao", "g", 0))
        assertEquals("p", NineKeySpelling.committed("pian", "p", 0))
        assertEquals("m", NineKeySpelling.committed("m", "m", 0))
    }

    /** 按一下数字键：和系统九宫格一样是这个键的一个字母。 */
    @Test
    fun oneDigitCommitsOneLetter() {
        assertEquals("g", NineKeySpelling.typed("gao", "4", 0))
        assertEquals("g", NineKeySpelling.committed("gao", "4", 0))
    }

    /** 按全了的键：整拼照旧。 */
    @Test
    fun fullDigitsCommitWholeSpelling() {
        assertEquals("gao", NineKeySpelling.committed("gao", "426", 0))
        assertEquals("nihao", NineKeySpelling.committed("ni hao", "64426", 0))
        assertEquals("ni hao", NineKeySpelling.typed("ni hao", "64426", 0))
    }

    /** 划出的字母接着数字键。 */
    @Test
    fun swipedLetterThenDigits() {
        assertEquals("gao", NineKeySpelling.committed("gao", "g26", 0))
    }

    /** 分段选过的字原样留着，后面只写按了的键。 */
    @Test
    fun selectedSegmentKept() {
        assertEquals("你g", NineKeySpelling.committed("你gao", "644", 2))
    }

    /** 拼写和按键对不上（不该出现）：退回原来的整拼，别把按了的键吞掉。 */
    @Test
    fun mismatchFallsBackToComposition() {
        assertEquals("abc", NineKeySpelling.committed("abc", "999", 0))
    }

    /** 假的九宫格会话：拼写照表给首选的整拼（按一下 4 是 gao），像 librime 的九宫格方案。 */
    private class NineSession(private val spellings: Map<String, String>) : EngineSession {
        private val raw = StringBuilder()
        override var isAlive = true
        override fun processKey(keycode: Int): Boolean = when {
            keycode == EngineSession.BACKSPACE && raw.isNotEmpty() -> { raw.deleteCharAt(raw.length - 1); true }
            keycode in 'a'.code..'z'.code || keycode in '0'.code..'9'.code -> { raw.append(keycode.toChar()); true }
            else -> false
        }
        override fun commit(): String? = null
        override fun preedit(): String? = if (raw.isEmpty()) null else spellings[raw.toString()] ?: raw.toString()
        override fun input(): String? = raw.toString().ifEmpty { null }
        override fun candidates(start: Int, limit: Int) = listOf("高", "搞").drop(start).take(limit)
        override fun selectCandidate(index: Int) = false
        override fun deleteCandidate(index: Int) = false
        override fun clear() { raw.clear() }
        override fun property(name: String): String? = null
        override fun destroy() { isAlive = false }
    }

    private fun nineEngine(): ComposingEngine {
        val session = NineSession(mapOf("4" to "gao", "g" to "gao", "42" to "gao", "426" to "gao", "7" to "pian", "p" to "pian"))
        return ComposingEngine({ session }, { null }, ComposingEngine.Config(nineKey = true))
    }

    /** 引擎回车上屏（「确认」、切中英、收起键盘都走 commitComposition）：显示什么上屏什么。 */
    @Test
    fun engineCommitsTypedKeys() {
        for ((keys, expected) in listOf("g" to "g", "4" to "g", "426" to "gao", "p" to "p", "7" to "p")) {
            val e = nineEngine()
            for (c in keys) e.input(c.toString())
            assertEquals("gao 或 pian 是首选的整拼", if (keys.startsWith("p") || keys.startsWith("7")) "pian" else "gao", e.composition)
            assertEquals("按 $keys 再确认", expected, e.commitComposition())
            assertFalse(e.isComposing)
        }
    }
}
