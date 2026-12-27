package cn.enclavekb.enclave.ai

import java.util.concurrent.Executor

/** 当前会话（iOS SessionStore）：存在本机，键盘进程被系统回收后回来还在。每存一次，同时在 [writer] 上写进历史。 */
class SessionStore(private val store: AiStore, private val history: AIHistory, private val writer: Executor) {
    fun load(): EditSession? = EditSession.decode(store.getString(SESSION_KEY))

    fun save(session: EditSession?) {
        store.putString(SESSION_KEY, session?.let(EditSession::encode))
        if (session != null) {
            val write = history.pendingWrite(session)
            writer.execute { runCatching(write) }
        }
    }

    fun recover() {}
    fun recoverLater() {}

    fun delete(id: String) = history.delete(id)

    fun clear() {
        save(null)
        history.clear()
    }

    companion object {
        const val SESSION_KEY = "ai.session"
    }
}
