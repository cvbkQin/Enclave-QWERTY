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
import cn.enclavekb.enclave.ime.keyboard.QuickPanelState
import cn.enclavekb.enclave.ime.keyboard.QuickSplit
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

    /** 配一个假的润色接口和假 Key（不发请求），让「帮回这条」出来（07-8 的截图测试也这么配）。键盘弹出时会重读。 */
    private fun aiConfig() {
        AiServices.init(context)
        runBlocking {
            AiServices.setNow("baseURL", JsonPrimitive("https://api.deepseek.com"))
            AiServices.setNow("model", JsonPrimitive("deepseek-chat"))
            AiServices.setNow("polishEnabled", null)
        }
        AiServices.secrets.set(KeyAccounts.POLISH, "sk-screenshot-placeholder")
        ConsentStore.revoke(AiServices.store)
    }

    private fun aiOn(service: EnclaveImeService) {
        aiConfig()
        main { service.ai.reload() }
    }

    private fun aiOff(service: EnclaveImeService? = null) {
        AiServices.init(context)
        AiServices.secrets.set(KeyAccounts.POLISH, null)
        runBlocking {
            AiServices.setNow("baseURL", null)
            AiServices.setNow("model", null)
            AiServices.setNow("polishEnabled", null)
        }
        service?.let { main { it.ai.dismissGate(); it.ai.reload() } }
    }

    /** 按一个键，等它处理完（耗时记了一笔）再返回（同 PinyinTypingTest）。 */
    private fun press(service: EnclaveImeService, action: KeyAction) {
        val before = service.metrics.count
        main { service.onAction(UiAction.Key(action)) }
        waitFor("按键 $action 处理完", 5_000) { (service.metrics.count > before).takeIf { it } }
    }

    private fun candidates(service: EnclaveImeService): List<String> {
        var list = emptyList<String>()
        main { list = service.uiState.candidates }
        return list
    }

    /** 打一串拼音，取候选，再删掉（不上屏）。 */
    private fun candidatesFor(service: EnclaveImeService, pinyin: String): List<String> {
        pinyin.forEach { press(service, KeyAction.Letter(it)) }
        val list = candidates(service)
        repeat(pinyin.length) { press(service, KeyAction.Backspace) }
        return list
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

    /**
     * iOS bug #49：键盘弹出后约 1 秒内复制的，iOS 原来既不自动保存、帮回键也不弹（每秒轮询的第一跳只记数）。
     * 安卓收的是复制事件（OnPrimaryClipChangedListener），没有这一秒：开着自动保存，键盘一弹出就复制，马上存下来，帮回键也亮。
     */
    @Test
    fun copyRightAfterShowIsSavedAndPending() {
        aiConfig()
        runBlocking { Prefs.edit { it[PrefKeys.clipboardAutoSave.key] = true } }
        ActivityScenario.launch(ImeTestActivity::class.java).use { scenario ->
            // 不等稳下来：一认出键盘弹出就复制。
            val service = waitFor("飞地输入法弹出") { EnclaveImeService.active?.takeIf { it.isInputViewActive } }
            val sinceShown = SystemClock.uptimeMillis() - service.inputViewStartedAt
            copy("弹出后马上复制的一句")
            val copiedAt = SystemClock.uptimeMillis()
            // 复制事件在主线程上排队，键盘刚弹出时主线程偶尔要忙两三秒（android/acceptance 里重复测过）：只是存得晚，不是没存，等 10 秒。
            // 排在它后面的这一下记下主线程多久才轮到，失败时一看就知道是晚了还是真没存。
            val mainRanAt = java.util.concurrent.atomic.AtomicLong()
            android.os.Handler(android.os.Looper.getMainLooper()).post { mainRanAt.set(SystemClock.uptimeMillis()) }
            try {
                waitFor("自动保存", 10_000) { records().takeIf { "弹出后马上复制的一句" in it } }
            } catch (e: AssertionError) {
                val queued = mainRanAt.get().let { if (it == 0L) "一直没轮到" else "${it - copiedAt} 毫秒" }
                throw AssertionError("${e.message}（弹出 $sinceShown 毫秒后复制，主线程排队 $queued），现在是 ${records()}", e)
            }
            waitFor("帮回键亮", 1_500) { service.ai.helpShowsPending.takeIf { it } }
            android.util.Log.i("ClipboardPanelTest", "弹出 $sinceShown ms 后复制，${SystemClock.uptimeMillis() - copiedAt} ms 内存下、帮回键亮")
        }
    }

    /**
     * 07 补（iOS startHelpReply）：点帮回时读到的剪贴板存进剪贴板记录、记成看过，自动保存关着也存；之后打开面板不重复存。
     * 过了发送同意卡就开始等 1.5 秒（HW1），这时取消，不发请求。
     */
    @Test
    fun helpReadIsSaved() {
        val agreed = PrivacyConsent.isAgreed()
        aiConfig()
        try {
            runBlocking { PrivacyConsent.agree().join() }
            ActivityScenario.launch(ImeTestActivity::class.java).use { scenario ->
                val service = service(scenario)
                main { service.ai.reload() }
                copy("周末有空一起吃饭吗？")
                SystemClock.sleep(300)
                instrumentation.waitForIdleSync()
                assertFalse("自动保存关着、没开面板：还没存", "周末有空一起吃饭吗？" in records())
                main { service.ai.startHelpReply() }
                assertTrue("先出发送同意卡：${service.ai.gate}", service.ai.gate is AiController.Gate.Consent)
                assertFalse("同意前不读不存", "周末有空一起吃饭吗？" in records())
                main { service.ai.acceptConsent() }
                waitFor("帮回读到的存进记录，现在是 ${records()}", 1_500) { records().takeIf { "周末有空一起吃饭吗？" in it } }
                main { service.ai.cancelHelpWait() }
                assertFalse("记成看过", service.model.quick.hasNew)
                open(service)
                assertEquals("打开面板不重复存", listOf("周末有空一起吃饭吗？"), records())
                main { service.model.closePanel() }
            }
        } finally {
            runBlocking { if (agreed) PrivacyConsent.agree().join() else PrivacyConsent.revoke().join() }
        }
    }

    /**
     * 照 iOS 方案 A（design/clipboard-autosave CA1）：剪贴板一栏露出来那一下才读。面板开着时再复制，自动保存关着就不读不存，
     * 关了面板再打开才存；剪贴板一栏收成竖条时不读，竖条上亮圆点，点竖条恢复后才存。截竖条圆点（172）。
     */
    @Test
    fun clipboardReadOnlyWhenColumnShows() {
        ActivityScenario.launch(ImeTestActivity::class.java).use { scenario ->
            val service = service(scenario)
            open(service)
            copy("面板开着时复制的")
            SystemClock.sleep(500)
            instrumentation.waitForIdleSync()
            assertFalse("面板开着、自动保存关着：不读不存，现在是 ${records()}", "面板开着时复制的" in records())
            assertTrue("看得出有新复制的", service.model.quick.hasNew)
            open(service)
            waitFor("关了再打开面板才存，现在是 ${records()}") { records().takeIf { "面板开着时复制的" in it } }

            // 剪贴板一栏收成竖条（分割线拖到最右），面板不关。
            main { service.model.quick.changeSplit(1f) }
            instrumentation.waitForIdleSync()
            copy("竖条收着时复制的")
            SystemClock.sleep(500)
            instrumentation.waitForIdleSync()
            assertFalse("竖条收着不读：${records()}", "竖条收着时复制的" in records())
            assertTrue("竖条上亮圆点", service.model.quick.dotShown)
            shot("172-quick-strip-dot")
            main { service.model.quick.changeSplit(QuickSplit.STANDARD) }
            waitFor("点竖条恢复后才存，现在是 ${records()}") { records().takeIf { "竖条收着时复制的" in it } }
            main { service.model.closePanel() }
        }
    }

    /** 长按「复制」一条记录是键盘自己写的剪贴板：开着自动保存也不挪到最前，帮回键不弹（iOS noteOwnCopy）。 */
    @Test
    fun copyingRecordIsNotNewCopy() {
        aiConfig()
        runBlocking { Prefs.edit { it[PrefKeys.clipboardAutoSave.key] = true } }
        ActivityScenario.launch(ImeTestActivity::class.java).use { scenario ->
            val service = service(scenario)
            copy("第一条记录")
            waitFor("存下第一条") { records().takeIf { "第一条记录" in it } }
            copy("第二条记录")
            waitFor("存下第二条") { records().takeIf { it.firstOrNull() == "第二条记录" } }
            waitFor("对方的话复制过来，帮回键亮") { service.ai.helpShowsPending.takeIf { it } }
            open(service)
            val first = service.model.quick.clips.first { it.text == "第一条记录" }
            main { service.model.clipAction(QuickPanelState.ClipAction.COPY, first) }
            SystemClock.sleep(800)
            instrumentation.waitForIdleSync()
            assertEquals("复制一条记录不挪到最前", listOf("第二条记录", "第一条记录"), records())
            assertFalse("剪贴板里换成键盘自己写的，帮回键收起", service.ai.helpShowsPending)
            main { service.model.closePanel() }
        }
    }

    /** iOS bug #34：App 里关掉润色，回到键盘：长按菜单里没有「帮回这条」，也不再为帮回去看复制。截关掉后的菜单（173）。 */
    @Test
    fun polishOffHidesHelpFromClip() {
        aiConfig()
        ActivityScenario.launch(ImeTestActivity::class.java).use { scenario ->
            var service = service(scenario)
            main { service.ai.reload() }
            copy("周六一起吃饭吗")
            open(service)
            val item = waitFor("记录里有这一条") { service.model.quick.clips.firstOrNull { it.text == "周六一起吃饭吗" } }
            assertTrue("润色开着：有「帮回这条」", service.model.showsHelpFor(item))
            main { service.model.closePanel() }

            // App 里关掉润色（同一个进程，设置页写的就是这个值），回到键盘（重新开始输入时重读设置）。
            runBlocking { AiServices.setNow("polishEnabled", JsonPrimitive(false)) }
            restart(scenario, InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_UNSPECIFIED)
            service = service(scenario)
            copy("周日呢")
            open(service)
            val again = waitFor("记录里有新的一条") { service.model.quick.clips.firstOrNull { it.text == "周日呢" } }
            assertFalse("关掉润色后不出「帮回这条」", service.model.showsHelpFor(again))
            assertFalse("不再为帮回去看复制", service.ai.wantsCopyEvents)
            assertFalse("帮回键不亮", service.ai.helpShowsPending)
            main { service.model.quick.menu = again.id }
            shot("173-quick-menu-polish-off")
            main {
                service.model.quick.menu = null
                service.model.closePanel()
            }
        }
    }

    /**
     * F13：收藏无简码的常用语不写常用词，也不产生全拼候选。
     * 显式添加常用词后，仍须不收键盘就能用全拼打出来。
     */
    @Test
    fun addToPhrasesTypesRightAway() {
        val text = "滇羲铎"
        try {
            ActivityScenario.launch(ImeTestActivity::class.java).use { scenario ->
                val service = service(scenario)
                assertFalse("加之前打不出来", text in candidatesFor(service, "dianxiduo"))
                copy(text)
                open(service)
                val item = waitFor("记录里有这一条") { service.model.quick.clips.firstOrNull { it.text == text } }
                val before = WordStore.words.value
                main { service.model.clipAction(QuickPanelState.ClipAction.ADD_TO_PHRASES, item) }
                waitFor("放进常用语") { WordStore.phrases.value.firstOrNull { it.text == text } }
                waitFor("新增两行提示") { service.model.toastDetail?.takeIf { it == "可在 App 里加标题和简码" } }
                assertEquals("★ 已加到常用语", service.model.toast)
                assertEquals(KeyboardPhrase(text), service.model.quick.phrases.single { it.text == text })
                main { service.model.clipAction(QuickPanelState.ClipAction.ADD_TO_PHRASES, item) }
                waitFor("重复收藏单行提示") { service.model.toast?.takeIf { it == "★ 常用语里已有这条" } }
                assertEquals(null, service.model.toastDetail)
                assertEquals(1, WordStore.phrases.value.count { it.text == text })
                assertEquals(before, WordStore.words.value)
                main { service.model.closePanel() }
                assertFalse("仅收藏常用语不能全拼出词", text in candidatesFor(service, "dianxiduo"))

                // 显式走与候选「置顶」相同的注音和常用词保存路径。
                WordStore.saveWords(checkNotNull(cn.enclavekb.enclave.words.PhraseSync.pinned(text)))
                waitFor("存进常用词") { WordStore.words.value.firstOrNull { it.text == text } }
                // 短语表在引擎线程上重写，等它写完再打。
                SystemClock.sleep(1_500)
                instrumentation.waitForIdleSync()
                val list = candidatesFor(service, "dianxiduo")
                assertTrue("不收键盘接着打就有，现在是 $list", text in list)
            }
        } finally {
            WordStore.saveWords(WordStore.words.value.filter { it.text != text })
            WordStore.savePhrases(WordStore.phrases.value.filter { it.text != text })
            waitFor("删掉测试加的词") { true.takeIf { WordStore.words.value.none { it.text == text } && WordStore.phrases.value.none { it.text == text } } }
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
