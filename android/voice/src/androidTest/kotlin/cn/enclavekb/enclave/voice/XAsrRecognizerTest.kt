package cn.enclavekb.enclave.voice

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.enclavekb.enclave.voice.SenseVoiceRecognizerTest.Companion.readWav
import cn.enclavekb.enclave.voice.SenseVoiceRecognizerTest.Companion.report
import cn.enclavekb.enclave.voice.SenseVoiceRecognizerTest.Companion.shellRead
import cn.enclavekb.enclave.voice.SenseVoiceRecognizerTest.Companion.tile
import cn.enclavekb.enclave.voice.SenseVoiceRecognizerTest.Companion.timed
import cn.enclavekb.enclave.voice.SenseVoiceRecognizerTest.Companion.vmHwmKb
import cn.enclavekb.enclave.voice.SenseVoiceRecognizerTest.Companion.vmRssKb
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters

/**
 * T130：X-ASR（默认模型）在模拟器上的识别测试，做法和 [SenseVoiceRecognizerTest] 一样。CI 先把模型推到 [PUSHED]：
 *   /data/local/tmp/xasr/{encoder-…int8.onnx,decoder-….onnx,joiner-…int8.onnx,tokens.txt,test_wavs/0.wav…}
 * 走 [ModelInstaller.import] 装进私有目录（校验 sha256），再识别 X-ASR 自带的样例和 SenseVoice 的 zh.wav、en.wav，
 * 测量数字打到 EnclaveVoiceBench（键名带 xasr_ 前缀），CI 写进运行摘要，和 SenseVoice 的放在一起比。
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class XAsrRecognizerTest {
    companion object {
        const val PUSHED = "/data/local/tmp/xasr"

        private val filesDir: File get() = InstrumentationRegistry.getInstrumentation().targetContext.filesDir

        private var shared: XAsrRecognizer? = null

        @BeforeClass @JvmStatic
        fun installModel() {
            val installer = ModelInstaller(filesDir, VoiceModel.XASR)
            installer.delete()
            for (spec in VoiceModel.XASR.files) {
                val got = installer.import(spec.name) { shellRead("$PUSHED/${spec.name}") }
                assertEquals("导入 ${spec.name} 时 sha256 没对上", spec.name, got)
            }
            assertTrue(VoiceModel.XASR.isInstalled(filesDir))
        }

        @Synchronized
        fun recognizer(): XAsrRecognizer = shared ?: run {
            val before = vmHwmKb()
            val r = XAsrRecognizer(filesDir)
            report("xasr_load_ms", r.loadMillis)
            report("xasr_rss_after_load_kb", vmRssKb())
            report("xasr_hwm_before_load_kb", before)
            shared = r
            r
        }

        fun own(name: String) = readWav(shellRead("$PUSHED/test_wavs/$name").use { it.readBytes() })

        fun senseVoiceWav(name: String) = readWav(shellRead("/data/local/tmp/sensevoice/test_wavs/$name").use { it.readBytes() })
    }

    @Test
    fun a_mixedChineseEnglish() {
        val r = recognizer()
        // 模型包自带的样例，参考文本见 research/android/语音模型调研-12-13.md 和 XAsrTextTest。
        val expect = mapOf(
            "0.wav" to listOf("Monday", "today is", "礼拜二，", "星期三"),
            "1.wav" to listOf("第一种，第二种", "always"),
            "2.wav" to listOf("频繁的啊，", "frequently"),
        )
        for ((name, parts) in expect) {
            val (samples, rate) = own(name)
            val (text, ms) = timed(r, samples, rate)
            report("xasr_${name.removeSuffix(".wav")}_wav_text", text)
            report("xasr_${name.removeSuffix(".wav")}_wav_ms", ms)
            for (p in parts) assertTrue("$name 识别结果：$text（应有「$p」）", text.contains(p))
            // 中文标点后面不留空格。
            assertTrue("$name 识别结果：$text", !Regex("[，。？！] ").containsMatchIn(text))
        }
    }

    @Test
    fun b_senseVoiceSamples() {
        val r = recognizer()
        val (zh, rate) = senseVoiceWav("zh.wav")
        val (text, ms) = timed(r, zh, rate)
        report("xasr_zh_wav_text", text)
        report("xasr_zh_wav_ms", ms)
        // 「九点」「五点」整理成阿拉伯数字，和 SenseVoice 开 ITN 一样。
        assertTrue("识别结果：$text", text.contains("开饭时间早上9点至下午5点"))
        val (en, enRate) = senseVoiceWav("en.wav")
        val (enText, _) = timed(r, en, enRate)
        report("xasr_en_wav_text", enText)
        assertTrue("识别结果：$enText", enText.contains("tribal chieftain", ignoreCase = true))
        // 粤语 X-ASR 认不了，只记下来对照。
        runCatching { senseVoiceWav("yue.wav") }.getOrNull()?.let { (yue, yueRate) ->
            report("xasr_yue_wav_text", timed(r, yue, yueRate).first)
        }
    }

    @Test
    fun c_timing5And10Seconds() {
        val r = recognizer()
        val (samples, rate) = senseVoiceWav("zh.wav")
        timed(r, tile(samples, rate, 2), rate) // 预热
        for (sec in listOf(5, 10)) {
            val runs = (1..3).map { timed(r, tile(samples, rate, sec), rate).second }.sorted()
            report("xasr_recognize_${sec}s_ms_median", runs[1])
            report("xasr_recognize_${sec}s_ms_runs", runs.joinToString(","))
        }
        report("xasr_peak_rss_kb", vmHwmKb())
    }

    @Test
    fun d_emptyAndSilence() {
        val r = recognizer()
        assertEquals("", r.recognize(FloatArray(0), 16000))
        assertEquals("", r.recognize(FloatArray(16000), 16000))
        val rnd = java.util.Random(1)
        val hiss = FloatArray(16000) { (rnd.nextGaussian() * 0.001).toFloat() }
        assertEquals("", r.recognize(hiss, 16000))
        val (samples, rate) = senseVoiceWav("zh.wav")
        val quiet = FloatArray(samples.size) { samples[it] * 0.1f }
        val text = r.recognize(quiet, rate)
        report("xasr_zh_wav_quiet_text", text)
        assertTrue("小声录音识别结果：$text", text.contains("开饭时间"))
    }
}
