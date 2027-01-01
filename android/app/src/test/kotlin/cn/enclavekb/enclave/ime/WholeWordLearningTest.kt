package cn.enclavekb.enclave.ime

import cn.enclavekb.enclave.logic.engine.WholeWord
import org.junit.Assert.*
import org.junit.Test

class WholeWordLearningTest {
    private val memory = WholeWord.Memory()
    private val learner = WholeWordLearning(memory)
    private val choice = WholeWord.Choice(WholeWord.Code("t9", "4663"), "home", "home")
    private fun field(word: String, right: String = "右") = WholeWordLearning.Field(word.length + 1, "左$word", right)

    @Test fun onlyCompleteHostWriteCanTeach() {
        learner.record(choice, field(""), field("home"), false, 1)
        learner.record(choice, field(""), field("hom"), true, 2)
        learner.record(choice, field(""), field("home", ""), true, 3)
        learner.record(choice, field(""), null, true, 4)
        learner.record(choice, field(""), WholeWordLearning.Field(7, "左home", "右"), true, 4)
        assertNull(memory[choice.code])
        learner.record(choice, field(""), field("home"), true, 5)
        assertEquals(1, memory[choice.code]?.count)
        for (i in 4 downTo 1) learner.deleted(field("home".take(i)), field("home".take(i - 1)), 6)
        assertNull(memory[choice.code])
    }

    @Test fun wrongPositionExpiredOrPartialDeleteKeepsPreference() {
        learner.record(choice, field(""), field("home"), true, 0)
        learner.deleted(field("home"), field("hom"), 20_001)
        assertFalse(learner.pending)
        learner.record(choice, field(""), field("home"), true, 30_000)
        learner.deleted(field("home"), field("hom"), 30_001)
        learner.deleted(field("hom", "变"), field("ho"), 30_002)
        assertFalse(learner.pending)
        assertEquals(2, memory[choice.code]?.count)
        learner.clear()
        assertNull(memory[choice.code])
    }
}
