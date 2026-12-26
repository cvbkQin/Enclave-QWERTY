package cn.enclavekb.enclave.ime

import android.content.ComponentName
import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.enclavekb.enclave.MainActivity
import cn.enclavekb.enclave.ime.keyboard.KeyKind
import cn.enclavekb.enclave.ime.keyboard.KeyboardLayoutSetting
import cn.enclavekb.enclave.logic.pinyin.DoublePinyin
import cn.enclavekb.enclave.logic.pinyin.DoublePinyinPracticeLevel
import cn.enclavekb.enclave.logic.pinyin.DoublePinyinPracticeState
import cn.enclavekb.enclave.logic.pinyin.DoublePinyinPracticeStore
import cn.enclavekb.enclave.rime.RimeDeployer
import cn.enclavekb.enclave.settings.DataStoreKeyValueStore
import cn.enclavekb.enclave.settings.PrefKeys
import cn.enclavekb.enclave.settings.Prefs
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 07-4：App 的双拼练习（iOS DoublePinyinPracticeView + 键盘的 practiceActive）。真部署小鹤双拼，打开练一组的页面，
 * 飞地键盘认出练习框：字母不进拼音引擎、原样交给练习页；「跟着按键变」看框里已经按对的键；老按错的韵母在提示里排前、写深。
 * 按错一下、离开页面以后这一组记进练习记录。浅色、深色各截一组（存到 /data/local/tmp/enclave-shots/，CI 拉下来给 02）。
 */
@RunWith(AndroidJUnit4::class)
class DoublePinyinPracticeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val imeId = ComponentName(context, EnclaveImeService::class.java).flattenToShortString()
    private val store = DoublePinyinPracticeStore(DataStoreKeyValueStore)
    private val storeKey = stringPreferencesKey(DoublePinyinPracticeStore.KEY)

    /** 练习前的记录：没练过，只有几个老按错的（l 上的 iang 最多）。 */
    private val seed = DoublePinyinPracticeState(mistakes = mapOf("l|iang" to 5, "k|ing" to 3, "v|zh" to 2))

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
        runBlocking { Prefs.edit { it[PrefKeys.appLanguage] = "zh" } }
        shell("settings put secure show_ime_with_hard_keyboard 1")
        shell("ime enable $imeId")
        shell("ime set $imeId")
        shell("mkdir -p $DIR")
    }

    @After
    fun tearDown() {
        runBlocking {
            Prefs.edit {
                it.remove(PrefKeys.appLanguage)
                it.remove(storeKey)
            }
            Prefs.updateSettings { it.with("doublePinyinHintMode", null) }
        }
        deployDoublePinyin(null)
        shell("cmd uimode night no")
        shell("ime reset")
    }

    /** 改双拼设置后 App 自己 0.8 秒后重新部署：等它部署完（同 KeyboardScreenshotTest.deployDoublePinyin）。 */
    private fun deployDoublePinyin(id: String?) {
        runBlocking { Prefs.updateSettings { it.with("doublePinyin", id) } }
        val deployer = RimeDeployer(context)
        waitFor("按双拼设置（$id）重新部署好", 60_000) {
            deployer.deployedVersion?.takeIf { version -> DoublePinyin.fromVersion(version)?.id == id && version == deployer.targetVersion }
        }
    }

    private fun resetPractice() {
        val text = seed.encode()
        runBlocking { Prefs.edit { it[storeKey] = text } }
        waitFor("练习记录换成练习前的") { (Prefs.snapshot[storeKey] == text).takeIf { it } }
    }

    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)

    /** 键盘弹到练习框上：等的时候每 2 秒再要一次（刚启动时窗口还没拿到焦点，第一次可能不弹）。 */
    private fun service(scenario: ActivityScenario<MainActivity>): EnclaveImeService {
        var lastAsk = SystemClock.uptimeMillis()
        return waitFor("飞地输入法弹到练习框上", 30_000) {
            EnclaveImeService.active?.takeIf { it.isInputViewActive && it.model.practiceField } ?: run {
                if (SystemClock.uptimeMillis() - lastAsk > 2_000) {
                    lastAsk = SystemClock.uptimeMillis()
                    scenario.onActivity { activity ->
                        findEditText(activity.window.decorView)?.let { field ->
                            field.requestFocus()
                            activity.getSystemService(InputMethodManager::class.java).showSoftInput(field, 0)
                        }
                    }
                }
                null
            }
        }
    }

    /** 按一个字母键（和键盘界面上点一样走服务的 onAction）。 */
    private fun press(service: EnclaveImeService, letter: Char) = main { service.onAction(UiAction.Key(KeyAction.Letter(letter))) }

    private fun shot(name: String, settleMs: Long = 700) {
        instrumentation.waitForIdleSync()
        SystemClock.sleep(settleMs)
        shell("screencap -p $DIR/$name.png")
    }

    @Test
    fun practiceTyping() {
        deployDoublePinyin("flypy")
        runBlocking { Prefs.updateSettings { it.with("doublePinyinHintMode", "dynamic") } }
        waitFor("提示档位写好") { (Prefs.settings.value.string("doublePinyinHintMode") == "dynamic").takeIf { it } }
        for (suffix in listOf("", "-dark")) {
            shell("cmd uimode night ${if (suffix.isEmpty()) "no" else "yes"}")
            SystemClock.sleep(1500)
            resetPractice()
            val intent = Intent(context, MainActivity::class.java).putExtra("enclave.route", "DoublePinyinPracticeSession")
            ActivityScenario.launch<MainActivity>(intent).use { scenario -> practiceShots(scenario, service(scenario), suffix) }
            // 等键盘从关掉的页面上收起来（最多 10 秒，收不起来也接着走），下一轮才不会拿到上一个练习框的状态。
            val hideBy = SystemClock.uptimeMillis() + 10_000
            while (EnclaveImeService.active?.isInputViewActive == true && SystemClock.uptimeMillis() < hideBy) SystemClock.sleep(50)
            // 离开练习页：按过的这一组记进练习记录（iOS onDisappear）。「的」按错过一下，下次先出；「了」一下没错，算练会了。
            val saved = waitFor("离开时记下这一组") { store.load().takeIf { it.sessions.isNotEmpty() } }
            val session = saved.sessions.single()
            assertEquals(DoublePinyinPracticeLevel.BASIC, session.level)
            assertEquals("这组按了 d k e l e 五下", 5, session.keys)
            assertEquals(1, session.wrong)
            assertEquals(listOf("的"), saved.missed[DoublePinyinPracticeLevel.BASIC])
            assertEquals(listOf("了"), saved.mastered[DoublePinyinPracticeLevel.BASIC])
            assertEquals("按错的记在该按的键上", 1, saved.mistakes["e|e"])
            assertEquals(5, saved.mistakes["l|iang"])
        }
    }

    private fun practiceShots(scenario: ActivityScenario<MainActivity>, service: EnclaveImeService, suffix: String) {
        val m = service.model
        // 前面的测试可能留在英文、九宫格。
        main {
            if (!m.chinese) m.perform(KeyKind.ToggleChinese)
            m.setLayout(KeyboardLayoutSetting.QWERTY)
        }
        assertTrue("双拼、全键盘中文、练习框：算在练习", m.practiceActive)
        assertEquals("老按错的前三个", setOf("iang", "ing", "zh"), m.doublePinyinWeakUnits)
        assertEquals(DoublePinyin.HintPhase.Initial, m.keyHintPhase)
        // 第一组按常用程度出：先是「的 de」，小鹤双拼按 d e。
        shot("50-practice-initial$suffix")
        press(service, 'd')
        waitFor("练习框里是按对的 d") { (m.practiceTyped == "d").takeIf { it } }
        assertFalse("字母没进拼音引擎", m.isComposing)
        assertEquals(DoublePinyin.HintPhase.Final('d'), m.keyHintPhase)
        shot("51-practice-final$suffix")
        // 按错：k 是 ing（dk = ding），红格写 k，一秒后清掉；框里还是 d。
        press(service, 'k')
        shot("52-practice-wrong$suffix", settleMs = 250)
        assertEquals("d", m.practiceTyped)
        SystemClock.sleep(1200)
        press(service, 'e')
        waitFor("「的」按完，框里清空") { m.practiceTyped.isEmpty().takeIf { it } }
        // 「了 le」：按了 l，l 键上老按错的 iang 排前、写深。
        press(service, 'l')
        waitFor("练习框里是 l") { (m.practiceTyped == "l").takeIf { it } }
        assertEquals(setOf("iang", "ing", "zh"), m.keyHintWeak)
        shot("53-practice-weak$suffix")
        press(service, 'e')
        waitFor("「了」按完") { m.practiceTyped.isEmpty().takeIf { it } }
        assertFalse(m.isComposing)
        // 练习框嵌在 Compose 里（AndroidView），焦点在 Compose 的视图上，findFocus 找不到它：顺着视图树找。
        var text: String? = null
        scenario.onActivity { activity -> text = findEditText(activity.window.decorView)?.text?.toString() }
        assertEquals("练习框里不留字母", "", text)
    }

    private fun findEditText(view: View): EditText? = when (view) {
        is EditText -> view
        is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { findEditText(view.getChildAt(it)) }
        else -> null
    }

    companion object {
        const val DIR = "/data/local/tmp/enclave-shots"
    }
}
