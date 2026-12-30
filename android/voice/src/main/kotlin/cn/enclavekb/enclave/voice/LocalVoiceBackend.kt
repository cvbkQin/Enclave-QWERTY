package cn.enclavekb.enclave.voice

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log

/**
 * 在本进程里跑识别（07-7）：模型按需加载（按下麦克风键时，和录音同时进行），
 * 最后一次用完 [idleReleaseMillis] 后释放，系统内存紧张时（[trim]）马上释放。
 * 所有引擎操作都在一个后台线程上排队执行。[VoiceService] 在 `:voice` 进程里用的也是它。
 */
class LocalVoiceBackend(
    context: Context,
    private val idleReleaseMillis: Long = IDLE_RELEASE_MS,
    private val useVad: Boolean = true,
) : VoiceBackend {
    private val appContext = context.applicationContext
    private val thread = HandlerThread("voice-engine").apply { start() }
    private val handler = Handler(thread.looper)

    // 以下只在引擎线程上读写。
    private var recognizer: LocalRecognizer? = null
    private var lexicon: VoiceLexicon? = null
    private var detector: SpeechDetector? = null
    private var core: VoiceSessionCore? = null
    private var session = 0
    private var listener: VoiceBackend.Listener? = null
    private var sessionLoadMs = 0L
    private var startedAt = 0L
    private var firstTextAt = 0L
    private val releaseTask = Runnable { releaseModel("idle") }

    /** 模型现在在不在内存里（测试用）。 */
    @Volatile var isLoaded = false
        private set

    /** 内存里是哪个模型（测试用，T130）。 */
    @Volatile var loadedModel: VoiceModel? = null
        private set

    override fun preload() = post {
        if (VoiceModel.anyInstalled(appContext.filesDir)) ensureLoaded()
        scheduleRelease()
    }

    override fun start(session: Int, listener: VoiceBackend.Listener) = post {
        handler.removeCallbacks(releaseTask)
        this.session = session
        this.listener = listener
        core = null
        startedAt = SystemClock.elapsedRealtime()
        firstTextAt = 0
        if (!VoiceModel.anyInstalled(appContext.filesDir)) {
            listener.onError(session, VoiceError.NO_MODEL)
            return@post
        }
        val wasLoaded = recognizer?.model == VoiceModel.active(appContext.filesDir)
        val t0 = SystemClock.elapsedRealtime()
        val r = ensureLoaded()
        if (r == null) {
            listener.onError(session, VoiceError.MODEL_LOAD)
            return@post
        }
        sessionLoadMs = if (wasLoaded) 0 else SystemClock.elapsedRealtime() - t0
        detector?.reset()
        core = VoiceSessionCore({ r.recognize(it, VoiceRecorder.SAMPLE_RATE) }, detector)
        listener.onReady(session, sessionLoadMs)
    }

    override fun feed(session: Int, samples: FloatArray) = post {
        val c = core?.takeIf { session == this.session } ?: return@post
        val changed = try {
            c.feed(samples)
        } catch (e: Exception) {
            fail(session, e)
            return@post
        }
        if (changed) {
            if (firstTextAt == 0L) firstTextAt = SystemClock.elapsedRealtime()
            listener?.onPartial(session, c.text, c.preview)
        }
    }

    override fun finish(session: Int) = post {
        if (session != this.session) return@post
        val c = core ?: return@post // 开始时已经报过错
        core = null
        val t0 = SystemClock.elapsedRealtime()
        val text = try {
            // 只整理 X-ASR 定稿，预览、SenseVoice 及云端均保持原行为。
            val original = c.finish()
            lexicon?.correct(original) ?: original
        } catch (e: Exception) {
            fail(session, e)
            return@post
        }
        val now = SystemClock.elapsedRealtime()
        if (firstTextAt == 0L) firstTextAt = now
        val stats = VoiceStats(
            loadMillis = sessionLoadMs,
            firstTextMillis = firstTextAt - startedAt,
            finishMillis = now - t0,
            segments = c.segments,
            engineRssKb = VoiceStats.procStatusKb("VmRSS"),
            engineHwmKb = VoiceStats.procStatusKb("VmHWM"),
        )
        Log.i(TAG, "final audio=%.1fs %s chars=%d".format(c.seconds, stats, text.length))
        listener?.onFinal(session, text, stats)
        scheduleRelease()
    }

    override fun cancel(session: Int) = post {
        if (session != this.session) return@post
        core = null
        this.session = 0
        scheduleRelease()
    }

    override fun trim() = post {
        if (core == null) releaseModel("trim")
    }

    override fun close() {
        post { releaseModel("close") }
        thread.quitSafely()
    }

    private fun fail(session: Int, e: Exception) {
        Log.e(TAG, "识别失败", e)
        core = null
        listener?.onError(session, VoiceError.RECOGNIZE)
        scheduleRelease()
    }

    /**
     * 加载现在该用的模型（[VoiceModel.active]）。主 App 里换了模型（T130），下次开始说话时换掉内存里的旧模型。
     */
    private fun ensureLoaded(): LocalRecognizer? {
        val want = VoiceModel.active(appContext.filesDir) ?: return null
        recognizer?.let {
            if (it.model == want) return it
            releaseModel("switch to ${want.id}")
        }
        val r = try {
            want.load(appContext.filesDir)
        } catch (e: Throwable) {
            // 模型文件坏了会抛异常；内存不够可能是 OutOfMemoryError。
            Log.e(TAG, "模型加载失败", e)
            return null
        }
        Log.i(TAG, "model ${want.id} loaded in ${r.loadMillis}ms, rss=${VoiceStats.procStatusKb("VmRSS")}KB")
        recognizer = r
        if (want == VoiceModel.XASR) {
            lexicon = VoiceLexicon.load { appContext.assets.open(VoiceLexicon.ASSET) }
        }
        isLoaded = true
        loadedModel = want
        if (useVad && detector == null) {
            detector = try {
                SileroVadDetector(appContext.assets)
            } catch (e: Throwable) {
                // VAD 加载不了就整段识别（07-3 的做法），不影响使用。
                Log.w(TAG, "VAD 加载失败，改成整段识别", e)
                null
            }
        }
        return r
    }

    private fun scheduleRelease() {
        handler.removeCallbacks(releaseTask)
        handler.postDelayed(releaseTask, idleReleaseMillis)
    }

    private fun releaseModel(why: String) {
        handler.removeCallbacks(releaseTask)
        if (recognizer == null) return
        core = null
        recognizer?.release()
        recognizer = null
        lexicon = null
        detector?.release()
        detector = null
        isLoaded = false
        loadedModel = null
        Log.i(TAG, "model released ($why), rss=${VoiceStats.procStatusKb("VmRSS")}KB")
    }

    private inline fun post(crossinline block: () -> Unit) {
        handler.post { block() }
    }

    companion object {
        private const val TAG = "EnclaveVoice"

        /**
         * 最后一次用完一分钟后释放模型。连着发几条语音时不用反复加载（加载要 1–3 秒）；
         * 不用的时候不长期占着几百 MB。
         */
        const val IDLE_RELEASE_MS = 60_000L
    }
}
