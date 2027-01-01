package cn.enclavekb.enclave.logic

import cn.enclavekb.enclave.logic.engine.WholeWord
import cn.enclavekb.enclave.logic.engine.WholeWord.Query
import cn.enclavekb.enclave.logic.pinyin.DoublePinyin
import org.junit.Assert.*
import org.junit.Test

class WholeWordTest {
    @Test fun exactLetterConstraintsAndNoPrefix() {
        for (raw in listOf("i'74663", "474663", "i74663")) {
            val query = checkNotNull(Query.parse(raw, true, null))
            assertTrue(query.matches("iPhone"))
            assertFalse(query.matches("phone"))
        }
        assertFalse(checkNotNull(Query.parse("g'74663", true, null)).matches("iPhone"))
        for (raw in listOf("a", "2", "ke", "ke'53", "53'53", "2'0", "22'", "22v'9aA", "2".repeat(41))) {
            assertNull(Query.parse(raw, true, null))
        }
        for (scheme in listOf(null, DoublePinyin.FLYPY, DoublePinyin.ZIRANMA)) {
            val q = checkNotNull(Query.parse("wifi", false, scheme))
            assertTrue(listOf("WiFi", "Wi-Fi", "Wi-Fi 6").all(q::matches))
            assertFalse(q.matches("Wi"))
            assertNull(Query.parse("wo'iphone", false, scheme))
        }
    }

    @Test fun mappingFirstChoiceAndAttachedWordsStayTogether() {
        val q = checkNotNull(Query.parse("4663", true, null))
        val source = listOf("看", "见", "走", "🚶", "home", "看", "good", "去")
        val hits = listOf("good", "home", "gone", "hood", "good", "homes")
        val menu = checkNotNull(WholeWord.mix(q, source, hits, null, false, setOf(3)))
        assertEquals(source.take(4), menu.words.take(4))
        assertEquals(listOf(0,1,2,3,5,7), menu.original.filterNotNull())
        assertEquals(1, menu.words.count { it == "good" })
        assertNull(menu.choice(3, setOf(3)))
        assertFalse("homes" in menu.words)
        menu.original.forEachIndexed { i, index -> if (index != null) assertEquals(source[index], menu.words[i]) }
        val prior = checkNotNull(WholeWord.mix(q, listOf("home") + source, hits, WholeWord.Score("good", 2), false, setOf(4)))
        assertEquals("home", prior.words.first())
        assertTrue(WholeWord.protectChinese("nihao", "ni hao", false, null, "你好"))
        assertTrue(WholeWord.protectChinese("64426", "ni hao", true, null, "你好"))
        assertTrue(WholeWord.protectChinese("nihk", "nihk", false, DoublePinyin.FLYPY, "你好"))
    }

    @Test fun preferenceHasTwoLevelsIsBoundedAndCanRollBackOnce() {
        val query = checkNotNull(Query.parse("4663", true, null))
        val memory = WholeWord.Memory()
        val english = WholeWord.Choice(query.code, "good", "good")
        val chinese = WholeWord.Choice(query.code, null, "公鹅")
        fun rank(protect: Boolean = false) = checkNotNull(WholeWord.mix(query, listOf("公鹅","宫娥","共轭"),
            listOf("home", "good"), memory[query.code], protect, emptySet())).words.indexOf("good")
        val undo = checkNotNull(memory.record(english))
        assertEquals(1, rank())
        memory.rollback(undo)
        assertNull(memory[query.code])
        memory.record(english)
        memory.record(english)
        assertEquals(0, rank())
        assertEquals(1, rank(true))
        memory.rollback(undo)
        assertEquals(0, rank())
        memory.record(chinese)
        assertEquals(1, rank())
        assertNull(memory[WholeWord.Code("full", "4663")])
        repeat(64) { memory.record(english.copy(code = WholeWord.Code("t9", "9$it"))) }
        assertNull(memory[query.code])
        memory.clear()
        assertNull(memory[WholeWord.Code("t9", "963")])
    }
}
