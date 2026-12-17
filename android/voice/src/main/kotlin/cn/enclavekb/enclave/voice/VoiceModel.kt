package cn.enclavekb.enclave.voice

import java.io.File

/**
 * 本地识别用的模型（T130，12-13 用户定：默认换成 X-ASR，SenseVoice 留作备选）。
 * 模型不打进 APK：主 App 从公开地址下载或从手机文件导入，校验 sha256 后放在私有目录 [dir]。
 * 两个模型可以都装着；用哪个看主 App 里选的（[chosen]），选的没装、另一个装了就先用装了的（[active]）。
 * 模型许可见 android/voice/README.md。
 */
enum class VoiceModel(
    /** 存到选择文件里的名字。 */
    val id: String,
    /** 界面上的名字（语音页、署名都这么叫，不翻译）。 */
    val title: String,
    /** Hugging Face 上的仓库（账号/模型包名）：sherpa-onnx 作者放的转换版。 */
    val repo: String,
    val files: List<ModelFile>,
) {
    /** X-ASR zh-en（Gilgamesh-J，Apache-2.0），sherpa-onnx 导出的 int8 离线版：中英混说、远场更准，不认粤语和方言。 */
    XASR(
        id = "xasr",
        title = "X-ASR",
        // sherpa-onnx 作者（Fangjun Kuang）的 csukuangfj2 账号。GitHub Release 上只有整包 tar.bz2（手机上不解压，不用它），
        // 而且和这里的 encoder、decoder 不是同一次导出（大小、sha256 不同）：下面的 sha256 是 Hugging Face 上这份的 LFS 校验值。
        repo = "csukuangfj2/sherpa-onnx-x-asr-zipformer-transducer-zh-en-punct-int8-2026-06-03",
        files = listOf(
            ModelFile("encoder-epoch-99-avg-1.int8.onnx", "fe0198b52626f2a1012ebb6d6a7259c5137c4c964f3a524135e353f4687b5d14", 161_744_450L),
            // 解码器 sherpa-onnx 特意用的 fp32（int8 掉精度）。
            ModelFile("decoder-epoch-99-avg-1.onnx", "a9fe7c320337e6f510809c028a8accf074d45f42aab852e2d29830babc41a3f9", 11_309_084L),
            ModelFile("joiner-epoch-99-avg-1.int8.onnx", "aedb7fa697b2ab43f20499826fff7c997eea7d67db77be97769aeeeb726e63b3", 2_581_422L),
            ModelFile("tokens.txt", "b818a60878b9aae978cbb8ad594acbd403d76d1af2e31ef4197c84e2dbdba27c", 58_806L),
        ),
    ),

    /** SenseVoice Small int8（FunAudioLLM，FunASR 模型协议 1.1）：中英日韩粤，用户要粤语、日语、韩语时选。 */
    SENSE_VOICE(
        id = "sensevoice",
        title = "SenseVoice",
        repo = "csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17",
        files = listOf(
            ModelFile("model.int8.onnx", "c71f0ce00bec95b07744e116345e33d8cbbe08cef896382cf907bf4b51a2cd51", 239_233_841L),
            ModelFile("tokens.txt", "f449eb28dc567533d7fa59be34e2abca8784f771850c78a47fb731a31429a1dc", 315_894L),
        ),
    );

    data class ModelFile(val name: String, val sha256: String, val size: Long)

    /** sherpa-onnx 模型包的名字，也是私有目录下的文件夹名。 */
    val packageName: String get() = repo.substringAfter('/')

    /**
     * 下载地址前缀，按顺序试，前一个连不上换下一个：Hugging Face 的国内镜像 hf-mirror.com，再是 Hugging Face 本身。
     * 不经过我们的服务器。
     */
    val baseUrls: List<String> get() = listOf("https://hf-mirror.com/$repo/resolve/main/", "https://huggingface.co/$repo/resolve/main/")

    val totalSize: Long get() = files.sumOf { it.size }

    /** 模型放在 App 私有目录下（输入法服务、`:voice` 进程和主 App 是同一个进程用户，都能读）。 */
    fun dir(filesDir: File) = File(filesDir, "voice/$packageName")

    fun file(filesDir: File, name: String) = File(dir(filesDir), name)

    /** 文件都在、大小对。sha256 在下载和导入时校验过，这里只看大小，免得每次打开键盘都算一遍哈希。 */
    fun isInstalled(filesDir: File): Boolean = files.all {
        val f = file(filesDir, it.name)
        f.isFile && f.length() == it.size
    }

    /** 加载识别器（几秒、几百 MB 内存），要在后台线程调用。 */
    fun load(filesDir: File): LocalRecognizer = when (this) {
        XASR -> XAsrRecognizer(filesDir)
        SENSE_VOICE -> SenseVoiceRecognizer(filesDir)
    }

    companion object {
        val DEFAULT = XASR

        fun of(id: String?): VoiceModel? = entries.firstOrNull { it.id == id }

        /**
         * 主 App 里选的模型。存在一个小文件里，不放 DataStore：`:voice` 进程每次开始说话都要读，跨进程读文件最简单。
         * 没选过是 [DEFAULT]。
         */
        fun chosen(filesDir: File): VoiceModel = runCatching { of(choiceFile(filesDir).readText().trim()) }.getOrNull() ?: DEFAULT

        fun choose(filesDir: File, model: VoiceModel) {
            val f = choiceFile(filesDir)
            f.parentFile?.mkdirs()
            val tmp = File(f.path + ".tmp")
            tmp.writeText(model.id)
            if (!tmp.renameTo(f)) {
                f.delete()
                tmp.renameTo(f)
            }
        }

        /** 键盘实际用哪个：选的装好了用它；没装好、另一个装好了用另一个（以前只下过 SenseVoice 的不用重下）；都没装是 null。 */
        fun active(filesDir: File): VoiceModel? {
            val chosen = chosen(filesDir)
            if (chosen.isInstalled(filesDir)) return chosen
            return entries.firstOrNull { it != chosen && it.isInstalled(filesDir) }
        }

        fun anyInstalled(filesDir: File): Boolean = active(filesDir) != null

        private fun choiceFile(filesDir: File) = File(filesDir, "voice/model-choice.txt")
    }
}

/** 本地识别器：[VoiceModel.load] 出来的，用完调 [release]。 */
interface LocalRecognizer : SpeechRecognizer, AutoCloseable {
    val model: VoiceModel

    /** 加载模型用了多少毫秒。 */
    val loadMillis: Long

    fun release()

    override fun close() = release()
}
