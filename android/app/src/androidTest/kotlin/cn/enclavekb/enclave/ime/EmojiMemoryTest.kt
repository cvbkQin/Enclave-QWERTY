package cn.enclavekb.enclave.ime

import android.content.ComponentName
import android.os.Debug
import android.os.SystemClock
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.enclavekb.enclave.ime.keyboard.KeysPanel
import cn.enclavekb.enclave.rime.RimeDeployer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * iOS bug #39（表情面板一路滑到底，键盘内存很高）在安卓上量一下（07-4，research/android/行为对齐-打字.md）：
 * 弹出键盘 → 打开表情 → 一路往下滑到国旗 → 颜文字也滑一遍 → 关掉面板，每一步记一次 PSS 和其中的图形内存，
 * 打在 logcat（EnclaveRimeTest）里，CI 的耗时摘要里看得到。安卓的表情格子是 LazyColumn（只组合看得见的几排），
 * 不该像 iOS 修之前那样把滑过的都留着；涨得离谱（200 MB 以上）就算失败。
 */
@RunWith(AndroidJUnit4::class)
class EmojiMemoryTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val imeId = ComponentName(context, EnclaveImeService::class.java).flattenToShortString()

    private fun shell(command: String): String {
        val pfd = instrumentation.uiAutomation.executeShellCommand(command)
        return java.io.FileInputStream(pfd.fileDescriptor).bufferedReader().use { it.readText() }.also { pfd.close() }
    }

    private fun <T : Any> waitFor(what: String, timeoutMs: Long = 20_000, check: () -> T?): T {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            check()?.let { return it }
            SystemClock.sleep(20)
        }
        throw AssertionError("等不到：$what")
    }

    @Before
    fun setUp() {
        assertTrue("部署失败", runBlocking { RimeDeployer(context).deploy() })
        shell("settings put secure show_ime_with_hard_keyboard 1")
        shell("ime enable $imeId")
        shell("ime set $imeId")
    }

    @After
    fun tearDown() {
        shell("ime reset")
    }

    /** 这个进程（App 和输入法在同一个进程里）的 PSS 和其中的图形内存，MB。 */
    private fun memory(): Pair<Int, Int> {
        Runtime.getRuntime().gc()
        SystemClock.sleep(300)
        val info = Debug.MemoryInfo()
        Debug.getMemoryInfo(info)
        val graphics = info.getMemoryStat("summary.graphics")?.toIntOrNull() ?: 0
        return info.totalPss / 1024 to graphics / 1024
    }

    /** 在按键区中间往上甩几下（表情、颜文字面板盖在按键区上）。 */
    private fun fling(times: Int) {
        val size = shell("wm size").lines().last { it.contains("x") }.substringAfter(":").trim().split("x")
        val w = size[0].toInt()
        val h = size[1].toInt()
        repeat(times) {
            shell("input swipe ${w / 2} ${h * 88 / 100} ${w / 2} ${h * 70 / 100} 60")
            SystemClock.sleep(250)
        }
    }

    @Test
    fun emojiPanelScrolledToEnd() {
        ActivityScenario.launch(ImeTestActivity::class.java).use {
            val service = waitFor("飞地输入法弹出") { EnclaveImeService.active?.takeIf { it.isInputViewActive } }
            waitFor("键盘稳下来", 5_000) { (SystemClock.uptimeMillis() - service.inputViewStartedAt > 1_000).takeIf { it } }
            val shown = memory()
            instrumentation.runOnMainSync { service.model.openPanel(KeysPanel.EMOJI) }
            SystemClock.sleep(1_500)
            val opened = memory()
            fling(80)
            SystemClock.sleep(1_000)
            val scrolled = memory()
            instrumentation.runOnMainSync { service.model.openPanel(KeysPanel.KAOMOJI) }
            SystemClock.sleep(800)
            fling(20)
            SystemClock.sleep(800)
            val kaomoji = memory()
            instrumentation.runOnMainSync { service.model.closePanel() }
            SystemClock.sleep(1_500)
            val closed = memory()
            fun f(m: Pair<Int, Int>) = "${m.first} MB（图形 ${m.second}）"
            Log.i(
                TAG,
                "表情面板内存（#39）：弹出 ${f(shown)} → 打开表情 ${f(opened)} → 滑到底 ${f(scrolled)} → 颜文字 ${f(kaomoji)} → 关面板 ${f(closed)}",
            )
            assertTrue("滑完表情涨了 ${scrolled.first - shown.first} MB", scrolled.first - shown.first < 200)
        }
    }

    companion object {
        private const val TAG = "EnclaveRimeTest"
    }
}
