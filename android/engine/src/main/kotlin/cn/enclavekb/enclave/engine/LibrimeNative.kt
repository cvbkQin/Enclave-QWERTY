package cn.enclavekb.enclave.engine

/** libenclave_rime.so 的 JNI 入口（src/main/cpp/enclave_rime_jni.c），参数和 Shared/Rime/EnclaveRime.h 一一对应。 */
internal object LibrimeNative {
    init {
        System.loadLibrary("enclave_rime")
    }

    @JvmStatic external fun setAppVersion(version: String)

    @JvmStatic external fun start(sharedDir: String, userDir: String, logDir: String?): Boolean

    @JvmStatic external fun finalizeEngine()

    @JvmStatic external fun deploy(sharedDir: String, userDir: String, logDir: String?): Boolean

    @JvmStatic external fun syncUserData(sharedDir: String, userDir: String, logDir: String?, ensureSchema: String?): Boolean

    @JvmStatic external fun createSession(schemaId: String?): Long

    @JvmStatic external fun destroySession(session: Long)

    @JvmStatic external fun selectSchema(session: Long, schemaId: String): Boolean

    @JvmStatic external fun sessionAlive(session: Long): Boolean

    @JvmStatic external fun processKey(session: Long, keycode: Int, mask: Int): Boolean

    @JvmStatic external fun clear(session: Long)

    @JvmStatic external fun setOption(session: Long, option: String, value: Boolean)

    @JvmStatic external fun getCommit(session: Long): String?

    @JvmStatic external fun getPreedit(session: Long): String?

    @JvmStatic external fun getInput(session: Long): String?

    @JvmStatic external fun getCandidates(session: Long, start: Int, limit: Int): Array<String>?

    @JvmStatic external fun completePreedit(session: Long, index: Int): String?

    @JvmStatic external fun selectCandidate(session: Long, index: Int): Boolean

    @JvmStatic external fun deleteCandidate(session: Long, index: Int): Boolean

    @JvmStatic external fun getProperty(session: Long, name: String): String?
}
