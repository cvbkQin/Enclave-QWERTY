package cn.enclavekb.enclave.ime

import cn.enclavekb.enclave.R
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import cn.enclavekb.enclave.ime.keyboard.appNameInSentence
import cn.enclavekb.enclave.ime.keyboard.systemAppName
import cn.enclavekb.enclave.voice.LocalVoiceBackend
import cn.enclavekb.enclave.voice.RemoteVoiceBackend
import cn.enclavekb.enclave.voice.VoiceModel
import cn.enclavekb.enclave.voice.VoiceBackend
import cn.enclavekb.enclave.voice.VoiceError
import cn.enclavekb.enclave.voice.VoiceRecorder
import cn.enclavekb.enclave.voice.VoiceStats
import kotlin.math.log10

/** 语音面板（07-7）要显示的状态。null 表示不显示面板。 */
data class VoicePanelState(
    /** 已松手，在识别最后一句。 */
    val recognizing: Boolean = false,
    /** 手指上滑到了取消区，松手就取消。 */
    val cancelArmed: Boolean = false,
    /** 模型还在加载（第一次用、或闲置释放后），可以先说。 */
    val loading: Boolean = true,
    /** 已定稿的句子。 */
    val text: String = "",
    /** 正在说的这句的预览，还会变（灰色显示）。 */
    val preview: String = "",
    /** 最近的音量，0..1，最新的在最后。 */
    val levels: List<Float> = List(LEVEL_BARS) { 0f },
    val seconds: Int = 0,
    val maxSeconds: Int = MAX_SECONDS,
) {
    companion object {
        const val LEVEL_BARS = 28
        const val MAX_SECONDS = 60
    }
}

/** 候选栏上的语音提示（07-7）：opensApp 为 true 时点一下打开主 App（去授权或下载模型）。 */
data class VoiceNotice(val text: String, val opensApp: Boolean = false, val detail: String? = null)

/**
 * 键盘上的按住说话（07-3 起，07-7 重做）：
 * - 按下：查权限、模型、是否在通话，抢音频焦点，开始录音；录音每 0.1 秒送给识别引擎。
 * - 引擎默认在单独的 `:voice` 进程（[RemoteVoiceBackend]），模型按需加载、闲置一分钟释放，键盘进程不背几百 MB；
 *   绑不上时退回本进程（[LocalVoiceBackend]）。
 * - 说话时 VAD 一句句切开识别，面板上边说边出字；松手只等最后一句。
 * - 手指上滑到面板上松手 = 取消；来电等打断录音时，已说的部分照样识别。
 */
class VoiceInput(
    private val context: Context,
    /**
     * 提示交给键盘显示（07-7 02 定：按键区顶上的两行提示条）。不给的话放在 [notice] 里，由调用方自己显示。
     */
    private val onNotice: ((VoiceNotice) -> Unit)? = null,
    private val onResult: (String) -> Unit,
) {
    var panel by mutableStateOf<VoicePanelState?>(null)
        private set
    var notice by mutableStateOf<VoiceNotice?>(null)
        private set

    private enum class Phase { IDLE, LISTENING, RECOGNIZING }

    private val main = Handler(Looper.getMainLooper())
    private val audio = context.getSystemService(AudioManager::class.java)
    private val recorder = VoiceRecorder(PANEL_MAX_SECONDS)
    private var phase = Phase.IDLE
    private var session = 0
    private var hideNotice: Runnable? = null
    /** 识别完要顺带说的话（比如「录音被打断」），没有就是 null。 */
    private var afterNote: String? = null
    private var focusRequest: AudioFocusRequest? = null

    private var backendInstance: VoiceBackend? = null
    private val backend: VoiceBackend
        get() = backendInstance ?: createBackend().also { backendInstance = it }

    private fun createBackend(): VoiceBackend {
        if (USE_SEPARATE_PROCESS) {
            val remote = RemoteVoiceBackend(context)
            if (remote.bind()) return remote
            Log.w(TAG, "绑定 :voice 进程失败，改在键盘进程里识别")
        }
        return LocalVoiceBackend(context)
    }

    private val timeout = Runnable {
        if (phase == Phase.RECOGNIZING) {
            Log.w(TAG, "识别超时")
            backend.cancel(session)
            end()
            flash(s(R.string.ime_voice_timeout))
        }
    }

    fun press() {
        if (phase == Phase.RECOGNIZING) return flash(s(R.string.ime_voice_busy))
        if (phase == Phase.LISTENING) return
        if (!VoiceRecorder.hasPermission(context)) {
            return flash(s(R.string.ime_voice_no_permission), opensApp = true, detail = s(R.string.ime_voice_no_permission_detail, appName()))
        }
        // 07-8：设置里选了云端、填了 Key，就用云端识别（用户自己的服务商）；否则照旧用本地模型。
        val cloud = cn.enclavekb.enclave.aiapp.AiServices.cloudVoice()
        val current = backendInstance as? cn.enclavekb.enclave.aiapp.CloudVoiceBackend
        if (cloud != null && (current?.config != cloud.first || current.apiKey != cloud.second)) {
            backendInstance?.close()
            backendInstance = cn.enclavekb.enclave.aiapp.CloudVoiceBackend(cloud.first, cloud.second)
        } else if (cloud == null && current != null) {
            current.close()
            backendInstance = null
        }
        if (cloud == null && !VoiceModel.anyInstalled(context.filesDir)) {
            return flash(s(R.string.ime_voice_no_model), opensApp = true, detail = s(R.string.ime_voice_no_model_detail, appName()))
        }
        if (inCall()) return flash(s(R.string.ime_voice_in_call))
        if (!requestFocus(session + 1)) return flash(s(R.string.ime_voice_mic_busy), detail = s(R.string.ime_voice_try_later))
        session++
        val id = session
        if (!recorder.start(context, recorderListener(id))) {
            abandonFocus()
            return flash(s(R.string.ime_voice_mic_failed), detail = s(R.string.ime_voice_mic_failed_detail))
        }
        phase = Phase.LISTENING
        afterNote = null
        hideNotice?.let(main::removeCallbacks)
        notice = null
        panel = VoicePanelState()
        // 边录边加载模型，松手时多半已经加载好了。
        backend.start(id, listener)
    }

    /** 手指滑进 / 滑出取消区。 */
    fun slide(cancel: Boolean) {
        if (phase != Phase.LISTENING) return
        panel = panel?.copy(cancelArmed = cancel)
    }

    /** 松手。 */
    fun release() {
        if (phase != Phase.LISTENING) return
        finishRecording(null)
    }

    /** 松手后识别中点了「✕ 取消」：不等结果了。 */
    fun cancelRecognition() {
        if (phase != Phase.RECOGNIZING) return
        backend.cancel(session)
        end()
        flash(s(R.string.ime_voice_cancelled))
    }

    /** 键盘收起、换了输入框：录音和识别都作废，结果不上屏（免得打进别的输入框）。 */
    fun abort() {
        if (phase == Phase.IDLE) return
        if (phase == Phase.LISTENING) stopRecording()
        backend.cancel(session)
        end()
    }

    /** 系统内存紧张时调用：没在用就释放模型（单独进程时直接解绑）。 */
    fun trim() {
        if (phase == Phase.IDLE) backendInstance?.trim()
    }

    fun destroy() {
        abort()
        backendInstance?.close()
        backendInstance = null
    }

    private fun stillAllowed(): Boolean {
        if (!VoiceRecorder.hasPermission(context)) return false
        val cloud = backendInstance as? cn.enclavekb.enclave.aiapp.CloudVoiceBackend ?: return true
        val selected = cn.enclavekb.enclave.aiapp.AiServices.cloudVoice() ?: return false
        return selected.first == cloud.config && selected.second == cloud.apiKey
    }

    private fun finishRecording(note: String?) {
        // 松手、系统中断和时长上限走同一条取消路径。
        if (panel?.cancelArmed == true || !stillAllowed()) {
            abort()
            return flash(s(R.string.ime_voice_cancelled))
        }
        val seconds = recorder.seconds
        stopRecording()
        if (seconds < MIN_SECONDS) {
            backend.cancel(session)
            end()
            return flash(note ?: s(R.string.ime_voice_too_short))
        }
        afterNote = note
        phase = Phase.RECOGNIZING
        panel = panel?.copy(recognizing = true, cancelArmed = false)
        backend.finish(session)
        main.postDelayed(timeout, RECOGNIZE_TIMEOUT_MS)
    }

    private fun stopRecording() {
        recorder.stop()
        abandonFocus()
    }

    private fun end() {
        main.removeCallbacks(timeout)
        phase = Phase.IDLE
        panel = null
    }

    private fun recorderListener(id: Int) = object : VoiceRecorder.Listener {
        override fun onChunk(samples: FloatArray, rms: Float) {
            main.post {
                if (id != session || phase != Phase.LISTENING) return@post
                if (!stillAllowed()) return@post abort()
                backend.feed(id, samples)
                val p = panel ?: return@post
                panel = p.copy(levels = p.levels.drop(1) + level(rms), seconds = recorder.seconds.toInt())
            }
        }

        override fun onStopped(reason: VoiceRecorder.StopReason) {
            main.post {
                if (id != session || phase != Phase.LISTENING) return@post
                when (reason) {
                    VoiceRecorder.StopReason.LIMIT -> finishRecording(context.getString(R.string.ime_voice_limit, PANEL_MAX_SECONDS))
                    VoiceRecorder.StopReason.ERROR -> finishRecording(s(R.string.ime_voice_interrupted))
                }
            }
        }
    }

    private val listener = object : VoiceBackend.Listener {
        override fun onReady(session: Int, loadMillis: Long) = onMain(session) {
            if (loadMillis > 0) Log.i(TAG, "model ready, load ${loadMillis}ms")
            panel = panel?.copy(loading = false)
        }

        override fun onPartial(session: Int, text: String, preview: String) = onMain(session) {
            panel = panel?.copy(text = text, preview = preview, loading = false)
        }

        override fun onFinal(session: Int, text: String, stats: VoiceStats) = onMain(session) {
            if (phase != Phase.RECOGNIZING || !stillAllowed()) return@onMain abort()
            val silenced = recorder.silenced
            end()
            Log.i(TAG, "voice done: $stats chars=${text.length}")
            when {
                text.isNotEmpty() -> {
                    onResult(text)
                    afterNote?.let { flash(it) }
                }
                silenced -> flash(s(R.string.ime_voice_silent), detail = s(R.string.ime_voice_silent_detail))
                else -> flash(s(R.string.ime_voice_unclear))
            }
        }

        override fun onError(session: Int, error: VoiceError) = onMain(session) {
            Log.w(TAG, "voice error $error")
            if (phase == Phase.LISTENING) stopRecording()
            end()
            when (error) {
                VoiceError.NO_MODEL -> flash(s(R.string.ime_voice_no_model), opensApp = true, detail = s(R.string.ime_voice_no_model_detail, appName()))
                VoiceError.MODEL_LOAD -> flash(s(R.string.ime_voice_model_failed), opensApp = true, detail = s(R.string.ime_voice_model_failed_detail, appName()))
                VoiceError.RECOGNIZE -> (backendInstance as? cn.enclavekb.enclave.aiapp.CloudVoiceBackend)?.failureText
                    ?.let { flash(s(R.string.ime_voice_cloud_failed), opensApp = true, detail = it) } ?: flash(s(R.string.ime_voice_unclear))
                VoiceError.SERVICE_DIED -> flash(s(R.string.ime_voice_service_died), detail = s(R.string.ime_voice_service_died_detail))
            }
        }
    }

    /** 引擎回调可能在别的线程；回到主线程，旧会话的回调丢掉。 */
    private fun onMain(id: Int, block: () -> Unit) {
        main.post { if (id == session && phase != Phase.IDLE) block() }
    }

    private fun inCall(): Boolean {
        val mode = audio?.mode ?: return false
        return mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION || mode == AudioManager.MODE_RINGTONE
    }

    /**
     * 录音期间独占音频焦点：别的 App 的声音暂停，来电时系统会把焦点收走，这里就停止录音、识别已说的部分。
     */
    private fun requestFocus(id: Int): Boolean {
        val am = audio ?: return true
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setOnAudioFocusChangeListener({ change ->
                if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                    if (session == id && phase == Phase.LISTENING) finishRecording(s(R.string.ime_voice_interrupted))
                }
            }, main)
            .build()
        val granted = am.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (granted) focusRequest = req
        // 拿不到焦点（比如正在通话）不录；其余情况照常录。
        return granted
    }

    private fun abandonFocus() {
        focusRequest?.let { audio?.abandonAudioFocusRequest(it) }
        focusRequest = null
    }

    /** 提示的字跟 App 的语言走（07-4 三语；输入法服务换了 getResources）。 */
    private fun s(id: Int, vararg args: Any): String = context.getString(id, *args)

    /** 「到 … App › 语音输入」里的 App 名：桌面上的名字，跟手机语言（iOS bug #36、#58；07-4 的 SystemAppName）。 */
    private fun appName(): String = appNameInSentence(systemAppName(context), context.resources.configuration.locales[0].language == "zh")

    private fun flash(text: String, opensApp: Boolean = false, detail: String? = null) {
        val n = VoiceNotice(text, opensApp, detail)
        onNotice?.let { return it(n) }
        notice = n
        hideNotice?.let(main::removeCallbacks)
        hideNotice = Runnable { notice = null }.also { main.postDelayed(it, if (opensApp) 5000 else 2500) }
    }

    companion object {
        private const val TAG = "EnclaveVoice"

        /** 识别引擎放在单独的 `:voice` 进程（07-7）。改成 false 就是 07-3 的同进程做法，量内存时对照用。 */
        const val USE_SEPARATE_PROCESS = true

        const val PANEL_MAX_SECONDS = VoicePanelState.MAX_SECONDS
        const val MIN_SECONDS = 0.3f

        /** 松手后最多等这么久；一般只剩最后一句，一两秒就出来。 */
        const val RECOGNIZE_TIMEOUT_MS = 30_000L

        /** RMS → 0..1：-55 dBFS 以下算 0，-10 dBFS 以上算 1。 */
        fun level(rms: Float): Float {
            if (rms <= 0f) return 0f
            val db = 20 * log10(rms)
            return ((db + 55f) / 45f).coerceIn(0f, 1f)
        }
    }
}
