package cn.enclavekb.enclave.voice

import java.io.File

/**
 * 本地识别用的 SenseVoice small int8 模型（sherpa-onnx 导出版，sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17）。
 * 模型不打进 APK：主 App 从公开地址下载或从手机文件导入，校验 sha256 后放在私有目录 [dir]。
 * 模型许可见 android/voice/README.md。
 */
object SenseVoiceModel {
    const val NAME = "sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17"

    data class ModelFile(val name: String, val sha256: String, val size: Long)

    val files = listOf(
        ModelFile("model.int8.onnx", "PIN_MODEL_SHA256", 0L),
        ModelFile("tokens.txt", "PIN_TOKENS_SHA256", 0L),
    )

    /**
     * 下载地址，按顺序试，前一个连不上换下一个。都是模型作者在 Hugging Face 上的原仓库或它的镜像，
     * 不经过我们的服务器。hf-mirror.com 在国内能直接连。
     */
    val baseUrls = listOf(
        "https://hf-mirror.com/csukuangfj/$NAME/resolve/main/",
        "https://huggingface.co/csukuangfj/$NAME/resolve/main/",
    )

    val totalSize: Long get() = files.sumOf { it.size }

    /** 模型放在 App 私有目录下（输入法服务和主 App 是同一个进程用户，都能读）。 */
    fun dir(filesDir: File) = File(filesDir, "voice/$NAME")

    fun modelFile(filesDir: File) = File(dir(filesDir), "model.int8.onnx")
    fun tokensFile(filesDir: File) = File(dir(filesDir), "tokens.txt")

    /** 两个文件都在、大小对。sha256 在下载和导入时校验过，这里只看大小，免得每次打开键盘都算一遍哈希。 */
    fun isInstalled(filesDir: File): Boolean = files.all {
        val f = File(dir(filesDir), it.name)
        f.isFile && (it.size == 0L || f.length() == it.size)
    }
}
