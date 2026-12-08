package cn.enclavekb.enclave.ime

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.os.PersistableBundle
import android.os.SystemClock
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.enclavekb.enclave.ai.ConsentStore
import cn.enclavekb.enclave.ai.KeyAccounts
import cn.enclavekb.enclave.aiapp.AiServices
import cn.enclavekb.enclave.clipboard.ClipboardRecords
import cn.enclavekb.enclave.ime.keyboard.KeysPanel
import cn.enclavekb.enclave.rime.RimeDeployer
import cn.enclavekb.enclave.settings.PrefKeys
import cn.enclavekb.enclave.settings.Prefs
import cn.enclavekb.enclave.settings.PrivacyConsent
import cn.enclavekb.enclave.ime.ai.AiController
import cn.enclavekb.enclave.words.KeyboardPhrase
import cn.enclavekb.enclave.words.WordStore
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 07-9：键盘里的剪贴板记录。三种情况（分工文档的完成标准）：复制后打开面板，记录里出现；带敏感标记的、纯数字不记；
 * 无痕输入框里不记。再加：开了自动保存，键盘显示时复制就存；点一条上屏。顺带截「常用 / 剪贴板」面板（浅色、深色）给 02 看。
 */
@RunWith(AndroidJUnit4::class)
class ClipboardPanelTest {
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

    /** 配一个假的润色接口和假 Key（不发请求），让「帮回这条」出来（07-8 的截图测试也这么配）。 */
    private fun aiOn(service: EnclaveImeService) {
        AiServices.init(context)
        runBlocking {
            AiServices.setNow("baseURL", JsonPrimitive("https://api.deepseek.com"))
            AiServices.setNow("model", JsonPrimitive("deepseek-chat"))
        }
        AiServices.secrets.set(KeyAccounts.POLISH, "sk-screenshot-placeholder")
        ConsentStore.revoke(AiServices.store)
        main { service.ai.reload() }
    }

    private fun aiOff(service: EnclaveImeService? = null) {
        AiServices.init(context)
        AiServices.secrets.set(KeyAccounts.POLISH, null)
        runBlocking {
            AiServices.setNow("baseURL", null)
            AiServices.setNow("model", null)
        }
        service?.let { main { it.ai.dismissGate(); it.ai.reload() } }
    }

    @Before
    fun setUp() {
        assertTrue("部署失败", runBlocking { RimeDeployer(context).deploy() })
        shell("settings put secure show_ime_with_hard_keyboard 1")
        shell("ime enable $imeId")
        shell("ime set $imeId")
        shell("mkdir -p $DIR")
        runBlocking {
            Prefs.edit {
                it[PrefKeys.clipboardEnabled.key] = true
                it[PrefKeys.clipboardAutoSave.key] = false
                it.remove(PrefKeys.clipboardPanelLeftAt)
                it.remove(PrefKeys.quickSplit)
                // 截中文界面给 02（模拟器系统是英文，键盘跟着 App 语言走）。
                it[PrefKeys.appLanguage] = "zh"
            }
        }
        ClipboardRecords.clear()
    }

    @After
    fun tearDown() {
        aiOff()
        shell("cmd uimode night no")
        runBlocking {
            Prefs.edit {
                it[PrefKeys.clipboardAutoSave.key] = false
                it.remove(PrefKeys.appLanguage)
            }
        }
        ClipboardRecords.clear()
        shell("ime reset")
    }

    /**
     * 等键盘弹出并稳下来：刚弹出时系统可能紧接着再调一次 onStartInputView，那会把刚打开的面板关掉
     * （startInput 里 panel = null），所以要等最后一次 onStartInputView 过去 [SETTLE_MS] 再操作。
     */
    private fun service(scenario: ActivityScenario<ImeTestActivity>): EnclaveImeService {
        var lastAsk = SystemClock.uptimeMillis()
        return waitFor("飞地输入法弹出") {
            EnclaveImeService.active?.takeIf {
                it.isInputViewActive && SystemClock.uptimeMillis() - it.inputViewStartedAt >= SETTLE_MS
            } ?: run {
                if (SystemClock.uptimeMillis() - lastAsk > 2_000) {
                    lastAsk = SystemClock.uptimeMillis()
                    scenario.onActivity { it.showKeyboard() }
                }
                null
            }
        }
    }

    private fun copy(text: String, sensitive: Boolean = false) {
        main {
            val clip = ClipData.newPlainText("test", text)
            if (sensitive) clip.description.extras = PersistableBundle().apply { putBoolean(AndroidQuickSource.EXTRA_IS_SENSITIVE, true) }
            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
        }
        // 时间戳是毫秒，两次复制隔开一点。
        SystemClock.sleep(50)
    }

    private fun open(service: EnclaveImeService) {
        main { service.model.closePanel() }
        // 打开后中途被系统的 onStartInputView 关掉的话再开一次；开着并且 200 毫秒内没被关才算开好。
        waitFor("面板打开") {
            if (service.model.panel != KeysPanel.QUICK) main { service.model.openQuickPanel() }
            instrumentation.waitForIdleSync()
            SystemClock.sleep(200)
            (service.model.panel == KeysPanel.QUICK).takeIf { it }
        }
        // 剪贴板一栏露出来以后才读（LaunchedEffect）。
        SystemClock.sleep(600)
        instrumentation.waitForIdleSync()
    }

    private fun records() = ClipboardRecords.load().map { it.text }

    private fun shot(name: String) {
        instrumentation.waitForIdleSync()
        SystemClock.sleep(700)
        shell("screencap -p $DIR/$name.png")
    }

    private fun restart(scenario: ActivityScenario<ImeTestActivity>, type: Int, options: Int) {
        scenario.onActivity {
            it.editText.inputType = type
            it.editText.imeOptions = options
            it.getSystemService(InputMethodManager::class.java).restartInput(it.editText)
        }
        SystemClock.sleep(800)
    }

    @Test
    fun copyThenOpenPanelSaves() {
        ActivityScenario.launch(ImeTestActivity::class.java).use { scenario ->
            val service = service(scenario)
            copy("下午三点在三号会议室开会")
            open(service)
            waitFor("记录里出现刚复制的，现在是 ${records()}") { records().takeIf { "下午三点在三号会议室开会" in it } }
            assertTrue(service.model.quick.clips.any { it.text == "下午三点在三号会议室开会" })

            // 点一条：上屏，面板不关。
            val item = service.model.quick.clips.first()
            main { service.model.pasteClip(item) }
            fun text(): String {
                var t = ""
                scenario.onActivity { t = it.editText.text.toString() }
                return t
            }
            waitFor("上屏，现在是「${text()}」", 5_000) { text().takeIf { it == "下午三点在三号会议室开会" } }
            assertTrue(service.model.panel == KeysPanel.QUICK)
            main { service.model.closePanel() }
        }
    }

    @Test
    fun sensitiveAndDigitsNotSaved() {
        ActivityScenario.launch(ImeTestActivity::class.java).use { scenario ->
            val service = service(scenario)
            copy("Pa55word!", sensitive = true)
            open(service)
            assertFalse("带敏感标记的不该存：${records()}", "Pa55word!" in records())
            assertTrue("留一行「点一下粘贴」", service.model.quick.showsPrompt && service.model.quick.sensitive)

            copy("482913")
            open(service)
            assertFalse("纯数字不该存：${records()}", "482913" in records())
            assertTrue(service.model.quick.sensitive)
            main { service.model.closePanel() }
        }
    }

    @Test
    fun incognitoFieldNotSaved() {
        ActivityScenario.launch(ImeTestActivity::class.java).use { scenario ->
            service(scenario)
            restart(scenario, InputType.TYPE_CLASS_TEXT, EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING)
            val service = service(scenario)
            waitFor("认出无痕输入框") { service.model.quick.privateField.takeIf { it } }
            copy("无痕窗口里复制的地址")
            open(service)
            assertFalse("无痕输入框里不该存：${records()}", "无痕窗口里复制的地址" in records())
            assertTrue(service.model.quick.showsPrompt)
            shot("43-quick-incognito")
            main { service.model.closePanel() }

            // 回到普通输入框：开了自动保存，键盘显示时复制就存（不用打开面板）。
            restart(scenario, InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_UNSPECIFIED)
            waitFor("回到普通输入框") { service(scenario).model.quick.privateField.not().takeIf { it } }
            runBlocking { Prefs.edit { it[PrefKeys.clipboardAutoSave.key] = true } }
            copy("自动保存的一段话")
            waitFor("自动保存，现在是 ${records()}", 5_000) { records().takeIf { "自动保存的一段话" in it } }
        }
    }

    /**
     * 「帮回这条」：没配接口时不出；配了以后点它，没同意隐私政策先出隐私卡（07-8 #215），同意了再出发送同意卡；
     * 两种卡出来时面板都还开着，不读剪贴板、不发请求。浅色、深色各截一张（44 隐私卡、45 发送同意卡）。
     */
    @Test
    fun helpFromClipAsksPrivacyThenConsent() {
        val agreed = PrivacyConsent.isAgreed()
        try {
            ActivityScenario.launch(ImeTestActivity::class.java).use { scenario ->
                var service = service(scenario)
                copy("周五下午能来开会吗")
                open(service)
                val item = waitFor("记录里有这一条") { service.model.quick.clips.firstOrNull { it.text == "周五下午能来开会吗" } }
                assertFalse("没配接口不出", service.model.showsHelpFor(item))
                for (dark in listOf(false, true)) {
                    val suffix = if (dark) "-dark" else ""
                    if (dark) {
                        main { service.model.closePanel() }
                        shell("cmd uimode night yes")
                        SystemClock.sleep(1500)
                        service = service(scenario)
                        open(service)
                    }
                    aiOn(service)
                    assertTrue(service.model.showsHelpFor(item))

                    runBlocking { PrivacyConsent.revoke().join() }
                    waitFor("撤回同意生效") { true.takeIf { !PrivacyConsent.isAgreed() } }
                    main { service.model.helpFromClip(item) }
                    assertEquals("没同意隐私政策先出隐私卡", AiController.Gate.Privacy, service.ai.gate)
                    assertEquals("面板不收", KeysPanel.QUICK, service.model.panel)
                    shot("170-quick-help-privacy$suffix")
                    main { service.ai.dismissGate() }

                    runBlocking { PrivacyConsent.agree().join() }
                    waitFor("同意生效") { true.takeIf { PrivacyConsent.isAgreed() } }
                    main { service.model.helpFromClip(item) }
                    assertTrue("同意了隐私政策再出发送同意卡：${service.ai.gate}", service.ai.gate is AiController.Gate.Consent)
                    assertEquals("面板不收", KeysPanel.QUICK, service.model.panel)
                    shot("171-quick-help-consent$suffix")
                    main { service.ai.dismissGate() }
                }
                aiOff(service)
                main { service.model.closePanel() }
            }
        } finally {
            runBlocking { if (agreed) PrivacyConsent.agree().join() else PrivacyConsent.revoke().join() }
        }
    }

    /** 面板截图：常用语三条、剪贴板几条（最新的标「新」）、像密码的一行；浅色、深色；再截一张长按菜单。 */
    @Test
    fun screenshots() {
        WordStore.savePhrases(
            listOf(
                KeyboardPhrase("北京市朝阳区建国路 88 号 3 单元 1201", title = "家庭地址"),
                KeyboardPhrase("enclave@example.com", title = "邮箱"),
                KeyboardPhrase("收到，我晚点回复你"),
            ),
        )
        waitFor("常用语存好") { WordStore.phrases.value.takeIf { it.size == 3 } }
        ActivityScenario.launch(ImeTestActivity::class.java).use { scenario ->
            var service = service(scenario)
            for (text in listOf("明天上午十点的会改到下午两点", "https://enclavekb.cn/privacy", "好的，周五见")) {
                copy(text)
                open(service)
            }
            main { service.model.closePanel() }
            SystemClock.sleep(1100)
            copy("这是刚复制的一段话，打开面板时存成第一条")
            open(service)
            shot("40-quick")
            // 长按菜单：配了润色接口才有绿色的「帮回这条」；链接不出。
            aiOn(service)
            main {
                val clips = service.model.quick.clips
                assertTrue(service.model.showsHelpFor(clips.first { it.text == "好的，周五见" }))
                assertFalse(service.model.showsHelpFor(clips.first { it.text.startsWith("https://") }))
                service.model.quick.menu = clips.getOrNull(1)?.id
            }
            shot("41-quick-menu")
            main { service.model.quick.menu = null }
            aiOff(service)
            copy("Pa55word!", sensitive = true)
            open(service)
            shot("42-quick-sensitive")
            main { service.model.closePanel() }

            shell("cmd uimode night yes")
            SystemClock.sleep(1500)
            service = service(scenario)
            open(service)
            shot("40-quick-dark")
            aiOn(service)
            main { service.model.quick.menu = service.model.quick.clips.getOrNull(1)?.id }
            shot("41-quick-menu-dark")
            main {
                service.model.quick.menu = null
                service.model.closePanel()
            }
            aiOff(service)
        }
        WordStore.savePhrases(emptyList())
    }

    companion object {
        const val DIR = "/data/local/tmp/enclave-shots"
        const val SETTLE_MS = 500L
    }
}
