package cn.enclavekb.enclave.voice

import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters

/**
 * 模拟器上的本地识别测试（07-3）。CI 先把模型包推到 [PUSHED]：
 *   /data/local/tmp/sensevoice/{model.int8.onnx,tokens.txt,test_wavs/zh.wav,...}
 * 测试用 shell 身份读出来，走 [ModelInstaller.import]（和主 App 导入同一条路，校验 sha256）装进私有目录，
 * 再加载模型、识别 test_wavs，测量数字打到 logcat 的 EnclaveVoiceBench 标签下，CI 收集后写进运行摘要。
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class SenseVoiceRecognizerTest {
    companion object {
        private const val PUSHED = "/data/local/tmp/sensevoice"
        private const val TAG = "EnclaveVoiceBench"

        private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
        private val filesDir: File get() = instrumentation.targetContext.filesDir

        /** 以 shell 身份读文件（App 自己读不了 /data/local/tmp）。 */
        fun shellRead(path: String): InputStream {
            val pfd = instrumentation.uiAutomation.executeShellCommand("cat $path")
            return ParcelFileDescriptor.AutoCloseInputStream(pfd)
        }

        fun report(key: String, value: Any) {
            Log.i(TAG, "$key=$value")
        }

        private var shared: SenseVoiceRecognizer? = null

        @BeforeClass @JvmStatic
        fun installModel() {
            val installer = ModelInstaller(filesDir, VoiceModel.SENSE_VOICE)
            installer.delete()
            for (spec in VoiceModel.SENSE_VOICE.files) {
                val got = installer.import(spec.name) { shellRead("$PUSHED/${spec.name}") }
                assertEquals("导入 ${spec.name} 时 sha256 没对上", spec.name, got)
            }
            assertTrue(VoiceModel.SENSE_VOICE.isInstalled(filesDir))
        }

        @Synchronized
        fun recognizer(): SenseVoiceRecognizer = shared ?: run {
            val before = vmHwmKb()
            val r = SenseVoiceRecognizer(filesDir)
            report("load_ms", r.loadMillis)
            report("threads", SenseVoiceRecognizer.defaultThreads())
            report("rss_after_load_kb", vmRssKb())
            report("hwm_before_load_kb", before)
            shared = r
            r
        }

        fun vmHwmKb(): Long = procStatus("VmHWM")
        fun vmRssKb(): Long = procStatus("VmRSS")
        private fun procStatus(key: String): Long =
            File("/proc/self/status").readLines().firstOrNull { it.startsWith("$key:") }
                ?.filter { it.isDigit() }?.toLongOrNull() ?: -1

        /** 读 16 位单声道 PCM 的 WAV，返回（样本 -1..1，采样率）。 */
        fun readWav(bytes: ByteArray): Pair<FloatArray, Int> {
            val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            require(String(bytes, 0, 4) == "RIFF" && String(bytes, 8, 4) == "WAVE") { "不是 WAV" }
            var pos = 12
            var rate = 0
            var channels = 1
            while (pos + 8 <= bytes.size) {
                val id = String(bytes, pos, 4)
                val size = b.getInt(pos + 4)
                if (id == "fmt ") {
                    channels = b.getShort(pos + 10).toInt()
                    rate = b.getInt(pos + 12)
                    require(b.getShort(pos + 22).toInt() == 16) { "只支持 16 位" }
                } else if (id == "data") {
                    val n = minOf(size, bytes.size - pos - 8) / 2 / channels
                    val out = FloatArray(n) { b.getShort(pos + 8 + it * 2 * channels) / 32768f }
                    return out to rate
                }
                pos += 8 + size + (size and 1)
            }
            error("WAV 里没有 data 段")
        }

        fun wav(name: String) = readWav(shellRead("$PUSHED/test_wavs/$name").use { it.readBytes() })

        /** 把录音重复拼到正好 seconds 秒，用来测固定长度的识别耗时。 */
        fun tile(samples: FloatArray, rate: Int, seconds: Int): FloatArray {
            val n = rate * seconds
            return FloatArray(n) { samples[it % samples.size] }
        }

        fun timed(r: SpeechRecognizer, samples: FloatArray, rate: Int): Pair<String, Long> {
            val t0 = System.nanoTime()
            val text = r.recognize(samples, rate)
            return text to (System.nanoTime() - t0) / 1_000_000
        }
    }

    @Test
    fun a_recognizesChineseTestWav() {
        val r = recognizer()
        val (samples, rate) = wav("zh.wav")
        val (text, ms) = timed(r, samples, rate)
        report("zh_wav_seconds", "%.2f".format(samples.size.toFloat() / rate))
        report("zh_wav_text", text)
        report("zh_wav_ms", ms)
        // 模型包自带的参考文本：开饭时间早上9点至下午5点。
        assertTrue("识别结果：$text", text.contains("开饭时间"))
        assertTrue("识别结果：$text", text.contains("9点") && text.contains("5点"))
    }

    @Test
    fun b_otherTestWavs() {
        val r = recognizer()
        for (name in listOf("yue.wav", "en.wav")) {
            val (samples, rate) = try { wav(name) } catch (e: Exception) { continue }
            val (text, ms) = timed(r, samples, rate)
            report("${name.removeSuffix(".wav")}_wav_text", text)
            report("${name.removeSuffix(".wav")}_wav_ms", ms)
        }
    }

    @Test
    fun c_timing5And10Seconds() {
        val r = recognizer()
        val (samples, rate) = wav("zh.wav")
        timed(r, tile(samples, rate, 2), rate) // 预热
        for (sec in listOf(5, 10)) {
            val runs = (1..3).map { timed(r, tile(samples, rate, sec), rate).second }.sorted()
            report("recognize_${sec}s_ms_median", runs[1])
            report("recognize_${sec}s_ms_runs", runs.joinToString(","))
        }
        report("peak_rss_kb", vmHwmKb())
    }

    @Test
    fun d_emptyAndSilence() {
        val r = recognizer()
        assertEquals("", r.recognize(FloatArray(0), 16000))
        // 静音和很小的底噪不应该冒出字来。
        assertEquals("", r.recognize(FloatArray(16000), 16000))
        val rnd = java.util.Random(1)
        val hiss = FloatArray(16000) { (rnd.nextGaussian() * 0.001).toFloat() }
        assertEquals("", r.recognize(hiss, 16000))
        // 音量压到十分之一的真录音仍要识别出来（门限不能把小声说话挡掉）。
        val (samples, rate) = wav("zh.wav")
        val quiet = FloatArray(samples.size) { samples[it] * 0.1f }
        report("zh_wav_rms", "%.4f".format(SenseVoiceRecognizer.rms(samples)))
        val text = r.recognize(quiet, rate)
        report("zh_wav_quiet_text", text)
        assertTrue("小声录音识别结果：$text", text.contains("开饭时间"))
    }

    @Test
    fun e_importRejectsWrongFile() {
        val got = ModelInstaller(filesDir, VoiceModel.SENSE_VOICE).import("bogus") { "not a model".byteInputStream() }
        assertEquals(null, got)
    }
}
