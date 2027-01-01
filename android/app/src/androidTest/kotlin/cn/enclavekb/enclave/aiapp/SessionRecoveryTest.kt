package cn.enclavekb.enclave.aiapp

import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.enclavekb.enclave.ai.AIHistory
import cn.enclavekb.enclave.ai.EditSession
import cn.enclavekb.enclave.ai.SessionStore
import cn.enclavekb.enclave.settings.Prefs
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SessionRecoveryTest {
    @Test fun deleteAndClearWaitForTheStoredSessionBeforeReportingSuccess() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        AiServices.init(context)
        val body = stringPreferencesKey(SessionStore.SESSION_KEY)
        val marker = stringPreferencesKey(SessionStore.MARKER_KEY)
        val prior = Prefs.persisted()
        val file = File.createTempFile("session-recovery", ".json", context.cacheDir)
        val store = PrefsAiStore()
        try {
            for (clear in listOf(false, true)) {
                val history = AIHistory(file, store)
                val session = EditSession(EditSession.Mode.POLISH, "test").append("result")
                val queue = ArrayDeque<Runnable>()
                val sessions = SessionStore(store, history, Executor { queue.add(it) })
                sessions.save(session)
                withTimeout(8_000) { Prefs.data.first { it[body] == EditSession.encode(session) && it[marker] != null } }
                history.record(session)
                assertEquals(session.historyID, history.load().single().id)
                val started = CompletableDeferred<Unit>()
                val release = CountDownLatch(1)
                val writer = launch(Dispatchers.IO) {
                    Prefs.edit {
                        started.complete(Unit)
                        check(release.await(8, TimeUnit.SECONDS))
                    }
                }
                val result = try {
                    withTimeout(5_000) { started.await() }
                    val operation = async(Dispatchers.IO) { sessions.removeAndConfirm(if (clear) null else session.historyID) }
                    withTimeout(5_000) { while (sessions.load() != null) delay(10) }
                    assertFalse("会话还没从磁盘清掉", operation.isCompleted)
                    operation
                } finally {
                    release.countDown()
                }
                writer.join()
                assertEquals(AIHistory.Deletion.DONE, withTimeout(8_000) { result.await() })
                assertNull(Prefs.persisted()[body])
                assertNull(Prefs.persisted()[marker])
                while (queue.isNotEmpty()) queue.removeFirst().run()
                val reopened = PrefsAiStore()
                val nextHistory = AIHistory(file, reopened)
                val next = SessionStore(reopened, nextHistory, Executor { it.run() })
                next.recover()
                assertNull(next.load())
                assertTrue(nextHistory.load().isEmpty())
            }
        } finally {
            Prefs.edit { prefs ->
                for (key in listOf(body, marker)) {
                    val value = prior[key]
                    if (value == null) prefs.remove(key) else prefs[key] = value
                }
            }
            file.delete()
        }
        Unit
    }
}
