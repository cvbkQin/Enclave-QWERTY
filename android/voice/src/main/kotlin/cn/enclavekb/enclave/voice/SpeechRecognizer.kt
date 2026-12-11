package cn.enclavekb.enclave.voice

/**
 * 语音识别接口。本地识别（sherpa-onnx + SenseVoice，07-3）和用户自己配 Key 的云端识别（P3）都实现它。
 * 我们不提供任何后台服务：本地识别不联网，云端识别由手机直接连用户自己配的服务商。
 */
interface SpeechRecognizer {
    /** 模型或配置是否就绪（本地模型已下载或导入、云端已配 Key）。 */
    val isReady: Boolean

    /**
     * 识别一段录音。samples 是单声道 PCM，取值 -1..1；sampleRate 一般是 16000。
     * 在后台线程调用，会阻塞到出结果。
     */
    fun recognize(samples: FloatArray, sampleRate: Int): String
}
