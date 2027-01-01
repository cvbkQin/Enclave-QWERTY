package cn.enclavekb.enclave.ai

import java.util.concurrent.Executor
import kotlinx.coroutines.ensureActive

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
    suspend fun accept(
        session: EditSession, revision: Long, stamp: String, valid: () -> Boolean,
        publish: () -> Unit,
    ): Boolean {
        fun current() = revision == generation.get() && !history.isRevoked(session.historyID) && valid() && permits(stamp)
        val id = newId()
        // 挂起点只写随机编号。退出、取消或失败时，冷启动仍加载上一份已交付的会话。
        if (!current() || !store.verifyResult(id, ::current)) return false
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        val encoded = EditSession.encode(session)
        return synchronized(this) {
            if (!current()) return@synchronized false
            val marker = ("ai:" + id + ":" + stamp).takeIf { history.isEnabled && session.versions.isNotEmpty() }
            // 同一主线程回合内最后核对、交付、更新版本。发布前没有 pending，之后才允许持久化。
            publish()
            generation.incrementAndGet()
            store.putSession(encoded, marker)
            if (marker != null) enqueue(session, marker) { permits(stamp) }
            true
        }
    }

    private val unrecorded: String?
        get() = store.getString(AIHistory.UNRECORDED_KEY)

    fun load(): EditSession? = EditSession.decode(store.getString(SESSION_KEY))

    @Synchronized
    fun save(session: EditSession?) {
        generation.incrementAndGet()
        if (session == null || history.isRevoked(session.historyID)) {
            store.putSession(null, null)
            return
        }
        val marker = newId().takeIf { history.isEnabled && session.versions.isNotEmpty() }
        store.putSession(EditSession.encode(session), marker)
        if (marker != null) enqueue(session, marker) { true }
    }

    /** 快速润色自动替换后的使用标记沿用首次交付的授权，不能变成普通编辑。 */
    @Synchronized
    fun markAutomatic(session: EditSession, revision: Long, stamp: String): Boolean {
        if (revision != generation.get() || history.isRevoked(session.historyID) || !permits(stamp)) return false
        val marker = ("ai:" + newId() + ":" + stamp).takeIf { history.isEnabled && session.versions.isNotEmpty() }
        generation.incrementAndGet()
        store.putSession(EditSession.encode(session), marker)
        if (marker != null) enqueue(session, marker) { permits(stamp) }
        return true
    }

    private fun enqueue(session: EditSession, revision: String, allowed: () -> Boolean) {
        val write = history.ticket(allowed)
        writer.execute { runCatching { settle(revision) { write(session, false) } } }
    }

    /** 期间又存了新的一次：那一次自己写，不能替它去掉。 */
    private fun settle(revision: String, write: () -> Boolean) {
        if (write() && unrecorded == revision) store.clearSessionMarker(revision)
    }

    @Synchronized
    private fun missed(): (() -> Unit)? {
        val revision = unrecorded ?: return null
        val write = history.ticket {
            !revision.startsWith("ai:") || permits(revision.substringAfter(':').substringAfter(':', ""))
        }
        val session = load() ?: return null
        if (unrecorded != revision) return null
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

    /** 历史文件和当前会话分开落盘。只有二者都已移除目标，才可向界面报告成功。 */
    suspend fun removeAndConfirm(id: String?): AIHistory.Deletion {
        val result = if (id == null) clear() else delete(id)
        if (result != AIHistory.Deletion.DONE) return result
        return if (store.sessionRemoved(id)) result else AIHistory.Deletion.UNKNOWN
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
