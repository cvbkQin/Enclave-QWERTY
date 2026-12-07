package cn.enclavekb.enclave.ime

import android.content.ComponentName
import android.os.SystemClock
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.enclavekb.enclave.ai.AiMotion
import cn.enclavekb.enclave.ai.KeyAccounts
import cn.enclavekb.enclave.aiapp.AiServices
import cn.enclavekb.enclave.ime.ai.successFrameFilter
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
        step("setUp: deploy")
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
        successFrameFilter = null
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

    /** 测到哪一步记进 logcat（CI 上实时存到主机，模拟器中途退出时看停在哪）。 */
    private fun step(what: String) = Log.i("EnclaveAiShot", what)

    private fun shot(name: String) {
        step("shot $name")
        instrumentation.waitForIdleSync()
        SystemClock.sleep(900)
        shell("screencap -p $DIR/$name.png")
    }

    private fun shots(service: EnclaveImeService, suffix: String) {
        main {
            service.model.setLayout(KeyboardLayoutSetting.QWERTY)
            service.ai.reload()
        }
        // 先截动画：还没弹出帮回键，AI 栏没滑动，润色键整颗露出来。
        if (suffix.isEmpty()) motionShots(service)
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
    }

    /**
     * 07-8：执行时的动画（照 iOS 0.98）。CI 的模拟器关了系统动画，键盘只放简化版；这几张临时打开动画再截，给 02 看
     * 流光边框、扫光、星星和停止图标、成功时的绿勾和扫光。截完关回去。
     * #202 起润色键整颗露出来后，CI 模拟器在这附近整个退出（#200 润色键被挤出屏幕外时没事），原因还在查，见 scripts/ci-emulator-watch.sh。
     */
    private fun motionShots(service: EnclaveImeService) {
        step("motion: animator scale 1")
        shell("settings put global animator_duration_scale 1")
        SystemClock.sleep(1000)
        step("motion: scene running")
        main { service.ai.debugScene("running") }
        shot("ai-21-motion-running-a")
        SystemClock.sleep(500)
        step("motion: screencap running-b")
        shell("screencap -p $DIR/ai-22-motion-running-b.png")
        successParts(service)
        step("motion: scene success")
        main { service.ai.debugScene("success") }
        shot("ai-23-motion-success-check")
        SystemClock.sleep(1700)
        step("motion: screencap success-sweep")
        shell("screencap -p $DIR/ai-24-motion-success-sweep.png")
        step("motion: scene bar")
        main { service.ai.debugScene("bar") }
        shell("settings put global animator_duration_scale 0")
        SystemClock.sleep(1000)
        step("motion: done")
    }

    /**
     * #202 查原因：润色键露在屏幕上放完整的成功动效时，CI 模拟器约 2 秒后整个退出（执行中那段没事）。
     * 成功动效一层一层单独放 3 秒，每层前后记日志；模拟器退出时看最后一行停在哪层。
     */
    private fun successParts(service: EnclaveImeService) {
        val none = AiMotion.SuccessFrame(logoAnimating = true)
        val parts = listOf<Pair<String, (AiMotion.SuccessFrame) -> AiMotion.SuccessFrame>>(
            "logo" to { f: AiMotion.SuccessFrame -> none.copy(logoScale = f.logoScale) },
            "flash" to { f: AiMotion.SuccessFrame -> none.copy(flash = f.flash) },
            "text" to { f: AiMotion.SuccessFrame -> none.copy(textAlpha = f.textAlpha, textDrop = f.textDrop) },
            "sweep" to { f: AiMotion.SuccessFrame -> none.copy(sweep = f.sweep) },
            "check" to { f: AiMotion.SuccessFrame -> none.copy(check = f.check, checkAlpha = f.checkAlpha, checkScale = f.checkScale) },
        )
        for ((name, filter) in parts) {
            successFrameFilter = filter
            step("success part $name")
            main { service.ai.debugScene("success") }
            SystemClock.sleep(3000)
            step("success part $name ok")
        }
        successFrameFilter = null
        step("success parts: all together next")
    }

    @Test
    fun screenshots() {
        step("start")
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
