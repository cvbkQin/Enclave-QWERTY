package cn.enclavekb.enclave.voice

/**
 * 一次按住说话的识别过程（07-7），纯逻辑，JVM 上有单元测试。
 *
 * 边录边喂（[feed]）：VAD 每切出一句就马上识别，结果拼进 [text]，键盘上边说边出字；
 * 松手（[finish]）时把最后半句也识别掉，返回整段文字。说一分钟也是一句句识别，不会松手后等很久。
 *
 * 兜底：没有 VAD（加载失败），或者 VAD 一句也没切出来（比如说得太小声）但整段录音不是静音，
 * 就把整段录音识别一次，和 07-3 的做法一样。
 *
 * 不是线程安全的，只在一个线程上用（[LocalVoiceBackend] 的引擎线程）。
 */
class VoiceSessionCore(
    private val recognize: (FloatArray) -> String,
    private val detector: SpeechDetector?,
    private val sampleRate: Int = VoiceRecorder.SAMPLE_RATE,
    /** 总长不超过这么多秒时，松手后整段再识别一次作为最终结果（见 [finish]）。 */
    private val wholeMaxSeconds: Float = WHOLE_MAX_S,
    /** 说话中途多久预览一次（秒，按录音时长算）；0 表示不预览。 */
    private val previewEverySeconds: Float = PREVIEW_EVERY_S,
    /** 量时间用，JVM 测试里换成假的。 */
    private val clock: () -> Long = System::nanoTime,
) {
    private var audio = FloatArray(sampleRate * 10)
    private var length = 0
    private val transcript = VoiceTranscript()

    /** VAD 切出了几句。 */
    var segments = 0
        private set

    /** 已经说完、定稿的句子。 */
    val text: String get() = transcript.text

    /**
     * 正在说的这句的预览（12-07 用户要「边说边出字，说完再校对」）：说话中每隔一会儿把这句已说的部分
     * 用同一个 SenseVoice 快速识别一遍，字跟着往外长；这句说完（VAD 切出来）再整句识别定稿，预览清空。
     */
    var preview: String = ""
        private set

    /** 上一句结束的位置（样本），预览从这里往后取。 */
    private var committedEnd = 0
    /** 上次预览时录到了哪里（样本）。 */
    private var lastPreviewAt = 0
    /** 下次预览至少隔多少样本：预览本身慢时自动拉长，免得识别排队、定稿变慢。 */
    private var previewInterval = (previewEverySeconds * sampleRate).toInt()

    /** 录到的秒数。 */
    val seconds: Float get() = length.toFloat() / sampleRate

    /** 喂一段录音。返回 true 表示切出了新的一句并识别出了字，[text] 变了。 */
    fun feed(samples: FloatArray): Boolean {
        append(samples)
        val d = detector ?: return false
        d.accept(samples)
        var changed = drain(d)
        if (previewEverySeconds > 0f && d.isSpeech() && length - lastPreviewAt >= previewInterval) {
            if (updatePreview()) changed = true
        }
        return changed
    }

    private fun updatePreview(): Boolean {
        lastPreviewAt = length
        val maxWindow = (PREVIEW_MAX_S * sampleRate).toInt()
        val from = maxOf(committedEnd - (PAD_BEFORE_S * sampleRate).toInt(), length - maxWindow, 0)
        if (length - from < (PREVIEW_MIN_S * sampleRate).toInt()) return false
        val t0 = clock()
        val raw = recognize(audio.copyOfRange(from, length))
        val costSamples = ((clock() - t0) / 1_000_000_000.0 * sampleRate).toInt()
        // 预览花的时间超过间隔的一半，就把间隔拉到它的两倍，留一半时间给录音和定稿。
        previewInterval = maxOf((previewEverySeconds * sampleRate).toInt(), costSamples * 2)
        val next = if (VoiceTranscript.hasContent(raw)) raw.trim() else ""
        if (next == preview) return false
        preview = next
        return true
    }

    /** 录音结束，返回整段文字（可能是空的：没听清）。 */
    fun finish(): String {
        preview = ""
        // 短的一段话（大多数情况）整段识别一次：上下文完整，比按 VAD 段识别准
        // （12-07 模拟器上 zh.wav 整段是「开饭时间」，切段后是「开放时间」）。5 秒的话松手后多等约 0.5 秒。
        // 说得长时整段识别反而会漏字串字（20 秒带停顿的录音实测），只用分段结果，松手只等最后一句。
        if (length > 0 && length <= wholeMaxSeconds * sampleRate) {
            val whole = VoiceTranscript()
            whole.add(recognize(audio.copyOf(length)))
            if (whole.text.isNotEmpty()) return whole.text
            // 整段没识别出东西（不该发生）：退回分段的结果。
        }
        detector?.let {
            it.flush()
            drain(it)
        }
        if (segments == 0 && length > 0) {
            transcript.add(recognize(audio.copyOf(length)))
        }
        return transcript.text
    }

    private fun drain(d: SpeechDetector): Boolean {
        var changed = false
        while (true) {
            val segment = d.poll() ?: break
            segments++
            committedEnd = minOf(length.toLong(), segment.start + segment.samples.size).toInt()
            lastPreviewAt = length
            if (preview.isNotEmpty()) {
                preview = ""
                changed = true
            }
            if (transcript.add(recognize(padded(segment)))) changed = true
        }
        return changed
    }

    /**
     * VAD 切出的段落开头会吃掉第一个字的起音（模拟器上「开饭」被识别成「派放」），
     * 所以从自己存的整段录音里按段落位置多取前 [PAD_BEFORE_S] 秒、后 [PAD_AFTER_S] 秒。
     * 位置对不上（不该发生）就用 VAD 给的原样。
     */
    private fun padded(segment: SpeechDetector.Segment): FloatArray {
        val start = segment.start
        val end = start + segment.samples.size
        if (start < 0 || end > length) return segment.samples
        val from = maxOf(0L, start - (PAD_BEFORE_S * sampleRate).toLong()).toInt()
        val to = minOf(length.toLong(), end + (PAD_AFTER_S * sampleRate).toLong()).toInt()
        return audio.copyOfRange(from, to)
    }

    private fun append(samples: FloatArray) {
        if (length + samples.size > audio.size) audio = audio.copyOf(maxOf(audio.size * 2, length + samples.size))
        System.arraycopy(samples, 0, audio, length, samples.size)
        length += samples.size
    }

    companion object {
        const val PAD_BEFORE_S = 0.3f
        const val PAD_AFTER_S = 0.15f

        /** SenseVoice 一次识别 30 秒以内都行；超过 12 秒的多半中间有停顿，分段更稳。 */
        const val WHOLE_MAX_S = 12f

        /** 说话时每 0.8 秒预览一次；这句已说的部分不到 0.5 秒不预览；最多取最近 15 秒。 */
        const val PREVIEW_EVERY_S = 0.8f
        const val PREVIEW_MIN_S = 0.5f
        const val PREVIEW_MAX_S = 15f
    }
}
