package cn.enclavekb.enclave.ime

import android.content.ComponentName
import android.content.res.Configuration
import android.os.SystemClock
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.enclavekb.enclave.rime.RimeDeployer
import cn.enclavekb.enclave.settings.PrefKeys
import cn.enclavekb.enclave.settings.Prefs
import cn.enclavekb.enclave.ui.AppLanguage
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 第 63 条：系统切深浅色以后键盘要跟上。
 * 07 在模拟器上看到：系统深色时启动，键盘收着时切到浅色，再弹出来键盘还是深色（服务的配置已经是浅色，键盘窗口的还是深色）。
 *
 * App 的界面语言可以和系统不一样（AppLanguage.wrap 给服务和 Activity 换一层语言）。这层用整份配置去覆盖，
 * 深浅色、横竖屏也一起被钉在了换皮那一刻；键盘窗口第一次取资源时拿到的就是这一份，之后再也不变。
 * 模拟器系统是英文，App 语言选中文时一定会换这层皮，正好测得到。
 */
@RunWith(AndroidJUnit4::class)
class DarkModeSwitchTest {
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

    private fun isNight(config: Configuration) =
        (config.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    /** 切系统深浅色，等这个进程收到。 */
    private fun nightMode(on: Boolean) {
        shell("cmd uimode night ${if (on) "yes" else "no"}")
        waitFor("系统切到${if (on) "深色" else "浅色"}") {
            (isNight(context.applicationContext.resources.configuration) == on).takeIf { it }
        }
    }

    private fun setLanguage(tag: String) {
        runBlocking { Prefs.edit { it[PrefKeys.appLanguage] = tag } }
        waitFor("App 语言切到 $tag") { (Prefs.snapshot[PrefKeys.appLanguage] == tag).takeIf { it } }
    }

    /** 换成飞地输入法，并且让输入法服务在现在的深浅色下新建（07 是先切深色再启动的）。 */
    private fun startImeFresh() {
        shell("ime reset")
        val gone = runCatching { waitFor("旧的输入法服务销毁", 5_000) { (EnclaveImeService.active == null).takeIf { it } } }.isSuccess
        if (!gone) Log.i(TAG, "旧的输入法服务 5 秒内没销毁，接着用它")
        shell("ime enable $imeId")
        shell("ime set $imeId")
    }

    /** 等键盘弹出来；切深色会重建 Activity，键盘偶尔不自己弹出来，等的时候每 2 秒再要一次。 */
    private fun shownService(scenario: ActivityScenario<ImeTestActivity>): EnclaveImeService {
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

    /** 服务自己的配置、键盘窗口的配置、键盘画的，各是不是深色。 */
    private fun diagnose(service: EnclaveImeService): String {
        var text = ""
        instrumentation.runOnMainSync {
            val decor = service.window.window?.decorView
            text = "服务配置深色=${isNight(service.resources.configuration)}，" +
                "键盘窗口配置深色=${decor?.let { isNight(it.resources.configuration) }}，" +
                "键盘画的深色=${service.composedDark}"
        }
        Log.i(TAG, text)
        return text
    }

    /**
     * 键盘弹出后稳下来再看。新建的键盘界面先按服务自己的配置画，接着窗口重新布局，系统再把键盘窗口的配置发过来，
     * 可能又换回旧的（07 是弹出 1.5 秒后截的图）；只看一眼对的就算过，测不出来（这个测试第一次推上去就是这样）。
     * 两处都要对：键盘窗口的配置（07 日志里停在深色的那个）和键盘最后画的。
     */
    private fun expectKeyboard(service: EnclaveImeService, dark: Boolean, step: String) {
        SystemClock.sleep(1_500)
        instrumentation.waitForIdleSync()
        val settled = runCatching {
            waitFor("键盘画成${if (dark) "深色" else "浅色"}", 5_000) { (service.composedDark == dark).takeIf { it } }
        }.isSuccess
        SystemClock.sleep(1_000)
        instrumentation.waitForIdleSync()
        var windowDark: Boolean? = null
        instrumentation.runOnMainSync {
            windowDark = service.window.window?.decorView?.let { isNight(it.resources.configuration) }
        }
        val diagnosis = diagnose(service)
        assertTrue(
            "$step：键盘应是${if (dark) "深色" else "浅色"}。$diagnosis",
            settled && service.composedDark == dark && windowDark == dark,
        )
    }

    @Before
    fun setUp() {
        assertTrue("部署失败", runBlocking { RimeDeployer(context).deploy() })
        shell("settings put secure show_ime_with_hard_keyboard 1")
        setLanguage("zh")
    }

    @After
    fun tearDown() {
        runBlocking { Prefs.edit { it.remove(PrefKeys.appLanguage) } }
        shell("cmd uimode night no")
        shell("ime reset")
    }

    /** 根因：换了语言的那层皮要跟着系统切深浅色，只有语言是钉住的。 */
    @Test
    fun languageWrappedContextFollowsNightMode() {
        nightMode(true)
        val wrapped = AppLanguage.wrap(context)
        assumeTrue("这台设备的系统语言就是简体中文，不用换皮，测不到", wrapped !== context)
        assertTrue(isNight(wrapped.resources.configuration))
        nightMode(false)
        val followed = runCatching {
            waitFor("换了语言的资源跟着切浅色", 5_000) { (!isNight(wrapped.resources.configuration)).takeIf { it } }
        }.isSuccess
        assertTrue("换了语言的资源还是深色：AppLanguage.wrap 把深浅色也钉住了", followed)
        assertEquals("zh", wrapped.resources.configuration.locales[0].language)
    }

    /** 07 看到的：深色下启动，键盘收着时切浅色，再弹出来要是浅色。 */
    @Test
    fun switchToLightWhileHiddenShowsLightKeyboard() {
        nightMode(true)
        startImeFresh()
        ActivityScenario.launch(ImeTestActivity::class.java).use { scenario ->
            val service = shownService(scenario)
            expectKeyboard(service, dark = true, step = "深色下弹出")
            instrumentation.runOnMainSync { service.requestHideSelf(0) }
            waitFor("键盘收起") { (!service.isInputViewActive).takeIf { it } }

            nightMode(false)
            SystemClock.sleep(1_500)
            expectKeyboard(shownService(scenario), dark = false, step = "收着时切浅色，再弹出")
        }
    }

    /** 反过来：浅色下启动，键盘开着时切深色，键盘要能再弹出来、是深色（07 录屏时见过一次再也弹不出来）。 */
    @Test
    fun switchToDarkWhileShownComesBackDark() {
        nightMode(false)
        startImeFresh()
        ActivityScenario.launch(ImeTestActivity::class.java).use { scenario ->
            val service = shownService(scenario)
            expectKeyboard(service, dark = false, step = "浅色下弹出")

            nightMode(true)
            SystemClock.sleep(1_500)
            expectKeyboard(shownService(scenario), dark = true, step = "开着时切深色")
        }
    }

    private companion object {
        const val TAG = "EnclaveIme"
    }
}
