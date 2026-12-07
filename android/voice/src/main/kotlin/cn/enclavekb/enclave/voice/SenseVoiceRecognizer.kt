package cn.enclavekb.enclave.voice

import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import java.io.File

/**
 * 本地识别：sherpa-onnx + SenseVoice small int8，完全离线，不联网、不用 Key。
 * 构造时加载模型（几秒，几百 MB 内存），要在后台线程做；用完调 [release]。
 * 一个实例同一时间只识别一段，[recognize] 内部加锁。
 */
class SenseVoiceRecognizer(filesDir: File, numThreads: Int = defaultThreads()) : SpeechRecognizer, AutoCloseable {
    private var recognizer: OfflineRecognizer?

    /** 加载模型用了多少毫秒。 */
    val loadMillis: Long

    init {
        val t0 = System.nanoTime()
        val config = OfflineRecognizerConfig(
            modelConfig = OfflineModelConfig(
                senseVoice = OfflineSenseVoiceModelConfig(
                    model = SenseVoiceModel.modelFile(filesDir).path,
                    // 空 = 自动判断语种（中英日韩粤）；输入法以中文为主，P1 再看要不要固定 zh。
                    language = "",
                    // 逆文本正则化：「九点」→「9点」，并加标点。
                    useInverseTextNormalization = true,
                ),
                tokens = SenseVoiceModel.tokensFile(filesDir).path,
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
        if (samples.isEmpty()) return ""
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
    fun release() {
        recognizer?.release()
        recognizer = null
    }

    override fun close() = release()

    companion object {
        /** 大核一般 2–4 个；超过 4 个线程 SenseVoice 不再明显变快，还更费电。 */
        fun defaultThreads(): Int = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
    }
}
