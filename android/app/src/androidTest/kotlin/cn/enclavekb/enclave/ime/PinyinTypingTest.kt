package cn.enclavekb.enclave.ime

import android.content.ComponentName
import android.os.SystemClock
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.enclavekb.enclave.rime.RimeDeployer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 端到端：部署词库 → 系统切到飞地输入法 → 在输入框里打 nihao + 空格 → 上屏「你好」，
 * 再连打几十遍记按键耗时（日志标签 EnclaveMetrics，CI 收进运行摘要）。
 *
 * 按键直接调输入法服务的 onAction（和界面上点键走的是同一个入口），不模拟触摸坐标。
 */
@RunWith(AndroidJUnit4::class)
class PinyinTypingTest {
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

    /** 按一个键，等它处理完（耗时记了一笔）再返回，像人一个一个按。 */
    private fun press(service: EnclaveImeService, action: KeyAction) {
        val before = service.metrics.count
        instrumentation.runOnMainSync { service.onAction(UiAction.Key(action)) }
        waitFor("按键 $action 处理完", 5_000) { (service.metrics.count > before).takeIf { it } }
    }

    @Test
    fun nihaoSpaceCommitsNihao() {
        ActivityScenario.launch(ImeTestActivity::class.java).use { scenario ->
            val service = waitFor("飞地输入法弹出") { EnclaveImeService.active?.takeIf { it.isInputViewActive } }
            assertTrue("词库应已部署", !service.uiState.needsDeploy)

            "nihao".forEach { press(service, KeyAction.Letter(it)) }
            assertEquals("你好", service.uiState.candidates.firstOrNull())
            press(service, KeyAction.Space)

            fun text(): String {
                var t = ""
                scenario.onActivity { t = it.editText.text.toString() }
                return t
            }
            waitFor("上屏「你好」，现在是「${text()}」", 5_000) { text().takeIf { it == "你好" } }

            // 测耗时：再打 30 遍 nihao + 空格（180 个键）。
            repeat(30) {
                "nihao".forEach { press(service, KeyAction.Letter(it)) }
                press(service, KeyAction.Space)
            }
            assertEquals("你好".repeat(31), text())

            val summary = service.metrics.summary()
            Log.i(EnclaveImeService.METRICS_TAG, summary.format())
            service.writeMetrics()
        }
    }
}
