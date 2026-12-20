package cn.enclavekb.enclave.ime

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CommitCaretTest {
    @Test fun repeatedTextSelectionAndUnavailableContext() {
        val caret = CommitCaret.capture("重复", "上文", "后文")!!
        assertTrue(caret.matches("上文重复", "后文", null))
        assertFalse(caret.matches("别处重复", "后文", null))
        assertFalse(caret.matches("上文重复", "另一段", null))
        assertFalse(caret.matches("上文重复", "后文", "选区"))
        assertFalse(caret.matches("上文重复", null, null))
        assertNull(CommitCaret.capture("重复", null, "后文"))
    }

    @Test fun deleteKeepsOnlyRemainingPrefix() {
        val caret = CommitCaret.capture("好😊", "", "后文")!!.afterDelete()!!
        assertTrue(caret.matches("好", "后文", null))
        assertFalse(caret.matches("好好", "后文", null))
    }
}
