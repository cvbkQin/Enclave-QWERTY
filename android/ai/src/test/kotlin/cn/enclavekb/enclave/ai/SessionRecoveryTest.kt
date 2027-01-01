package cn.enclavekb.enclave.ai

import java.io.File
import java.util.concurrent.Executor
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SessionRecoveryTest {
    @Test fun unconfirmedSessionRemovalIsNotSuccessfulAndDeletingAnotherKeepsCurrent() = runBlocking {
        val dir = kotlin.io.path.createTempDirectory("session-removal").toFile()
        try {
            val disk = MemoryAiStore()
            var fail = true
            val store = object : AiStore by disk {
                override fun putSession(encoded: String?, marker: String?) {
                    if (encoded != null || !fail) disk.putSession(encoded, marker)
                }
            }
            val history = AIHistory(File(dir, "test.json"), store)
            val sessions = SessionStore(store, history, Executor { it.run() })
            val a = EditSession(EditSession.Mode.POLISH, "first", historyID = "a").append("one")
            val b = EditSession(EditSession.Mode.POLISH, "second", historyID = "b").append("two")
            sessions.save(a)
            sessions.save(b)
            assertEquals(AIHistory.Deletion.DONE, sessions.removeAndConfirm("a"))
            assertEquals(b, sessions.load())
            assertEquals(AIHistory.Deletion.UNKNOWN, sessions.removeAndConfirm("b"))
            assertEquals(AIHistory.Deletion.UNKNOWN, sessions.removeAndConfirm(null))
            fail = false
            assertEquals(AIHistory.Deletion.DONE, sessions.removeAndConfirm(null))
            assertNull(sessions.load())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun newerMarkerSurvivesSaveBetweenOlderCheckAndClear() {
        val dir = kotlin.io.path.createTempDirectory("session-marker").toFile()
        try {
            val file = File(dir, "test.json")
            val disk = MemoryAiStore()
            var afterRead: (() -> Unit)? = null
            val store = object : AiStore by disk {
                override fun getString(key: String): String? {
                    val value = disk.getString(key)
                    if (key == SessionStore.MARKER_KEY) afterRead?.also { afterRead = null }?.invoke()
                    return value
                }
            }
            val queue = ArrayDeque<Runnable>()
            val sessions = SessionStore(store, AIHistory(file, store), Executor { queue.add(it) })
            val first = EditSession(EditSession.Mode.POLISH, "first").append("one")
            val second = EditSession(EditSession.Mode.POLISH, "second").append("two")
            sessions.save(first)
            // A 已写进历史并刚读到自己的标记，尚未清标记时切换到 B。
            afterRead = { sessions.save(second) }
            queue.removeFirst().run()
            assertEquals(1, queue.size)
            assertEquals(second, sessions.load())
            assertNotNull(disk.getString(SessionStore.MARKER_KEY))
            val history = AIHistory(file, disk)
            val restart = SessionStore(disk, history, Executor { it.run() })
            restart.recover()
            restart.recover()
            assertEquals(2, history.load().size)
            assertEquals(setOf(first.historyID, second.historyID), history.load().map { it.id }.toSet())
            assertNull(disk.getString(SessionStore.MARKER_KEY))
        } finally {
            dir.deleteRecursively()
        }
    }
}
