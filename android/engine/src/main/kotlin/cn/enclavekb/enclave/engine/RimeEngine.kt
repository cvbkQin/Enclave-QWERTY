package cn.enclavekb.enclave.engine

/**
 * 拼音引擎的 Kotlin 接口，对应 iOS 的 Shared/Rime/EnclaveRime.h（同一份 C 封装，经 JNI 调用）。
 * 07-1 用 librime + JNI 实现；键盘（07-2）只依赖这个接口，测试时可以换成假的实现。
 *
 * 线程：librime 不是线程安全的，同一个会话的调用都放在同一个线程（键盘的引擎线程）上。
 */
interface RimeEngine {
    /** 初始化 librime。sharedDir 放方案和编译好的词库，userDir 放用户词库，logDir 可为空。 */
    fun start(sharedDir: String, userDir: String, logDir: String?): Boolean

    /**
     * 关掉 librime（对应 enclave_rime_finalize）。不叫 finalize：Kotlin 里公开的 finalize() 会变成 JVM 的终结器，
     * 引擎对象被回收时会自己调一次。
     */
    fun shutdown()

    /** 部署（编译词库），阻塞到完成；只在主 App 里调用，键盘不调。 */
    fun deploy(sharedDir: String, userDir: String, logDir: String?): Boolean

    /** 新建会话，失败返回 null。 */
    fun createSession(schemaId: String): RimeSession?
}

interface RimeSession {
    val isAlive: Boolean

    /** keycode、mask 用 librime 的 X11 键码（和 iOS 一样），不是 Android 的 KeyEvent 键码。 */
    fun processKey(keycode: Int, mask: Int = 0): Boolean

    /** 取走要上屏的文字；没有时返回 null。 */
    fun commit(): String?

    /** 拼音串（带分隔），给候选栏上方或行内显示。 */
    fun preedit(): String?

    /** 原始输入的按键串。 */
    fun input(): String?

    /** 从第 start 个候选起取最多 limit 个。 */
    fun candidates(start: Int = 0, limit: Int = 50): List<String>

    /** 完整覆盖输入才有拼写。旧方案、未知范围一律不插表情。 */
    fun completePreedit(index: Int): String? = null

    fun selectCandidate(index: Int): Boolean

    /** 删掉用户词库里学到的这个候选。 */
    fun deleteCandidate(index: Int): Boolean

    fun clear()

    fun selectSchema(schemaId: String): Boolean

    fun setOption(option: String, value: Boolean)

    /** 方案里的 lua 写的 context 属性；没有时返回 null。 */
    fun property(name: String): String?

    fun destroy()
}
