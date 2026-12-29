package cn.enclavekb.enclave.ime

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.enclavekb.enclave.aiapp.AiServices
import cn.enclavekb.enclave.ime.ai.AiController
import cn.enclavekb.enclave.ime.ai.AiHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** 仅模拟宿主和示例结果，不接真实输入框或模型。 */
@RunWith(AndroidJUnit4::class)
class HostWriteControllerTest {
    private class Host : AiHost {
        var before = "甲乙"
        var accept = false
        var calls = 0
        var detail: String? = null
        override fun textBefore(n: Int) = before.takeLast(n)
        override fun textAfter(n: Int) = ""
        override fun selectedText(): String? = null
        override fun selection() = before.length to before.length
        override fun commit(text: String) = replaceAround(0, 0, text)
        override fun replaceAround(before: Int, after: Int, text: String): Boolean {
            calls++
            if (accept) this.before = this.before.dropLast(before) + text
            return true // 即使被过滤，输入连接也可能返回 true。
        }
        override fun toast(text: String, detail: String?) { this.detail = detail }
        override fun finishComposition() {}
        override val isComposing = false
        override fun feedback() {}
        override fun openApp(route: String?, tab: String?) {}
        override fun copy(text: String) = false
        override fun canPaste() = false
        override fun openUrl(url: String) {}
    }

    private suspend fun until(done: () -> Boolean) {
        withTimeout(5_000) { while (!done()) delay(20) }
    }

    @Test fun refusedWritesKeepTheCardAndEarlierUndoHistory() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        withContext(Dispatchers.Main) {
            AiServices.init(context)
            val previous = AiServices.sessions.load()
            val scope = CoroutineScope(Dispatchers.Main.immediate)
            val host = Host()
            val ai = AiController(host, scope)
            try {
                ai.debugScene("polish")
                ai.replace()
                ai.replace()
                until { ai.replaceNote == AiController.ReplaceNote.REFUSED }
                assertEquals(1, host.calls)
                assertTrue(ai.expanded && ai.hasResult)
                assertFalse(ai.canUndo)
                assertTrue(ai.resultUses.isEmpty())
                assertFalse(checkNotNull(ai.session).currentUsed)

                host.accept = true
                ai.replace()
                until { ai.canUndo }
                val saved = ai.session
                host.accept = false
                ai.insert()
                until { ai.replaceNote == AiController.ReplaceNote.NOT_INSERTED }
                assertEquals(saved, ai.session)
                assertEquals(setOf(AiController.ResultUse.REPLACED), ai.resultUses)
                ai.undo()
                until { host.detail != null }
                assertTrue(ai.canUndo)
                assertFalse(ai.canRedo)
                assertEquals(saved, ai.session)

                host.accept = true
                ai.undo()
                until { ai.canRedo }
                assertEquals("甲乙", host.before)
                host.accept = false
                host.detail = null
                ai.redo()
                until { host.detail != null }
                assertTrue(ai.canRedo)
                assertFalse(ai.canUndo)
                assertTrue(ai.resultUses.isEmpty())

                ai.openWords()
                ai.updatePicked(setOf(0))
                ai.useWords(insert = true)
                until { ai.replaceNote == AiController.ReplaceNote.NOT_INSERTED }
                assertEquals(setOf(0), ai.picked)
                assertEquals(7, host.calls)
                ai.closeWords()
                ai.insert()
                ai.onNewField()
                delay(600)
                assertNull(ai.replaceNote)
                assertTrue(ai.resultUses.isEmpty())
                assertFalse(ai.canUndo)
                assertEquals(8, host.calls)
            } finally {
                scope.cancel()
                AiServices.sessions.save(previous)
            }
        }
    }
}
