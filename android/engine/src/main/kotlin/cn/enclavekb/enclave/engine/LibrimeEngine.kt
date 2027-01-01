package cn.enclavekb.enclave.engine

/**
 * 用 librime（NDK 编的 libenclave_rime.so）实现的拼音引擎。
 *
 * librime 是进程里的全局状态：一个进程只建一个 LibrimeEngine，所有调用放在同一个引擎线程上。
 * appVersion 写进 librime 的 distribution_version（用户目录的 installation.yaml），第一次 start 之前就要定下来。
 */
class LibrimeEngine(appVersion: String) : RimeEngine {
    init {
        LibrimeNative.setAppVersion(appVersion)
    }

    override fun start(sharedDir: String, userDir: String, logDir: String?): Boolean =
        LibrimeNative.start(sharedDir, userDir, logDir)

    override fun shutdown() = LibrimeNative.finalizeEngine()

    override fun deploy(sharedDir: String, userDir: String, logDir: String?): Boolean =
        LibrimeNative.deploy(sharedDir, userDir, logDir)

    /** 同步用户词库（librime 的 sync_user_data），和 iOS 的备份与恢复同一个做法；只在主 App 里调用。 */
    fun syncUserData(sharedDir: String, userDir: String, logDir: String?, ensureSchema: String?): Boolean =
        LibrimeNative.syncUserData(sharedDir, userDir, logDir, ensureSchema)

    override fun createSession(schemaId: String): RimeSession? {
        val id = LibrimeNative.createSession(schemaId)
        return if (id == 0L) null else LibrimeSession(id)
    }
}

private class LibrimeSession(private val id: Long) : RimeSession {
    private var destroyed = false

    override val isAlive: Boolean
        get() = !destroyed && LibrimeNative.sessionAlive(id)

    override fun processKey(keycode: Int, mask: Int): Boolean = LibrimeNative.processKey(id, keycode, mask)

    override fun commit(): String? = LibrimeNative.getCommit(id)

    override fun preedit(): String? = LibrimeNative.getPreedit(id)

    override fun input(): String? = LibrimeNative.getInput(id)

    override fun candidates(start: Int, limit: Int): List<String> =
        LibrimeNative.getCandidates(id, start, limit)?.asList() ?: emptyList()

    override fun completePreedit(index: Int): String? = LibrimeNative.completePreedit(id, index)

    override fun selectCandidate(index: Int): Boolean = LibrimeNative.selectCandidate(id, index)

    override fun deleteCandidate(index: Int): Boolean = LibrimeNative.deleteCandidate(id, index)

    override fun clear() = LibrimeNative.clear(id)

    override fun selectSchema(schemaId: String): Boolean = LibrimeNative.selectSchema(id, schemaId)

    override fun setOption(option: String, value: Boolean) = LibrimeNative.setOption(id, option, value)

    override fun property(name: String): String? = LibrimeNative.getProperty(id, name)

    override fun destroy() {
        if (destroyed) return
        destroyed = true
        LibrimeNative.destroySession(id)
    }
}
