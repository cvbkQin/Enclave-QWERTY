package cn.enclavekb.enclave.rime

import cn.enclavekb.enclave.engine.RimeEngine
import cn.enclavekb.enclave.engine.RimeSession
import cn.enclavekb.enclave.ime.X11Keys

/**
 * 假的拼音引擎：07-1 的 librime 实现合进来之前，让键盘、部署和测试先跑通。
 * 只认几个拼音，拼不出的候选就是字母本身。行为尽量照 librime：空格选第一个、回车不归它管。
 */
class FakeRimeEngine : RimeEngine {
    private var started = false

    override fun start(sharedDir: String, userDir: String, logDir: String?): Boolean {
        started = true
        return true
    }

    override fun shutdown() {
        started = false
    }

    override fun deploy(sharedDir: String, userDir: String, logDir: String?): Boolean = true

    override fun createSession(schemaId: String): RimeSession? = if (started) FakeSession(this) else null

    internal val isStarted get() = started

    companion object {
        val table: Map<String, List<String>> = mapOf(
            "ni" to listOf("你", "呢", "泥", "拟", "尼"),
            "hao" to listOf("好", "号", "浩", "豪"),
            "nihao" to listOf("你好", "拟好", "你", "呢"),
            "women" to listOf("我们", "我", "握"),
            "zhongguo" to listOf("中国", "中", "种"),
            "shurufa" to listOf("输入法", "输入", "书"),
        )
    }
}

private class FakeSession(private val engine: FakeRimeEngine) : RimeSession {
    private var destroyed = false
    private val buffer = StringBuilder()
    private var pendingCommit: String? = null

    override val isAlive: Boolean get() = !destroyed && engine.isStarted

    override fun processKey(keycode: Int, mask: Int): Boolean = when {
        keycode in 'a'.code..'z'.code -> { buffer.append(keycode.toChar()); true }
        keycode == X11Keys.BACKSPACE && buffer.isNotEmpty() -> { buffer.deleteAt(buffer.length - 1); true }
        keycode == X11Keys.SPACE && buffer.isNotEmpty() -> selectCandidate(0)
        keycode == X11Keys.ESCAPE && buffer.isNotEmpty() -> { buffer.clear(); true }
        else -> false
    }

    override fun commit(): String? = pendingCommit.also { pendingCommit = null }

    override fun preedit(): String? = buffer.toString().ifEmpty { null }

    override fun input(): String? = buffer.toString().ifEmpty { null }

    private fun all(): List<String> {
        if (buffer.isEmpty()) return emptyList()
        val key = buffer.toString()
        FakeRimeEngine.table[key]?.let { return it }
        val prefixed = FakeRimeEngine.table.filterKeys { it.startsWith(key) }.values.map { it.first() }
        return prefixed.ifEmpty { listOf(key) }
    }

    override fun candidates(start: Int, limit: Int): List<String> = all().drop(start).take(limit)

    override fun selectCandidate(index: Int): Boolean {
        val text = all().getOrNull(index) ?: return false
        pendingCommit = (pendingCommit ?: "") + text
        buffer.clear()
        return true
    }

    override fun deleteCandidate(index: Int): Boolean = false

    override fun clear() {
        buffer.clear()
    }

    override fun selectSchema(schemaId: String): Boolean = true

    override fun setOption(option: String, value: Boolean) {}

    override fun property(name: String): String? = null

    override fun destroy() {
        destroyed = true
    }
}
