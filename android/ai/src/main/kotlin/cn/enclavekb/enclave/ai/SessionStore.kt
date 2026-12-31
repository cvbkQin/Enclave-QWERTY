package cn.enclavekb.enclave.ai

import java.util.concurrent.Executor

/**
 * 当前会话（iOS SessionStore）：存在本机，键盘进程被系统回收后回来还在。每存一次，同时在 [writer] 上写进历史。
 *
 * 写历史在出卡之后、在后台，进程被结束或这一次没写成就会漏。存会话时先记下「还没写」（只是一个随机编号），
 * 写成了才去掉。会话和「还没写」合成一次写入，落盘的会话不会缺记号；键盘下次弹出、App 打开历史页时拿存着的会话补上（iOS #345）。只存一份会话，补之前又开始了新的一轮，上一条仍会漏。
 */
class SessionStore(private val store: AiStore, private val history: AIHistory, private val writer: Executor) {
    private val unrecorded: String?
        get() = store.getString(AIHistory.UNRECORDED_KEY)

    fun load(): EditSession? = EditSession.decode(store.getString(SESSION_KEY))

    fun save(session: EditSession?) {
        if (session == null || history.isRevoked(session.historyID)) return put(null, null)
        // 关着记录时的会话不带「还没写」，旧的也一起去掉，不会被当成漏掉的。
        val revision = if (history.isEnabled && session.versions.isNotEmpty()) newId() else null
        put(EditSession.encode(session), revision)
        if (revision == null) return
        val write = history.pendingWrite(session)
        writer.execute { runCatching { settle(revision, write) } }
    }

    private fun put(session: String?, revision: String?) =
        store.putStrings(mapOf(SESSION_KEY to session, AIHistory.UNRECORDED_KEY to revision))

    /** 期间又存了新的一次：那一次自己写，不能替它去掉。 */
    private fun settle(revision: String, write: () -> Boolean) {
        if (write() && unrecorded == revision) store.putString(AIHistory.UNRECORDED_KEY, null)
    }

    private fun missed(): (() -> Unit)? {
        val revision = unrecorded ?: return null
        val write = history.ticket()
        val session = load() ?: return null
        return { settle(revision) { write(session, true) } }
    }

    /** App 读历史之前调，在后台线程。 */
    fun recover() {
        missed()?.invoke()
    }

    /** 键盘弹出时、旧会话可能被丢掉之前调：先取出来，文件在后台写。平时没有要补的，只读一个键。 */
    fun recoverLater() {
        missed()?.let { writer.execute { runCatching(it) } }
    }

    /** 从历史里删掉一条；存着的正是这一轮时一起删。 */
    fun delete(id: String): AIHistory.Deletion {
        if (load()?.historyID == id) save(null)
        return history.delete(id)
    }

    fun clear(): AIHistory.Deletion {
        save(null)
        return history.clear()
    }

    companion object {
        const val SESSION_KEY = "ai.session"
    }
}
