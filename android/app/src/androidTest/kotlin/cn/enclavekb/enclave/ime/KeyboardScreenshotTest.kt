package cn.enclavekb.enclave.ime

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.pm.ActivityInfo
import android.graphics.Rect
import android.os.SystemClock
import android.util.Log
import android.text.InputType
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.enclavekb.enclave.ime.keyboard.HostReturn
import cn.enclavekb.enclave.ime.keyboard.KeyKind
import cn.enclavekb.enclave.ime.keyboard.KeyLayer
import cn.enclavekb.enclave.ime.keyboard.KeyboardLayoutSetting
import cn.enclavekb.enclave.ime.keyboard.KeysPanel
import cn.enclavekb.enclave.ime.keyboard.PinyinDisplay
import cn.enclavekb.enclave.rime.RimeDeployer
import cn.enclavekb.enclave.settings.PrefKeys
import cn.enclavekb.enclave.settings.Prefs
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 07-4：键盘各页、各面板的截图（浅色、深色、横屏），存到模拟器的 /data/local/tmp/enclave-shots/，CI 拉下来作为产物上传，
 * 给 02 和用户看样式。顺带验证九宫格方案能打字（64426 → 你好）、选拼音、输入框类型切页。
 */
@RunWith(AndroidJUnit4::class)
class KeyboardScreenshotTest {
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
        // 默认截中文界面（模拟器系统是英文）；三语那组自己切。
        setLanguage("zh")
        shell("settings put secure show_ime_with_hard_keyboard 1")
        shell("ime enable $imeId")
        shell("ime set $imeId")
        shell("mkdir -p $DIR")
    }

    @After
    fun tearDown() {
        runBlocking { Prefs.edit { it.remove(PrefKeys.appLanguage) } }
        shell("cmd uimode night no")
        shell("ime reset")
    }

    private fun service() = waitFor("飞地输入法弹出") { EnclaveImeService.active?.takeIf { it.isInputViewActive } }

    /** 转屏、切深色会重建 Activity，键盘偶尔不自己弹出来：等的时候每 2 秒再要一次。 */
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

    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)

    /** 按一个键，等引擎处理完。 */
    private fun press(service: EnclaveImeService, action: KeyAction) {
        val before = service.metrics.count
        main { service.onAction(UiAction.Key(action)) }
        waitFor("按键 $action 处理完", 5_000) { (service.metrics.count > before).takeIf { it } }
    }

    private fun shot(name: String) {
        instrumentation.waitForIdleSync()
        SystemClock.sleep(700)
        shell("screencap -p $DIR/$name.png")
    }

    /** 回到干净的状态：清掉正在拼的，关面板、弹出层，回字母页。 */
    private fun reset(service: EnclaveImeService, layout: KeyboardLayoutSetting = KeyboardLayoutSetting.QWERTY) {
        main {
            val m = service.model
            if (!m.chinese) m.perform(KeyKind.ToggleChinese)
            service.onAction(UiAction.Key(KeyAction.ClearComposition))
            m.cancelPopup()
            m.dismissCandidateMenu()
            m.closeCandidateUndo()
            m.closePanel()
            m.setLayout(layout)
            m.setDisplay(PinyinDisplay.ROW)
            m.switchLayer(KeyLayer.LETTERS)
            m.shift = ShiftState.OFF
            m.hostReturn = HostReturn.DEFAULT
            for (key in m.layout.keys) m.keyReleased(key.id)
        }
        waitFor("清掉正在拼的") { (!service.model.isComposing).takeIf { it } }
        SystemClock.sleep(300)
    }

    private fun shots(service: EnclaveImeService, suffix: String) {
        val m = service.model
        reset(service)
        shot("01-qwerty$suffix")

        "nihao".forEach { press(service, KeyAction.Letter(it)) }
        shot("02-qwerty-composing$suffix")
        main { m.toggleCandidates() }
        shot("03-candidates-expanded$suffix")
        // 07-4 候选长按（iOS CL1、CL4）：第二个词上弹「删除 | 置顶」气泡；删了以后的撤销条（不真删，直接给撤销条，免得动词库）。
        main { m.toggleCandidates() }
        main {
            val bar = m.candidateBarBounds!!
            m.showCandidateMenu(1, bar.left + bar.width * 0.3f)
        }
        shot("190-candidate-menu$suffix")
        main {
            val word = m.candidateMenu!!.word
            m.dismissCandidateMenu()
            m.apply(InputOutput(preedit = m.composition, candidates = m.candidates.filter { it != word }, raw = m.rawInput,
                deleted = DeletedCandidate(word, word, m.rawInput, restored = false)))
        }
        shot("191-candidate-undo$suffix")

        // 07：按键区顶上的小提示（C2，iOS KeysToast）：一行的「已复制」和两行的「已加到常用语」。等提示消失后再往下截。
        reset(service)
        main { m.showToast("已复制") }
        shot("210-toast-copied$suffix")
        SystemClock.sleep(2500)
        main { m.showPhraseSaved(added = true) }
        shot("211-toast-long$suffix")
        SystemClock.sleep(2500)

        reset(service)
        main { m.keyPressed(m.layout.keys.first { it.id == "g" }, false) }
        shot("04-bubble$suffix")
        reset(service)
        main {
            val u = m.layout.keys.first { it.id == "u" }
            m.showPopup(u, u.cap.midX, u.cap.midY, true)
        }
        shot("05-alternates$suffix")

        reset(service)
        main { m.switchLayer(KeyLayer.NUMBERS) }
        shot("06-numbers$suffix")
        main { m.switchLayer(KeyLayer.SYMBOLS) }
        shot("07-symbols$suffix")

        reset(service)
        main {
            m.perform(KeyKind.ToggleChinese)
            m.hostReturn = HostReturn.SEND
            m.shift = ShiftState.ONCE
        }
        shot("08-english-send$suffix")
        main { m.switchLayer(KeyLayer.NUMBERS) }
        shot("09-english-numbers$suffix")

        reset(service, KeyboardLayoutSetting.NINE_KEY)
        shot("10-nine$suffix")
        "64426".forEach { press(service, KeyAction.Raw(it)) }
        shot("11-nine-composing$suffix")
        main { m.setDisplay(PinyinDisplay.SIDE) }
        shot("12-nine-side-pinyin$suffix")
        reset(service, KeyboardLayoutSetting.NINE_KEY)
        main {
            val key = m.layout.keys.first { it.id == "n5" }
            m.showPopup(key, key.cap.midX, key.cap.midY, true)
            m.movePopup(key.cap.midX, key.cap.midY - 30)
        }
        shot("13-nine-cross$suffix")
        reset(service, KeyboardLayoutSetting.NINE_KEY)
        main { m.switchLayer(KeyLayer.DIGITS) }
        shot("14-digits$suffix")
        main { m.perform(KeyKind.DigitsMore) }
        shot("15-digits-more$suffix")

        reset(service)
        main { m.openPanel(KeysPanel.EMOJI) }
        SystemClock.sleep(1500)
        shot("16-emoji$suffix")
        main { m.openPanel(KeysPanel.KAOMOJI) }
        shot("17-kaomoji$suffix")

        reset(service)
        main { m.showLayoutMenu(m.layout.keys.first { it.id == "chinese" }) }
        shot("18-layout-menu$suffix")
        reset(service)
    }

    /** T153：只查测试输入法的读屏树，入口消失时不能还留着焦点或占位。 */
    private fun imeNodes(): List<AccessibilityNodeInfo> {
        // 同一窗口内由工具栏切到联想再切回，节点 ID 会更换。每次按当前树核对。
        val automation = instrumentation.uiAutomation
        if (android.os.Build.VERSION.SDK_INT >= 34) automation.clearCache()
        val nodes = mutableListOf<AccessibilityNodeInfo>()
        fun visit(node: AccessibilityNodeInfo) {
            if (node.isVisibleToUser) nodes.add(node)
            for (i in 0 until node.childCount) node.getChild(i)?.let { visit(it) }
        }
        automation.windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
            ?.root?.takeIf { it.packageName == context.packageName }?.let { visit(it) }
        return nodes
    }

    @Test
    fun predictionsReplaceTheEntryAndCancelTheHeldTap() {
        val automation = instrumentation.uiAutomation
        val info = checkNotNull(automation.serviceInfo)
        val originalFlags = info.flags
        try {
            info.flags = originalFlags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            automation.serviceInfo = info
            ActivityScenario.launch(ImeTestActivity::class.java).use { scenario ->
                val service = service(scenario)
                reset(service)
                val model = service.model
                val entry = "常用语和剪贴板"
                fun toolbar(): AccessibilityNodeInfo = try {
                    waitFor("工具栏上有一个入口和话筒") {
                        val nodes = imeNodes()
                        nodes.singleOrNull { it.contentDescription?.toString() == entry }
                            ?.takeIf { it.isClickable && nodes.any { n -> n.contentDescription?.toString() == "按住说话" } }
                    }
                } catch (error: AssertionError) {
                    val nodes = imeNodes()
                    val entries = nodes.filter { it.contentDescription?.toString() == entry }
                    val mic = nodes.count { it.contentDescription?.toString() == "按住说话" }
                    shot("195-t153-toolbar-failure")
                    throw AssertionError("入口=${entries.size} 可点=${entries.count { it.isClickable }} 话筒=$mic " +
                        "模型允许=${model.showsQuickEntry} 联想数=${model.predictions.size}", error)
                }
                fun suggestions(first: String) = waitFor("联想栏取代工具栏并显示本次首项") {
                    val nodes = imeNodes()
                    nodes.takeIf { it.any { n -> n.contentDescription?.toString() == "收起联想" } &&
                        it.any { n -> n.text?.toString() == first } &&
                        it.none { n -> n.contentDescription?.toString() == entry } }
                }
                fun bounds(node: AccessibilityNodeInfo) = Rect().also { node.getBoundsInScreen(it) }
                val button = bounds(toolbar())
                val opened = model.quick.opened
                val down = SystemClock.uptimeMillis()
                fun pointer(action: Int) {
                    val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                        button.exactCenterX(), button.exactCenterY(), 0)
                    event.source = InputDevice.SOURCE_TOUCHSCREEN
                    try { assertTrue(automation.injectInputEvent(event, true)) } finally { event.recycle() }
                }
                pointer(MotionEvent.ACTION_DOWN)
                try {
                    main { model.predictions = listOf("example", "examples") }
                    suggestions("example")
                    main {
                        model.predictions = emptyList()
                        assertTrue("松手前工具栏应已允许入口", model.showsQuickEntry)
                        assertTrue("入口按压不能启动话筒", !model.holdingMic)
                    }
                    instrumentation.waitForIdleSync()
                    toolbar()
                } finally { pointer(MotionEvent.ACTION_UP) }
                instrumentation.waitForIdleSync()
                assertEquals(opened, model.quick.opened)
                assertEquals(null, model.panel)

                val words = List(24) { "示例${it + 1}" }
                fun showWords(): List<AccessibilityNodeInfo> {
                    // 走算式候选的同一条通路，引擎和界面必须持有同一组词。
                    main { service.onAction(UiAction.Key(KeyAction.ShowPredictions(words))) }
                    waitFor("引擎已提供测试联想") { model.predictions.takeIf { it == words } }
                    return suggestions(words.first())
                }
                val nodes = showWords()
                val strip = bounds(nodes.single { it.contentDescription?.toString() == "联想" })
                val close = bounds(nodes.single { it.contentDescription?.toString() == "收起联想" })
                assertTrue(nodes.any { it.text?.toString() == words.first() })
                assertTrue("原入口位置已归联想栏", strip.contains(button.centerX(), button.centerY()))
                val density = context.resources.displayMetrics.density
                assertTrue("右侧只留分隔线", close.left - strip.right in 0..(2 * density).toInt())
                assertEquals("关闭键保留 54 dp", 54f, close.width() / density, 1f)
                shot("192-t153-predictions")
                val y = strip.centerY()
                shell("input swipe ${button.centerX()} $y ${strip.left + strip.width() / 6} $y 350")
                waitFor("联想横滑后首项移出可见范围") {
                    val visible = imeNodes().mapNotNull { it.text?.toString() }
                    true.takeIf { words.first() !in visible && words.any { it in visible } }
                }
                shell("input tap ${close.centerX()} ${close.centerY()}")
                toolbar()
                assertTrue(model.predictions.isEmpty())
                assertEquals(opened, model.quick.opened)
                assertEquals(null, model.panel)
                scenario.onActivity {
                    assertEquals("", it.editText.text.toString())
                    assertEquals(0, it.editText.selectionStart)
                    assertEquals(0, it.editText.selectionEnd)
                }
                shot("193-t153-toolbar")

                // 从原按钮内、与可见候选文字实际交叠最宽的位置点选，核对宿主上屏的具体词。
                val target = showWords().mapNotNull { node ->
                    val word = node.text?.toString() ?: return@mapNotNull null
                    if (word !in words) return@mapNotNull null
                    val overlap = bounds(node)
                    if (overlap.intersect(button)) word to overlap else null
                }.maxByOrNull { it.second.width() }
                val (expected, hit) = checkNotNull(target) { "原入口位置应有可点选的联想词" }
                assertTrue(hit.width() >= 4 * density)
                shell("input tap ${hit.centerX()} ${hit.centerY()}")
                waitFor("点原入口应上屏对应的联想词") {
                    var matches = false
                    scenario.onActivity { matches = it.editText.text.toString() == expected }
                    matches.takeIf { it }
                }
                assertEquals(opened, model.quick.opened)
                assertEquals(null, model.panel)
                shot("194-t153-selected")
            }
        } finally {
            info.flags = originalFlags
            automation.serviceInfo = info
        }
    }

    @Test
    fun screenshots() {
        ActivityScenario.launch(ImeTestActivity::class.java).use { scenario ->
            shots(service(), "")
            shell("cmd uimode night yes")
            SystemClock.sleep(1500)
            shots(service(scenario), "-dark")
            shell("cmd uimode night no")
            scenario.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
            SystemClock.sleep(2500)
            landscapeShots(scenario, "")
            shell("cmd uimode night yes")
            SystemClock.sleep(1500)
            landscapeShots(scenario, "-dark")
            shell("cmd uimode night no")
        }
    }

    private fun landscapeShots(scenario: ActivityScenario<ImeTestActivity>, suffix: String) {
        val service = service(scenario)
        val m = service.model
        waitFor("横屏") { m.landscape.takeIf { it } }
        reset(service)
        shot("20-landscape$suffix")
        "nihao".forEach { press(service, KeyAction.Letter(it)) }
        shot("22-landscape-composing$suffix")
        main { m.toggleSegmentMenu() }
        shot("23-landscape-segment-menu$suffix")
        reset(service, KeyboardLayoutSetting.NINE_KEY)
        shot("24-landscape-nine$suffix")
        "64426".forEach { press(service, KeyAction.Raw(it)) }
        shot("21-landscape-nine-composing$suffix")
        reset(service)
    }

    private fun setLanguage(tag: String) {
        runBlocking { Prefs.edit { it[PrefKeys.appLanguage] = tag } }
        waitFor("App 语言切到 $tag") { (Prefs.snapshot[PrefKeys.appLanguage] == tag).takeIf { it } }
    }

    /** 换了 App 语言：重启输入，键盘重新取资源，等它真的换成这个语言。 */
    private fun switchLanguage(scenario: ActivityScenario<ImeTestActivity>, tag: String): EnclaveImeService {
        setLanguage(tag)
        scenario.onActivity { it.getSystemService(InputMethodManager::class.java).restartInput(it.editText) }
        val service = service(scenario)
        waitFor("键盘界面换成 $tag") { (service.resources.configuration.locales[0].language == tag).takeIf { it } }
        SystemClock.sleep(500)
        return service
    }

    /** 07-4 三语：英文、日文各一组（浅色、深色），看键盘上的提示、面板、菜单。 */
    private fun languageShots(service: EnclaveImeService, prefix: String) {
        val m = service.model
        reset(service)
        shot("$prefix-01-qwerty")
        "nihao".forEach { press(service, KeyAction.Letter(it)) }
        shot("$prefix-02-composing")
        reset(service)
        main { m.showLayoutMenu(m.layout.keys.first { it.id == "chinese" }) }
        shot("$prefix-03-layout-menu")
        reset(service)
        main { m.openPanel(KeysPanel.EMOJI) }
        SystemClock.sleep(1500)
        shot("$prefix-04-emoji")
        main { m.openPanel(KeysPanel.KAOMOJI) }
        shot("$prefix-05-kaomoji")
        reset(service)
        main { m.openPanel(KeysPanel.QUICK) }
        SystemClock.sleep(800)
        shot("$prefix-06-quick")
        reset(service, KeyboardLayoutSetting.NINE_KEY)
        "64426".forEach { press(service, KeyAction.Raw(it)) }
        shot("$prefix-07-nine-composing")
        reset(service)
    }

    @Test
    fun languageScreenshots() {
        ActivityScenario.launch(ImeTestActivity::class.java).use { scenario ->
            service(scenario)
            for (tag in listOf("en", "ja")) {
                languageShots(switchLanguage(scenario, tag), "30-$tag")
                shell("cmd uimode night yes")
                SystemClock.sleep(1500)
                languageShots(switchLanguage(scenario, tag), "30-$tag-dark")
                shell("cmd uimode night no")
                SystemClock.sleep(1500)
            }
        }
    }

    /**
     * 改双拼设置，键盘下次弹出时按部署好的方案。null 是全拼。
     * 改了双拼 App 自己会在 0.8 秒后重新部署（EnclaveApplication 盯着模糊拼音、双拼）：等它部署完，不自己再部署一次——
     * 两次撞上时后一次先删掉版本文件，键盘正好这时弹出就读不到方案（第一次 CI 就撞上了）。
     */
    private fun deployDoublePinyin(id: String?) {
        runBlocking { Prefs.updateSettings { it.with("doublePinyin", id) } }
        val deployer = RimeDeployer(context)
        waitFor("按双拼设置（$id）重新部署好", 60_000) {
            deployer.deployedVersion?.takeIf { version ->
                cn.enclavekb.enclave.logic.pinyin.DoublePinyin.fromVersion(version)?.id == id && version == deployer.targetVersion
            }
        }
    }

    /** 键上的双拼提示档位（设置页写 settings.v1，键盘重读）。 */
    private fun setHintMode(service: EnclaveImeService, mode: String?) {
        runBlocking { Prefs.updateSettings { it.with("doublePinyinHintMode", mode) } }
        waitFor("提示档位写好") { (Prefs.settings.value.string("doublePinyinHintMode") == mode).takeIf { it } }
        main { service.model.reloadSettings() }
    }

    /**
     * 07-4 双拼（照 iOS 0.98）：真部署小鹤双拼，nihc → 你好。截键上的提示（固定、跟着按键变）、拼音行
     * （全拼放在浅键帽里、按的键、方案名、第一次的提示、拼不成的标红），点全拼上屏 nihao。
     */
    @Test
    fun doublePinyinScreenshots() {
        deployDoublePinyin("flypy")
        try {
            ActivityScenario.launch(ImeTestActivity::class.java).use { scenario ->
                doublePinyinShots(scenario, service(scenario), "")
                shell("cmd uimode night yes")
                SystemClock.sleep(1500)
                doublePinyinShots(scenario, service(scenario), "-dark")
                shell("cmd uimode night no")
                SystemClock.sleep(1500)
                scenario.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
                SystemClock.sleep(2500)
                val service = service(scenario)
                waitFor("横屏") { service.model.landscape.takeIf { it } }
                reset(service)
                shot("47-dp-landscape")
                setHintMode(service, "dynamic")
                press(service, KeyAction.Letter('n'))
                shot("48-dp-landscape-dynamic")
                reset(service)
                // 横屏候选栏最左边的拼音键：双拼没有别的切法，点了上屏全拼；拼不成的两个键标红。
                setHintMode(service, null)
                "nihcfk".forEach { press(service, KeyAction.Letter(it)) }
                assertTrue("双拼没有别的切法", service.model.pinyinSegmentations.isEmpty())
                assertTrue("拼音键能点上屏全拼", service.model.canCommitFullPinyin)
                shot("49-dp-landscape-bad-pair")
                reset(service)
            }
        } finally {
            runBlocking { Prefs.updateSettings { it.with("doublePinyinHintMode", null) } }
            deployDoublePinyin(null)
        }
    }

    private fun doublePinyinShots(scenario: ActivityScenario<ImeTestActivity>, service: EnclaveImeService, suffix: String) {
        val m = service.model
        setHintMode(service, null)
        reset(service)
        assertEquals("键盘按部署的双拼方案", "flypy", m.doublePinyin?.id)
        assertEquals("固定档写提示", "flypy", m.keyHintScheme?.id)
        shot("40-dp-fixed$suffix")
        "nihc".forEach { press(service, KeyAction.Letter(it)) }
        assertEquals("小鹤双拼 nihc", "你好", m.candidates.firstOrNull())
        main { m.showsFullPinyinTip = true }
        shot("41-dp-composing-tip$suffix")
        main { m.showsFullPinyinTip = false }
        shot("42-dp-composing$suffix")
        // 点全拼：上屏 nihao（不上屏汉字）。
        fun text(): String {
            var t = ""
            scenario.onActivity { t = it.editText.text.toString() }
            return t
        }
        val before = text()
        main { m.commitFullPinyin() }
        // 深色那轮 Activity 重建过，框里留着上一轮的字：只看多了 nihao 这 5 个字母。
        waitFor("点全拼上屏 nihao", 5_000) { text().takeIf { it.length == before.length + 5 && "nihao" in it } }
        waitFor("上屏后不在拼") { (!m.isComposing).takeIf { it } }
        // fk 拼不成音节（f 不接 ing、uai）：全拼和按键里标红。
        "nihcfk".forEach { press(service, KeyAction.Letter(it)) }
        shot("43-dp-bad-pair$suffix")
        reset(service)
        setHintMode(service, "dynamic")
        shot("44-dp-dynamic-initial$suffix")
        press(service, KeyAction.Letter('n'))
        assertTrue("按了 n 该按韵母", m.keyHintPhase is cn.enclavekb.enclave.logic.pinyin.DoublePinyin.HintPhase.Final)
        shot("45-dp-dynamic-final$suffix")
        press(service, KeyAction.Letter('i'))
        shot("46-dp-dynamic-next$suffix")
        reset(service)
        setHintMode(service, null)
    }

    /** 九宫格方案：64426 → 你好；选拼音 ni 后，拼音换成字母；回车上屏拼音字母。 */
    @Test
    fun nineKeyTyping() {
        ActivityScenario.launch(ImeTestActivity::class.java).use { scenario ->
            val service = service()
            reset(service, KeyboardLayoutSetting.NINE_KEY)
            "64426".forEach { press(service, KeyAction.Raw(it)) }
            assertEquals("你好", service.model.candidates.firstOrNull())
            assertTrue("拼音选项 ${service.model.pinyinOptions}", "ni" in service.model.pinyinOptions)
            main { service.model.choosePinyin("ni") }
            waitFor("选拼音后原始输入以 ni 开头") { service.model.rawInput.takeIf { it.startsWith("ni") } }
            press(service, KeyAction.Space)
            fun text(): String {
                var t = ""
                scenario.onActivity { t = it.editText.text.toString() }
                return t
            }
            waitFor("上屏「你好」，现在是「${text()}」", 5_000) { text().takeIf { it == "你好" } }
            reset(service)
        }
    }

    /**
     * 九宫格划出字母、按一下数字键再按「确认」：上屏的是拼音行显示的那个字母，不是首选的整拼（iOS bug #60，划出 G 确认上屏成 gao）；
     * 按全了的键上屏整拼。显示什么上屏什么。
     */
    @Test
    fun nineKeyEnterCommitsTypedKeys() {
        ActivityScenario.launch(ImeTestActivity::class.java).use { scenario ->
            val service = service()
            fun text(): String {
                var t = ""
                scenario.onActivity { t = it.editText.text.toString() }
                return t
            }
            for (keys in listOf("g", "4", "p", "426")) {
                reset(service, KeyboardLayoutSetting.NINE_KEY)
                scenario.onActivity { it.editText.setText("") }
                instrumentation.waitForIdleSync()
                keys.forEach { press(service, KeyAction.Raw(it)) }
                val shown = service.model.shownPinyin
                Log.i("EnclaveNineEnter", "按 $keys：拼写 ${service.model.composition}，拼音行 $shown")
                // 划出的字母就是它自己；按一下数字键是这个键上的一个字母（哪个看首选的拼写，真引擎按一下 4 是 h）；按全了是整拼，三个字母。
                when (keys) {
                    "g", "p" -> assertEquals("按 $keys 拼音行", keys, shown)
                    "4" -> assertTrue("按 4 拼音行「$shown」应该是 g、h、i 里的一个", shown.length == 1 && shown[0] in "ghi")
                    else -> assertEquals("按 $keys 拼音行是整拼「$shown」", 3, shown.length)
                }
                press(service, KeyAction.Enter)
                waitFor("按 $keys 再确认上屏「$shown」，现在是「${text()}」", 5_000) { text().takeIf { it == shown } }
            }
            reset(service)
        }
    }

    /** 数字、电话输入框出九宫格数字键盘；邮箱框切英文；回车跟着 imeOptions 变。 */
    @Test
    fun fieldTypes() {
        ActivityScenario.launch(ImeTestActivity::class.java).use { scenario ->
            service()
            fun restart(type: Int, action: Int = EditorInfo.IME_ACTION_UNSPECIFIED) {
                scenario.onActivity {
                    it.editText.inputType = type
                    it.editText.imeOptions = action
                    it.getSystemService(InputMethodManager::class.java).restartInput(it.editText)
                }
                SystemClock.sleep(800)
            }
            restart(InputType.TYPE_CLASS_NUMBER)
            waitFor("数字框出数字键盘") { service().model.layer.takeIf { it == KeyLayer.DIGITS } }
            shot("30-field-number")
            restart(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, EditorInfo.IME_ACTION_SEND)
            waitFor("邮箱框切英文") { service().model.takeIf { !it.chinese && it.layer == KeyLayer.LETTERS } }
            assertEquals("send", service().model.returnLook.title)
            shot("31-field-email-send")
            restart(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_SEARCH)
            waitFor("普通框切回中文") { service().model.chinese.takeIf { it } }
            assertEquals("搜索", service().model.returnLook.title)
            shot("32-field-search")
        }
    }

    companion object {
        const val DIR = "/data/local/tmp/enclave-shots"
    }
}
