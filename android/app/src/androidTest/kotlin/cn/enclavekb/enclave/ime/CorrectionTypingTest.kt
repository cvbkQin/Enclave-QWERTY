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
 * 纠错（07-5）端到端：在真的 librime 上打错一个键（nihoa），纠错层用第二个会话试打 nihao，「你好」插到首选；
 * 空格上屏「你好」，紧接着按删除撤回成原样的拼音。再连打几十遍记按键耗时（带纠错的），日志标签 EnclaveRimeTest。
 */
@RunWith(AndroidJUnit4::class)
class CorrectionTypingTest {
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
        val deployer = RimeDeployer(context)
        assertTrue("部署失败", runBlocking { if (deployer.isDeployed) true else deployer.deploy() })
        shell("settings put secure show_ime_with_hard_keyboard 1")
        shell("ime enable $imeId")
        shell("ime set $imeId")
    }

    @After
    fun tearDown() {
        shell("ime reset")
    }

    private fun press(service: EnclaveImeService, action: KeyAction) {
        val before = service.metrics.count
        instrumentation.runOnMainSync { service.onAction(UiAction.Key(action)) }
        waitFor("按键 $action 处理完", 5_000) { (service.metrics.count > before).takeIf { it } }
    }

    @Test
    fun typoStillGivesRightCandidate() {
        ActivityScenario.launch(ImeTestActivity::class.java).use { scenario ->
            val service = waitFor("飞地输入法弹出") { EnclaveImeService.active?.takeIf { it.isInputViewActive } }
            fun text(): String {
                var t = ""
                scenario.onActivity { t = it.editText.text.toString() }
                return t
            }
            // 第一次按键前引擎和纠错表要就绪。
            "nihoa".forEach { press(service, KeyAction.Letter(it)) }
            Log.i(TAG, "nihoa → ${service.uiState.candidates.take(5)}")
            assertEquals("打错一个键（nihoa）也应出「你好」", "你好", service.uiState.candidates.firstOrNull())
            press(service, KeyAction.Space)
            waitFor("上屏「你好」，现在是「${text()}」", 5_000) { text().takeIf { it == "你好" } }

            // 紧接着按删除：撤回成原样的拼音。
            press(service, KeyAction.Backspace)
            waitFor("撤回后输入框应为空，现在是「${text()}」", 5_000) { text().takeIf { it.isEmpty() } }
            assertEquals("nihoa", service.uiState.preedit.replace(" ", "").replace("'", ""))
            instrumentation.runOnMainSync { service.onAction(UiAction.Key(KeyAction.Reset)) }

            // 测耗时：打 20 遍多按了一个 m 的 wozaimmenkou + 空格（260 个键），每次都要纠。
            service.metrics.reset()
            repeat(20) {
                "wozaimmenkou".forEach { press(service, KeyAction.Letter(it)) }
                press(service, KeyAction.Space)
            }
            Log.i(TAG, "纠错打字（wozaimmenkou）：" + service.metrics.summary().format())
            assertTrue(text().startsWith("我在门口"))
        }
    }

    companion object {
        private const val TAG = "EnclaveRimeTest"
    }
}
