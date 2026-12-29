package cn.enclavekb.enclave.logic

import cn.enclavekb.enclave.logic.engine.ComposingEngine
import cn.enclavekb.enclave.logic.engine.EmojiCandidate
import cn.enclavekb.enclave.logic.engine.EngineSession
import cn.enclavekb.enclave.logic.pinyin.DoublePinyin
import cn.enclavekb.enclave.logic.predict.EmojiTable
import org.junit.Assert.*
import org.junit.Test

class EmojiCandidateTest {
    private val table = EmojiTable("可\t🉑\n可以\t👌\n可乐\t🥤\n雨\t🌧️\n鱼\t🐟")

    @Test fun wholeWordBeforeSingleAndFirstFourBeforeExtra() {
        fun match(vararg words: String, chosen: Boolean = false, nine: Boolean = true) =
            EmojiCandidate.match(words.toList(), nine, chosen, table) { true }
        assertEquals(2, match("了", "乐", "可")?.source)
        assertEquals("👌", match("可", "可以", "可乐")?.emoji)
        assertNull(match("可", "🉑"))
        assertNull(match("与", "于", "无", "鱼", nine = false))
        assertEquals(3, match("与", "于", "无", "鱼")?.source)
        assertEquals(true, match("与", "于", "鱼", "无", "雨", chosen = true)?.learnsWord)
        assertNull(match("与", "于", "无", "组", "雨"))
        assertEquals(false, match("与", "于", "无", "组", "雨", chosen = true)?.learnsWord)
        assertEquals(5, match("与", "于", "无", "组", "雨", "鱼", "🌧️", chosen = true)?.source)
        assertNull(match("与", "于", "无", "组", "宇", "余", "雨", chosen = true))
    }

    @Test fun fullSpellingAndWholeChoice() {
        fun fits(raw: String, spelling: String, single: Boolean = false) = EmojiCandidate.matches(raw, spelling, single, true)
        assertTrue(EmojiCandidate.fullChoice("yu", "98"))
        for (raw in listOf("yu", "9", "982", "99", "98'")) assertFalse(EmojiCandidate.fullChoice("yu", raw))
        assertFalse(EmojiCandidate.fullChoice("zh", "94"))
        assertTrue(fits("53", "ke", true))
        assertFalse(fits("le", "ke", true))
        assertFalse(fits("5", "k", true))
        assertFalse(fits("5", "ke", true))
        for (raw in listOf("5394", "ke'94", "53'yi", "ke'yi")) assertTrue(fits(raw, "ke yi"))
        assertFalse(fits("535", "ke le"))
        assertFalse(fits("539", "ke yi"))
        assertFalse(fits("ke'xi", "ke", true))
        assertFalse(fits("ke'xi", "ke yi"))
        for (scheme in DoublePinyin.entries) {
            assertTrue(EmojiCandidate.matches(scheme.code("xue")!!, "", true, false, scheme))
            assertFalse(EmojiCandidate.matches("xue", "", true, false, scheme))
            assertTrue(EmojiCandidate.matches("xue", "", true, false, scheme, true))
        }
    }

    @Test fun noRangeNoEmojiAndNoPrefixSelection() {
        val words = listOf("ke" to "可")
        val legacy = object : EngineSession by FakeSession(words) {
            override fun completePreedit(index: Int): String? = null
        }
        val config = ComposingEngine.Config(emoji = table)
        val old = ComposingEngine({ legacy }, config = config)
        old.input("ke")
        assertEquals(listOf("可"), old.candidates)
        val s = FakeSession(words)
        val engine = ComposingEngine({ s }, config = config)
        engine.input("kexi")
        assertEquals(listOf("可"), engine.candidates)
    }
}
