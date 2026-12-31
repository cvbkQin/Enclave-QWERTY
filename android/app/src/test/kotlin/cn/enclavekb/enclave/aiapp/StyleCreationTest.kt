package cn.enclavekb.enclave.aiapp

import cn.enclavekb.enclave.ai.AiSettings
import cn.enclavekb.enclave.ai.StylePreset
import cn.enclavekb.enclave.settings.EnclaveSettings
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class StyleCreationTest {
    private val sample = StylePreset("new", "新建示例", "")
    private fun list(settings: EnclaveSettings, answer: Boolean): List<StylePreset> {
        val ai = AiSettings(settings.json)
        return if (answer) ai.answerStyles else ai.styles
    }

    @Test fun noNavigationBeforeWriteAndPresentationBothComplete() = runBlocking {
        for (answer in listOf(false, true)) {
            val ui = MutableStateFlow(EnclaveSettings())
            val before = list(ui.value, answer)
            val writeAllowed = CompletableDeferred<Unit>()
            val written = CompletableDeferred<EnclaveSettings>()
            val opened = async(start = CoroutineStart.UNDISPATCHED) {
                addBeforeOpen(sample, answer, update = { transform ->
                    writeAllowed.await()
                    written.complete(transform(ui.value))
                }, published = ui)
            }
            // 旧入口在这里立即 push，两个类别首帧都找不到 ID。
            assertTrue(list(ui.value, answer).none { it.id == sample.id })
            assertFalse(opened.isCompleted)
            writeAllowed.complete(Unit)
            val stored = withTimeout(3000) { written.await() }
            yield()
            assertFalse(opened.isCompleted)
            assertTrue(list(ui.value, answer).none { it.id == sample.id })
            ui.value = stored
            assertTrue(withTimeout(3000) { opened.await() })
            assertEquals(before + sample, list(ui.value, answer))
            assertTrue(list(ui.value, !answer).none { it.id == sample.id })
        }
    }

    @Test fun recreateWhileWaitingDoesNotAddTwiceOrOverwriteOtherChanges() = runBlocking {
        for (answer in listOf(false, true)) {
            val published = MutableStateFlow(EnclaveSettings())
            var saved = published.value.with("keySound", false)
            val first = async(start = CoroutineStart.UNDISPATCHED) {
                addBeforeOpen(sample, answer, { saved = it(saved) }, published)
            }
            assertFalse(first.isCompleted)
            first.cancelAndJoin()
            assertTrue(addBeforeOpen(sample, answer, { saved = it(saved); published.value = saved }, published))
            assertEquals(1, list(published.value, answer).count { it.id == sample.id })
            assertFalse(published.value.keySound)
        }
    }

    @Test fun writeErrorDoesNotOpenTheDeletedPage() = runBlocking {
        for (answer in listOf(false, true)) {
            val published = MutableStateFlow(EnclaveSettings())
            assertFalse(addBeforeOpen(sample, answer, { throw IOException("test") }, published))
            assertTrue(list(published.value, answer).none { it.id == sample.id })
        }
    }
}
