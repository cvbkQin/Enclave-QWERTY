package cn.enclavekb.enclave.ai

import java.io.File
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Test

class ConsentAndHistoryTest {
    private val store = MemoryAiStore()
    private fun settings(answer: String = "b.test", model: String = "answer") = AiSettings(buildJsonObject {
        put("baseURL", "https://a.test/v1")
        put("model", "fast")
        put("separateAnswer", true)
        put("answerBaseURL", "https://$answer/v1")
        put("answerModel", model)
    })

    @Test fun legacyAddressHasNoInventedDateAndWithdrawOnlyRemovesItself() {
        store.putString("consent.endpoint", "b.test")
        store.putString("consent.endpoints", "a.test\nb.test")
        store.putString("consent.date", "100")
        val rows = ConsentStore.rows(store, settings())
        assertEquals(listOf(ConsentStore.Use.POLISH, ConsentStore.Use.ANSWER), rows.map { it.use })
        assertNull(rows.first().date)
        assertEquals(100.0, rows.last().date!!, 0.0)
        ConsentStore.revoke(store, "a.test")
        assertEquals(listOf(rows.last()), ConsentStore.rows(store, settings()))
        assertNull(ConsentStore.previous(store, "b.test"))
        assertFalse(ConsentStore.isConsented(store, "a.test"))
        ConsentStore.revoke(store, "b.test")
        assertTrue(ConsentStore.rows(store, settings()).isEmpty())
    }

    @Test fun sharedIncompleteAndChangedAddresses() {
        assertEquals("b.test:9443", ConsentStore.endpoint("https://b.test:9443/v1?example=value"))
        ConsentStore.grant(store, "a.test")
        assertEquals(ConsentStore.Use.BOTH, ConsentStore.rows(store, settings("a.test")).single().use)
        assertEquals(ConsentStore.Use.POLISH, ConsentStore.rows(store, settings(model = "")).single().use)
        ConsentStore.grant(store, "b.test", "a.test")
        val current = settings("c.test")
        val other = ConsentStore.paired(current, "c.test")
        assertEquals("b.test", ConsentStore.previous(store, other))
        assertEquals(ConsentStore.Use.UNUSED, ConsentStore.rows(store, current).last().use)
        ConsentStore.grant(store, "c.test", other)
        assertEquals(listOf("a.test", "c.test"), ConsentStore.rows(store, current).map { it.endpoint })
        ConsentStore.revoke(store, "c.test")
        assertTrue(ConsentStore.isConsented(store, "a.test"))
        assertFalse(ConsentStore.isConsented(store, "c.test"))
        assertFalse(ConsentStore.isConsented(store, "b.test"))
    }

    @Test fun failedSingleDeleteKeepsRecordAndCanRetry() {
        val dir = kotlin.io.path.createTempDirectory("history-delete").toFile()
        try {
            val file = File(dir, "history.json")
            val history = AIHistory(file, store)
            val sessions = SessionStore(store, history) { it.run() }
            for (id in listOf("a", "b")) sessions.save(EditSession(EditSession.Mode.WRITE, "示例", historyID = id).append("结果"))
            val blocked = File(dir, "history.json.tmp")
            blocked.mkdir()
            File(blocked, "occupied").writeText("test")
            assertEquals(AIHistory.Deletion.REMAINS, sessions.delete("a"))
            assertEquals(setOf("a", "b"), history.load().map { it.id }.toSet())
            assertEquals("b", sessions.load()?.historyID)
            blocked.deleteRecursively()
            assertEquals(AIHistory.Deletion.DONE, sessions.delete("a"))
            assertEquals("b", history.load().single().id)
            assertEquals(AIHistory.Deletion.DONE, sessions.clear())
            assertTrue(history.load().isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun unreadableOrUnverifiedDeletionIsNotSuccess() {
        val dir = kotlin.io.path.createTempDirectory("history-unavailable").toFile()
        try {
            val file = File(dir, "history.json")
            file.mkdir()
            File(file, "occupied").writeText("test")
            val history = AIHistory(file, store)
            assertEquals(AIHistory.Deletion.UNKNOWN, history.delete("old"))
            assertEquals(AIHistory.Deletion.UNKNOWN, history.clear())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun hostAndPortAreDistinctWithoutPathOrQuery() {
        val host = "a".repeat(48) + "." + "b".repeat(48) + ".example.test"
        val older = "$host:8443"
        val current = "$host:9443"
        assertEquals(current, ConsentStore.endpoint("https://$current/v1?example=value"))
        ConsentStore.grant(store, older)
        assertFalse(ConsentStore.isConsented(store, current))
        ConsentStore.grant(store, current)
        ConsentStore.revoke(store, older)
        assertEquals(current, ConsentStore.rows(store, settings()).single().endpoint)
        assertFalse(ConsentStore.isConsented(store, older))
    }
}
