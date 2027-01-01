package cn.enclavekb.enclave.ai

import org.junit.Assert.*
import org.junit.Test

class ReplyEditingTest {
    @Test fun typingMustExplainEveryChange() {
        val reply = ReplyTyping("计划")
        reply.note("明天")
        assertTrue(reply.matches("明天计划"))
        reply.delete(1)
        reply.note("晚")
        assertTrue(reply.matches("明晚计划"))
        assertFalse(reply.matches("另外一件事"))
        assertFalse(reply.matches("明晚计划"))
        assertFalse(ReplyTyping("已发送").matches(""))
        val cleared = ReplyTyping("")
        cleared.note("再见")
        cleared.note("你好")
        assertFalse(cleared.matches("你好"))
        val retried = ReplyTyping("")
        retried.note("明早")
        retried.delete(1)
        retried.note("天")
        assertTrue(retried.matches("明天"))
    }

    @Test fun usageBelongsOnlyToThatVersion() {
        val original = EditSession(EditSession.Mode.POLISH, "").append("可以").markCopied()
        val updated = original.append("好")
        assertFalse(updated.currentUsed)
        assertTrue(EditSession.decode(EditSession.encode(updated))!!.select(0).currentUsed)
        assertTrue(updated.markCurrentUsed("inserted").currentUsed)
        assertFalse(updated.markCurrentUsed("inserted").markCurrentUsed(null).currentUsed)
    }

    @Test fun utf16SelectionDoesNotCutGraphemes() {
        val text = "甲👩‍💻e\u0301Z"
        assertEquals(1, CardTextEditing.move(text, 2))
        assertEquals(1, CardTextEditing.move(text, 6, -1))
        assertEquals(6, CardTextEditing.move(text, 1, 1))
        assertEquals(8, CardTextEditing.move(text, 6, 1))
        assertEquals(1..5, CardTextEditing.wordAt(text, 3))
        assertEquals(0..4, CardTextEditing.wordAt("Hello !", 3))
        assertEquals(6..6, CardTextEditing.wordAt("Hello !", 9))
        assertNull(CardTextEditing.wordAt("", 0))
    }

    @Test fun splitAndJoinKeepPunctuationAndOriginalOrder() {
        val tokens = WordToken.split("  Hello  world！\n👩‍💻 Hello，中文")
        assertEquals(listOf("Hello", "world", "！", "👩‍💻", "Hello", "，"), tokens.take(6).map { it.text })
        assertTrue(tokens[2].punctuation)
        assertEquals("Hello world！👩‍💻Hello，中文", WordToken.join(tokens, tokens.indices.toSet()))
        assertEquals("Hello Hello", WordToken.join(tokens, setOf(4, 0)))
        assertEquals("", WordToken.join(tokens, emptySet()))
    }

    @Test fun sweepAddsOrClearsFromTheOriginalSelection() {
        val before = setOf(0, 4)
        assertEquals(setOf(0, 1, 2, 3, 4), WordToken.sweep(before, 1, 4))
        assertEquals(setOf(0, 1, 2, 4), WordToken.sweep(before, 1, 2))
        assertEquals(setOf(0), WordToken.sweep(before, 4, 1))
        assertEquals(emptySet<Int>(), WordToken.sweep(before, 4, 0))
    }
}
