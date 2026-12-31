package cn.enclavekb.enclave.ai

import java.util.concurrent.Executor

/**
 * 当前会话（iOS SessionStore）：存在本机，键盘进程被系统回收后回来还在。每存一次，同时在 [writer] 上写进历史。
 *
 * 写历史在出卡之后、在后台，进程被结束或这一次没写成就会漏。存会话时先记下「还没写」（只是一个随机编号），
 * 写成了才去掉；键盘下次弹出、App 打开历史页时拿存着的会话补上（iOS #345）。只存一份会话，补之前又开始了新的一轮，上一条仍会漏。
 */
class SessionStore(
    private val store: AiStore,
    private val history: AIHistory,
    private val writer: Executor,
    private val permits: (String) -> Boolean,
) {
    constructor(store: AiStore, history: AIHistory, writer: Executor) : this(store, history, writer, { true })

    private val generation = java.util.concurrent.atomic.AtomicLong()
    fun revision() = generation.get()

    /** 只有有效的新结果能覆盖当前会话，手动翻版、复制仍走原路径。 */
    @Synchronized
    fun accept(session: EditSession, revision: Long, stamp: String, valid: () -> Boolean): Boolean {
        if (revision != generation.get() || history.isRevoked(session.historyID) || !valid() || !permits(stamp)) return false
        persist(session, stamp)
        return true
    }

    private var unrecorded: String?
        get() = store.getString(AIHistory.UNRECORDED_KEY)
        set(value) {
            if (value != null || unrecorded != null) store.putString(AIHistory.UNRECORDED_KEY, value)
        }

    fun load(): EditSession? = EditSession.decode(store.getString(SESSION_KEY))

    @Synchronized
    fun save(session: EditSession?) = persist(session, null)

    private fun persist(session: EditSession?, stamp: String?) {
        generation.incrementAndGet()
        // 「还没写」总是先去掉、后记上：中途被结束时，不会把关着记录时的会话当成漏掉的。
        if (session == null || history.isRevoked(session.historyID)) {
            store.putSession(null, null) { true }
            return
        }
        val records = history.isEnabled && session.versions.isNotEmpty()
        val revision = if (stamp == null) newId() else "ai:" + newId() + ":" + stamp
        val allowed = { stamp == null || permits(stamp) }
        store.putSession(EditSession.encode(session), revision.takeIf { records }, allowed)
        if (!records) return
        val write = history.ticket(allowed)
        writer.execute { runCatching { settle(revision) { write(session, false) } } }
    }

    /** 期间又存了新的一次：那一次自己写，不能替它去掉。 */
    private fun settle(revision: String, write: () -> Boolean) {
        if (write() && unrecorded == revision) unrecorded = null
    }

    private fun missed(): (() -> Unit)? {
        val revision = unrecorded ?: return null
        val write = history.ticket {
            !revision.startsWith("ai:") || permits(revision.substringAfter(':').substringAfter(':', ""))
        }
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
        const val MARKER_KEY = AIHistory.UNRECORDED_KEY
        const val SESSION_KEY = "ai.session"
    }
}
