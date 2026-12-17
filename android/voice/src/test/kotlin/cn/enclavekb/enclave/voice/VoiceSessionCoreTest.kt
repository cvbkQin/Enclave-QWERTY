package cn.enclavekb.enclave.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 07-7：长句分段识别和拼接的纯逻辑。真模型的测试在 androidTest（模拟器）里。 */
class VoiceSessionCoreTest {
    /** 假 VAD：样本值 > 0 算说话，连续 [gap] 个 0 算一句结束。 */
    private class FakeDetector(private val gap: Int = 3) : SpeechDetector {
        private val ready = ArrayDeque<SpeechDetector.Segment>()
        private var pos = 0L
        private var currentStart = 0L
        private val current = ArrayList<Float>()
        private var silence = 0
        var resets = 0

        override fun accept(samples: FloatArray) {
            for (x in samples) {
                pos++
                if (x > 0f) {
                    if (current.isEmpty()) currentStart = pos - 1
                    current.add(x)
                    silence = 0
                } else if (current.isNotEmpty() && ++silence >= gap) {
                    cut()
                }
            }
        }

        override fun flush() { if (current.isNotEmpty()) cut() }
        override fun poll(): SpeechDetector.Segment? = ready.removeFirstOrNull()
        override fun isSpeech(): Boolean = current.isNotEmpty()
        override fun reset() { resets++; ready.clear(); current.clear(); pos = 0 }
        override fun release() {}

        private fun cut() {
            ready.addLast(SpeechDetector.Segment(currentStart, current.toFloatArray()))
            current.clear()
            silence = 0
        }
    }

    /** 假识别：每个样本值对应一个字，1 → 一、2 → 二…，全是 9 就当噪音返回一个句号。 */
    private val calls = ArrayList<Int>()
    private val recognize: (FloatArray) -> String = { samples ->
        calls.add(samples.size)
        if (samples.filter { it > 0f }.all { it == 9f }) "。"
        else samples.filter { it > 0f }.joinToString("") { "零一二三四五六七八"[it.toInt()].toString() } + "。"
    }

    private fun f(vararg v: Int) = FloatArray(v.size) { v[it].toFloat() }

    @Test
    fun segmentsAreRecognizedWhileSpeaking() {
        val core = VoiceSessionCore(recognize, FakeDetector(), sampleRate = 10, wholeMaxSeconds = 0f)
        assertFalse(core.feed(f(1, 2, 0)))
        assertTrue(core.feed(f(0, 0, 3)))          // 第一句结束 → 马上出字
        assertEquals("一二。", core.text)
        assertFalse(core.feed(f(4)))
        assertEquals("一二。三四。", core.finish()) // 松手：最后半句 flush
        assertEquals(2, core.segments)
    }

    @Test
    fun segmentsArePaddedFromRecording() {
        // sampleRate 10：前补 0.3 秒 = 3 个样本，后补 0.15 秒 = 1 个样本。
        val seen = ArrayList<List<Int>>()
        val core = VoiceSessionCore({ s -> seen.add(s.map { it.toInt() }); "字" }, FakeDetector(gap = 2), sampleRate = 10, wholeMaxSeconds = 0f)
        core.feed(f(0, 0, 0, 0, 1, 2, 0, 0, 0))
        assertEquals(listOf(listOf(0, 0, 0, 1, 2, 0)), seen)
    }

    @Test
    fun shortRecordingIsRecognizedWholeAtTheEnd() {
        // 不超过 wholeMaxSeconds：说话时照样边说边出字，松手后整段再识别一次作为最终结果。
        val core = VoiceSessionCore(recognize, FakeDetector(), sampleRate = 10, wholeMaxSeconds = 1f)
        core.feed(f(1, 2, 0, 0, 0, 3))
        assertEquals("一二。", core.text)
        assertEquals("一二三。", core.finish())
        assertEquals(6, calls.last())
    }

    @Test
    fun previewGrowsWhileSpeakingThenSentenceIsFinalized() {
        // sampleRate 10，每 0.2 秒（2 个样本）预览一次；预览最少要 0.5 秒（5 个样本）。
        val core = VoiceSessionCore(
            recognize, FakeDetector(gap = 3), sampleRate = 10, wholeMaxSeconds = 0f,
            previewEverySeconds = 0.2f, clock = { 0L },
        )
        assertFalse(core.feed(f(1, 2, 3)))         // 3 个样本，还不够预览
        assertTrue(core.feed(f(4, 5)))             // 5 个样本：预览出这句已说的部分
        assertEquals("一二三四五。", core.preview)
        assertEquals("", core.text)
        assertTrue(core.feed(f(6, 7)))
        assertEquals("一二三四五六七。", core.preview)
        assertTrue(core.feed(f(0, 0, 0)))          // 停顿：这句定稿，预览清空
        assertEquals("一二三四五六七。", core.text)
        assertEquals("", core.preview)
        core.feed(f(1, 1))
        assertEquals("一二三四五六七。一一。", core.finish())
        assertEquals("", core.preview)
    }

    @Test
    fun noiseOnlySegmentIsDropped() {
        val core = VoiceSessionCore(recognize, FakeDetector(), sampleRate = 10, wholeMaxSeconds = 0f)
        assertFalse(core.feed(f(9, 9, 0, 0, 0)))
        assertEquals("", core.finish())
        assertEquals(1, core.segments)
    }

    @Test
    fun withoutDetectorRecognizesWholeRecording() {
        val core = VoiceSessionCore(recognize, null, sampleRate = 10, wholeMaxSeconds = 0f)
        assertFalse(core.feed(f(1, 0, 0, 0, 2)))
        assertEquals("一二。", core.finish())
        assertEquals(listOf(5), calls) // 整段一次
    }

    @Test
    fun fallsBackToWholeRecordingWhenVadFindsNothing() {
        // VAD 一句也没切出来（比如太小声）：整段识别一次，不丢话。
        val silentVad = object : SpeechDetector {
            override fun accept(samples: FloatArray) {}
            override fun flush() {}
            override fun poll(): SpeechDetector.Segment? = null
            override fun isSpeech(): Boolean = false
            override fun reset() {}
            override fun release() {}
        }
        val core = VoiceSessionCore(recognize, silentVad, sampleRate = 10, wholeMaxSeconds = 0f)
        core.feed(f(1, 2))
        core.feed(f(3))
        assertEquals("一二三。", core.finish())
        assertEquals(0.3f, core.seconds, 1e-6f)
    }

    @Test
    fun longRecordingGrowsBuffer() {
        val core = VoiceSessionCore(recognize, null, sampleRate = 2, wholeMaxSeconds = 0f)
        repeat(100) { core.feed(f(1)) }
        assertEquals(50f, core.seconds, 1e-6f)
        core.finish()
        assertEquals(listOf(100), calls)
    }

    @Test
    fun transcriptJoining() {
        val t = VoiceTranscript()
        assertFalse(t.add("  "))
        assertFalse(t.add("。"))
        assertTrue(t.add("今天下午3点开会。"))
        assertTrue(t.add("Hello world."))
        assertTrue(t.add("OK"))
        assertTrue(t.add("好的。"))
        assertEquals("今天下午3点开会。Hello world. OK好的。", t.text)
        assertTrue(VoiceTranscript.hasContent("¿5?"))
        assertFalse(VoiceTranscript.hasContent("，。！"))
        assertTrue(VoiceTranscript.needsSpace('9', 'a'))
        assertFalse(VoiceTranscript.needsSpace('。', 'a'))
    }
}
