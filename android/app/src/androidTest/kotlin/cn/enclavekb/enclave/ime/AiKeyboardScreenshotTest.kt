package cn.enclavekb.enclave.ime

import android.content.ComponentName
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.enclavekb.enclave.ai.KeyAccounts
import cn.enclavekb.enclave.aiapp.AiServices
import cn.enclavekb.enclave.ime.keyboard.KeyboardLayoutSetting
import cn.enclavekb.enclave.rime.RimeDeployer
import cn.enclavekb.enclave.settings.PrefKeys
import cn.enclavekb.enclave.settings.Prefs
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 07-8：键盘里 AI 栏、回答卡、识意键、同意卡的截图（浅色、深色），存到 /data/local/tmp/enclave-shots/ai-*.png，给 02 对照 iOS 0.98。
 * 不发真请求：配一个假的接口和假 Key，卡片内容用 AiController.debugScene 摆出来。
 */
@RunWith(AndroidJUnit4::class)
class AiKeyboardScreenshotTest {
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

    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)

    @Before
    fun setUp() {
        assertTrue("部署失败", runBlocking { RimeDeployer(context).deploy() })
        AiServices.init(context)
        runBlocking {
            AiServices.setNow("baseURL", JsonPrimitive("https://api.deepseek.com"))
            AiServices.setNow("model", JsonPrimitive("deepseek-chat"))
            AiServices.setNow("helpAuto", JsonPrimitive(true))
            // 截中文界面（模拟器系统是英文）。
            Prefs.edit { it[PrefKeys.appLanguage] = "zh" }
        }
        // 假 Key，只为让 AI 键显示出来；不发请求。
        AiServices.secrets.set(KeyAccounts.POLISH, "sk-screenshot-placeholder")
        shell("settings put secure show_ime_with_hard_keyboard 1")
        shell("ime enable $imeId")
        shell("ime set $imeId")
        shell("mkdir -p $DIR")
    }

    @After
    fun tearDown() {
        AiServices.secrets.set(KeyAccounts.POLISH, null)
        runBlocking {
            AiServices.setNow("baseURL", null)
            AiServices.setNow("model", null)
            AiServices.setNow("helpAuto", null)
            Prefs.edit { it.remove(PrefKeys.appLanguage) }
        }
        shell("cmd uimode night no")
        shell("wm size reset")
        shell("ime reset")
    }

    private fun service(scenario: ActivityScenario<ImeTestActivity>): EnclaveImeService {
        var lastAsk = SystemClock.uptimeMillis()
        return waitFor("飞地输入法弹出") {
            EnclaveImeService.active?.takeIf { it.isInputViewActive } ?: run {
                if (SystemClock.uptimeMillis() - lastAsk > 2_000) {
                    lastAsk = SystemClock.uptimeMillis()
                    scenario.onActivity { it.showKeyboard() }
                }
                null
            }
        }
    }

    private fun shot(name: String) {
        instrumentation.waitForIdleSync()
        SystemClock.sleep(900)
        shell("screencap -p $DIR/$name.png")
    }

    private fun shots(service: EnclaveImeService, suffix: String) {
        main {
            service.model.setLayout(KeyboardLayoutSetting.QWERTY)
            service.ai.reload()
        }
        for ((i, scene) in SCENES.withIndex()) {
            main { service.ai.debugScene(scene) }
            shot("ai-%02d-%s%s".format(i + 1, scene, suffix))
        }
        // 九宫格右下的识意键（AI 卡展开时）。
        main {
            service.ai.debugScene("ask")
            service.model.setLayout(KeyboardLayoutSetting.NINE_KEY)
        }
        shot("ai-20-nine-enter$suffix")
        main { service.model.setLayout(KeyboardLayoutSetting.QWERTY) }
        // 07-8 第三轮：同意卡、没配接口卡在 360 宽也截一张（模拟器是 320 宽），看说明能不能整段放下。
        shell("wm size 360x720")
        SystemClock.sleep(1500)
        for (scene in listOf("consent", "noKey")) {
            main { service.ai.debugScene(scene) }
            shot("ai-%02d-%s-360%s".format(SCENES.indexOf(scene) + 1, scene, suffix))
        }
        shell("wm size reset")
        SystemClock.sleep(1500)
        if (suffix.isEmpty()) motionShots(service)
    }

    /**
     * 07-8：执行时的动画（照 iOS 0.98）。CI 的模拟器关了系统动画，键盘只放简化版；这几张临时打开动画再截，给 02 看
     * 流光边框、扫光、星星和停止图标、成功时的绿勾和扫光。截完关回去。
     */
    private fun motionShots(service: EnclaveImeService) {
        shell("settings put global animator_duration_scale 1")
        // 360 宽、收起帮回键：润色键整颗露出来（320 宽加上帮回键时 AI 栏滑到了右边）。
        shell("wm size 360x720")
        SystemClock.sleep(1500)
        main { service.ai.debugScene("clearHelp") }
        SystemClock.sleep(500)
        main { service.ai.debugScene("running") }
        shot("ai-21-motion-running-a")
        SystemClock.sleep(500)
        shell("screencap -p $DIR/ai-22-motion-running-b.png")
        main { service.ai.debugScene("success") }
        shot("ai-23-motion-success-check")
        SystemClock.sleep(1700)
        shell("screencap -p $DIR/ai-24-motion-success-sweep.png")
        main { service.ai.debugScene("bar") }
        shell("settings put global animator_duration_scale 0")
        shell("wm size reset")
        SystemClock.sleep(1500)
    }

    @Test
    fun screenshots() {
        ActivityScenario.launch(ImeTestActivity::class.java).use { scenario ->
            val service = service(scenario)
            main { service.ai.reload() }
            waitFor("配了接口后显示润色键") { service.ai.showsPolishKey.takeIf { it } }
            main { service.ai.debugScene("ask") }
            assertNotNull("展开 AI 卡后回车换成识意键", waitFor("识意键") { service.ai.enterAI })
            shots(service, "")
            shell("cmd uimode night yes")
            SystemClock.sleep(1500)
            shots(service(scenario), "-dark")
            val dark = service(scenario)
            main { dark.ai.debugScene("bar") }
        }
    }

    companion object {
        const val DIR = "/data/local/tmp/enclave-shots"
        val SCENES = listOf("bar", "dropdown", "help", "ask", "polish", "answer", "running", "error", "consent", "noKey", "card")
    }
}
