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
) {
    private var audio = FloatArray(sampleRate * 10)
    private var length = 0
    private val transcript = VoiceTranscript()

    /** VAD 切出了几句。 */
    var segments = 0
        private set

    val text: String get() = transcript.text

    /** 录到的秒数。 */
    val seconds: Float get() = length.toFloat() / sampleRate

    /** 喂一段录音。返回 true 表示切出了新的一句并识别出了字，[text] 变了。 */
    fun feed(samples: FloatArray): Boolean {
        append(samples)
        val d = detector ?: return false
        d.accept(samples)
        return drain(d)
    }

    /** 录音结束，返回整段文字（可能是空的：没听清）。 */
    fun finish(): String {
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
    }
}
