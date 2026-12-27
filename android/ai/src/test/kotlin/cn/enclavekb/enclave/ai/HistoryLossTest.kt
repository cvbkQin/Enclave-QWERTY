package cn.enclavekb.enclave.ai

import java.io.File
import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 历史丢记录、被覆盖、删了又回来（iOS T147 补写、F04 的安卓对照）。只用虚构文字。 */
class HistoryLossTest {
    private val dir = kotlin.io.path.createTempDirectory("loss").toFile()
    private val file = File(dir, "History/ai-history.json")
    private val store = MemoryAiStore()
    private val history = AIHistory(file, store)

    /** 排着队还没跑的写入；进程被结束就是队列里的永远不跑。 */
    private val queue = ArrayDeque<Runnable>()
    private val sessions = SessionStore(store, history, Executor { queue.add(it) })

    private fun drain() { while (queue.isNotEmpty()) queue.removeFirst().run() }

    /** 进程被结束后重新打开：内存里的都没了，只剩存储和文件。 */
    private fun restarted() = SessionStore(store, AIHistory(file, store), Executor { it.run() })

    private fun session(id: String, text: String = "结果 $id") =
        EditSession(EditSession.Mode.POLISH, "原文 $id", historyID = id).append(text).noteCurrent("正式", "DeepSeek")

    private fun ids() = AIHistory(file, store).load().map { it.id }

    /** 让写历史失败：历史文件夹的位置被一个文件占着。 */
    private fun <T> withWriteFailing(block: () -> T): T {
        assertFalse(file.exists())
        file.parentFile!!.deleteRecursively()
        file.parentFile!!.writeText("")
        return block().also { file.parentFile!!.delete() }
    }

    // MARK: 读不出来时不覆盖

    @Test fun unreadableHistoryIsNotOverwritten() {
        file.parentFile!!.mkdirs()
        for (bad in listOf("""[{"id":"old","kind":"po""", "不是 JSON", """[{"id":"old","kind":"future"}]""")) {
            file.writeText(bad)
            history.record(session("new"))
            history.prune()
            history.delete("other")
            history.replaceAll(emptyList())
            assertEquals(bad, file.readText())
        }
    }

    @Test fun missingOrEmptyFileStartsFresh() {
        history.record(session("a"))
        assertEquals(listOf("a"), ids())
        file.writeText("")
        history.record(session("b"))
        assertEquals(listOf("b"), ids())
    }

    @Test fun clearingRemovesUnreadableHistory() {
        file.parentFile!!.mkdirs()
        file.writeText("坏了")
        sessions.clear()
        assertFalse(file.exists())
        history.record(session("new"))
        assertEquals(listOf("new"), ids())
    }

    // MARK: 单删

    @Test fun deletedEntryDoesNotComeBack() {
        val shown = session("a")
        sessions.save(shown); drain()
        sessions.save(session("b")); drain()
        sessions.save(shown); drain()
        sessions.delete("a")
        // 键盘里还留着那张卡：复制、翻版、替换都会再存一次。
        sessions.save(shown.markCopied()); drain()
        sessions.save(shown.markCurrentUsed("replaced")); drain()
        assertEquals(listOf("b"), ids())
    }

    @Test fun deleteDiscardsQueuedWriteAndStoredSession() {
        sessions.save(session("a")); drain()
        sessions.save(session("a").append("第二版"))
        sessions.delete("a")
        drain()
        assertEquals(emptyList<String>(), ids())
        assertNull(sessions.load())
        restarted().recover()
        assertEquals(emptyList<String>(), ids())
    }

    @Test fun deletingAnotherEntryKeepsCurrentSession() {
        sessions.save(session("a")); drain()
        sessions.save(session("b")); drain()
        sessions.delete("a")
        assertEquals("b", sessions.load()?.historyID)
        assertEquals(listOf("b"), ids())
    }

    @Test fun deleteWhileUnreadableStillHoldsAfterwards() {
        sessions.save(session("a")); drain()
        sessions.save(session("b")); drain()
        val good = file.readText()
        file.writeText("暂时读不出")
        sessions.delete("a")
        file.writeText(good)
        assertEquals(listOf("b"), ids())
        restarted().save(session("c"))
        assertEquals(setOf("b", "c"), ids().toSet())
        assertFalse(file.readText().contains("原文 a"))
    }

    @Test fun restoredBackupMayBringDeletedEntryBack() {
        sessions.save(session("a")); drain()
        val backup = history.load()
        sessions.delete("a")
        assertTrue(history.replaceAll(backup))
        assertEquals(listOf("a"), ids())
    }

    // MARK: 漏记后补写

    @Test fun killedBeforeWritingIsRecovered() {
        sessions.save(session("a"))
        assertEquals(emptyList<String>(), ids())
        val next = restarted()
        next.recover(); next.recover()
        assertEquals(listOf("a"), ids())
    }

    @Test fun failedWriteIsRecoveredBeforeStaleSessionIsDropped() {
        withWriteFailing { sessions.save(session("a")); drain() }
        // 键盘弹出：先排队补写，再丢掉旧会话。
        sessions.recoverLater()
        sessions.save(null)
        drain()
        assertEquals(listOf("a"), ids())
    }

    @Test fun recoveredAfterFileBecomesReadableAgain() {
        history.record(session("old"))
        val good = file.readText()
        file.writeText("暂时读不出")
        sessions.save(session("a")); drain()
        file.writeText(good)
        restarted().recover()
        assertEquals(setOf("old", "a"), ids().toSet())
    }

    @Test fun nothingToRecoverAfterNormalWrite() {
        sessions.save(session("a")); drain()
        sessions.recoverLater()
        assertTrue(queue.isEmpty())
        file.delete()
        restarted().recover()
        assertEquals(emptyList<String>(), ids())
    }

    @Test fun olderWriteDoesNotSettleNewerSave() {
        sessions.save(session("a"))
        sessions.save(session("a").append("第二版"))
        queue.removeFirst().run()
        restarted().recover()
        assertEquals(2, history.load().single().versions.size)
    }

    @Test fun recoveryKeepsNewerEntry() {
        sessions.save(session("a"))
        history.record(session("a").append("第二版"))
        restarted().recover()
        assertEquals(2, history.load().single().versions.size)
    }

    @Test fun nothingRecoveredWhenRecordingWasOff() {
        history.isEnabled = false
        sessions.save(session("a")); drain()
        history.isEnabled = true
        restarted().recover()
        assertEquals(emptyList<String>(), ids())
        // 先开着漏了，再关、再开：也不补。
        sessions.save(session("b"))
        history.isEnabled = false
        history.isEnabled = true
        restarted().recover()
        assertEquals(emptyList<String>(), ids())
    }

    @Test fun clearedHistoryIsNotRecovered() {
        sessions.save(session("a"))
        sessions.recoverLater()
        sessions.clear()
        drain()
        restarted().recover()
        assertEquals(emptyList<String>(), ids())
        assertNull(sessions.load())
    }

    @Test fun sessionFromOlderVersionIsNotRecovered() {
        store.putString(SessionStore.SESSION_KEY, EditSession.encode(session("a")))
        restarted().recover()
        assertEquals(emptyList<String>(), ids())
    }

    // MARK: 会话和「还没写」一次写入

    /** 磁盘上只留前 [lands] 次写入，后面的当作进程已被结束或没写成；读到的是内存里的新值，和 PrefsAiStore 一样。 */
    private class DiskStore(private val lands: Int, private val disk: AiStore = MemoryAiStore()) : AiStore {
        private val memory = MemoryAiStore()
        var writes = 0
            private set

        private fun write(block: (AiStore) -> Unit) {
            block(memory)
            if (writes++ < lands) block(disk)
        }

        override fun getString(key: String) = memory.getString(key)
        override fun getBoolean(key: String) = memory.getBoolean(key)
        override fun putString(key: String, value: String?) = write { it.putString(key, value) }
        override fun putStrings(values: Map<String, String?>) = write { it.putStrings(values) }
        override fun putBoolean(key: String, value: Boolean?) = write { it.putBoolean(key, value) }
    }

    /** 走一遍 [steps]，在每一次写入之后各断一次；历史那边一次也没来得及写。返回断过几次。 */
    private fun killedAfterEveryWrite(steps: (AIHistory, SessionStore) -> Unit, check: (AiStore, SessionStore) -> Unit): Int {
        var lands = 0
        while (true) {
            file.delete()
            val disk = MemoryAiStore()
            val running = DiskStore(lands, disk)
            val history = AIHistory(file, running)
            steps(history, SessionStore(running, history, Executor { }))
            check(disk, SessionStore(disk, AIHistory(file, disk), Executor { it.run() }))
            if (lands++ >= running.writes) return lands
        }
    }

    @Test fun sessionOnDiskIsAlwaysRecoverable() {
        val kills = killedAfterEveryWrite({ _, sessions ->
            sessions.save(session("a"))
            sessions.save(session("a").append("第二版"))
            sessions.save(session("b"))
        }) { _, next ->
            val saved = next.load()
            next.recover()
            assertEquals(listOfNotNull(saved?.historyID), ids())
            assertEquals(saved?.versions?.size, AIHistory(file, store).load().firstOrNull()?.versions?.size)
        }
        assertTrue(kills > 1)
    }

    @Test fun sessionSavedWhileOffNeverCarriesMark() {
        killedAfterEveryWrite({ history, sessions ->
            sessions.save(session("a"))
            history.isEnabled = false
            sessions.save(session("b"))
        }) { disk, next ->
            if (next.load()?.historyID == "b") assertNull(disk.getString(AIHistory.UNRECORDED_KEY))
            AIHistory(file, disk).isEnabled = true
            next.recover()
            assertFalse("b" in ids())
        }
    }

    /** 留着旧记号（关掉记录时那次去掉没写成）又在关着时存了新会话：旧记号跟着一起去掉。 */
    @Test fun savingWhileOffDropsOldMark() {
        store.putString(AIHistory.UNRECORDED_KEY, "旧记号")
        store.putBoolean("history.enabled", false)
        sessions.save(session("a")); drain()
        assertNull(store.getString(AIHistory.UNRECORDED_KEY))
        history.isEnabled = true
        restarted().recover()
        assertEquals(emptyList<String>(), ids())
    }

    @Test fun clearingRemovesSessionAndMarkTogether() {
        killedAfterEveryWrite({ _, sessions ->
            sessions.save(session("a"))
            sessions.save(null)
        }) { disk, _ ->
            assertEquals(disk.getString(SessionStore.SESSION_KEY) == null, disk.getString(AIHistory.UNRECORDED_KEY) == null)
        }
    }

    /** 0.1_22 存下的会话和记号（两个键、格式不变）照常读出来补写。 */
    @Test fun markFromPreviousVersionIsStillRecovered() {
        store.putString(SessionStore.SESSION_KEY, EditSession.encode(session("a")))
        store.putString("ai.session.unrecorded", "0.1_22 记下的编号")
        restarted().recover()
        assertEquals(listOf("a"), ids())
        assertNull(store.getString("ai.session.unrecorded"))
    }
}
