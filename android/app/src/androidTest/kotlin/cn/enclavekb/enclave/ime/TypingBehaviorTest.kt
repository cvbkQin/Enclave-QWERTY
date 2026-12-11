package cn.enclavekb.enclave.ime

import android.content.ComponentName
import android.os.SystemClock
import android.text.InputType
import android.view.inputmethod.InputMethodManager
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.enclavekb.enclave.ime.keyboard.CandidateMenuAction
import cn.enclavekb.enclave.ime.keyboard.HostField
import cn.enclavekb.enclave.logic.common.CommonWords
import cn.enclavekb.enclave.words.WordStore
import cn.enclavekb.enclave.rime.RimeDeployer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 07-4 打字行为对齐 iOS（research/android/行为对齐-打字.md）：在真的输入框里按键，看上屏和候选栏。
 * 按键直接调输入法服务的 onAction（和界面上点键同一个入口）。
 */
@RunWith(AndroidJUnit4::class)
class TypingBehaviorTest {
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

    /** 中文的键：按一个，等引擎处理完（耗时记了一笔）再返回。 */
    private fun press(service: EnclaveImeService, action: KeyAction) {
        val before = service.metrics.count
        instrumentation.runOnMainSync { service.onAction(UiAction.Key(action)) }
        waitFor("按键 $action 处理完", 5_000) { (service.metrics.count > before).takeIf { it } }
    }

    /** 英文的键：直接上屏，不经过引擎队列。 */
    private fun tap(service: EnclaveImeService, action: KeyAction) {
        instrumentation.runOnMainSync { service.onAction(UiAction.Key(action)) }
    }

    private fun text(scenario: ActivityScenario<ImeTestActivity>): String {
        var t = ""
        scenario.onActivity { t = it.editText.text.toString() }
        return t
    }

    private fun waitText(scenario: ActivityScenario<ImeTestActivity>, expected: String) {
        waitFor("输入框是「$expected」，现在是「${text(scenario)}」", 5_000) { text(scenario).takeIf { it == expected } }
    }

    private fun launch(block: (ActivityScenario<ImeTestActivity>, EnclaveImeService) -> Unit) {
        ActivityScenario.launch(ImeTestActivity::class.java).use { scenario ->
            val service = waitFor("飞地输入法弹出") { EnclaveImeService.active?.takeIf { it.isInputViewActive } }
            assertTrue("词库应已部署", !service.uiState.needsDeploy)
            // 刚弹出时系统可能紧接着再调一次 onStartInputView，稳下来再按。
            waitFor("键盘稳下来", 5_000) { (SystemClock.uptimeMillis() - service.inputViewStartedAt > 500).takeIf { it } }
            block(scenario, service)
        }
    }

    /** 连按两下空格：第一个空格换成句号，中文「。」、英文「. 」（iOS spaceKey）。 */
    @Test
    fun doubleSpaceMakesPeriod() = launch { scenario, service ->
        "nihao".forEach { press(service, KeyAction.Letter(it)) }
        press(service, KeyAction.Space)
        waitText(scenario, "你好")
        // 收起联想（开着「空格连续联想」时空格会上屏联想词）。
        press(service, KeyAction.DismissPredictions)
        press(service, KeyAction.Space)
        press(service, KeyAction.Space)
        waitText(scenario, "你好。")
        instrumentation.runOnMainSync { service.onAction(UiAction.ToggleLanguage) }
        "hi".forEach { tap(service, KeyAction.Letter(it)) }
        tap(service, KeyAction.Space)
        tap(service, KeyAction.Space)
        waitText(scenario, "你好。hi. ")
        // 隔一会儿再按：就是空格。
        SystemClock.sleep(600)
        tap(service, KeyAction.Space)
        waitText(scenario, "你好。hi.  ")
    }

    /** 打完「1+2=」候选栏给出 3，点它上屏（iOS typeSymbol 的 QuickInput.calculate）。 */
    @Test
    fun calculationResultInCandidates() = launch { scenario, service ->
        press(service, KeyAction.Number("1"))
        press(service, KeyAction.Punct("+", "+"))
        press(service, KeyAction.Number("2"))
        press(service, KeyAction.Punct("=", "="))
        waitText(scenario, "1+2=")
        waitFor("候选栏是 3，现在是 ${service.uiState.candidates}", 5_000) { service.uiState.candidates.takeIf { it == listOf("3") } }
        press(service, KeyAction.Candidate(0))
        waitText(scenario, "1+2=3")
    }

    /** 挪了光标：刚才的联想不带过去（iOS refreshHostState）。 */
    @Test
    fun movingCaretDropsPredictions() = launch { scenario, service ->
        "nihao".forEach { press(service, KeyAction.Letter(it)) }
        press(service, KeyAction.Space)
        waitText(scenario, "你好")
        SystemClock.sleep(300)
        assumeTrue("没有联想数据，这条跳过", service.uiState.candidates.isNotEmpty())
        // 过了「键盘自己刚改过」的 0.5 秒再点输入框最前面。
        SystemClock.sleep(600)
        scenario.onActivity { it.editText.setSelection(0) }
        waitFor<Boolean>("联想收起，现在是 ${service.uiState.candidates}", 5_000) { service.uiState.candidates.isEmpty().takeIf { it } }
    }

    /** 密码框里不给英文补全（安卓的输入法进得了密码框；iOS 的第三方键盘进不去，邮箱、网址框同 iOS）。 */
    @Test
    fun passwordFieldGetsNoEnglishSuggestions() = launch { scenario, service ->
        instrumentation.runOnMainSync { service.onAction(UiAction.ToggleLanguage) }
        "hel".forEach { tap(service, KeyAction.Letter(it)) }
        SystemClock.sleep(300)
        assumeTrue("没有英文词表，这条跳过", service.uiState.candidates.isNotEmpty())
        scenario.onActivity {
            it.editText.setText("")
            it.editText.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            it.getSystemService(InputMethodManager::class.java).restartInput(it.editText)
        }
        waitFor("换成密码框", 5_000) { (service.model.hostField == HostField.PASSWORD).takeIf { it } }
        "hel".forEach { tap(service, KeyAction.Letter(it)) }
        SystemClock.sleep(300)
        assertEquals(emptyList<String>(), service.uiState.candidates)
    }

    /**
     * 候选长按「置顶」：加进常用词，正在拼的不动、这个词马上排第一、标上常用词；
     * 再长按它只有「从常用词移除」，移掉后回到原来的顺序（iOS performCandidateMenu、refreshCandidatesAfterPhraseChange）。
     */
    @Test
    fun pinAndRemoveFromCandidateMenu() = launch { _, service ->
        val model = service.model
        "nihao".forEach { press(service, KeyAction.Letter(it)) }
        val before = waitFor("有候选") { model.candidates.takeIf { it.size > 3 } }
        // 两个字、拼音就是 nihao 的词（置顶后打 nihao 才排第一）。
        val index = before.indices.drop(1).firstOrNull { i ->
            before[i].length == 2 && CommonWords.containsHanzi(before[i]) && before[i] !in model.commonWordTexts
        }
        assumeTrue("候选里没有能置顶的两字词：$before", index != null)
        val word = before[index!!]
        instrumentation.runOnMainSync {
            model.showCandidateMenu(index, 0f)
            model.performCandidateMenu(CandidateMenuAction.PIN)
        }
        waitFor("「$word」排到第一，现在是 ${model.candidates.take(3)}") { model.candidates.firstOrNull()?.takeIf { it == word } }
        assertEquals("nihao", model.rawInput)
        waitFor("「$word」存进常用词") { WordStore.words.value.any { it.text == word }.takeIf { it } }
        waitFor("「$word」标成常用词") { (word in model.commonWordTexts).takeIf { it } }
        instrumentation.runOnMainSync { model.showCandidateMenu(0, 0f) }
        assertEquals(listOf(CandidateMenuAction.REMOVE_COMMON), model.candidateMenu?.actions)
        instrumentation.runOnMainSync { model.performCandidateMenu(CandidateMenuAction.REMOVE_COMMON) }
        waitFor("「$word」移出常用词") { WordStore.words.value.none { it.text == word }.takeIf { it } }
        waitFor("首选回到「${before[0]}」，现在是 ${model.candidates.take(3)}") { model.candidates.firstOrNull()?.takeIf { it == before[0] } }
        assertEquals("nihao", model.rawInput)
    }
}
