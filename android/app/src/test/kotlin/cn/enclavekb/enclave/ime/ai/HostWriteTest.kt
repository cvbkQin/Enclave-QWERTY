package cn.enclavekb.enclave.ime.ai

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class HostWriteTest {
    private val old = HostSnapshot("甲旧", "乙", "", 2 to 2)
    private val expected = HostSnapshot("甲新词", "乙", "", 3 to 3)

    private fun attempt(
        vararg replies: HostSnapshot, initial: HostSnapshot = old, accepted: Boolean = true,
        head: Int = 1, tail: Int = 0, text: String = "新词", immediate: Boolean = false,
    ): HostWrite = runBlocking {
        var sends = 0
        var index = 0
        val result = verifyHostWrite(
            initial, head, tail, text, current = { true },
            read = { replies[minOf(index++, replies.lastIndex)] },
            send = { sends++; accepted }, immediate = immediate, wait = {},
        )
        assertEquals(1, sends)
        result
    }

    @Test fun readOnlyAndIgnoredRequestsDoNotCountAsSuccess() {
        assertEquals(HostWrite.REFUSED, attempt(old, accepted = false))
        assertEquals(HostWrite.REFUSED, attempt(old))
        assertEquals(HostWrite.REFUSED, attempt(old, head = 0))
        assertEquals(HostWrite.UNKNOWN, attempt(expected, accepted = false))
        assertEquals(HostWrite.UNKNOWN, attempt(old, text = "旧"))
    }

    @Test fun lateOrUnstableHostNeverReplaysTheRequest() {
        assertEquals(HostWrite.CONFIRMED, attempt(old, expected))
        assertEquals(HostWrite.UNKNOWN, attempt(expected, old))
        assertEquals(HostWrite.UNKNOWN, attempt(old, old, expected))
        assertEquals(HostWrite.UNKNOWN, attempt(expected.copy(position = null)))
        assertEquals(HostWrite.UNKNOWN, attempt(expected.copy(before = "甲新", position = 2 to 2)))
        assertEquals(HostWrite.UNKNOWN, attempt(expected.copy(after = "丙")))
        assertEquals(HostWrite.UNKNOWN, attempt(expected.copy(position = 1 to 1)))
        assertEquals(HostWrite.UNKNOWN, attempt(expected.copy(selected = "词")))
    }

    @Test fun selectionAndTwoSidedReplacementMatchUtf16Positions() {
        val selected = HostSnapshot("甲", "乙", "🍃", 1 to 3)
        assertEquals(HostWrite.CONFIRMED, attempt(expected, initial = selected, head = 0))
        assertEquals(HostWrite.CONFIRMED, attempt(expected.copy(after = ""), tail = 1))
        val inserted = old.copy(before = "甲旧🍃", position = 4 to 4)
        assertEquals(HostWrite.CONFIRMED, attempt(inserted, head = 0, text = "🍃"))
        assertEquals(HostWrite.CONFIRMED, attempt(old, initial = inserted, head = 2, text = "", immediate = true))
    }

    @Test fun missingPositionOrChangingFieldsNeverMarksANewEdit() = runBlocking {
        val missing = verifyHostWrite(old.copy(position = null), 1, 0, "新词",
            current = { true }, read = { error("不能读") }, send = { error("不能盲写") })
        assertEquals(HostWrite.UNKNOWN, missing)
        var active = true
        var sends = 0
        val changed = verifyHostWrite(old, 1, 0, "新词", current = { active },
            read = { error("不得回读新输入框") }, send = { sends++; true }, wait = { active = false })
        assertEquals(HostWrite.CANCELLED, changed)
        assertEquals(1, sends)
    }
}
