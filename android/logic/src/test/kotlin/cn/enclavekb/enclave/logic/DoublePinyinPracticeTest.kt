package cn.enclavekb.enclave.logic

import cn.enclavekb.enclave.logic.pinyin.DoublePinyin
import cn.enclavekb.enclave.logic.pinyin.DoublePinyinPracticeItem
import cn.enclavekb.enclave.logic.pinyin.DoublePinyinPracticeLevel
import cn.enclavekb.enclave.logic.pinyin.DoublePinyinPracticeRun
import cn.enclavekb.enclave.logic.pinyin.DoublePinyinPracticeRun.Outcome
import cn.enclavekb.enclave.logic.pinyin.DoublePinyinPracticeState
import cn.enclavekb.enclave.logic.pinyin.DoublePinyinPracticeStore
import cn.enclavekb.enclave.logic.store.MemoryStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** App 里的双拼练习（SP10，iOS DoublePinyinPracticeTests）：一组怎么挑、按对按错怎么算、记进练习记录。 */
class DoublePinyinPracticeTest {
    private val items = DoublePinyinPracticeItem.parse("想\txiang\n小\txiao\n你好\tni hao\n坏行\tbad\n")

    @Test
    fun parseDropsMismatchedLines() {
        assertEquals(listOf("想", "小", "你好"), items.map { it.text })
        assertEquals(listOf("ni", "hao"), items[2].syllables)
    }

    @Test
    fun pickPutsMissedFirstAndStopsAtCount() {
        val picked = DoublePinyinPracticeItem.pick(items, missed = listOf("你好"), mastered = setOf("想"), count = 3)
        assertEquals(listOf("你好", "小"), picked.map { it.text })
        assertEquals(3, DoublePinyinPracticeItem.pick(items, emptyList(), emptySet(), count = 30).size)
    }

    @Test
    fun runRightWrongAndRecord() {
        val run = DoublePinyinPracticeRun(DoublePinyin.FLYPY, DoublePinyinPracticeLevel.BASIC, items.take(2), started = 0)
        assertEquals("xl", run.currentCode)
        assertEquals(Outcome.Right, run.press('x'))
        // 小鹤 xk 是 xing：按成了 ing，iang 在 l。
        assertEquals(Outcome.Mistake(DoublePinyinPracticeRun.Wrong("ing", "iang", 'l')), run.press('k'))
        assertEquals("x", run.typed)
        assertEquals(Outcome.NextCharacter, run.press('l'))
        assertEquals(1, run.doneCharacters)
        // 第一下按错：u 是 sh。
        assertEquals(Outcome.Mistake(DoublePinyinPracticeRun.Wrong("sh", "x", 'x')), run.press('u'))
        assertEquals(Outcome.Right, run.press('x'))
        assertEquals(Outcome.Finished, run.press('n'))
        assertTrue(run.isFinished)
        assertEquals(6, run.keys)
        assertEquals(2, run.wrong)
        assertEquals(listOf("想", "小"), run.missedItems)
        assertEquals(listOf("xl", "xn"), run.missedCharacters.map { it.code })

        val state = run.record(DoublePinyinPracticeState(), now = 60_000)
        assertEquals(2, state.sessions.first().characters)
        assertEquals(60.0, state.sessions.first().seconds, 1e-9)
        assertEquals(1, state.mistakes["l|iang"])
        assertEquals(1, state.mistakes["x|x"])
        assertEquals(listOf("想", "小"), state.missed[DoublePinyinPracticeLevel.BASIC])
        assertEquals(emptyList<String>(), state.mastered[DoublePinyinPracticeLevel.BASIC].orEmpty())
        assertEquals(1, DoublePinyinPracticeStore.topMistakes(state).first().times)
    }

    @Test
    fun runAcceptsAlternates() {
        val run = DoublePinyinPracticeRun(DoublePinyin.FLYPY, DoublePinyinPracticeLevel.BASIC, DoublePinyinPracticeItem.parse("爱\tai\n去\tqu\n"))
        assertEquals(Outcome.Right, run.press('a'))
        assertEquals(Outcome.NextCharacter, run.press('d'))
        assertEquals(Outcome.Right, run.press('q'))
        assertEquals(Outcome.Finished, run.press('v'))
        assertEquals(0, run.wrong)
        assertEquals(listOf("爱", "去"), run.cleanItems)
    }

    @Test
    fun storeRoundTripWeekAndWeakUnits() {
        val store = DoublePinyinPracticeStore(MemoryStore())
        assertEquals(DoublePinyinPracticeState(), store.load())
        assertNull(DoublePinyinPracticeStore.week(store.load(), now = 0))
        assertNull(DoublePinyinPracticeStore.lastAccuracy(store.load()))

        val run = DoublePinyinPracticeRun(DoublePinyin.FLYPY, DoublePinyinPracticeLevel.WORDS, items, started = 0)
        "xkl".forEach { run.press(it) }
        "xn".forEach { run.press(it) }
        "nihc".forEach { run.press(it) }
        val day = 86_400_000L
        val state = run.record(DoublePinyinPracticeState(), now = 30_000)
        store.save(state)
        val loaded = store.load()
        assertEquals(state, loaded)
        assertEquals(DoublePinyinPracticeLevel.WORDS, loaded.lastLevel)
        assertEquals(listOf("小", "你好"), loaded.mastered[DoublePinyinPracticeLevel.WORDS])
        assertEquals(listOf("想"), loaded.missed[DoublePinyinPracticeLevel.WORDS])
        assertEquals(setOf("iang"), store.weakUnits)
        // 9 下键错 1 下：正确率 89%；4 个字 30 秒 = 8 字 / 分。
        assertEquals(89, DoublePinyinPracticeStore.lastAccuracy(loaded))
        val week = DoublePinyinPracticeStore.week(loaded, now = day)!!
        assertEquals(8.0 / 9, week.accuracy, 1e-9)
        assertEquals(8.0, week.perMinute, 1e-9)
        assertEquals(0.5, week.minutes, 1e-9)
        assertNull("一周前的不算", DoublePinyinPracticeStore.week(loaded, now = 30_000 + 8 * day))
    }
}
