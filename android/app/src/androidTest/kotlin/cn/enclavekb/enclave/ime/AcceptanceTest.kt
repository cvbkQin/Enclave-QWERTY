package cn.enclavekb.enclave.ime

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.enclavekb.enclave.ai.AIHistory
import cn.enclavekb.enclave.ai.ConsentStore
import cn.enclavekb.enclave.ai.KeyAccounts
import cn.enclavekb.enclave.ai.LLMClient
import cn.enclavekb.enclave.aiapp.AiServices
import cn.enclavekb.enclave.clipboard.ClipboardRecords
import cn.enclavekb.enclave.rime.RimeDeployer
import cn.enclavekb.enclave.settings.PrefKeys
import cn.enclavekb.enclave.settings.Prefs
import cn.enclavekb.enclave.settings.PrivacyConsent
import cn.enclavekb.enclave.words.CommonWord
import cn.enclavekb.enclave.words.KeyboardPhrase
import cn.enclavekb.enclave.words.WordStore
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 装机前的模拟器验收，每个测试是一个阶段，由 android/acceptance/run.sh 按顺序一个个启动：阶段之间进程真的被结束，
 * 也能在两个阶段之间覆盖安装。平时跑整套仪器测试时没有 acceptance 参数，全部跳过。
 *
 * 要在 0.1_21（5e702691）上也能编译，用来对照：只用两版都有的接口，不引用后来才有的类。
 * 结果写进 logcat（[TAG]），一行一条：RESULT|步骤|场景|YES 或 NO|说明。YES 表示符合这一步的预期；旧版是不是该出 NO 由脚本判断。
 * 只用虚构文字和假 Key，AI 结果由 [fakeHttp] 直接返回，不联网。
 */
@RunWith(AndroidJUnit4::class)
class AcceptanceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val args: Bundle = InstrumentationRegistry.getArguments()
    private val imeId = ComponentName(context, EnclaveImeService::class.java).flattenToShortString()
    private val historyFile = File(context.filesDir, "History/${AIHistory.FILE_NAME}")
    private val seedFile = File(context.filesDir, "acceptance-seed.txt")
    private val text: String get() = args.getString("text")!!

    // MARK: 工具

    private fun shell(command: String): String {
        val pfd = instrumentation.uiAutomation.executeShellCommand(command)
        return java.io.FileInputStream(pfd.fileDescriptor).bufferedReader().use { it.readText() }.also { pfd.close() }
    }

    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)

    private fun <T : Any> poll(timeoutMs: Long, check: () -> T?): T? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            check()?.let { return it }
            SystemClock.sleep(20)
        }
        return null
    }

    private fun <T : Any> waitFor(what: String, timeoutMs: Long = 30_000, check: () -> T?): T =
        poll(timeoutMs, check) ?: run {
            // 阶段一结束，被测 App 的页面就没了，要在这里截。
            shell("screencap -p $DIR/${args.getString("version")}-fail-${SystemClock.uptimeMillis()}.png")
            val focus = shell("dumpsys window displays").lineSequence().firstOrNull { "mCurrentFocus" in it }?.trim()
            val s = EnclaveImeService.active
            throw AssertionError("等不到：$what（$focus 键盘开着=${s?.isInputViewActive} 连着=${s?.currentInputEditorInfo?.privateImeOptions}）")
        }

    private fun result(step: Int, case: String, ok: Boolean, detail: String) {
        Log.i(TAG, "RESULT|$step|$case|${if (ok) "YES" else "NO"}|$detail")
    }

    private fun note(what: String) = Log.i(TAG, "NOTE|$what")

    private fun shot(name: String) {
        instrumentation.waitForIdleSync()
        SystemClock.sleep(800)
        shell("screencap -p $DIR/${args.getString("version")}-$name.png")
    }

    @Before
    fun setUp() {
        assumeTrue("只由 android/acceptance/run.sh 启动", args.getString("acceptance") == "1")
        // Compose 有些节点标成「对无障碍不重要」，找字时也要看得到。
        instrumentation.uiAutomation.serviceInfo = instrumentation.uiAutomation.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
        }
        shell("mkdir -p $DIR")
        shell("input keyevent KEYCODE_WAKEUP")
        shell("wm dismiss-keyguard")
        shell("settings put secure show_ime_with_hard_keyboard 1")
        AiServices.init(context)
    }

    private fun useIme() {
        assertTrue("部署失败", runBlocking { RimeDeployer(context).deploy() })
        shell("ime enable $imeId")
        shell("ime set $imeId")
    }

    /** 假的接口配置：地址只用来过同意检查，请求都由 [fakeHttp] 接走。 */
    private fun configure() {
        runBlocking {
            AiServices.setNow("baseURL", JsonPrimitive(BASE_URL))
            AiServices.setNow("model", JsonPrimitive("acceptance-model"))
            Prefs.edit { it[PrefKeys.appLanguage] = "zh" }
            PrivacyConsent.agree().join()
        }
        AiServices.secrets.set(KeyAccounts.POLISH, "sk-acceptance-placeholder")
        waitFor("同意隐私政策") { PrivacyConsent.isAgreed().takeIf { it } }
        ConsentStore.grant(AiServices.store, ConsentStore.endpoint(BASE_URL)!!)
        useIme()
    }

    private fun fakeHttp(answer: String) = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
        val sse = "data: {\"choices\":[{\"delta\":{\"content\":\"$answer\"}}]}\n\ndata: [DONE]\n\n"
        okhttp3.Response.Builder()
            .request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1).code(200).message("OK")
            .header("Content-Type", "text/event-stream")
            .body(sse.toResponseBody("text/event-stream".toMediaType()))
            .build()
    }.build()

    private fun hostService(): EnclaveImeService? = EnclaveImeService.active?.takeIf {
        it.isInputViewActive && it.currentInputEditorInfo?.privateImeOptions == ImeHostActivity.MARKER
    }

    /** 打开另一个进程里的输入框（像微信那样），等键盘连上并稳下来。 */
    private fun openHost(): EnclaveImeService {
        context.startActivity(
            Intent(context, ImeHostActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        )
        return keyboardOnHost()
    }

    /** 等键盘连上输入框并稳下来。页面刚切过来时系统偶尔不理它弹键盘的请求，几秒没弹就照人的做法点一下输入框。 */
    private fun keyboardOnHost(): EnclaveImeService {
        repeat(4) {
            poll(5_000) { hostService()?.takeIf { SystemClock.uptimeMillis() - it.inputViewStartedAt > 1_000 } }?.let { return it }
            note("键盘没自己弹出，点一下输入框")
            find { it.className == "android.widget.EditText" }?.let(::tap)
        }
        return waitFor("键盘连上输入框") { hostService() }
    }

    private fun startPolish(service: EnclaveImeService, source: String, answer: String) {
        main {
            service.ai.reload()
            service.ai.updateExpanded(false)
            service.ai.clientFactoryForTest = { c, k, w -> LLMClient(c, k, w, http = fakeHttp(answer)) }
        }
        waitFor("显示润色键") { service.ai.showsPolishKey.takeIf { it } }
        // 刚连上时系统偶尔重连一次，写进旧连接的字会丢：没写进去就再写。
        waitFor("输入框里有原文") {
            if (field(service) != source) main {
                service.currentInputConnection?.deleteSurroundingText(2000, 2000)
                service.currentInputConnection?.commitText(source, 1)
            }
            SystemClock.sleep(200)
            field(service).takeIf { it == source }
        }
        main { service.ai.polishKeyTapped() }
    }

    private fun field(service: EnclaveImeService): String {
        var t = ""
        main {
            val ic = service.currentInputConnection
            t = ic?.getTextBeforeCursor(2000, 0)?.toString().orEmpty() + ic?.getTextAfterCursor(2000, 0)?.toString().orEmpty()
        }
        return t
    }

    private fun polish(service: EnclaveImeService, answer: String) {
        startPolish(service, "${answer}啊", answer)
        waitFor("润色结束（提示卡=${service.ai.gate} 出错=${service.ai.errorMessage}）") {
            (!service.ai.isRunning && service.ai.session?.current == answer).takeIf { it }
        }
    }

    private fun hide(service: EnclaveImeService) {
        main { service.requestHideSelf(0) }
        waitFor("键盘收起") { (!service.isInputViewActive).takeIf { it } }
    }

    /** 点输入框让键盘再弹出来。 */
    private fun showAgain(): EnclaveImeService {
        waitFor("输入框") { find { it.className == "android.widget.EditText" } }.let(::tap)
        return waitFor("键盘再弹出") { hostService() }.also { SystemClock.sleep(1_000) }
    }

    private fun find(root: AccessibilityNodeInfo? = instrumentation.uiAutomation.rootInActiveWindow, match: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        root ?: return null
        for (i in 0 until root.childCount) find(root.getChild(i) ?: continue, match)?.let { return it }
        return root.takeIf { it.isVisibleToUser && match(it) }
    }

    private fun findText(text: String) = find { text in it.text?.toString().orEmpty() || text in it.contentDescription?.toString().orEmpty() }

    private fun tap(node: AccessibilityNodeInfo) {
        val r = Rect().also(node::getBoundsInScreen)
        shell("input tap ${r.centerX()} ${r.centerY()}")
    }

    private fun tapText(text: String) = tap(waitFor("界面上的「$text」") { findText(text) })

    private fun openApp(key: String, value: String) = context.startActivity(
        Intent().setClassName(context, "cn.enclavekb.enclave.MainActivity").putExtra(key, value).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )

    private fun openHistory() {
        openApp("enclave.tab", "HISTORY")
        waitFor("历史页") { findText("搜索原文和结果") }
        SystemClock.sleep(1_500)
    }

    /** 从飞地 App 切回刚才那个输入框（同一个页面、里面的字还在），像从最近任务里切回去。 */
    private fun backToHost(): EnclaveImeService {
        context.startActivity(
            Intent(context, ImeHostActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
        )
        return keyboardOnHost()
    }

    private fun count(answer: String) = AiServices.history.load().count { e -> e.versions.any { it.text == answer } }

    private fun inFile(answer: String) = historyFile.exists() && answer in historyFile.readText()

    /** 当前会话已经写到盘上（两版都是这个键）。 */
    private fun sessionLanded(answer: String) = answer in Prefs.snapshot[stringPreferencesKey("ai.session")].orEmpty()

    /** 「这一次还没写进历史」的记号已经写到盘上（0.1_22 才有这个键，0.1_21 一直是 false）。 */
    private fun markLanded() = Prefs.snapshot[stringPreferencesKey("ai.session.unrecorded")] != null

    // MARK: 第 1 步：覆盖升级

    private fun digest(): String = buildList {
        AiServices.history.load().forEach { add("历史 ${it.id} ${it.kind} ${it.date} ${it.original} ${it.versions.map { v -> v.text }}") }
        add("历史保留 ${AiServices.history.retention}")
        add("记录历史 ${AiServices.history.isEnabled}")
        AiServices.settings.polish.let { add("接口 ${it.baseURL} ${it.model}") }
        add("Key 还在 ${AiServices.secrets.get(KeyAccounts.POLISH) == "sk-acceptance-placeholder"}")
        add("隐私同意 ${PrivacyConsent.isAgreed()}")
        add("界面语言 ${Prefs.snapshot[PrefKeys.appLanguage]}")
        add("自动保存复制 ${ClipboardRecords.autoSave}")
        WordStore.words.value.forEach { add("常用词 ${it.id} ${it.text} ${it.pinyin}") }
        WordStore.phrases.value.forEach { add("常用语 ${it.title} ${it.text}") }
        ClipboardRecords.load().forEach { add("剪贴板 ${it.id} ${it.text}") }
    }.joinToString("\n")

    @Test
    fun seed() {
        configure()
        AiServices.history.retention = AIHistory.Retention.entries.last()
        runBlocking { Prefs.edit { it[PrefKeys.clipboardAutoSave.key] = true } }
        WordStore.saveWords(listOf(CommonWord("验收词甲", "yan shou ci jia"), CommonWord("验收词乙", "yan shou ci yi")))
        WordStore.savePhrases(listOf(KeyboardPhrase("验收用的常用语", title = "验收")))
        ClipboardRecords.add("验收用的剪贴板记录")
        for (answer in listOf("升级前的第一条结果", "升级前的第二条结果")) {
            polish(openHost(), answer)
            waitFor("历史里有「$answer」") { (count(answer) == 1).takeIf { it } }
        }
        SystemClock.sleep(2_000)
        val seeded = digest()
        assertTrue("数据没放全：$seeded", seeded.lines().size >= 13)
        seedFile.writeText(seeded)
        note("升级前共 ${seeded.lines().size} 项")
        openHistory()
        shot("1-history-before")
    }

    @Test
    fun verifyUpgrade() {
        val before = seedFile.readText().lines()
        val after = digest().lines()
        val code = context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode
        result(1, "覆盖升级后数据一致", before == after, "版本号 $code，${before.size} 项，少了 ${before - after.toSet()}，多了 ${after - before.toSet()}")
        openHistory()
        val seen = listOf("升级前的第一条结果", "升级前的第二条结果").all { findText(it) != null }
        result(1, "历史页看得到旧记录", seen, "")
        shot("1-history-after")
        openApp("enclave.route", "AiApi")
        SystemClock.sleep(2_500)
        shot("1-api-after")
    }

    // MARK: 第 2 步：出结果后结束进程

    /**
     * mode：
     * - hide：出结果，收起键盘，然后结束进程（照步骤做，手能做到的最快大约就是这样）。
     * - held：扣住历史的锁，会话存下半秒后、历史还没写就结束进程（每次都能打到漏记的那一刻）。
     * - gap：同样扣住历史的锁，但会话一存下就结束，不等「还没写」的记号落盘（只看会怎样）。
     * - instant：一出结果就结束进程，不等任何东西落盘（人做不到，只看会怎样）。
     */
    @Test
    fun polishThenKill() {
        configure()
        val service = openHost()
        val mode = args.getString("mode")
        if (mode == "held" || mode == "gap") {
            val held = CountDownLatch(1)
            thread(isDaemon = true) { synchronized(AiServices.history) { held.countDown(); Thread.sleep(600_000) } }
            held.await()
        }
        startPolish(service, "${text}啊", text)
        val deadline = SystemClock.uptimeMillis() + 30_000
        while (service.ai.session?.current != text) {
            check(SystemClock.uptimeMillis() < deadline) { "没出结果：提示卡=${service.ai.gate} 出错=${service.ai.errorMessage}" }
        }
        val shownAt = SystemClock.uptimeMillis()
        when (mode) {
            "hide" -> hide(service)
            "held", "gap" -> {
                // DataStore 先更新内存里的值、再把临时文件换成正式文件：gap 要看真正的文件，不然会杀在换文件之前。
                val file = java.io.File(context.filesDir, "datastore/enclave.preferences_pb")
                while (if (mode == "gap") text !in file.readBytes().decodeToString() else !sessionLanded(text)) check(SystemClock.uptimeMillis() < deadline) { "会话没存下" }
                val landedAt = SystemClock.uptimeMillis()
                if (mode == "held") {
                    val marked = poll(500) { SystemClock.uptimeMillis().takeIf { markLanded() } }
                    note("$text：会话出结果后 ${landedAt - shownAt} ms 落盘，记号${marked?.let { "再过 ${it - landedAt} ms 落盘" } ?: "没有"}")
                    SystemClock.sleep(maxOf(0L, landedAt + 500 - SystemClock.uptimeMillis()))
                }
            }
        }
        val written = inFile(text)
        Log.i(TAG, "KILL|$mode|$text|出结果后 ${SystemClock.uptimeMillis() - shownAt} ms 结束，结束前历史文件里有=$written 会话已存=${sessionLanded(text)} 记号已存=${markLanded()}")
        Process.killProcess(Process.myPid())
    }

    @Test
    fun checkRecorded() {
        // 诊断：这个进程刚起来、界面还没开时，盘上还剩什么。
        val disk = java.io.File(context.filesDir, "datastore/enclave.preferences_pb").readBytes().decodeToString()
        Log.i(TAG, "DISK|$text|会话在=${text in disk} 记号在=${"ai.session.unrecorded" in disk} 历史里有=${inFile(text)}")
        val atStart = inFile(text)
        openHistory()
        val n = poll(8_000) { count(text).takeIf { it > 0 } } ?: 0
        val seen = poll(5_000) { findText(text) } != null
        if (n == 1 && !seen) shot("2-not-seen-$text")
        result(2, args.getString("mode")!!, n == 1 && seen, "$text：历史里 $n 条，页面上${if (seen) "有" else "没有"}，打开历史页前文件里有=$atStart")
        if (args.getString("shot") == "1") shot("2-${args.getString("mode")}")
    }

    // MARK: 第 3 步：删掉的不回来

    @Test
    fun deleteThenShow() {
        configure()
        var service = openHost()
        polish(service, text)
        waitFor("历史里有这一条") { (count(text) == 1).takeIf { it } }
        openHistory()
        shot("3-before-delete")
        tapText(text)
        tapText("删除这条")
        waitFor("删掉了") { (count(text) == 0).takeIf { it } }
        SystemClock.sleep(1_500)
        shot("3-after-delete")
        service = backToHost()
        hide(service)
        service = showAgain()
        hide(service)
        SystemClock.sleep(1_000)
        result(3, "键盘弹出再收起", count(text) == 0, "历史里 ${count(text)} 条")
        service = showAgain()
        val kept = service.ai.session?.current == text
        if (kept) main { service.ai.insert() }
        SystemClock.sleep(1_500)
        result(3, "删掉后再点一次插入", count(text) == 0, "键盘上那张卡${if (kept) "还在，点了插入" else "已经清掉，没有可点的"}；历史里 ${count(text)} 条")
    }

    /** 上一个阶段结束后进程已经没了：重新开 App 看，不该有这一条。 */
    @Test
    fun checkAbsent() {
        val step = args.getString("step")!!.toInt()
        openHistory()
        SystemClock.sleep(1_500)
        val n = count(text)
        result(step, args.getString("case")!!, n == 0 && findText(text) == null, "$text：历史里 $n 条")
        shot("$step-after-restart")
    }

    // MARK: 第 4 步：关着记录时的不出现

    @Test
    fun historyOff() {
        configure()
        openHost()
        openApp("enclave.route", "AiHistorySettings")
        tapText("记录润色和问答")
        waitFor("记录关掉") { (!AiServices.history.isEnabled).takeIf { it } }
        shot("4-off")
        var service = backToHost()
        polish(service, text)
        SystemClock.sleep(1_000)
        result(4, "关着时润色", count(text) == 0, "历史里 ${count(text)} 条")
        hide(service)
        openApp("enclave.route", "AiHistorySettings")
        tapText("记录润色和问答")
        waitFor("记录打开") { AiServices.history.isEnabled.takeIf { it } }
        service = backToHost()
        hide(service)
        SystemClock.sleep(1_000)
        openHistory()
        result(4, "再打开后看历史", count(text) == 0 && findText(text) == null, "历史里 ${count(text)} 条")
        shot("4-on-again")
    }

    // MARK: 第 5 步：键盘刚弹出就复制

    /**
     * 照 ClipboardPanelTest.copyRightAfterShowIsSavedAndPending 的做法，但最多等 15 秒，记下到底多久才存下。
     * 同时记主线程排队多久、复制事件多久才来：存得晚是主线程忙，还是事件没来、来了没存，一看就分得开。
     * mode：cold 每次重建输入法服务（那项测试就是这样）；warm 不重建、换另一个进程的输入框；
     * blocked 复制前先占住主线程 2 秒，看晚到时会不会丢。
     */
    @Test
    fun copyRightAfterShow() {
        configure()
        runBlocking { Prefs.edit { it[PrefKeys.clipboardAutoSave.key] = true } }
        waitFor("自动保存打开") { ClipboardRecords.autoSaveActive.takeIf { it } }
        val mode = args.getString("mode")!!
        val rounds = args.getString("rounds")!!.toInt()
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        val eventAt = AtomicLong()
        main { clipboard.addPrimaryClipChangedListener { eventAt.compareAndSet(0, SystemClock.uptimeMillis()) } }
        val times = mutableListOf<Long>()
        var lost = 0
        for (i in 1..rounds) {
            ClipboardRecords.clear()
            if (mode != "warm") {
                shell("ime reset")
                waitFor("旧服务销毁") { (EnclaveImeService.active?.isInputViewActive != true).takeIf { it } }
                shell("ime enable $imeId")
                shell("ime set $imeId")
            }
            val launchedAt = SystemClock.uptimeMillis()
            val activity = if (mode == "warm") ImeHostActivity::class.java else ImeTestActivity::class.java
            context.startActivity(Intent(context, activity).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            val service = waitFor("键盘弹出") {
                EnclaveImeService.active?.takeIf { it.isInputViewActive && it.inputViewStartedAt >= launchedAt }
            }
            val since = SystemClock.uptimeMillis() - service.inputViewStartedAt
            val line = "$mode 第 $i 次弹出后马上复制的一句"
            eventAt.set(0)
            main {
                if (mode == "blocked") Handler(Looper.getMainLooper()).post { SystemClock.sleep(2_000) }
                clipboard.setPrimaryClip(ClipData.newPlainText("test", line))
            }
            val copiedAt = SystemClock.uptimeMillis()
            val mainAt = AtomicLong()
            Handler(Looper.getMainLooper()).post { mainAt.set(SystemClock.uptimeMillis()) }
            val saved = poll(15_000) { SystemClock.uptimeMillis().takeIf { ClipboardRecords.load().any { r -> r.text == line } } }
            val pending = poll(1_500) { true.takeIf { service.ai.helpShowsPending } } ?: false
            poll(3_000) { true.takeIf { mainAt.get() != 0L && eventAt.get() != 0L } }
            val queued = mainAt.get().let { if (it == 0L) "一直没轮到" else "${it - copiedAt} ms" }
            val event = eventAt.get().let { if (it == 0L) "没来" else "${it - copiedAt} ms" }
            if (saved != null) times += saved - copiedAt else lost++
            Log.i(TAG, "CLIP|$mode|$i|弹出 $since ms 后复制|存下 ${saved?.let { "${it - copiedAt} ms" } ?: "没有"}|主线程排队 $queued|事件 $event|帮回键亮=$pending" +
                if (saved == null) "|自动保存=${ClipboardRecords.autoSaveActive} 键盘开着=${service.isInputViewActive} 还是这个服务=${EnclaveImeService.active === service} 无痕=${service.model.quick.privateField} 有新的=${service.model.quick.hasNew}" else "")
        }
        val late = times.count { it > 1_500 }
        val case = mode + if (args.getString("load") == "1") "（CPU 占满）" else ""
        result(5, case, lost == 0, "$rounds 次，没存 $lost 次，超过 1.5 秒才存 $late 次；中位数 ${times.sorted().getOrNull(times.size / 2)} ms，最长 ${times.maxOrNull()} ms")
        shot("5-$mode")
    }

    companion object {
        const val TAG = "EnclaveAcceptance"
        const val DIR = "/data/local/tmp/enclave-acceptance"
        const val BASE_URL = "https://acceptance.invalid/v1"
    }
}
