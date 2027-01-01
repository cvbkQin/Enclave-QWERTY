package cn.enclavekb.enclave.voice

import java.io.File

/**
 * 键盘和识别引擎之间的接口（07-7）。一次按住说话是一个会话，用调用方给的 id 区分，旧会话的回调按 id 丢掉。
 *
 * 两种实现，行为一样：
 * - [LocalVoiceBackend]：引擎在调用方自己的进程里（07-3 的做法，模型加载后这个进程多占约 310 MB）；
 * - [RemoteVoiceBackend]：引擎在单独的 `:voice` 进程（[VoiceService]）里，键盘进程只录音、把录音发过去。
 *   系统内存紧张时先杀的是 `:voice` 进程，键盘不受影响。
 *
 * 所有方法都在主线程调用、马上返回；回调在哪个线程不保证，调用方自己切回主线程。
 */
interface VoiceBackend {
    interface Listener {
        /** 模型就绪（已经加载好的话马上回调）。loadMillis 是这次加载用的时间，没加载是 0。 */
        fun onReady(session: Int, loadMillis: Long)

        /**
         * 说话过程中文字变了：text 是已定稿的句子，preview 是正在说的这句的预览（还会变，可能是空的）。
         */
        fun onPartial(session: Int, text: String, preview: String)

        /** 识别完了。text 可能是空的（没听清）。 */
        fun onFinal(session: Int, text: String, stats: VoiceStats)

        fun onError(session: Int, error: VoiceError)
    }

    /** 提前加载模型（比如键盘弹出来时），可以不调。 */
    fun preload()

    /** 开始一次会话：加载模型（没加载的话），准备接收录音。 */
    fun start(session: Int, listener: Listener)

    /** 一段 16 kHz 单声道录音，-1..1。 */
    fun feed(session: Int, samples: FloatArray)

    /** 录音结束，识别剩下的部分，回调 [Listener.onFinal]。 */
    fun finish(session: Int)

    /** 取消：不再回调这个会话。 */
    fun cancel(session: Int)

    /** 系统内存紧张：没在用的话马上释放模型。 */
    fun trim()

    fun close()
}

enum class VoiceError {
    /** 模型没下载。 */
    NO_MODEL,

    /** 模型文件坏了或内存不够，加载失败。 */
    MODEL_LOAD,

    /** 识别时出错。 */
    RECOGNIZE,

    /** `:voice` 进程被系统杀了或连不上。 */
    SERVICE_DIED,
}

/** 一次会话的测量数字，写进日志，CI 的基准测试也用。 */
data class VoiceStats(
    /** 这次会话里加载模型用的毫秒数，模型已在内存里是 0。 */
    val loadMillis: Long,
    /** 从开始会话到第一次出字（onPartial 或 onFinal）的毫秒数。 */
    val firstTextMillis: Long,
    /** 从 finish 到出结果的毫秒数（松手到出字）。 */
    val finishMillis: Long,
    /** VAD 切出的句数。 */
    val segments: Int,
    /** 识别引擎所在进程的当前内存和峰值（VmRSS、VmHWM，KB）。 */
    val engineRssKb: Long,
    val engineHwmKb: Long,
) {
    companion object {
        fun procStatusKb(key: String): Long = try {
            File("/proc/self/status").readLines().firstOrNull { it.startsWith("$key:") }
                ?.filter { it.isDigit() }?.toLongOrNull() ?: -1
        } catch (_: Exception) {
            -1
        }
    }
}
