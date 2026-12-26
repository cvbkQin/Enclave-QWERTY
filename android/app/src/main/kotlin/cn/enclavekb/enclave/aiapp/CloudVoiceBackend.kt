package cn.enclavekb.enclave.aiapp

import android.util.Log
import cn.enclavekb.enclave.ai.CloudAsr
import cn.enclavekb.enclave.ai.CloudAsrError
import cn.enclavekb.enclave.ai.CloudVoiceConfig
import cn.enclavekb.enclave.ai.LLMFailure
import cn.enclavekb.enclave.ai.RealtimeAsr
import cn.enclavekb.enclave.voice.VoiceBackend
import cn.enclavekb.enclave.voice.VoiceError
import cn.enclavekb.enclave.voice.VoiceStats
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 云端语音（07-8）：用用户自己的 Key，录音发到用户选的服务商（百炼整段、百炼实时，或用户自己填的地址；不列海外服务商），飞地不经手。
 * 和本地引擎一样实现 [VoiceBackend]，[cn.enclavekb.enclave.ime.VoiceInput] 照常录音、出面板。
 * 实时识别边说边回调 onPartial；整段识别松手后一次发出去。出错时 [failureText] 说清是哪一类错。
 */
class CloudVoiceBackend(val config: CloudVoiceConfig, val apiKey: String) : VoiceBackend {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var session = 0
    private var listener: VoiceBackend.Listener? = null
    private var realtime: RealtimeAsr? = null
    private val buffer = ArrayList<FloatArray>()
    private var job: Job? = null
    private var startedAt = 0L
    private var firstText = 0L

    /** 最近一次出错的说明（给键盘上的提示用），没出错是 null。 */
    var failureText: String? = null
        private set

    override fun preload() {}

    override fun start(session: Int, listener: VoiceBackend.Listener) {
        cancel(this.session)
        this.session = session
        this.listener = listener
        failureText = null
        buffer.clear()
        startedAt = System.currentTimeMillis()
        firstText = 0
        if (config.provider.streaming) {
            realtime = RealtimeAsr(config, apiKey, onText = { text, preview ->
                if (session != this@CloudVoiceBackend.session) return@RealtimeAsr
                if (firstText == 0L) firstText = System.currentTimeMillis() - startedAt
                listener.onPartial(session, text, preview)
            }).also { it.start() }
        }
        listener.onReady(session, 0)
    }

    override fun feed(session: Int, samples: FloatArray) {
        if (session != this.session) return
        val rt = realtime
        if (rt != null) rt.feed(samples) else buffer.add(samples)
    }

    override fun finish(session: Int) {
        if (session != this.session) return
        val l = listener ?: return
        val rt = realtime
        val samples = if (rt == null) concat(buffer) else FloatArray(0)
        buffer.clear()
        val finishAt = System.currentTimeMillis()
        job = scope.launch {
            try {
                val text = rt?.finish() ?: CloudAsr.transcribe(config, apiKey, samples, SAMPLE_RATE)
                val now = System.currentTimeMillis()
                if (session != this@CloudVoiceBackend.session) return@launch
                l.onFinal(session, text.trim(), VoiceStats(0, if (firstText > 0) firstText else now - startedAt, now - finishAt, 1, -1, -1))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "cloud voice failed: ${e.javaClass.simpleName}")
                if (session != this@CloudVoiceBackend.session) return@launch
                failureText = describe(e)
                if (session == this@CloudVoiceBackend.session) l.onError(session, VoiceError.RECOGNIZE)
            } finally {
                if (session == this@CloudVoiceBackend.session && realtime === rt) realtime = null
            }
        }
    }

    override fun cancel(session: Int) {
        if (session != this.session) return
        this.session = -1
        listener = null
        job?.cancel()
        job = null
        realtime?.cancel()
        realtime = null
        buffer.clear()
    }

    override fun trim() {}

    override fun close() {
        cancel(session)
        listener = null
        scope.cancel()
    }

    private fun describe(e: Exception): String {
        val provider = config.provider.title
        val failure = (e as? CloudAsrError)?.failure ?: LLMFailure.of(e)
        return "${failure.title(provider)}：${failure.note(provider)}"
    }

    companion object {
        private const val TAG = "EnclaveVoice"
        const val SAMPLE_RATE = 16_000

        fun concat(parts: List<FloatArray>): FloatArray {
            val out = FloatArray(parts.sumOf { it.size })
            var i = 0
            for (p in parts) {
                p.copyInto(out, i)
                i += p.size
            }
            return out
        }
    }
}
