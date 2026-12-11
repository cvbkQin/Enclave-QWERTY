package cn.enclavekb.enclave.voice

import android.content.res.AssetManager
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig

/**
 * 说话检测（VAD）：把连续的录音切成一句一句的语音段，句子之间的静音丢掉。
 * 抽成接口是为了 [VoiceSessionCore] 能在 JVM 上用假的实现测试。
 */
interface SpeechDetector {
    /** 一个语音段：start 是它在本次录音里的起点（第几个样本，从 [reset] 起算）。 */
    class Segment(val start: Long, val samples: FloatArray)

    /** 喂一段 16 kHz 录音，长短不限。 */
    fun accept(samples: FloatArray)

    /** 录音结束：把还没说完的那段也当成一句切出来。 */
    fun flush()

    /** 取出下一个切好的语音段；没有就返回 null。 */
    fun poll(): Segment?

    /** 现在是不是正在说话（一句还没说完）。 */
    fun isSpeech(): Boolean

    /** 新的一次录音前清空状态。 */
    fun reset()

    fun release()
}

/**
 * Silero VAD（MIT，模型 silero_vad.onnx 约 630 KB，打进 APK 的 assets），通过 sherpa-onnx 的 [Vad] 调用。
 * 参数：
 * - 停顿 0.5 秒算一句结束：正常说话句中的换气一般短于这个，句子之间的停顿长于这个；
 * - 一句最长 15 秒，再长就强制切开（SenseVoice 一次识别 30 秒以内效果最好，切短一点边说边出字更快）；
 * - 短于 0.25 秒的不算说话（咳嗽、碰到手机）。
 */
class SileroVadDetector(assets: AssetManager) : SpeechDetector {
    private val vad = Vad(
        assetManager = assets,
        config = VadModelConfig(
            sileroVadModelConfig = SileroVadModelConfig(
                model = ASSET,
                threshold = 0.5f,
                minSilenceDuration = 0.5f,
                minSpeechDuration = 0.25f,
                windowSize = 512,
                maxSpeechDuration = 15f,
            ),
            sampleRate = VoiceRecorder.SAMPLE_RATE,
            numThreads = 1,
            provider = "cpu",
        ),
    )

    override fun accept(samples: FloatArray) = vad.acceptWaveform(samples)
    override fun flush() = vad.flush()
    override fun poll(): SpeechDetector.Segment? {
        if (vad.empty()) return null
        val front = vad.front()
        vad.pop()
        return SpeechDetector.Segment(front.start, front.samples)
    }
    override fun isSpeech(): Boolean = vad.isSpeechDetected()
    override fun reset() = vad.reset()
    override fun release() = vad.release()

    companion object {
        const val ASSET = "silero_vad.onnx"
    }
}
