package cn.enclavekb.enclave.ime

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import cn.enclavekb.enclave.voice.SenseVoiceModel
import cn.enclavekb.enclave.voice.SenseVoiceRecognizer
import cn.enclavekb.enclave.voice.VoiceRecorder
import java.util.concurrent.Executors

/**
 * 键盘上的按住说话（07-3）：按下开始录音，松开在后台线程识别，结果交给 [onResult] 上屏。
 * 模型第一次用时加载（几秒、几百 MB），之后留在内存里；系统内存紧张或键盘销毁时释放。
 */
class VoiceInput(private val context: Context, private val onResult: (String) -> Unit) {
    /** 键盘上方显示的状态；null 表示不显示。 */
    var status by mutableStateOf<String?>(null)
        private set

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "voice-recognize") }
    private val recorder = VoiceRecorder()
    @Volatile private var recognizer: SenseVoiceRecognizer? = null
    private var hideStatus: Runnable? = null
    /** 按下后成功开了录音（到最长时长录音线程自己停了，这里仍是 true，松开照样识别）。 */
    private var pressed = false

    fun press() {
        if (!VoiceRecorder.hasPermission(context)) return flash("请先在飞地输入法 App 里允许使用麦克风")
        if (!SenseVoiceModel.isInstalled(context.filesDir)) return flash("请先在飞地输入法 App 里下载语音模型")
        if (!recorder.start()) return flash("麦克风被占用或打不开")
        pressed = true
        hideStatus?.let(main::removeCallbacks)
        status = "正在听…松开识别"
        // 录音的同时把模型加载好，松开时就能直接识别。
        worker.execute { ensureLoaded() }
    }

    fun release() {
        if (!pressed) return
        pressed = false
        val samples = recorder.stop()
        val seconds = samples.size.toFloat() / VoiceRecorder.SAMPLE_RATE
        if (seconds < 0.3f) return flash("说话时间太短")
        status = "识别中…"
        worker.execute {
            val r = ensureLoaded() ?: return@execute
            val t0 = System.nanoTime()
            val text = runCatching { r.recognize(samples, VoiceRecorder.SAMPLE_RATE) }
                .onFailure { Log.e(TAG, "识别失败", it) }
                .getOrDefault("")
            val ms = (System.nanoTime() - t0) / 1_000_000
            Log.i(TAG, "recognize audio=%.1fs took=${ms}ms chars=${text.length}".format(seconds))
            main.post {
                if (text.isEmpty()) flash("没听清，再说一次") else { status = null; onResult(text) }
            }
        }
    }

    /** 系统内存紧张时调用：释放模型，下次用时再加载。 */
    fun trim() {
        worker.execute { recognizer?.release(); recognizer = null }
    }

    fun destroy() {
        if (pressed) recorder.stop()
        worker.execute { recognizer?.release(); recognizer = null }
        worker.shutdown()
    }

    private fun ensureLoaded(): SenseVoiceRecognizer? {
        recognizer?.let { return it }
        return runCatching { SenseVoiceRecognizer(context.filesDir) }
            .onSuccess {
                Log.i(TAG, "model loaded in ${it.loadMillis}ms")
                recognizer = it
            }
            .onFailure {
                Log.e(TAG, "模型加载失败", it)
                main.post { flash("语音模型加载失败，请在 App 里重新下载") }
            }
            .getOrNull()
    }

    private fun flash(text: String) {
        status = text
        hideStatus?.let(main::removeCallbacks)
        hideStatus = Runnable { status = null }.also { main.postDelayed(it, 2500) }
    }

    private companion object {
        const val TAG = "EnclaveVoice"
    }
}
