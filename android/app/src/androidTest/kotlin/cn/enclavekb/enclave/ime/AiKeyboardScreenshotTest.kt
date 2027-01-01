package cn.enclavekb.enclave.ime

import android.content.ComponentName
import android.content.pm.ActivityInfo
import android.os.SystemClock
import android.util.Log
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.enclavekb.enclave.ai.AskMode
import cn.enclavekb.enclave.ai.ConsentStore
import cn.enclavekb.enclave.ai.KeyAccounts
import cn.enclavekb.enclave.ai.LLMClient
import cn.enclavekb.enclave.aiapp.AiServices
import cn.enclavekb.enclave.ime.ai.AiController
import cn.enclavekb.enclave.ime.ai.AiLayout
import cn.enclavekb.enclave.ime.keyboard.EnterCrossPopup
import cn.enclavekb.enclave.ime.keyboard.KeyboardLayoutSetting
import cn.enclavekb.enclave.rime.RimeDeployer
import cn.enclavekb.enclave.settings.PrefKeys
import cn.enclavekb.enclave.settings.PrivacyConsent
import cn.enclavekb.enclave.settings.Prefs
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    private fun shell(command: String): String = bounded("shell $command") {
        val pfd = instrumentation.uiAutomation.executeShellCommand(command)
        java.io.FileInputStream(pfd.fileDescriptor).bufferedReader().use { it.readText() }.also { pfd.close() }
    }

    /**
     * 等主线程、shell 最多 90 秒。#215 的 56e5dc4 在模拟器上卡住，一直等到 CI 的 45 分钟超时，什么都没留下：
     * 现在卡住就把主线程的调用栈写进 logcat（CI 失败时会打出 EnclaveAiShot 的行），再结束测试进程，让这一步失败退出。
     */
    private fun <T> bounded(what: String, timeoutMs: Long = 90_000, block: () -> T): T {
        val task = java.util.concurrent.FutureTask(block)
        Thread(task, "EnclaveAiShot-wait").apply { isDaemon = true }.start()
        try {
            return task.get(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
        } catch (e: java.util.concurrent.TimeoutException) {
            // 隔 0.5 秒取三次主线程调用栈，看一直在转的是哪一段。
            repeat(3) { i ->
                val stack = android.os.Looper.getMainLooper().thread.stackTrace.joinToString("\n") { "  at $it" }
                Log.e("EnclaveAiShot", "卡住：$what，${timeoutMs / 1000} 秒没回来。主线程（第 ${i + 1} 次）：\n$stack")
                SystemClock.sleep(500)
            }
            SystemClock.sleep(1_500)
            android.os.Process.killProcess(android.os.Process.myPid())
            throw AssertionError("卡住：$what")
        } catch (e: java.util.concurrent.ExecutionException) {
            throw e.cause ?: e
        }
    }

    private fun <T : Any> waitFor(what: String, timeoutMs: Long = 20_000, check: () -> T?): T {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            check()?.let { return it }
            SystemClock.sleep(20)
        }
        throw AssertionError("等不到：$what")
    }

    private fun main(block: () -> Unit) = bounded("main") { instrumentation.runOnMainSync(block) }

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
        AiServices.secrets.set(KeyAccounts.POLISH, null)
        runBlocking {
            AiServices.setNow("baseURL", null)
            AiServices.setNow("model", null)
            AiServices.setNow("helpAuto", null)
            AiServices.setNow("polishAnimation", null)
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
                    bounded("showKeyboard") { scenario.onActivity { it.showKeyboard() } }
                }
                null
            }
        }
    }

    /** 测到哪一步记进 logcat（CI 上实时存到主机，模拟器中途退出时看停在哪）。 */
    private fun step(what: String) = Log.i("EnclaveAiShot", what)

    private fun shot(name: String) {
        step("shot $name")
        settle(name)
        SystemClock.sleep(900)
        shell("screencap -p $DIR/$name.png")
    }

    /**
     * 截图前等主线程把改动画完。执行中、成功时的动画每帧都在画（rememberFrameTime），模拟器软件渲染一帧比 16 毫秒慢时，
     * 消息队列一直排着下一帧，waitForIdleSync 等不到空闲（035cb0f、#223 卡在 ai-45-land-nine-running-dark）。
     * 所以最多等 5 秒空闲；等不到就记一行（带主线程在做什么），再用 runOnMainSync 确认前面的改动都处理完了，接着截。
     * 主线程真的卡死时 runOnMainSync 也回不来，看门狗照样会抓到。
     */
    private fun settle(name: String) {
        val idle = java.util.concurrent.CountDownLatch(1)
        Thread({ instrumentation.waitForIdleSync(); idle.countDown() }, "EnclaveAiShot-idle").apply { isDaemon = true }.start()
        if (idle.await(5, java.util.concurrent.TimeUnit.SECONDS)) return
        val top = android.os.Looper.getMainLooper().thread.stackTrace.take(6).joinToString(" < ")
        step("shot $name：主线程 5 秒没空下来（一直在画），不等了。主线程：$top")
        main { }
    }

    /** 回车的识意十字：选中间、润色、问答各一张（ai-[first]…[first]+2），截完收掉。 */
    private fun enterCrossShots(service: EnclaveImeService, layout: String, first: Int, suffix: String) {
        val choices = listOf("cross" to EnterCrossPopup.Choice.AUTO, "polish" to EnterCrossPopup.Choice.POLISH, "ask" to EnterCrossPopup.Choice.ASK)
        for ((i, pair) in choices.withIndex()) {
            main { service.model.debugEnterCross(pair.second) }
            shot("ai-${first + i}-enter-$layout-${pair.first}$suffix")
        }
        main { service.model.cancelEnterCross() }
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
        hostShots(service, suffix)
        // SD1（下拉框瘦身，12-16 定版）：润色的在 ai-02-dropdown；这里补问答键的下拉框、满 5 个再点空心图钉那一行（07 号段 236、237）。
        for ((i, scene) in listOf("dropdownAnswer", "dropdownLimit").withIndex()) {
            main { service.ai.debugScene(scene) }
            shot("ai-${236 + i}-$scene$suffix")
        }
        // 九宫格右下的识意键（AI 卡展开时）。
        main {
            service.ai.debugScene("ask")
            service.model.setLayout(KeyboardLayoutSetting.NINE_KEY)
        }
        shot("ai-20-nine-enter$suffix")
        // T129 回车识意（EA1、EA2）：按住弹十字（中间、润色、问答）；识意框空着是浅色；全键盘只画中段，十字里选哪个写哪个。
        enterCrossShots(service, "nine", 220, suffix)
        main { service.ai.updateInstruction("") }
        shot("ai-223-enter-nine-empty$suffix")
        main {
            service.ai.debugScene("ask")
            service.model.setLayout(KeyboardLayoutSetting.QWERTY)
        }
        shot("ai-224-enter-qwerty$suffix")
        enterCrossShots(service, "qwerty", 225, suffix)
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
     * 0.1_5 真机反馈（用户 12-08），编号用 07-8 的号段 150–169：
     * 1. 帮回键弹出后（复制后 1 分钟内）在输入框里打了字：AI 栏滑回最左，润色键整颗露出来。
     *    原来一直停在右边（竖屏放不下润色、问答、帮回三颗），润色键被挤出去，只剩问答和帮回。
     * 2. 抽屉展开、正打进识意框时，点一下对方的输入框（空框，光标不动）：打字换回对方输入框。
     *    原来只看光标变没变，光标不动就收不到，字一直打进识意框。
     */
    private fun hostShots(service: EnclaveImeService, suffix: String) {
        step("host$suffix: help key, empty field")
        main { service.ai.debugScene("help") }
        waitFor("帮回键弹出") { service.ai.helpKeyShown.takeIf { it } }
        shot("ai-150-help-empty$suffix")
        step("host$suffix: type into the field")
        main { service.currentInputConnection?.commitText("周末有空", 1) }
        waitFor("输入框里有字") { service.ai.hostHasText.takeIf { it } }
        shot("ai-151-help-typed$suffix")
        val strip = waitFor("AI 栏滑动区的位置") { AiLayout.strip }
        val polish = waitFor("润色键的位置") { AiLayout.chips[AiController.AIRow.PROMPTS] }
        assertTrue("打了字以后润色键要整颗露出来：润色键 $polish，滑动区 $strip", polish.left >= strip.left - 1f)
        main { service.currentInputConnection?.deleteSurroundingText(100, 100) }
        waitFor("输入框清空") { (!service.ai.hostHasText).takeIf { it } }

        step("host$suffix: tap the field while typing into the ask box")
        main { service.ai.debugScene("ask") }
        assertTrue("展开后在识意框里打字", service.ai.target == AiController.Target.INSTRUCTION)
        SystemClock.sleep(1000)
        // 点输入框上面那截（键盘展开后下面被盖住）；输入框空着，光标点了也还在 0。
        val dm = service.resources.displayMetrics
        shell("input tap ${dm.widthPixels / 2} ${(dm.heightPixels * 0.12).toInt()}")
        waitFor("点了输入框以后打字回到输入框") { (service.ai.target == AiController.Target.HOST).takeIf { it } }
        shot("ai-152-ask-host-tapped$suffix")
        main { service.ai.debugScene("bar") }
    }

    /**
     * 07-8：执行时的动画（照 iOS 0.98）。CI 的模拟器关了系统动画，键盘只放简化版；这几张临时打开动画再截，给 02 看
     * 流光边框、扫光、星星和停止图标、成功时的绿勾和扫光、执行中键下的投影。截完关回去。
     * 要在帮回键弹出之前截（帮回键弹出后 AI 栏滑到右边，润色键看不到），所以浅色、深色都放在截各个场景之前。不改屏幕大小。
     * #202：润色键露在屏幕上放成功时的扫光，CI 模拟器的显卡模拟整个崩掉（一层层单独放试出来的；扫光改成 4 个点镜像，见 AiMotionViews 的 successFlash）。
     * 浅色那轮再截两张关了「执行时的动画」的（系统动画开着）：停止图标高光停在上边、没有星星；成功时绿勾淡入停 1.2 秒再淡出，不扫光。
     */
    private fun motionShots(service: EnclaveImeService, suffix: String) {
        main {
            service.model.setLayout(KeyboardLayoutSetting.QWERTY)
            service.ai.reload()
        }
        step("motion$suffix: animator scale 1")
        shell("settings put global animator_duration_scale 1")
        SystemClock.sleep(1000)
        step("motion$suffix: scene running")
        main { service.ai.debugScene("running") }
        shot("ai-21-motion-running-a$suffix")
        SystemClock.sleep(500)
        step("motion$suffix: screencap running-b")
        shell("screencap -p $DIR/ai-22-motion-running-b$suffix.png")
        step("motion$suffix: scene success")
        main { service.ai.debugScene("success") }
        shot("ai-23-motion-success-check$suffix")
        SystemClock.sleep(1700)
        step("motion$suffix: screencap success-sweep")
        shell("screencap -p $DIR/ai-24-motion-success-sweep$suffix.png")
        if (suffix.isEmpty()) {
            runBlocking { AiServices.setNow("polishAnimation", JsonPrimitive(false)) }
            main {
                service.ai.reload()
                service.ai.debugScene("running")
            }
            shot("ai-25-reduced-running")
            step("motion: reduced success")
            main { service.ai.debugScene("success") }
            // 绿勾 0.2 秒淡入、停到 1.4 秒：0.6 秒时截。
            SystemClock.sleep(600)
            shell("screencap -p $DIR/ai-26-reduced-success.png")
            runBlocking { AiServices.setNow("polishAnimation", null) }
            main { service.ai.reload() }
        }
        step("motion$suffix: scene bar")
        main { service.ai.debugScene("bar") }
        shell("settings put global animator_duration_scale 0")
        SystemClock.sleep(1000)
        step("motion$suffix: done")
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
            motionShots(service, "")
            shell("cmd uimode night yes")
            SystemClock.sleep(1500)
            motionShots(service(scenario), "-dark")
            shell("cmd uimode night no")
            SystemClock.sleep(1500)
            shots(service(scenario), "")
            shell("cmd uimode night yes")
            SystemClock.sleep(1500)
            shots(service(scenario), "-dark")
            val dark = service(scenario)
            main { dark.ai.debugScene("bar") }
            // 横屏九宫格分栏（转屏，不改屏幕大小）：AI 栏、识意框、回答卡、提示卡都在按键中间那块里。
            shell("cmd uimode night no")
            SystemClock.sleep(1500)
            bounded("landscape") { scenario.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE } }
            SystemClock.sleep(2500)
            landscapeNineShots(service(scenario), "")
            shell("cmd uimode night yes")
            SystemClock.sleep(1500)
            landscapeNineShots(service(scenario), "-dark")
            shell("cmd uimode night no")
        }
    }

    /**
     * 真机反馈（用户 12-09）：收起时点润色（快速模式），润色结果直接替换输入框，回答卡不展开。
     * 原来 replace() 要等 isRunning 清掉才肯写，快速模式在那之前就调它，悄悄返回；键上照样放成功动效，结果却只在回答卡里
     * （iOS 0.96_4 引入、0.96_8 修过的同一个坑）。用假模型：OkHttp 拦截器直接回一段 SSE，不发真请求。
     */
    @Test
    fun quickPolishReplacesField() {
        val source = "那个文件我看了一下大概没啥问题"
        val result = "文件我看过了，整体没问题。"
        withFakeModel(listOf(result)) { scenario, service ->
            step("quick: start")
            setField(scenario, service, source)
            step("quick: tap polish")
            main { service.ai.polishKeyTapped() }
            waitFor("润色结束") { (!service.ai.isRunning && service.ai.hasResult).takeIf { it } }
            // 替换是在生成收尾时做的，结果一出来输入框就该换好了；等一会儿再比，失败时报出输入框里实际是什么。
            runCatching { waitFor("输入框换成润色结果", timeoutMs = 5_000) { fieldText(scenario).takeIf { it == result } } }
            assertEquals("收起时润色完要直接替换输入框", result, fieldText(scenario))
            assertFalse("快速模式不展开回答卡", service.ai.expanded)
            assertEquals("替换后记成「已替换」", AiController.ResultUse.REPLACED, service.ai.resultUse)
            shot("ai-153-quick-replaced")
            // 替换后又插入：两颗键都算用过；撤销插入只去掉插入那一样（iOS resultUses）。
            main { service.ai.insert() }
            waitFor("宿主确认插入", timeoutMs = 5_000) {
                service.ai.resultUses.takeIf { AiController.ResultUse.INSERTED in it }
            }
            assertEquals(setOf(AiController.ResultUse.REPLACED, AiController.ResultUse.INSERTED), service.ai.resultUses)
            main { service.ai.undo() }
            waitFor("宿主确认撤销", timeoutMs = 5_000) {
                service.ai.resultUses.takeIf { AiController.ResultUse.INSERTED !in it }
            }
            assertEquals(setOf(AiController.ResultUse.REPLACED), service.ai.resultUses)
        }
    }

    /**
     * iOS bug #72（PR #301 同步）：回答卡开着、识意框空着点「问答」，把输入框里的话当问题回答，这句填进识意框，输入框不动。
     * 原来只提示「先在下面的框里写问题」，收着时点却认输入框里的话。输入框也空时照旧把光标放进识意框、不发请求。
     */
    @Test
    fun askWithEmptyBoxUsesField() {
        val question = "上海有什么好吃的"
        withFakeModel(listOf("生煎和小笼包。")) { scenario, service ->
            setField(scenario, service, question)
            main {
                service.ai.updateExpanded(true)
                service.ai.updateInstruction("")
                service.ai.askKeyTapped()
            }
            waitFor("问答结束（展开=${service.ai.expanded} 识意框=「${service.ai.instruction}」 提示卡=${service.ai.gate}）") {
                (!service.ai.isRunning && service.ai.hasResult).takeIf { it }
            }
            assertEquals("识意框填上输入框里的话", question, service.ai.instruction)
            assertEquals("输入框不动", question, fieldText(scenario))
            assertTrue("回答卡还开着", service.ai.expanded)

            // 输入框、识意框都空：光标进识意框，不发请求。
            setField(scenario, service, "")
            main {
                service.ai.updateInstruction("")
                service.ai.askKeyTapped()
            }
            assertFalse("都空时不发请求", service.ai.isRunning)
            assertEquals("都空时光标进识意框", AiController.Target.INSTRUCTION, service.ai.target)
        }
    }

    /**
     * 行为对齐（iOS dropStaleSessionOnAppear，KeyboardViewController viewWillAppear）：键盘弹出时，输入框里已经是别的文字，
     * 就丢掉上一次的会话、清空识意框，存着的那份也清掉；输入框里还是这次的结果就留着。
     * 原来安卓弹出时不比，换到别的 App 打开键盘，回答卡还是上一个 App 的结果和要求。
     */
    @Test
    fun staleSessionDroppedOnShown() {
        val result = "文件我看过了，整体没问题。"
        withFakeModel(listOf(result)) { scenario, service ->
            setField(scenario, service, "那个文件我看了一下大概没啥问题")
            main { service.ai.polishKeyTapped() }
            waitFor("输入框换成润色结果") { fieldText(scenario).takeIf { it == result } }
            waitFor("润色结束") { (!service.ai.isRunning).takeIf { it } }
            // 同一个输入框、还是这次的结果：换框再弹出（onNewField + onShown）也留着会话。
            main {
                service.ai.onNewField()
                service.ai.updateInstruction("上一次的要求")
                service.ai.onShown()
            }
            assertNotNull("输入框里还是这次的结果，会话留着", service.ai.session)
            assertEquals("上一次的要求", service.ai.instruction)
            // 换到别的 App：输入框里是别的字，再弹出键盘。
            setField(scenario, service, "明天下午三点在二楼会议室开会")
            main {
                service.ai.onNewField()
                service.ai.onShown()
            }
            assertEquals("输入框里是别的字，弹出时丢掉上一次的会话", null, service.ai.session)
            assertEquals("识意框一起清空", "", service.ai.instruction)
            assertEquals("存着的会话也清掉，键盘重启不再读回来", null, AiServices.sessions.load())
        }
    }

    /** 在 App 里删掉键盘上正留着的那一条：卡片和存着的会话一起清掉，之后再弹键盘也不会把它记回来。 */
    @Test
    fun deletingShownEntryDropsSession() {
        val result = "文件我看过了，整体没问题。"
        withFakeModel(listOf(result)) { scenario, service ->
            setField(scenario, service, "那个文件我看了一下大概没啥问题")
            main { service.ai.polishKeyTapped() }
            waitFor("润色结束，会话存下") { service.ai.session?.takeIf { !service.ai.isRunning && it.current == result } }
            val id = service.ai.session!!.historyID!!
            waitFor("历史里有这一条") { AiServices.history.load().firstOrNull { it.id == id } }
            main { AiServices.deleteHistory(id) }
            assertEquals("键盘上的会话一起清掉", null, service.ai.session)
            assertEquals("存着的会话也清掉", null, AiServices.sessions.load())
            main { service.ai.onShown() }
            AiServices.sessions.recover()
            assertTrue("删掉的不再出现", AiServices.history.load().none { it.id == id })
        }
    }

    /**
     * 行为对齐（iOS dropSession 的 resultUse == nil，bug #45）：结果替换进输入框以后手改了很多，再点润色，
     * 还算这次会话，新结果接着往后翻（一共两版）；原来改多了就丢掉会话，历史断成两条、上一版翻不回去。
     */
    @Test
    fun polishAfterReplaceAndEditContinuesSession() {
        val first = "文件我看过了，整体没问题。"
        val second = "我周五前会把第三页的数字再核对一遍。"
        withFakeModel(listOf(first, second)) { scenario, service ->
            setField(scenario, service, "那个文件我看了一下大概没啥问题")
            main { service.ai.polishKeyTapped() }
            waitFor("输入框换成第一版") { fieldText(scenario).takeIf { it == first } }
            waitFor("第一次润色结束") { (!service.ai.isRunning).takeIf { it } }
            assertEquals(AiController.ResultUse.REPLACED, service.ai.resultUse)
            // 手改：整句换成另一件事，和第一版对不上了。
            setField(scenario, service, "周五前我把第三页那几个数字再核一遍")
            main { service.ai.polishKeyTapped() }
            waitFor("输入框换成第二版") { fieldText(scenario).takeIf { it == second } }
            waitFor("第二次润色结束") { (!service.ai.isRunning).takeIf { it } }
            assertEquals("替换后手改再润，接着这次会话往后翻", listOf(first, second), service.ai.session?.versions)
        }
    }

    /**
     * 行为对齐（iOS CardEditText scrollToCaret）：回答卡修改中，打字、挪光标时光标留在看得见的地方；
     * 点字时按点的那一刻的光标换算落点（原来用进修改时的光标，挪过光标以后点后面的字，落点往右偏一个字）。
     * 顺手截识意框写长了的样子：光标在末尾时从开头省略，光标那头露着（iOS truncationMode .head）。
     */
    @Test
    fun cardEditorCaretStaysVisible() {
        ActivityScenario.launch(ImeTestActivity::class.java).use { scenario ->
            val service = service(scenario)
            try {
                main {
                    service.model.setLayout(KeyboardLayoutSetting.QWERTY)
                    service.ai.reload()
                    service.ai.debugScene("card")
                }
                assertTrue("进修改", service.ai.target == AiController.Target.CARD)
                // 写长：比卡片高得多，光标在末尾。
                main { service.ai.insert("第三页的数字我又核对了一遍，".repeat(12)) }
                val editor = waitFor("修改中正文的位置") { AiLayout.cardEditor }
                val end = runCatching {
                    waitFor("光标滚到看得见的地方") { AiLayout.cardCaret?.takeIf { it.top >= editor.top - 1f && it.bottom <= editor.bottom + 1f } }
                }.getOrNull()
                shot("ai-154-card-caret-end")
                assertNotNull("长文末尾的光标要滚进卡片里：光标 ${AiLayout.cardCaret}，卡片 $editor", end)
                main { service.ai.updateCardCaret(0) }
                waitFor("光标挪到开头也看得见") { AiLayout.cardCaret?.takeIf { it.top >= editor.top - 1f && it.bottom <= editor.bottom + 1f } }
                // 光标在开头：显示出来的是「|」+ 正文，第 6 格是正文第 5 个字后面那个字。点它的左半边，光标落在 5。
                SystemClock.sleep(500)
                val box = waitFor("第 6 格的位置") { AiLayout.cardShownChar?.invoke(6) }
                shell("input tap ${(box.left + box.width * 0.25f).toInt()} ${box.center.y.toInt()}")
                runCatching { waitFor("点字后光标落在第 5 个字后面", timeoutMs = 5_000) { (service.ai.cardCaret == 5).takeIf { it } } }
                assertEquals("点字的落点按当前光标换算", 5, service.ai.cardCaret)

                main {
                    service.ai.cancelCardEdit()
                    service.ai.debugScene("ask")
                    service.ai.updateInstruction("帮我把这段改得客气一点，再提一句周五之前一定发给对方，别忘了附上第三页的表格")
                }
                SystemClock.sleep(600)
                shot("ai-155-ask-long-caret-end")
            } finally {
                main { service.ai.debugScene("bar") }
            }
        }
    }

    /**
     * 02 复查 #252：拼音不写进识意框、回答卡（安卓的拼音在哪个输入框都只显示在键盘顶上的拼音条），
     * 前提是在识意框、回答卡里打字时拼音条看得见、不被 AI 那块盖住。竖屏全键盘打 nihao：拼音条在、有高度、在 AI 那块下面；
     * 拼音没进框；按空格上屏的字进了识意框 / 卡片。截 ai-158（识意框）、ai-159（回答卡修改中）。
     */
    @Test
    fun pinyinRowVisibleWhileTypingInAi() {
        ActivityScenario.launch(ImeTestActivity::class.java).use { scenario ->
            val service = service(scenario)
            try {
                main {
                    service.model.setLayout(KeyboardLayoutSetting.QWERTY)
                    service.ai.reload()
                    service.ai.debugScene("answer")
                }
                assertEquals("展开后打字进识意框", AiController.Target.INSTRUCTION, service.ai.target)
                val ask = service.ai.instruction
                typePinyin(service, "nihao")
                assertEquals("拼音没写进识意框", ask, service.ai.instruction)
                val askBox = waitFor("识意框的位置") { nodeOnScreen(service, setOf("识意框", "AI input box", "AI 入力欄")) }
                val row = waitFor("拼音条") { nodeOnScreen(service, PINYIN_ROW) }
                assertTrue("拼音条有高度：$row", row.height >= 20f)
                assertTrue("拼音条在识意框下面、没被盖住：拼音条 $row，识意框 $askBox", row.top >= askBox.bottom - 1f)
                shot("ai-158-ask-composing")
                press(service, KeyAction.Space)
                waitFor("上屏的字进了识意框") { service.ai.instruction.takeIf { it.length > ask.length } }

                main { service.ai.debugScene("card") }
                assertEquals("进修改", AiController.Target.CARD, service.ai.target)
                val draft = service.ai.cardDraft
                typePinyin(service, "nihao")
                assertEquals("拼音没写进回答卡", draft, service.ai.cardDraft)
                val editor = waitFor("修改中正文的位置") { AiLayout.cardEditor }
                val row2 = waitFor("拼音条") { nodeOnScreen(service, PINYIN_ROW) }
                assertTrue("拼音条有高度：$row2", row2.height >= 20f)
                assertTrue("拼音条在回答卡下面、没被盖住：拼音条 $row2，卡片 $editor", row2.top >= editor.bottom - 1f)
                shot("ai-159-card-composing")
                press(service, KeyAction.Space)
                waitFor("上屏的字进了回答卡") { service.ai.cardDraft.takeIf { it.length > draft.length } }
            } finally {
                main {
                    service.model.clearComposition()
                    service.ai.debugScene("bar")
                }
            }
        }
    }

    private fun press(service: EnclaveImeService, action: KeyAction) {
        val before = service.metrics.count
        main { service.onAction(UiAction.Key(action)) }
        waitFor("按键 $action 处理完", 5_000) { (service.metrics.count > before).takeIf { it } }
    }

    private fun typePinyin(service: EnclaveImeService, letters: String) {
        letters.forEach { press(service, KeyAction.Letter(it)) }
        waitFor("拼音 $letters 在拼") { service.model.composition.takeIf { it.isNotEmpty() } }
    }

    /** 键盘窗口里第一个内容说明是 [labels] 之一的节点，在屏幕上的位置（和 AiLayout.screenRect 一样是屏幕坐标）。 */
    private fun nodeOnScreen(service: EnclaveImeService, labels: Set<String>): androidx.compose.ui.geometry.Rect? {
        var found: androidx.compose.ui.geometry.Rect? = null
        main {
            val root = service.window?.window?.decorView ?: return@main
            for (owner in composeRoots(root)) {
                val node = owner.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false).firstOrNull { n ->
                    n.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription)?.any { it in labels } == true
                } ?: continue
                found = androidx.compose.ui.geometry.Rect(node.positionOnScreen, androidx.compose.ui.geometry.Size(node.size.width.toFloat(), node.size.height.toFloat()))
                break
            }
        }
        return found
    }

    private fun composeRoots(view: android.view.View): List<androidx.compose.ui.platform.ViewRootForTest> = when (view) {
        is androidx.compose.ui.platform.ViewRootForTest -> listOf(view)
        is android.view.ViewGroup -> (0 until view.childCount).flatMap { composeRoots(view.getChildAt(it)) }
        else -> emptyList()
    }

    @Test
    fun instructionAndCardSelectionNeverEditTheHost() {
        withFakeModel(listOf("unused")) { scenario, service ->
            val ai = service.ai
            setField(scenario, service, "输入框原文")
            main {
                ai.debugScene("polish")
                ai.focusAsk()
                ai.updateInstruction("旧要求")
                ai.selectAllText()
                assertTrue(ai.askSelected)
                ai.copySelection(cut = true)
                assertEquals("", ai.instruction)
                ai.pasteSelection()
                assertEquals("旧要求", ai.instruction)

                val original = ai.shownResultText!!
                val size = ai.session!!.versions.size
                ai.beginCardEdit(0)
                ai.selectAllText()
                ai.dragCardHandle(false, 2)
                assertEquals(2, ai.cardCaret)
                ai.insert("修改")
                assertEquals("修改" + original.drop(2), ai.cardDraft)
                ai.cancelCardEdit()
                assertEquals(original, ai.shownResultText)
                ai.beginCardEdit(2)
                ai.finishCardEdit()
                assertEquals(size, ai.session!!.versions.size)
                ai.beginCardEdit()
                ai.selectAllText()
                ai.insert("最终版")
                ai.finishCardEdit()
                ai.finishCardEdit()
                assertEquals(size + 1, ai.session!!.versions.size)
                assertEquals("最终版", ai.shownResultText)
                assertEquals("旧要求", ai.instruction)
            }
            assertEquals("输入框原文", fieldText(scenario))
        }
    }

    @Test
    fun longConfirmationHostAndPortWrapWithoutClipping() {
        val host = "a".repeat(48) + "." + "b".repeat(48) + ".example.test"
        val old = "$host:8443"
        val target = "$host:9443"
        withFakeModel(listOf("unused")) { scenario, service ->
            val ai = service.ai
            val saved = AiServices.settings.json
            try {
                val url = "https://$target/v1"
                runBlocking {
                    AiServices.setNow("separateAnswer", JsonPrimitive(false))
                    AiServices.setNow("baseURL", JsonPrimitive(url))
                }
                waitFor("调入测试地址") { AiServices.settings.takeIf { it.baseURL == url && !it.separateAnswer } }
                setField(scenario, service, "")
                main {
                    ConsentStore.grant(ai.store, old)
                    ai.reload()
                    ai.updateExpanded(true)
                    ai.updateInstruction("测试问题")
                    ai.askKeyTapped()
                    val gate = ai.gate as AiController.Gate.Consent
                    assertEquals(old, gate.previous)
                    assertEquals(target, gate.endpoint)
                }
                // 读取真实排版结果。即使语义文字齐全，视觉只给一行时仍应失败。
                waitFor("完整的两个地址和端口") {
                    val visible = mutableSetOf<String>()
                    main {
                        val root = service.window?.window?.decorView ?: return@main
                        for (owner in composeRoots(root)) {
                            for (node in owner.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false)) {
                                val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
                                val get = node.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult)
                                if (get?.action?.invoke(layouts) != true) continue
                                for (layout in layouts) {
                                    val value = layout.layoutInput.text.text
                                    val address = listOf(old, target).firstOrNull { value.endsWith(it) } ?: continue
                                    if (!layout.hasVisualOverflow && layout.lineCount > 1 &&
                                        layout.getLineEnd(layout.lineCount - 1) == value.length) visible.add(address)
                                }
                            }
                        }
                    }
                    visible.takeIf { it.size == 2 }
                }
                main {
                    ai.dismissGate()
                    assertFalse(ai.isRunning)
                    assertFalse(ConsentStore.isConsented(ai.store, target))
                }
            } finally {
                main {
                    ai.dismissGate()
                    ConsentStore.revoke(ai.store, old)
                }
                runBlocking {
                    AiServices.setNow("baseURL", saved["baseURL"])
                    AiServices.setNow("separateAnswer", saved["separateAnswer"])
                }
            }
        }
    }

    @Test
    fun answerOnlyRoutesAutomaticAskButNotRewriteOrHelp() {
        withFakeModel(listOf("问答：十五分钟", "问答：六十秒")) { scenario, service ->
            val ai = service.ai
            val saved = AiServices.settings.json
            val keys = listOf("baseURL", "model", "separateAnswer", "answerBaseURL", "answerModel")
            try {
                runBlocking {
                    AiServices.setNow("baseURL", null)
                    AiServices.setNow("model", null)
                    AiServices.setNow("answerBaseURL", JsonPrimitive("https://localhost"))
                    AiServices.setNow("answerModel", JsonPrimitive("answer-only"))
                    AiServices.setNow("separateAnswer", JsonPrimitive(true))
                }
                waitFor("只配独立问答") { AiServices.settings.takeIf { !it.polish.isConfigured && it.usesAnswerEndpoint } }
                setField(scenario, service, "")
                main {
                    ConsentStore.revoke(ai.store)
                    ai.reload()
                    assertFalse(ai.aiBlocked)
                    ai.updateExpanded(true)
                    ai.updateInstruction("一刻钟是多久")
                    ai.askTapped(null)
                    assertEquals("localhost", (ai.gate as AiController.Gate.Consent).endpoint)
                    ai.acceptConsent()
                }
                waitFor("识意直接问答") { ai.session?.takeIf { !ai.isRunning && it.currentIsAnswer && it.current == "十五分钟" } }
                main {
                    ai.updateInstruction("改写一下")
                    ai.askTapped(AskMode.REWRITE)
                    assertEquals(AiController.Gate.NoKey(AiController.Purpose.POLISH), ai.gate)
                    ai.dismissGate()
                    ai.startHelpReply(given = "周末来吗")
                    assertEquals(AiController.Gate.NoKey(AiController.Purpose.POLISH), ai.gate)
                    ai.dismissGate()
                    ConsentStore.revoke(ai.store)
                    ai.updateInstruction("一分钟是多久")
                    ai.askKeyTapped()
                    assertEquals(AiController.Purpose.ANSWER, (ai.gate as AiController.Gate.Consent).purpose)
                    ai.acceptConsent()
                }
                waitFor("重新同意后问答") { ai.session?.takeIf { !ai.isRunning && it.current == "六十秒" } }
            } finally {
                ConsentStore.revoke(ai.store)
                ConsentStore.grant(ai.store, "api.deepseek.com")
                runBlocking { for (key in keys) AiServices.setNow(key, saved[key]) }
            }
        }
    }

    @Test
    fun oldSearchPromptCannotResolveAnIdenticalNewOne() {
        val calls = java.util.concurrent.atomic.AtomicInteger()
        withFakeModel(listOf("联网", "联网", "问答：仅模拟结果"), beforeResponse = { calls.incrementAndGet() }) { scenario, service ->
            val ai = service.ai
            val original = AiServices.settings.json
            val host = "dashscope-example.aliyuncs.com"
            val keys = listOf("baseURL", "model", "webSearchMode", "separateAnswer")
            try {
                // 内置搜索和回答都经 withFakeModel 的拦截器，绝不连接实际服务。
                runBlocking {
                    AiServices.setNow("baseURL", JsonPrimitive("https://$host/v1"))
                    AiServices.setNow("model", JsonPrimitive("qwen-example"))
                    AiServices.setNow("webSearchMode", JsonPrimitive("ask"))
                    AiServices.setNow("separateAnswer", JsonPrimitive(false))
                }
                waitFor("模拟联网配置") { AiServices.settings.takeIf { !it.separateAnswer && it.model == "qwen-example" } }
                ConsentStore.grant(ai.store, host)
                setField(scenario, service, "")
                fun ask(): AiController.SearchPrompt {
                    main {
                        ai.reload()
                        ai.updateExpanded(true)
                        ai.updateInstruction("模拟时间")
                        ai.askKeyTapped()
                    }
                    return waitFor("联网许可卡") { ai.searchPrompt }
                }
                val old = ask()
                main { ai.stop() }
                val fresh = ask()
                main {
                    ai.resolveSearchPrompt(true, old)
                    ai.resolveSearchPrompt(false, old)
                    assertTrue(ai.searchPrompt === fresh)
                    assertEquals(2, calls.get())
                    ai.resolveSearchPrompt(false, fresh)
                }
                waitFor("只处理当次选择") { ai.session?.takeIf { !ai.isRunning && it.current == "仅模拟结果" } }
                assertEquals(3, calls.get())
            } finally {
                ConsentStore.revoke(ai.store, host)
                runBlocking { for (key in keys) AiServices.setNow(key, original[key]) }
            }
        }
    }

    @Test
    fun manualRetryMustKeepOriginalCredentialsAndSessionRevision() {
        val calls = java.util.concurrent.atomic.AtomicInteger()
        withFakeModel(listOf("", "", "", "问答：允许重试"), beforeResponse = { calls.incrementAndGet() }) { scenario, service ->
            val ai = service.ai
            setField(scenario, service, "")
            val old = AiServices.sessions.load()
            fun failRequest(text: String) {
                main {
                    ai.updateExpanded(true)
                    ai.updateInstruction(text)
                    ai.askKeyTapped()
                }
                waitFor("保留失败卡") { ai.errorMessage?.takeIf { !ai.isRunning } }
            }
            try {
                failRequest("旧凭据")
                main {
                    AiServices.secrets.set(KeyAccounts.POLISH, "synthetic-second")
                    ai.retryLastRun()
                    assertFalse(ai.isRunning)
                }
                assertEquals(1, calls.get())
                failRequest("旧会话")
                main {
                    AiServices.sessions.save(old)
                    ai.retryLastRun()
                    assertFalse(ai.isRunning)
                }
                assertEquals(2, calls.get())
                failRequest("新操作")
                main { ai.retryLastRun() }
                waitFor("正常重试一次") { ai.session?.takeIf { !ai.isRunning && it.current == "允许重试" } }
                assertEquals(4, calls.get())
            } finally {
                AiServices.secrets.set(KeyAccounts.POLISH, "sk-screenshot-placeholder")
            }
        }
    }

    @Test
    fun transferAsksOnlyAfterClassifierAndRejectingItDoesNotRepeat() {
        val calls = java.util.concurrent.atomic.AtomicInteger()
        val destination = "localhost:11434"
        withFakeModel(listOf("改写：已改写", "问答：需转交", "问答：需转交", "问答：独立回答"),
            beforeResponse = { calls.incrementAndGet() }) { scenario, service ->
            val ai = service.ai
            val saved = AiServices.settings.json
            val keys = listOf("separateAnswer", "answerBaseURL", "answerModel")
            try {
                runBlocking {
                    AiServices.setNow("answerBaseURL", JsonPrimitive("https://$destination"))
                    AiServices.setNow("answerModel", JsonPrimitive("mock-answer"))
                    AiServices.setNow("separateAnswer", JsonPrimitive(true))
                }
                waitFor("独立问答") { AiServices.settings.takeIf { it.usesAnswerEndpoint && it.answer.model == "mock-answer" } }
                ConsentStore.revoke(ai.store, destination)
                setField(scenario, service, "合成文字")
                fun ask(text: String) = main {
                    ai.reload()
                    ai.updateExpanded(true)
                    ai.updateInstruction(text)
                    ai.askTapped(null)
                }
                ask("改得简洁些")
                waitFor("不预问第二地址") { ai.session?.takeIf { !ai.isRunning && it.current == "已改写" } }
                assertEquals(1, calls.get())
                assertTrue(ai.gate == null)
                ask("一小时有几分钟")
                val first = waitFor("转交才确认") { (ai.gate as? AiController.Gate.Consent)?.takeIf { it.transfer } }
                assertEquals(destination, first.endpoint)
                assertEquals(2, calls.get())
                shot("t149-08-transfer")
                main { ai.rejectConsent(first) }
                waitFor("拒绝停止") { true.takeUnless { ai.isRunning } }
                main { ai.retryLastRun() }
                assertEquals(2, calls.get())
                assertFalse(ConsentStore.isConsented(ai.store, destination))
                assertTrue(ConsentStore.isConsented(ai.store, "api.deepseek.com"))
                ask("一刻钟有几分钟")
                val second = waitFor("新转交") { (ai.gate as? AiController.Gate.Consent)?.takeIf { it.transfer } }
                main {
                    ai.acceptConsent(first)
                    assertTrue(ai.gate === second)
                    ai.acceptConsent(second)
                }
                waitFor("独立回答") { ai.session?.takeIf { !ai.isRunning && it.current == "独立回答" } }
                assertEquals(4, calls.get())
                assertTrue(ConsentStore.isConsented(ai.store, destination))
            } finally {
                ConsentStore.revoke(ai.store, destination)
                runBlocking { for (key in keys) AiServices.setNow(key, saved[key]) }
            }
        }
    }

    @Test
    fun oldResponseCannotUseNewPrivacyAgreement() {
        withFakeModel(listOf("问答：旧回答", "问答：新回答"), beforeResponse = { index ->
            if (index == 0) {
                val before = PrivacyConsent.agreedAt()
                runBlocking { PrivacyConsent.revoke().join() }
                waitFor("撤回生效") { (!PrivacyConsent.isAgreed()).takeIf { it } }
                runBlocking { PrivacyConsent.agree().join() }
                waitFor("新同意生效") { PrivacyConsent.agreedAt()?.takeIf { it != before } }
                Unit
            }
        }) { scenario, service ->
            val ai = service.ai
            setField(scenario, service, "")
            main {
                ai.updateExpanded(true)
                ai.updateInstruction("旧问题")
                ai.askKeyTapped()
            }
            waitFor("旧请求结束") { (!ai.isRunning).takeIf { it } }
            assertFalse(ai.hasResult)
            assertTrue(ai.errorMessage == null)
            main {
                ai.updateInstruction("新问题")
                ai.askKeyTapped()
            }
            waitFor("新请求正常回答") { ai.session?.takeIf { !ai.isRunning && it.current == "新回答" } }
            Unit
        }
    }

    @Test
    fun newReplyKeepsOldCardUntilRetrySucceeds() {
        withFakeModel(listOf("问答：十五分钟", "", "可以", "好的", "收到")) { scenario, service ->
            val ai = service.ai
            setField(scenario, service, "")
            main {
                ai.updateExpanded(true)
                ai.updateInstruction("一刻钟是多久")
                ai.askKeyTapped()
            }
            val old = waitFor("旧问答") { ai.session?.takeIf { !ai.isRunning && it.currentIsAnswer } }
            main {
                ai.updateInstruction("同意")
                ai.startHelpReply(given = "周末来吗")
            }
            waitFor("模拟空结果") { ai.errorMessage?.takeIf { !ai.isRunning } }
            assertEquals(old, ai.session)
            main { ai.retryLastRun() }
            val first = waitFor("重试新开帮回") { ai.session?.takeIf { !ai.isRunning && it.current == "可以" } }
            assertTrue(first.historyID != old.historyID)
            assertEquals(listOf("可以"), first.versions)
            main {
                ai.updateInstruction("更简短")
                ai.startHelpReply()
            }
            val second = waitFor("同句再回") { ai.session?.takeIf { !ai.isRunning && it.current == "好的" } }
            assertEquals(first.historyID, second.historyID)
            assertEquals(listOf("可以", "好的"), second.versions)
            main {
                ai.updateInstruction("确认收到")
                ai.startHelpReply(given = "请查收附件")
            }
            val third = waitFor("另一句另开") { ai.session?.takeIf { !ai.isRunning && it.current == "收到" } }
            assertTrue(second.historyID != third.historyID)
            assertEquals(listOf("收到"), third.versions)
            assertEquals("", fieldText(scenario))
        }
    }

    @Test
    fun helpFollowUpAndIndependentQuestion() {
        withFakeModel(listOf("第一版", "改写：不展示", "第二版", "问答：十五分钟")) { scenario, service ->
            val ai = service.ai
            setField(scenario, service, "")
            main {
                ai.updateExpanded(true)
                ai.updateInstruction("答应")
                ai.startHelpReply(given = "周末来吗")
            }
            waitFor("第一条帮回") { ai.session?.takeIf { !ai.isRunning && it.currentIsReply } }
            main {
                ai.updateInstruction("再短一点")
                ai.enterAskTapped()
            }
            waitFor("识意判为改写且只增一版") { ai.session?.takeIf { !ai.isRunning && it.current == "第二版" } }
            assertEquals(2, ai.session!!.versions.size)
            assertEquals("周末来吗", ai.session!!.currentReplySource?.message)
            assertEquals(AiController.CardTint.HELP, ai.cardTint)
            main {
                ai.updateInstruction("一刻钟是多久")
                ai.askKeyTapped()
            }
            waitFor("单独回答问题") { ai.session?.takeIf { !ai.isRunning && it.currentIsAnswer } }
            assertEquals("", ai.session!!.currentAskSource?.context)
            assertEquals(AiController.CardTint.ANSWER, ai.cardTint)
            assertEquals("", fieldText(scenario))
        }
    }

    @Test
    fun copyExpiryDoesNotRestoreOldReply() {
        withFakeModel(listOf("可以")) { scenario, service ->
            val ai = service.ai
            setField(scenario, service, "")
            runBlocking { AiServices.setNow("helpAuto", JsonPrimitive(false)) }
            main {
                ai.reload()
                ai.updateExpanded(true)
                ai.clipboardChanged()
                assertTrue(ai.polishKeyHelps)
                assertFalse(ai.helpKeyShown)
                ai.updateInstruction("同意")
                ai.startHelpReply(given = "明天开会吗")
            }
            waitFor("可继续当前回复") { ai.helpAgainHint.takeIf { it } }
            main {
                ai.clipboardChanged(System.currentTimeMillis() - 61_000)
                assertFalse(ai.helpShowsPending)
                assertFalse(ai.helpAgainHint)
                ai.onNewField(privateInput = true)
                assertFalse(ai.wantsCopyEvents)
                assertFalse(ai.hasResult)
                ai.onNewField()
            }
        }
    }

    @Test
    fun wordInsertRequiresOriginalCaretAndDoesNotDoubleCommit() {
        withFakeModel(listOf("unused")) { scenario, service ->
            val ai = service.ai
            setField(scenario, service, "原文")
            main {
                ai.debugScene("polish")
                ai.openWords()
                ai.updatePicked(setOf(0))
                assertEquals(setOf(0), ai.picked)
                // 主动触发同框焦点回调，不能依赖模拟器是否已过 800 ms 防抖窗口。
                ai.hostTapped()
                assertEquals(setOf(0), ai.picked)
            }
            setField(scenario, service, "已变化")
            main {
                ai.useWords(insert = true)
                assertEquals(setOf(0), ai.picked)
                ai.closeWords()
            }
            assertEquals("已变化", fieldText(scenario))
            main {
                ai.openWords()
                ai.updatePicked(setOf(0))
            }
            val selected = ai.words!!.first().text
            main {
                ai.useWords(insert = true)
                ai.useWords(insert = true)
            }
            waitFor("确认写入后自动关闭") { (ai.words == null).takeIf { it } }
            assertEquals("已变化" + selected, fieldText(scenario))
            assertTrue(ai.resultUse == null)
            main {
                ai.openWords()
                ai.updatePicked(setOf(0))
                ai.onNewField()
                assertTrue(ai.words == null && ai.picked.isEmpty())
            }
        }
    }

    /**
     * 假模型：OkHttp 拦截器按顺序回 [results] 里的下一段 SSE（用完了一直回最后一段），不发真请求。
     * 先同意隐私政策和这个接口，从干净的状态开始（前面的测试可能留下会话和「已替换」），跑完还原。
     */
    private fun withFakeModel(
        results: List<String>,
        beforeResponse: (Int) -> Unit = {},
        body: (ActivityScenario<ImeTestActivity>, EnclaveImeService) -> Unit,
    ) {
        val calls = java.util.concurrent.atomic.AtomicInteger(0)
        val fakeHttp = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
            val index = calls.getAndIncrement()
            beforeResponse(index)
            val text = results[minOf(index, results.size - 1)]
            val sse = "data: {\"choices\":[{\"delta\":{\"content\":\"$text\"}}]}\n\ndata: [DONE]\n\n"
            okhttp3.Response.Builder()
                .request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1).code(200).message("OK")
                .header("Content-Type", "text/event-stream")
                .body(sse.toResponseBody("text/event-stream".toMediaType()))
                .build()
        }.build()
        val store = AiServices.store
        val endpoint = ConsentStore.endpoint("https://api.deepseek.com")!!
        val wasAgreed = PrivacyConsent.isAgreed()
        val wasConsented = ConsentStore.isConsented(store, endpoint)
        runBlocking { PrivacyConsent.agree().join() }
        waitFor("同意隐私政策") { PrivacyConsent.isAgreed().takeIf { it } }
        ConsentStore.grant(store, endpoint)
        ActivityScenario.launch(ImeTestActivity::class.java).use { scenario ->
            val service = service(scenario)
            try {
                main {
                    service.model.setLayout(KeyboardLayoutSetting.QWERTY)
                    service.ai.reload()
                    // "ask" 摆场景时把会话清空，"bar" 收起；onNewField 清掉「已替换」和撤销记录。
                    service.ai.debugScene("ask")
                    service.ai.debugScene("bar")
                    service.ai.updateInstruction("")
                    service.ai.onNewField()
                    service.ai.clientFactoryForTest = { c, k, w -> LLMClient(c, k, w, http = fakeHttp) }
                }
                waitFor("显示润色键") { service.ai.showsPolishKey.takeIf { it } }
                body(scenario, service)
            } finally {
                main {
                    service.ai.clientFactoryForTest = null
                    service.ai.debugScene("bar")
                }
                if (!wasConsented) ConsentStore.revoke(store)
                if (!wasAgreed) runBlocking { PrivacyConsent.revoke().join() }
            }
        }
    }

    /** 把对方输入框里的字整个换成 [text]（照用户在输入框里改字：删光再上屏）。 */
    private fun setField(scenario: ActivityScenario<ImeTestActivity>, service: EnclaveImeService, text: String) {
        main {
            service.currentInputConnection?.deleteSurroundingText(1000, 1000)
            service.currentInputConnection?.commitText(text, 1)
        }
        waitFor("输入框里是「$text」") { fieldText(scenario).takeIf { it == text } }
    }

    private fun fieldText(scenario: ActivityScenario<ImeTestActivity>): String {
        var text = ""
        bounded("fieldText") { scenario.onActivity { text = it.editText.text.toString() } }
        return text
    }

    /**
     * 07-8：横屏九宫格分栏时的 AI（照 iOS 0.98 LandscapeNineMiddle，LN1）：中间那块第一行是 AI 栏，
     * 下面三行那么高的一块放联想；展开时左边替换键，右边识意框或回答卡（左边模式列「切换」在两个之间换），
     * 没配接口、第一次发送前的提示卡也放在这一块里上下滑。
     */
    private fun landscapeNineShots(service: EnclaveImeService, suffix: String) {
        waitFor("横屏") { service.model.landscape.takeIf { it } }
        main {
            service.model.setLayout(KeyboardLayoutSetting.NINE_KEY)
            service.ai.reload()
            service.ai.debugScene("bar")
        }
        waitFor("横屏九宫格分栏") { service.model.landscapeSplit.takeIf { it } }
        shot("ai-40-land-nine-bar$suffix")
        // 风格下拉框跟着中间那块里的风格键弹出。
        main { service.ai.debugScene("dropdown") }
        shot("ai-41-land-nine-dropdown$suffix")
        // 展开：打字进识意框，这块是识意框。
        main { service.ai.debugScene("ask") }
        assertTrue("展开后在识意框里打字", service.ai.target == AiController.Target.INSTRUCTION)
        shot("ai-42-land-nine-ask$suffix")
        // 有结果后点模式列的「切换」回到卡片（这里直接把打字交回对方输入框）。
        for ((i, scene) in listOf("polish", "answer", "running").withIndex()) {
            main {
                service.ai.debugScene(scene)
                service.ai.focusHostAfterResult()
            }
            shot("ai-%02d-land-nine-%s%s".format(43 + i, scene, suffix))
        }
        // 在卡片里改字：AI 栏那一行换成「正在修改」条，只有中间那块宽。
        main { service.ai.debugScene("card") }
        shot("ai-46-land-nine-card$suffix")
        for ((i, scene) in listOf("noKey", "consent").withIndex()) {
            main { service.ai.debugScene(scene) }
            shot("ai-%02d-land-nine-%s%s".format(47 + i, scene, suffix))
            // 提示卡比这块高：往上滑到底，按钮要能露出来点到（02 复查 #207）。从中间那块左边往上拖（避开按钮）；
            // 起点离屏幕底边远一点：从底边往上划是系统的「回到桌面」手势，第一次 CI 就是这样把测试页划走了。
            val dm = service.resources.displayMetrics
            val x = (dm.widthPixels * 0.2).toInt()
            shell("input swipe $x ${(dm.heightPixels * 0.8).toInt()} $x ${(dm.heightPixels * 0.45).toInt()} 500")
            // 滑完先不等主线程空下来，直接截一张（主线程卡住时也留得下画面）。
            SystemClock.sleep(1500)
            shell("screencap -p $DIR/ai-%02d-land-nine-%s-afterswipe%s.png".format(47 + i, scene, suffix))
            shot("ai-%02d-land-nine-%s-scrolled%s".format(47 + i, scene, suffix))
        }
        // 没同意隐私政策的提示卡（矮，不用滑）。
        main { service.ai.debugScene("privacy") }
        shot("ai-49-land-nine-privacy$suffix")
        main {
            service.ai.debugScene("bar")
            service.model.setLayout(KeyboardLayoutSetting.QWERTY)
        }
    }

    companion object {
        const val DIR = "/data/local/tmp/enclave-shots"
        /** 拼音条的内容说明（R.string.ime_pinyin_row，中英日）。 */
        val PINYIN_ROW = setOf("拼音行", "Pinyin row", "ピンインの行")
        // privacy（ai-12）：没同意隐私政策时的提示卡（07-8 第三轮，照 iOS GateCard.privacy）。
        val SCENES = listOf("bar", "dropdown", "help", "ask", "polish", "answer", "running", "error", "consent", "noKey", "card", "privacy")
    }
}
