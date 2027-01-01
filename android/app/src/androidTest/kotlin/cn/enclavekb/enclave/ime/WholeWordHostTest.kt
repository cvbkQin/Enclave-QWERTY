package cn.enclavekb.enclave.ime

import android.content.ComponentName
import android.os.SystemClock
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

@RunWith(AndroidJUnit4::class)
class WholeWordHostTest {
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
    fun choosesWholeWordsWithNoSpaceAndRejectsOldMenu() {
        ActivityScenario.launch(ImeTestActivity::class.java).use { scenario ->
            val service = waitFor("IME") { EnclaveImeService.active?.takeIf { it.isInputViewActive } }
            val model = service.model
            fun layout(nine: Boolean) = instrumentation.runOnMainSync {
                model.setLayout(if (nine) cn.enclavekb.enclave.ime.keyboard.KeyboardLayoutSetting.NINE_KEY
                    else cn.enclavekb.enclave.ime.keyboard.KeyboardLayoutSetting.QWERTY)
            }
            fun typed(): String {
                var text = ""
                scenario.onActivity { text = it.editText.text.toString() }
                return text
            }
            fun pick(word: String) {
                val old = service.metrics.count
                instrumentation.runOnMainSync { model.selectCandidate(model.candidates.indexOf(word)) }
                waitFor("整词点选") { true.takeIf { service.metrics.count > old } }
            }
            fun shot(name: String) {
                SystemClock.sleep(280)
                shell("mkdir -p /data/local/tmp/enclave-shots")
                instrumentation.uiAutomation.executeShellCommand("screencap -p /data/local/tmp/enclave-shots/t154-$name.png").use {
                    java.io.FileInputStream(it.fileDescriptor).use { stream -> stream.readBytes() }
                }
            }
            try {
                layout(false)
                "nihao".forEach { press(service, KeyAction.Letter(it)) }
                assertEquals("你好", model.candidates.first())
                press(service, KeyAction.Space)
                "iphone".forEach { press(service, KeyAction.Letter(it)) }
                assertTrue("iPhone" in model.candidates)
                val previous = model.candidateBatch
                shot("full")
                pick("iPhone")
                waitFor("保留大小写") { typed().takeIf { it == "你好iPhone" } }
                layout(true)
                "4663".forEach { press(service, KeyAction.Raw(it)) }
                assertTrue("home" in model.candidates && "good" in model.candidates)
                val index = model.candidates.indexOf("home")
                instrumentation.runOnMainSync { model.selectCandidate(index, previous) }
                assertEquals("你好iPhone", typed())
                shot("nine")
                pick("home")
                waitFor("没有自动空格") { typed().takeIf { it == "你好iPhonehome" } }
                "4663".forEach { press(service, KeyAction.Raw(it)) }
                assertTrue("主动确认后前移", model.candidates.indexOf("home") in 0..1)
                press(service, KeyAction.ClearComposition)
            } finally {
                layout(false)
            }
        }
    }
}
