package cn.enclavekb.enclave.voice

import android.app.ActivityManager
import android.content.Context
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.enclavekb.enclave.voice.SenseVoiceRecognizerTest.Companion.report
import cn.enclavekb.enclave.voice.SenseVoiceRecognizerTest.Companion.wav
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters

/**
 * 07-7：识别放在单独的 `:voice` 进程（[RemoteVoiceBackend]）和放在本进程（[LocalVoiceBackend]）两种做法，
 * 量内存、模型就绪时间、首次出字时间、松手到出字的时间，结果打到 EnclaveVoiceBench，CI 写进运行摘要。
 * 录音按真实速度喂（每 0.1 秒一段），和键盘上按住说话一样。
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class VoiceBackendTest {
    companion object {
        private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
        private val context: Context get() = instrumentation.targetContext

        /** T130：默认模型 X-ASR 装上、选上（键盘实际用的就是它）。SenseVoice 在 [g_switchModel] 里用。 */
        @BeforeClass @JvmStatic
        fun installModel() {
            VoiceModel.choose(context.filesDir, VoiceModel.XASR)
            if (VoiceModel.XASR.isInstalled(context.filesDir)) return
            val installer = ModelInstaller(context.filesDir, VoiceModel.XASR)
            for (spec in VoiceModel.XASR.files) {
                installer.import(spec.name) { SenseVoiceRecognizerTest.shellRead("${XAsrRecognizerTest.PUSHED}/${spec.name}") }
            }
            assertTrue(VoiceModel.XASR.isInstalled(context.filesDir))
        }

        private var remote: RemoteVoiceBackend? = null

        fun remote(): RemoteVoiceBackend = remote ?: run {
            var r: RemoteVoiceBackend? = null
            instrumentation.runOnMainSync { r = RemoteVoiceBackend(context, unbindAfterMillis = 600_000) }
            remote = r
            r!!
        }

        fun rssKb(pid: Int): Long = try {
            File("/proc/$pid/status").readLines().firstOrNull { it.startsWith("VmRSS:") }
                ?.filter { it.isDigit() }?.toLongOrNull() ?: -1
        } catch (_: Exception) {
            -1
        }

        fun voicePid(): Int? = context.getSystemService(ActivityManager::class.java).runningAppProcesses
            ?.firstOrNull { it.processName.endsWith(":voice") }?.pid

        fun silence(seconds: Float) = FloatArray((16000 * seconds).toInt())

        fun concat(vararg parts: FloatArray): FloatArray {
            val out = FloatArray(parts.sumOf { it.size })
            var pos = 0
            for (p in parts) { System.arraycopy(p, 0, out, pos, p.size); pos += p.size }
            return out
        }
    }

    class Run : VoiceBackend.Listener {
        val startedAt = SystemClock.elapsedRealtime()
        var readyAt = 0L
        var loadMillis = -1L
        var firstPartialAt = 0L
        val partials = ArrayList<String>()
        var finishedAt = 0L
        var finalAt = 0L
        var text: String? = null
        var stats: VoiceStats? = null
        var error: VoiceError? = null
        val done = CountDownLatch(1)

        @Synchronized override fun onReady(session: Int, loadMillis: Long) {
            readyAt = SystemClock.elapsedRealtime(); this.loadMillis = loadMillis
        }
        val previews = ArrayList<String>()
        var firstPreviewAt = 0L

        @Synchronized override fun onPartial(session: Int, text: String, preview: String) {
            val now = SystemClock.elapsedRealtime()
            if (preview.isNotEmpty()) {
                if (firstPreviewAt == 0L) firstPreviewAt = now
                previews.add(preview)
            }
            if (text.isNotEmpty() && (partials.lastOrNull() ?: "") != text) {
                if (firstPartialAt == 0L) firstPartialAt = now
                partials.add(text)
            }
        }
        @Synchronized override fun onFinal(session: Int, text: String, stats: VoiceStats) {
            finalAt = SystemClock.elapsedRealtime(); this.text = text; this.stats = stats; done.countDown()
        }
        @Synchronized override fun onError(session: Int, error: VoiceError) {
            this.error = error; done.countDown()
        }
    }

    private var nextSession = 1

    /** 按真实速度喂录音，喂完 finish，等结果。 */
    private fun speak(backend: VoiceBackend, samples: FloatArray, finish: Boolean = true): Run {
        val id = nextSession++
        val run = Run()
        instrumentation.runOnMainSync { backend.start(id, run) }
        var pos = 0
        while (pos < samples.size) {
            val chunk = samples.copyOfRange(pos, minOf(pos + 1600, samples.size))
            pos += chunk.size
            instrumentation.runOnMainSync { backend.feed(id, chunk) }
            Thread.sleep(100)
        }
        if (!finish) {
            instrumentation.runOnMainSync { backend.cancel(id) }
            return run
        }
        run.finishedAt = SystemClock.elapsedRealtime()
        instrumentation.runOnMainSync { backend.finish(id) }
        assertTrue("60 秒内没出结果", run.done.await(60, TimeUnit.SECONDS))
        assertEquals(null, run.error)
        return run
    }

    private fun reportRun(prefix: String, run: Run) {
        report("${prefix}_start_to_ready_ms", run.readyAt - run.startedAt)
        report("${prefix}_load_ms", run.loadMillis)
        report("${prefix}_first_text_ms", (if (run.firstPartialAt > 0) run.firstPartialAt else run.finalAt) - run.startedAt)
        report("${prefix}_release_to_text_ms", run.finalAt - run.finishedAt)
        report("${prefix}_first_preview_ms", if (run.firstPreviewAt > 0) run.firstPreviewAt - run.startedAt else -1)
        report("${prefix}_previews", run.previews.size)
        report("${prefix}_segments", run.stats?.segments ?: -1)
        report("${prefix}_engine_rss_kb", run.stats?.engineRssKb ?: -1)
        report("${prefix}_engine_hwm_kb", run.stats?.engineHwmKb ?: -1)
        report("${prefix}_text", run.text.orEmpty())
    }

    @Test
    fun a_remoteColdStart() {
        val myPid = android.os.Process.myPid()
        val before = rssKb(myPid)
        val (zh, _) = wav("zh.wav")
        val run = speak(remote(), concat(zh, silence(1f)))
        reportRun("remote_cold", run)
        val after = rssKb(myPid)
        report("remote_client_rss_delta_kb", after - before)
        assertTrue("识别结果：${run.text}", run.text!!.contains("开饭时间"))
        // 模型在 :voice 进程里，本进程（相当于键盘）不该涨几百 MB。
        assertTrue("本进程内存涨了 ${after - before} KB", after - before < 60_000)
        val pid = voicePid()
        assertNotNull(":voice 进程没起来", pid)
        assertTrue(pid != myPid)
    }

    @Test
    fun b_remoteLongSentenceStreams() {
        val (zh, _) = wav("zh.wav")
        val (en, _) = wav("en.wav")
        val run = speak(remote(), concat(zh, silence(1.2f), en, silence(1.2f), zh, silence(0.3f)))
        reportRun("remote_long", run)
        report("remote_long_partials", run.partials.joinToString(" | "))
        report("remote_long_preview_samples", run.previews.take(6).joinToString(" | "))
        // 边说边出字：一句话还没说完就有预览。
        assertTrue("没有预览", run.previews.isNotEmpty())
        // 边说边出字：松手前就已经出了至少两句。
        assertTrue("partials=${run.partials}", run.partials.size >= 2)
        assertTrue(run.firstPartialAt in 1 until run.finishedAt)
        val text = run.text!!
        // 长录音（超过 12 秒）用分段结果；分段时 zh.wav 的「开饭」会识别成「开放」（上下文短），只核对其余部分。
        assertTrue("识别结果：$text", text.contains("时间早上9点至下午5点") && text.contains("tribal", ignoreCase = true))
        // 中文带单位的数字写成阿拉伯数字（X-ASR 的英文数字照说的写，「fifty」）。
        assertTrue("识别结果：$text", text.contains("9点") && (text.contains("50") || text.contains("fifty", ignoreCase = true)))
        assertEquals(0L, run.loadMillis) // 上一个测试已经加载过
    }

    @Test
    fun c_remoteCancelGivesNoResult() {
        val (zh, _) = wav("zh.wav")
        val run = speak(remote(), zh.copyOf(16000 * 2), finish = false)
        assertFalse(run.done.await(3, TimeUnit.SECONDS))
    }

    @Test
    fun d_remoteUnbindFreesMemory() {
        val pid = voicePid() ?: return
        val loaded = rssKb(pid)
        instrumentation.runOnMainSync { remote().close() }
        remote = null
        Thread.sleep(3000)
        val after = voicePid()?.let(::rssKb) ?: 0
        report("remote_voice_process_rss_loaded_kb", loaded)
        report("remote_voice_process_rss_after_unbind_kb", after)
        assertTrue("解绑后 :voice 进程还占 $after KB（加载时 $loaded KB）", after < loaded - 150_000)
    }

    @Test
    fun e_localLoadAndIdleRelease() {
        val myPid = android.os.Process.myPid()
        val before = rssKb(myPid)
        val backend = LocalVoiceBackend(context, idleReleaseMillis = 2000)
        val (zh, _) = wav("zh.wav")
        val run = speak(backend, concat(zh, silence(1f)))
        reportRun("local_cold", run)
        val loaded = rssKb(myPid)
        report("local_rss_delta_loaded_kb", loaded - before)
        assertTrue("识别结果：${run.text}", run.text!!.contains("开饭时间"))
        assertTrue(backend.isLoaded)
        Thread.sleep(4000)
        assertFalse("闲置后应该释放模型", backend.isLoaded)
        val released = rssKb(myPid)
        report("local_rss_delta_after_idle_release_kb", released - before)
        backend.close()
    }

    @Test
    fun f_localWithoutVadMatchesOldBehaviour() {
        // 07-3 的整段识别做对照：同一段长录音松手后要等多久。
        val backend = LocalVoiceBackend(context, useVad = false)
        val (zh, _) = wav("zh.wav")
        val (en, _) = wav("en.wav")
        val run = speak(backend, concat(zh, silence(1.2f), en, silence(1.2f), zh, silence(0.3f)))
        reportRun("local_novad_long", run)
        // 只做对照，不断言：12-07 CI 上整段 20 秒（中间有停顿）一次识别会漏字、串字，正是要分段的原因。
        backend.close()
    }

    @Test
    fun g_switchModel() {
        // T130：主 App 里换了模型，下一次说话就换成新选的；选的没装时先用装了的那个。
        val dir = context.filesDir
        if (!VoiceModel.SENSE_VOICE.isInstalled(dir)) {
            val installer = ModelInstaller(dir, VoiceModel.SENSE_VOICE)
            for (spec in VoiceModel.SENSE_VOICE.files) {
                installer.import(spec.name) { SenseVoiceRecognizerTest.shellRead("/data/local/tmp/sensevoice/${spec.name}") }
            }
        }
        val backend = LocalVoiceBackend(context)
        val (zh, _) = wav("zh.wav")
        try {
            assertEquals(VoiceModel.XASR, VoiceModel.active(dir))
            speak(backend, concat(zh, silence(1f)))
            assertEquals(VoiceModel.XASR, backend.loadedModel)

            VoiceModel.choose(dir, VoiceModel.SENSE_VOICE)
            val run = speak(backend, concat(zh, silence(1f)))
            assertEquals(VoiceModel.SENSE_VOICE, backend.loadedModel)
            assertTrue("识别结果：${run.text}", run.text!!.contains("开饭时间"))
            report("switch_to_sensevoice_load_ms", run.loadMillis)

            // 选了 X-ASR 但它被删了：先用装着的 SenseVoice。
            VoiceModel.choose(dir, VoiceModel.XASR)
            val keep = VoiceModel.XASR.dir(dir).let { File(it.parentFile, it.name + ".moved") }
            assertTrue(VoiceModel.XASR.dir(dir).renameTo(keep))
            try {
                assertEquals(VoiceModel.SENSE_VOICE, VoiceModel.active(dir))
            } finally {
                assertTrue(keep.renameTo(VoiceModel.XASR.dir(dir)))
            }
            assertEquals(VoiceModel.XASR, VoiceModel.active(dir))
            speak(backend, concat(zh, silence(1f)))
            assertEquals(VoiceModel.XASR, backend.loadedModel)
        } finally {
            VoiceModel.choose(dir, VoiceModel.XASR)
            backend.close()
        }
    }
}
