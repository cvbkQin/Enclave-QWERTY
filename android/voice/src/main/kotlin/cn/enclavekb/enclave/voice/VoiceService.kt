package cn.enclavekb.enclave.voice

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import android.util.Log

/**
 * `:voice` 进程里的识别服务（07-7）。键盘用 [RemoteVoiceBackend] 绑定它，用 Messenger 收发消息：
 * 键盘把录音一段段（每段 0.1 秒，6 KB）发过来，这里跑 VAD 和 SenseVoice，把文字发回去。
 * 录音本身留在键盘进程（输入法进程有前台身份，能用麦克风；这个进程不碰麦克风）。
 *
 * 键盘闲置一段时间后会解绑，服务随之销毁、释放模型，`:voice` 进程变成空进程，系统随时可以回收。
 */
class VoiceService : Service() {
    private lateinit var backend: LocalVoiceBackend
    private var client: Messenger? = null

    private val incoming = Messenger(Handler(Looper.getMainLooper()) { msg ->
        val id = msg.arg1
        when (msg.what) {
            VoiceProtocol.PRELOAD -> backend.preload()
            VoiceProtocol.START -> {
                client = msg.replyTo
                backend.start(id, replies)
            }
            VoiceProtocol.FEED -> msg.data.getFloatArray(VoiceProtocol.KEY_SAMPLES)?.let { backend.feed(id, it) }
            VoiceProtocol.FINISH -> backend.finish(id)
            VoiceProtocol.CANCEL -> backend.cancel(id)
            VoiceProtocol.TRIM -> backend.trim()
        }
        true
    })

    private val replies = object : VoiceBackend.Listener {
        override fun onReady(session: Int, loadMillis: Long) =
            send(VoiceProtocol.READY, session) { putLong(VoiceProtocol.KEY_LOAD_MS, loadMillis) }

        override fun onPartial(session: Int, text: String, preview: String) =
            send(VoiceProtocol.PARTIAL, session) {
                putString(VoiceProtocol.KEY_TEXT, text)
                putString(VoiceProtocol.KEY_PREVIEW, preview)
            }

        override fun onFinal(session: Int, text: String, stats: VoiceStats) =
            send(VoiceProtocol.FINAL, session) {
                putString(VoiceProtocol.KEY_TEXT, text)
                VoiceProtocol.putStats(this, stats)
            }

        override fun onError(session: Int, error: VoiceError) =
            send(VoiceProtocol.ERROR, session) { putInt(VoiceProtocol.KEY_ERROR, error.ordinal) }
    }

    private fun send(what: Int, session: Int, fill: Bundle.() -> Unit) {
        val msg = Message.obtain(null, what, session, 0).apply { data = Bundle().apply(fill) }
        try {
            client?.send(msg)
        } catch (e: RemoteException) {
            Log.w(TAG, "键盘进程不在了", e)
        }
    }

    override fun onCreate() {
        super.onCreate()
        backend = LocalVoiceBackend(this)
        Log.i(TAG, "voice service created, rss=${VoiceStats.procStatusKb("VmRSS")}KB")
    }

    override fun onBind(intent: Intent?): IBinder = incoming.binder

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_RUNNING_LOW) backend.trim()
    }

    override fun onDestroy() {
        backend.close()
        client = null
        super.onDestroy()
    }

    companion object {
        private const val TAG = "EnclaveVoice"

        /** 本进程是不是 `:voice` 进程（Application.onCreate 里用它跳过主进程才要的初始化）。 */
        fun isVoiceProcess(context: android.content.Context): Boolean {
            val name = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                android.app.Application.getProcessName()
            } else {
                runCatching { java.io.File("/proc/self/cmdline").readText().trimEnd('\u0000') }.getOrNull()
            }
            return name != null && name == context.packageName + PROCESS_SUFFIX
        }

        const val PROCESS_SUFFIX = ":voice"
    }
}

/** [VoiceService] 和 [RemoteVoiceBackend] 之间的消息。arg1 是会话 id。 */
internal object VoiceProtocol {
    // 键盘 → 服务
    const val PRELOAD = 1
    const val START = 2
    const val FEED = 3
    const val FINISH = 4
    const val CANCEL = 5
    const val TRIM = 6

    // 服务 → 键盘
    const val READY = 101
    const val PARTIAL = 102
    const val FINAL = 103
    const val ERROR = 104

    const val KEY_SAMPLES = "samples"
    const val KEY_TEXT = "text"
    const val KEY_PREVIEW = "preview"
    const val KEY_ERROR = "error"
    const val KEY_LOAD_MS = "loadMs"

    fun putStats(b: Bundle, s: VoiceStats) {
        b.putLongArray("stats", longArrayOf(s.loadMillis, s.firstTextMillis, s.finishMillis, s.segments.toLong(), s.engineRssKb, s.engineHwmKb))
    }

    fun getStats(b: Bundle): VoiceStats {
        val a = b.getLongArray("stats") ?: LongArray(6) { -1 }
        return VoiceStats(a[0], a[1], a[2], a[3].toInt(), a[4], a[5])
    }
}
