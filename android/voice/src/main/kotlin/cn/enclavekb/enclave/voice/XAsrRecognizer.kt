package cn.enclavekb.enclave.voice

import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import java.io.File

/**
 * 本地识别（T130 起默认）：sherpa-onnx + X-ASR zh-en int8（Zipformer transducer），完全离线，不联网、不用 Key。
 * 用法和 [SenseVoiceRecognizer] 一样：构造时加载模型（1–2 秒，约 250 MB 内存），要在后台线程做；用完调 [release]。
 * 识别结果过一遍 [XAsrText.normalize]（标点后的空格、半角标点、带单位的数字）。
 */
class XAsrRecognizer(filesDir: File, numThreads: Int = SenseVoiceRecognizer.defaultThreads()) : LocalRecognizer {
    private var recognizer: OfflineRecognizer?

    override val model get() = VoiceModel.XASR

    override val loadMillis: Long

    init {
        val t0 = System.nanoTime()
        val m = VoiceModel.XASR
        val config = OfflineRecognizerConfig(
            modelConfig = OfflineModelConfig(
                transducer = OfflineTransducerModelConfig(
                    encoder = m.file(filesDir, "encoder-epoch-99-avg-1.int8.onnx").path,
                    decoder = m.file(filesDir, "decoder-epoch-99-avg-1.onnx").path,
                    joiner = m.file(filesDir, "joiner-epoch-99-avg-1.int8.onnx").path,
                ),
                tokens = m.file(filesDir, "tokens.txt").path,
                numThreads = numThreads,
                provider = "cpu",
            ),
            // 热词（用户词库喂进去）要 modified_beam_search + bpe.model，以后单独做；现在贪心解码，和 sherpa-onnx 的示例一样。
            decodingMethod = "greedy_search",
        )
        recognizer = OfflineRecognizer(assetManager = null, config = config)
        loadMillis = (System.nanoTime() - t0) / 1_000_000
    }

    override val isReady: Boolean get() = recognizer != null

    @Synchronized
    override fun recognize(samples: FloatArray, sampleRate: Int): String {
        val r = checkNotNull(recognizer) { "已释放" }
        // 和 SenseVoice 一样先挡掉纯静音，免得模型对底噪编字。
        if (samples.isEmpty() || SenseVoiceRecognizer.rms(samples) < SenseVoiceRecognizer.SILENCE_RMS) return ""
        val stream = r.createStream()
        try {
            stream.acceptWaveform(samples, sampleRate)
            r.decode(stream)
            return XAsrText.normalize(r.getResult(stream).text)
        } finally {
            stream.release()
        }
    }

    @Synchronized
    override fun release() {
        recognizer?.release()
        recognizer = null
    }
}
