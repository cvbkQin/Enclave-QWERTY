package cn.enclavekb.enclave.ime

import android.app.ActivityManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.enclavekb.enclave.voice.RemoteVoiceBackend
import cn.enclavekb.enclave.voice.VoiceBackend
import cn.enclavekb.enclave.voice.VoiceError
import cn.enclavekb.enclave.voice.VoiceService
import cn.enclavekb.enclave.voice.VoiceStats
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 真 App（带 EnclaveApplication）里拉起 `:voice` 进程（07-7，12-07 检查）：
 * voice 模块自己的测试用的是默认 Application，测不到 App 的启动代码在 `:voice` 进程里出事
 * （出事时服务连不上，键盘一直显示「识别中」）。没装模型时回「没有模型」，装了回「加载好了」，都算连上了。
 */
@RunWith(AndroidJUnit4::class)
class VoiceProcessTest {
    @Test
    fun voiceProcessAnswersUnderRealApplication() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        assertFalse("测试进程是主进程", VoiceService.isVoiceProcess(context))

        val events = LinkedBlockingQueue<String>()
        val listener = object : VoiceBackend.Listener {
            override fun onReady(session: Int, loadMillis: Long) {
                events.add("ready")
            }

            override fun onPartial(session: Int, text: String, preview: String) {}

            override fun onFinal(session: Int, text: String, stats: VoiceStats) {
                events.add("final")
            }

            override fun onError(session: Int, error: VoiceError) {
                events.add(error.name)
            }
        }
        lateinit var backend: RemoteVoiceBackend
        val t0 = System.nanoTime()
        instrumentation.runOnMainSync {
            backend = RemoteVoiceBackend(context, unbindAfterMillis = 1_000)
            backend.start(1, listener)
        }
        try {
            val first = events.poll(20, TimeUnit.SECONDS)
            val ms = (System.nanoTime() - t0) / 1_000_000
            println("EnclaveVoiceBench app-voice-process first=$first ms=$ms")
            assertTrue("`:voice` 进程 20 秒内没回话（$first）", first == "ready" || first == VoiceError.NO_MODEL.name)
            val am = context.getSystemService(ActivityManager::class.java)
            val names = am.runningAppProcesses.orEmpty().map { it.processName }
            assertTrue("进程列表：$names", context.packageName + VoiceService.PROCESS_SUFFIX in names)
        } finally {
            instrumentation.runOnMainSync {
                backend.cancel(1)
                backend.close()
            }
        }
    }
}
