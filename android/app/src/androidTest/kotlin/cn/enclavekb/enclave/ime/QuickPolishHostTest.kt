package cn.enclavekb.enclave.ime

import android.content.ComponentName
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.enclavekb.enclave.ai.ConsentStore
import cn.enclavekb.enclave.ai.KeyAccounts
import cn.enclavekb.enclave.ai.LLMClient
import cn.enclavekb.enclave.aiapp.AiServices
import cn.enclavekb.enclave.ime.ai.AiController
import cn.enclavekb.enclave.ime.keyboard.KeyboardLayoutSetting
import cn.enclavekb.enclave.rime.RimeDeployer
import cn.enclavekb.enclave.settings.PrefKeys
import cn.enclavekb.enclave.settings.Prefs
import cn.enclavekb.enclave.settings.PrivacyConsent
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okio.buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 真机反馈（用户 12-09 04:32，0.1_9）：收起时点润色（快速模式）还是不替换输入框。
 * AiKeyboardScreenshotTest.quickPolishReplacesField 在同一个进程的输入框里测、假模型一下子回完，测不出真机的情况。
 * 这里照真机来：模型一段一段慢慢出字（3 秒左右），对方输入框换成
 * ① 另一个进程里的输入框（微信、短信那样，读写输入框都走跨进程调用）；
 * ② 同上，有字、没字切换时重新连键盘（发送键跟着有没有字变的聊天框）；
 * ③ App 自己那种 Compose 输入框（首次设置「试一试」）；
 * ④ 同进程的输入框，但字是用键盘拼音打的，打完马上点润色。
 * 每种都要：点了以后收着、在生成；生成完输入框换成结果、回答卡不展开；撤销回原文、重做回结果。失败时报出 AI 的状态和输入框里实际是什么。
 *
 * 0af29b2 上第一次跑：①③④ 都过，② 输入框最后是空的、结果只在回答卡里。原来替换是先删光再写：输入框一变空，App 重新连键盘，
 * 写的那一下落在断开的连接上被丢掉。现在一步换掉（AiHost.replaceAround：标出组字区再上屏），② 也过。
 */
@RunWith(AndroidJUnit4::class)
class QuickPolishHostTest {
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

    private fun step(what: String) = Log.i(TAG, what)

    @Before
    fun setUp() {
        assertTrue("部署失败", runBlocking { RimeDeployer(context).deploy() })
        AiServices.init(context)
        runBlocking {
            AiServices.setNow("baseURL", JsonPrimitive("https://api.deepseek.com"))
            AiServices.setNow("model", JsonPrimitive("deepseek-chat"))
            Prefs.edit { it[PrefKeys.appLanguage] = "zh" }
        }
        AiServices.secrets.set(KeyAccounts.POLISH, "sk-quick-host-placeholder")
        shell("settings put secure show_ime_with_hard_keyboard 1")
        shell("ime enable $imeId")
        shell("ime set $imeId")
        shell("mkdir -p $DIR")
    }

    @After
    fun tearDown() {
        EnclaveImeService.active?.let { s -> main { s.ai.clientFactoryForTest = null } }
        AiServices.secrets.set(KeyAccounts.POLISH, null)
        runBlocking {
            AiServices.setNow("baseURL", null)
            AiServices.setNow("model", null)
            Prefs.edit { it.remove(PrefKeys.appLanguage) }
        }
        shell("ime reset")
    }

    @Test
    fun otherProcessField() = quickPolish("other-process", ImeHostActivity.MARKER) {
        Intent(context, ImeHostActivity::class.java)
    }

    @Test
    fun sameTextWithMovedCaretStaysOnCard() = quickPolish("moved", ImeHostActivity.MARKER, moveCaret = true) {
        Intent(context, ImeHostActivity::class.java)
    }

    @Test
    fun otherProcessFieldRestartsInput() = quickPolish("restart-input", "${ImeHostActivity.MARKER}:restart") {
        Intent(context, ImeHostActivity::class.java).putExtra(ImeHostActivity.EXTRA_RESTART, true)
    }

    @Test
    fun composeField() = quickPolish("compose", ComposeHostActivity.MARKER) {
        Intent(context, ComposeHostActivity::class.java)
    }

    @Test
    fun typedWithPinyin() = quickPolish("typed", null, typed = true) {
        Intent(context, ImeTestActivity::class.java)
    }

    /**
     * 最后一个词还在拼（没选候选）就点润色：拼音先按原样上屏，AI 读到的带着它，润完照常替换，撤销回到带拼音字母的原文（iOS finishComposition）。
     * 原来拼音排进按键队列异步上屏，AI 读输入框时还没上屏：少读一段，收尾时输入框又多出这段，快速模式不替换，结果只留在回答卡里。
     */
    @Test
    fun composingPinyinCommittedBeforePolish() = quickPolish("typed-composing", null, typed = true, composing = true) {
        Intent(context, ImeTestActivity::class.java)
    }

    /**
     * T131（iOS bug #59、0.99 复审 S2）：替换完又用键盘打了字，撤销变灰，点了也不动输入框；原来按字数删，删掉新打的字和结果的后半截。
     * 把新打的字删掉（净字数回到 0、光标回到结果后面）又能撤销，撤销、重做照常。
     */
    @Test
    fun undoWaitsForCaretAfterTyping() = quickPolish("typed-undo", null, typed = true, afterReplace = ::typeThenDelete) {
        Intent(context, ImeTestActivity::class.java)
    }

    private fun typeThenDelete(service: EnclaveImeService, result: String) {
        "xiexie".forEach { press(service, KeyAction.Letter(it)) }
        press(service, KeyAction.Space)
        val typed = waitFor("拼音上屏到结果后面") { field(service).takeIf { it.length > result.length && it.startsWith(result) } }
            .removePrefix(result)
        step("typed-undo: typed「$typed」")
        waitFor("打字以后撤销变灰（${state(service)}）", 5_000) { (!service.ai.canUndo).takeIf { it } }
        main { service.ai.undo() }
        SystemClock.sleep(500)
        assertEquals("打字以后点撤销不动输入框（${state(service)}）", result + typed, field(service))
        // 普通退格优先走输入连接。保留窗口焦点与按键日志，区分输入连接删除失败和系统 DEL 回退无人接收。
        // 0.1_20（b04c8a3）上连按 6 下一个字没删、打字和读字都正常，像是模拟器跑久了熄屏、锁屏或者系统弹窗抢了焦点：删之前点亮、解锁，等输入框窗口拿到焦点。
        val focus = hostFocused()
        // 有联想时第一下删除只收起联想，按到输入框回到结果为止（多按几下兜底，不会删过头：每按一下都先看一眼）。
        // 每按一下记下输入框结果后面剩的字、组字、候选，没删回去时随失败信息一起报出来（日志尾部会被后面的测试冲掉）。
        // 每按一下还记下输入框那个窗口收到了什么键（ImeTestActivity.keyLog）、输入框和窗口有没有焦点：
        // 8e5302f 上删之前焦点在输入框窗口、屏幕亮着，6 下还是一个字没删，要分清是键没发出去、半路被丢，还是到了输入框没删。
        val trace = StringBuilder(" | 删之前 $focus ${hostViewState()}")
        ImeTestActivity.keyLog.clear()
        var presses = 0
        while (field(service) != result && presses < typed.length + 4) {
            val was = field(service)
            press(service, KeyAction.Backspace)
            runCatching { waitFor("删除生效", 1_500) { field(service).takeIf { it != was } } }
            presses++
            val keys = synchronized(ImeTestActivity.keyLog) { ImeTestActivity.keyLog.toList().also { ImeTestActivity.keyLog.clear() } }
            trace.append(" | 删除$presses→「${field(service).removePrefix(result)}」组字=${service.model.isComposing}")
                .append(" 候选=${service.uiState.candidates.take(3)} 去处=${service.ai.target} 收到=$keys")
            if (field(service) == was) trace.append(" ${hostViewState()}")
        }
        step("typed-undo:$trace")
        waitFor("删回结果（${state(service)}$trace | 删完 ${windowState()}）", 3_000) { field(service).takeIf { it == result } }
        waitFor("删掉新打的字以后又能撤销（${state(service)}）", 5_000) { service.ai.canUndo.takeIf { it } }
    }

    /** 点亮屏幕、收起锁屏，等 [ImeTestActivity] 的窗口拿到焦点（最多 5 秒）；返回当时的焦点和屏幕状态，放进失败信息。 */
    private fun hostFocused(): String {
        shell("input keyevent KEYCODE_WAKEUP")
        shell("wm dismiss-keyguard")
        runCatching { waitFor("输入框窗口有焦点", 5_000) { windowState().takeIf { "ImeTestActivity" in it.substringBefore(" 屏幕=") } } }
        return windowState()
    }

    /** 输入框那个窗口自己看：输入框有没有焦点、窗口有没有焦点、输入法连着的是不是它。 */
    private fun hostViewState(): String {
        var text = "输入框页面没开着"
        main {
            ImeTestActivity.current?.let { a ->
                val imm = a.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                text = "输入框焦点=${a.editText.isFocused} 窗口焦点=${a.hasWindowFocus()} 输入法连着=${imm.isActive(a.editText)}"
            }
        }
        return text
    }

    /** 现在哪个窗口有焦点、屏幕亮没亮（dumpsys 里的 mCurrentFocus、mWakefulness）。 */
    private fun windowState(): String {
        val focus = shell("dumpsys window displays").lineSequence().firstOrNull { "mCurrentFocus" in it }?.trim()?.substringAfter("mCurrentFocus=")
        val awake = shell("dumpsys power").lineSequence().firstOrNull { "mWakefulness=" in it }?.trim()?.substringAfter("mWakefulness=")
        return "焦点=${focus ?: "?"} 屏幕=${awake ?: "?"}"
    }

    private fun quickPolish(
        name: String,
        marker: String?,
        typed: Boolean = false,
        composing: Boolean = false,
        moveCaret: Boolean = false,
        afterReplace: ((EnclaveImeService, String) -> Unit)? = null,
        intent: () -> Intent,
    ) {
        val result = "文件我看过了，整体没问题，周五前我再把第三页的数字核对一遍。"
        val store = AiServices.store
        val endpoint = ConsentStore.endpoint("https://api.deepseek.com")!!
        val wasAgreed = PrivacyConsent.isAgreed()
        val wasConsented = ConsentStore.isConsented(store, endpoint)
        runBlocking { PrivacyConsent.agree().join() }
        waitFor("同意隐私政策") { PrivacyConsent.isAgreed().takeIf { it } }
        ConsentStore.grant(store, endpoint)
        step("$name: launch")
        context.startActivity(intent().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        // 认准连上的是这次开的输入框（marker 写在 privateImeOptions 里；打拼音那个是 ImeTestActivity，没有 marker）。
        val service = waitFor("飞地输入法连上 $name 的输入框") {
            EnclaveImeService.active?.takeIf { s ->
                val info = s.currentInputEditorInfo
                s.isInputViewActive && info?.packageName == context.packageName && info.privateImeOptions == marker
            }
        }
        try {
            main {
                service.model.setLayout(KeyboardLayoutSetting.QWERTY)
                service.ai.reload()
                service.ai.debugScene("ask")
                service.ai.debugScene("bar")
                service.ai.updateInstruction("")
                service.ai.onNewField()
                service.ai.clientFactoryForTest = { c, k, w -> LLMClient(c, k, w, http = slowModel(result)) }
            }
            waitFor("显示润色键") { service.ai.showsPolishKey.takeIf { it } }
            val source = if (typed) type(service, composing) else fill(service, "那个文件我看了一下大概没啥问题，第三页的数字我周五前再核一遍")
            step("$name: source「$source」 composing=${service.model.isComposing}")
            var started = ""
            main {
                service.ai.polishKeyTapped()
                started = "收着=${!service.ai.expanded} 生成中=${service.ai.isRunning}"
            }
            step("$name: tapped $started")
            if (moveCaret) {
                main { service.currentInputConnection?.setSelection(2, 2) }
                waitFor("同一段文字，光标挪到中间") {
                    var moved = false
                    main { moved = service.currentInputConnection?.getTextBeforeCursor(100, 0)?.length == 2 }
                    moved.takeIf { it }
                }
            }
            waitFor("润色结束（${state(service)}）", 30_000) { (!service.ai.isRunning).takeIf { it } }
            if (moveCaret) {
                assertEquals(source, field(service))
                assertEquals(result, service.ai.session?.current)
                assertTrue(service.ai.expanded)
                assertFalse(service.ai.canUndo)
                main { AiServices.clearHistory() }
                assertTrue(AiServices.history.load().isEmpty())
                assertTrue(AiServices.sessions.load() == null)
                assertTrue(service.ai.session == null)
                return
            }
            assertEquals("$name：快速替换成功应提示完成", AiController.QuickStatus.DONE, service.ai.quickStatus)
            assertEquals("$name：回答卡应保留润色结果", result, service.ai.session?.current)
            // 展开会清除未读，先核对收起时抽屉按钮实际使用的标记。
            assertFalse("$name：快速替换成功不应提示未读", service.ai.showsNewResult)
            runCatching { waitFor("输入框换成润色结果", 5_000) { field(service).takeIf { it == result } } }
            val end = state(service)
            step("$name: end $end")
            shell("screencap -p $DIR/ai-${SHOTS[name]}-quick-$name.png")
            assertEquals("$name：点了以后应收着、在生成（$end）", "收着=true 生成中=true", started)
            assertEquals("$name：生成完输入框应换成结果（$end）", result, field(service))
            assertFalse("$name：快速模式不展开回答卡（$end）", service.ai.expanded)
            afterReplace?.invoke(service, result)
            // 撤销、重做也是一下换掉（原来先删光再写，变空就重连键盘的输入框里写的那一下被丢掉）。
            main { service.ai.undo() }
            runCatching { waitFor("撤销回原文", 5_000) { field(service).takeIf { it == source } } }
            assertEquals("$name：撤销回到原文（${state(service)}）", source, field(service))
            main { service.ai.redo() }
            runCatching { waitFor("重做回结果", 5_000) { field(service).takeIf { it == result } } }
            assertEquals("$name：重做回到结果（${state(service)}）", result, field(service))
            main { service.ai.togglePanel() }
            assertTrue("$name：应能重新打开回答卡", service.ai.expanded)
            assertEquals("$name：展开后应能回看润色结果", result, service.ai.shownResultText)
        } finally {
            main {
                service.ai.clientFactoryForTest = null
                service.ai.debugScene("bar")
            }
            if (!wasConsented) ConsentStore.revoke(store)
            if (!wasAgreed) runBlocking { PrivacyConsent.revoke().join() }
        }
    }

    /** 对方输入框里光标前后的字（照键盘读：走输入法连接）。 */
    private fun field(service: EnclaveImeService): String {
        var text = ""
        main {
            val ic = service.currentInputConnection
            text = (ic?.getTextBeforeCursor(2000, 0)?.toString().orEmpty()) + (ic?.getTextAfterCursor(2000, 0)?.toString().orEmpty())
        }
        return text
    }

    private fun state(service: EnclaveImeService): String {
        val ai = service.ai
        return "展开=${ai.expanded} 生成中=${ai.isRunning} 快速=${ai.quickStatus} 替换提示=${ai.replaceNote} 用过=${ai.resultUse} " +
            "出错=${ai.errorMessage} 提示=${ai.notice} 提示卡=${ai.gate} 结果=「${ai.session?.current}」 输入框=「${field(service)}」"
    }

    /** 把对方输入框整个换成 [text]（删光再上屏，和用户改字一样走输入法连接）。 */
    private fun fill(service: EnclaveImeService, text: String): String {
        main {
            service.currentInputConnection?.deleteSurroundingText(2000, 2000)
            service.currentInputConnection?.commitText(text, 1)
        }
        return waitFor("输入框里是「$text」") { field(service).takeIf { it == text } }
    }

    /**
     * 用键盘拼音打几个词（空格上屏第一个候选），打完不等就点润色，和真机一样。
     * composing：最后一个词只打拼音不选，点润色时按原样上屏；返回的原文是上屏以后的样子（带拼音字母）。
     */
    private fun type(service: EnclaveImeService, composing: Boolean = false): String {
        main {
            service.currentInputConnection?.deleteSurroundingText(2000, 2000)
        }
        waitFor("输入框清空") { field(service).takeIf { it.isEmpty() } }
        val words = listOf("nihao", "zhege", "wenjian")
        for ((i, word) in words.withIndex()) {
            word.forEach { press(service, KeyAction.Letter(it)) }
            if (!composing || i < words.lastIndex) press(service, KeyAction.Space)
        }
        val shown = waitFor("拼音上屏") { field(service).takeIf { it.isNotEmpty() } }
        if (!composing) return shown
        assertTrue("最后一个词还在拼", service.model.isComposing)
        return shown + words.last()
    }

    private fun press(service: EnclaveImeService, action: KeyAction) {
        val before = service.metrics.count
        main { service.onAction(UiAction.Key(action)) }
        waitFor("按键 $action 处理完", 5_000) { (service.metrics.count > before).takeIf { it } }
    }

    /** 假模型：一段一段回 SSE（先回一段只有 role 的，和真接口一样），每段隔 [gapMs]，整句大约 3 秒出完。 */
    private fun slowModel(result: String, gapMs: Long = 350): okhttp3.OkHttpClient = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
        val events = listOf("data: {\"choices\":[{\"delta\":{\"role\":\"assistant\",\"content\":\"\"}}]}\n\n") +
            result.chunked(4).map { "data: {\"choices\":[{\"delta\":{\"content\":\"$it\"}}]}\n\n" } +
            "data: [DONE]\n\n"
        val source = object : okio.Source {
            var next = 0
            override fun read(sink: okio.Buffer, byteCount: Long): Long {
                if (next >= events.size) return -1
                if (next > 0) Thread.sleep(gapMs)
                val bytes = events[next++].toByteArray()
                sink.write(bytes)
                return bytes.size.toLong()
            }
            override fun timeout() = okio.Timeout.NONE
            override fun close() {}
        }.buffer()
        val body = object : okhttp3.ResponseBody() {
            override fun contentType() = "text/event-stream".toMediaType()
            override fun contentLength() = -1L
            override fun source() = source
        }
        okhttp3.Response.Builder()
            .request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1).code(200).message("OK")
            .header("Content-Type", "text/event-stream")
            .body(body)
            .build()
    }.build()

    companion object {
        const val TAG = "EnclaveQuickHost"
        const val DIR = "/data/local/tmp/enclave-shots"
        // 07 的截图号段（210 以后）。
        val SHOTS = mapOf(
            "other-process" to 213, "restart-input" to 214, "compose" to 215, "typed" to 216, "typed-undo" to 234, "typed-composing" to 235,
        )
    }
}
