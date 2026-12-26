package cn.enclavekb.enclave.voice

import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import java.io.File

/**
 * 本地识别：sherpa-onnx + SenseVoice small int8，完全离线，不联网、不用 Key。T130 起是备选（粤语、日语、韩语），默认是 [XAsrRecognizer]。
 * 构造时加载模型（几秒，几百 MB 内存），要在后台线程做；用完调 [release]。
 * 一个实例同一时间只识别一段，[recognize] 内部加锁。
 */
class SenseVoiceRecognizer(filesDir: File, numThreads: Int = defaultThreads()) : LocalRecognizer {
    private var recognizer: OfflineRecognizer?

    override val model get() = VoiceModel.SENSE_VOICE

    override val loadMillis: Long

    init {
        val t0 = System.nanoTime()
        val config = OfflineRecognizerConfig(
            modelConfig = OfflineModelConfig(
                senseVoice = OfflineSenseVoiceModelConfig(
                    model = VoiceModel.SENSE_VOICE.file(filesDir, "model.int8.onnx").path,
                    // 空 = 自动判断语种（中英日韩粤）；输入法以中文为主，P1 再看要不要固定 zh。
                    language = "",
                    // 逆文本正则化：「九点」→「9点」，并加标点。
                    useInverseTextNormalization = true,
                ),
                tokens = VoiceModel.SENSE_VOICE.file(filesDir, "tokens.txt").path,
                numThreads = numThreads,
                provider = "cpu",
            ),
        )
        recognizer = OfflineRecognizer(assetManager = null, config = config)
        loadMillis = (System.nanoTime() - t0) / 1_000_000
    }

    override val isReady: Boolean get() = recognizer != null

    @Synchronized
    override fun recognize(samples: FloatArray, sampleRate: Int): String {
        val r = checkNotNull(recognizer) { "已释放" }
        // 没说话（静音或很小的底噪）直接返回空：SenseVoice 对纯静音会编出字来（模拟器上全零录音出过「그。」）。
        // P0 先用音量门限挡一下，P1 换 Silero VAD 切掉首尾静音。
        if (samples.isEmpty() || rms(samples) < SILENCE_RMS) return ""
        val stream = r.createStream()
        try {
            stream.acceptWaveform(samples, sampleRate)
            r.decode(stream)
            return r.getResult(stream).text.trim()
        } finally {
            stream.release()
        }
    }

    @Synchronized
    override fun release() {
        recognizer?.release()
        recognizer = null
    }

    companion object {
        /** 约 -54 dBFS。正常说话的 RMS 在 0.02–0.2，压低到十分之一音量的录音也在门限以上（有测试）。 */
        const val SILENCE_RMS = 0.002f

        fun rms(samples: FloatArray): Float {
            var sum = 0.0
            for (x in samples) sum += x * x
            return kotlin.math.sqrt(sum / samples.size).toFloat()
        }

        /** 大核一般 2–4 个；超过 4 个线程 SenseVoice 不再明显变快，还更费电。 */
        fun defaultThreads(): Int = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
    }
}
