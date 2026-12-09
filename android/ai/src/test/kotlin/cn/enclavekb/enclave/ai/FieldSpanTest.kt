package cn.enclavekb.enclave.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FieldSpanTest {
    @Test
    fun shortFieldReadsEverything() {
        val span = FieldSpan.of("你好，", "世界", longText = false)
        assertEquals("你好，世界", span.text)
        assertEquals(3, span.beforeCount)
        assertEquals(2, span.afterCount)
        assertTrue(span.matches("你好，", "世界"))
        assertFalse(span.matches("你好", "世界"))
    }

    @Test
    fun longFieldCutsAtSentence() {
        val first = "第".repeat(60) + "。"
        val second = "二".repeat(80) + "。"
        val span = FieldSpan.of(first + second, "", longText = false)
        assertEquals(second, span.text)
        assertEquals(0, span.afterCount)
    }

    @Test
    fun skipsCutPunctuationAtStart() {
        val span = FieldSpan.of("，半句。整句", "", longText = false)
        assertEquals("整句", span.text)
    }

    @Test
    fun emojiCountsAsOne() {
        val span = FieldSpan.written("好😀")
        assertEquals(2, span.beforeCount)
    }

    /** 替换时按 UTF-16 字符标出要换的那段：表情是 1 个码位、2 个字符。 */
    @Test
    fun charCountsCoverEmoji() {
        val span = FieldSpan.of("好😀，", "再见👋", longText = false)
        assertEquals(3, span.beforeCount)
        assertEquals(4, span.beforeChars)
        assertEquals(3, span.afterCount)
        assertEquals(4, span.afterChars)
        val written = FieldSpan.written("好😀")
        assertEquals(3, written.beforeChars)
        assertEquals(0, written.afterChars)
    }

    @Test
    fun recentKeepsTwenty() {
        val store = MemoryAiStore()
        repeat(25) { UsageStats.record(store, UsageStats.Request(ms = it, ok = true), answer = false) }
        val list = UsageStats.recent(store, answer = false)
        assertEquals(20, list.size)
        assertEquals(5, list.first().ms)
        assertTrue(UsageStats.recent(store, answer = true).isEmpty())
    }
}
