package cn.enclavekb.enclave.ime

import android.content.ComponentName
import android.content.Intent
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.enclavekb.enclave.MainActivity
import cn.enclavekb.enclave.ai.ConsentStore
import cn.enclavekb.enclave.ai.KeyAccounts
import cn.enclavekb.enclave.ai.LLMClient
import cn.enclavekb.enclave.aiapp.AiServices
import cn.enclavekb.enclave.ime.keyboard.KeyboardLayoutSetting
import cn.enclavekb.enclave.rime.RimeDeployer
import cn.enclavekb.enclave.settings.PrefKeys
import cn.enclavekb.enclave.settings.Prefs
import cn.enclavekb.enclave.settings.PrivacyConsent
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.buffer
import okio.source
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * T128 录屏：AI 栏、回答卡、帮回等待条、候选栏、App 换页和 AI 页开关的动画，每段一个 mp4（浅色、深色），给 02 对 iOS。
 * 只在 CI 提交说明带「[录屏]」时跑（scripts/android-motion.sh 传 enclave.motion=true），平时的仪器测试里直接跳过。
 * 录屏时把系统动画临时打开（三项缩放 1），录完关回去。手势用 UiAutomation 注入触摸，节奏和真手一样（shell input 一条要 0.3 秒）。
 * 不发真请求：假接口、假 Key，OkHttp 拦截器等一会儿再回一段 SSE（让「执行中」看得见）。文件名是 清单编号-内容-light|dark，脚本再换成中文。
 */
@RunWith(AndroidJUnit4::class)
class MotionRecordingTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val imeId = ComponentName(context, EnclaveImeService::class.java).flattenToShortString()
    private val density get() = context.resources.displayMetrics.density

    private fun shell(command: String): String {
        val pfd = instrumentation.uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().use { it.readText() }
    }

    private fun step(what: String) = Log.i(TAG, what)

    private fun <T : Any> waitFor(what: String, timeoutMs: Long = 20_000, check: () -> T?): T {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            check()?.let { return it }
            SystemClock.sleep(20)
        }
        throw AssertionError("等不到：$what")
    }

    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)

    // MARK: 录屏

    /** 录一段：先录 0.6 秒静止画面，做 [block]，再录 [tailMs] 看动画收尾。 */
    private fun rec(name: String, tailMs: Long = 1200, block: () -> Unit) {
        step("rec $name")
        shell("rm -f $DIR/$name.mp4")
        val pfd = instrumentation.uiAutomation.executeShellCommand("screenrecord --bit-rate 2000000 --time-limit 60 $DIR/$name.mp4")
        SystemClock.sleep(900)
        try {
            block()
            SystemClock.sleep(tailMs)
        } catch (e: Throwable) {
            // 一段出错不影响后面几段：记下来接着录。
            step("rec $name failed: $e")
        } finally {
            shell("pkill -INT screenrecord")
            val deadline = SystemClock.uptimeMillis() + 8_000
            while (SystemClock.uptimeMillis() < deadline && shell("pidof screenrecord").isNotBlank()) SystemClock.sleep(100)
            pfd.close()
            step("rec $name done: " + shell("ls -l $DIR/$name.mp4").trim())
        }
    }

    // MARK: 注入触摸（屏幕坐标）

    private var downAt = 0L

    private fun touch(action: Int, x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        if (action == MotionEvent.ACTION_DOWN) downAt = now
        val event = MotionEvent.obtain(downAt, now, action, x, y, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
        instrumentation.uiAutomation.injectInputEvent(event, true)
        event.recycle()
    }

    private fun tap(r: Rect) {
        touch(MotionEvent.ACTION_DOWN, r.center.x, r.center.y)
        SystemClock.sleep(70)
        touch(MotionEvent.ACTION_UP, r.center.x, r.center.y)
    }

    /** 按住 [ms] 再往上拖出去松手：只看按下的样子，不触发点按。 */
    private fun hold(r: Rect, ms: Long = 500) {
        touch(MotionEvent.ACTION_DOWN, r.center.x, r.center.y)
        SystemClock.sleep(ms)
        val out = r.top - 260 * density
        for (i in 1..6) {
            touch(MotionEvent.ACTION_MOVE, r.center.x, r.center.y + (out - r.center.y) * i / 6)
            SystemClock.sleep(8)
        }
        touch(MotionEvent.ACTION_UP, r.center.x, out)
    }

    /** 从 (x, y) 跟手拖 [dy] 像素，用 [ms] 毫秒，每 16 毫秒一个点。 */
    private fun drag(x: Float, y: Float, dx: Float, dy: Float, ms: Long) {
        val steps = (ms / 16).coerceAtLeast(1)
        for (i in 1..steps) {
            val t = i.toFloat() / steps
            touch(MotionEvent.ACTION_MOVE, x + dx * t, y + dy * t)
            SystemClock.sleep(16)
        }
    }

    /** 按住回车：等十字出来，拖到上格、回中间、拖到左格，再拖出十字松手（取消，什么都不做）。[k] 是回车键帽（屏幕坐标）。 */
    private fun enterCrossTour(k: Rect) {
        // 按在键的上半截：全键盘的回车在最下一排，按在中间往上拖，模拟器把它当成了从底边上划回桌面（第四次录屏进了最近任务）。
        val x = k.center.x
        val y = k.top + k.height * 0.3f
        val cell = 46 * density
        val upY = k.top - 7 * density - cell / 2
        val leftX = k.left - 6 * density - minOf(k.width, 120 * density) / 2
        val leftY = k.bottom - cell / 2
        touch(MotionEvent.ACTION_DOWN, x, y)
        SystemClock.sleep(700)
        drag(x, y, 0f, upY - y, 400)
        SystemClock.sleep(700)
        drag(x, upY, 0f, y - upY, 300)
        SystemClock.sleep(500)
        drag(x, y, leftX - x, leftY - y, 400)
        SystemClock.sleep(700)
        val outX = leftX - 40 * density
        val outY = leftY - 160 * density
        drag(leftX, leftY, outX - leftX, outY - leftY, 400)
        SystemClock.sleep(500)
        touch(MotionEvent.ACTION_UP, outX, outY)
    }

    // MARK: 找节点（键盘窗口、App 窗口里的 Compose 语义树，屏幕坐标）

    private fun composeRoots(view: android.view.View): List<androidx.compose.ui.platform.ViewRootForTest> = when (view) {
        is androidx.compose.ui.platform.ViewRootForTest -> listOf(view)
        is android.view.ViewGroup -> (0 until view.childCount).flatMap { composeRoots(view.getChildAt(it)) }
        else -> emptyList()
    }

    /** [last]：有几个时取最下面那个（底部标签栏的「键盘」「设置」）。 */
    private fun find(root: () -> android.view.View?, what: String, timeoutMs: Long = 8_000, last: Boolean = false, match: (SemanticsNode) -> Boolean): Rect = waitFor(what, timeoutMs) {
        var found: Rect? = null
        main {
            val view = root() ?: return@main
            // 只要露在屏幕上的（滑动区里滑出去的键也在语义树里）。
            val screenW = view.rootView.width.toFloat()
            val screenH = context.resources.displayMetrics.heightPixels.toFloat()
            val shown = composeRoots(view).asSequence()
                .flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false).asSequence() }
                .filter(match)
                .map { Rect(it.positionOnScreen, androidx.compose.ui.geometry.Size(it.size.width.toFloat(), it.size.height.toFloat())) }
                .filter { it.width > 0 && it.height > 0 && it.center.x in 0f..screenW && it.center.y in 0f..screenH }
                .toList()
            found = if (last) shown.maxByOrNull { it.center.y } else shown.firstOrNull()
        }
        found
    }

    /** 内容说明等于 [labels] 之一；以「*」结尾的按开头比（替换键的说明是「替换，按住上滑插入」）。 */
    private fun desc(node: SemanticsNode, labels: Set<String>) =
        node.config.getOrNull(SemanticsProperties.ContentDescription)?.any { d ->
            labels.any { if (it.endsWith("*")) d.startsWith(it.dropLast(1)) else d == it }
        } == true

    private fun text(node: SemanticsNode, value: String) =
        node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == value } == true

    private fun key(service: EnclaveImeService, vararg labels: String) =
        find({ service.window?.window?.decorView }, labels.first()) { desc(it, labels.toSet()) }

    /** 找不到（这个样子下没有这颗键）时是 null，不报错。 */
    private fun tryKey(service: EnclaveImeService, vararg labels: String): Rect? = try {
        find({ service.window?.window?.decorView }, labels.first(), 2_000) { desc(it, labels.toSet()) }
    } catch (_: AssertionError) {
        step("没有 ${labels.first()}")
        null
    }

    // MARK: 假模型

    private val calls = java.util.concurrent.atomic.AtomicInteger(0)
    private var replies = listOf("文件我看过了，整体没问题，就是第三页有个数字好像不太对，麻烦你再核对一下。")
    private var delayMs = 1200L
    /** 回复分两段到：前一半先到，隔这么久再到后一半（录屏里看得见「AI 正在回答…」这类生成中、已经判断出类型的样子）。 */
    private val gapMs = 1000L

    /** 一段一段吐字节，段和段之间停 [gapMs]（假的流式回复）。 */
    private class PartsStream(private val parts: List<ByteArray>, private val gapMs: Long) : java.io.InputStream() {
        private var part = 0
        private var pos = 0

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            while (part < parts.size && pos >= parts[part].size) {
                part += 1
                pos = 0
                if (part < parts.size) SystemClock.sleep(gapMs)
            }
            if (part >= parts.size) return -1
            val n = minOf(len, parts[part].size - pos)
            System.arraycopy(parts[part], pos, b, off, n)
            pos += n
            return n
        }
    }

    private val fakeHttp = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
        SystemClock.sleep(delayMs)
        val text = replies[minOf(calls.getAndIncrement(), replies.size - 1)]
        fun event(s: String) = "data: {\"choices\":[{\"delta\":{\"content\":\"$s\"}}]}\n\n"
        val half = text.length / 2
        val parts = listOf(event(text.take(half)), event(text.drop(half)) + "data: [DONE]\n\n").map { it.toByteArray() }
        okhttp3.Response.Builder()
            .request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1).code(200).message("OK")
            .header("Content-Type", "text/event-stream")
            .body(PartsStream(parts, gapMs).source().buffer().asResponseBody("text/event-stream".toMediaType(), -1))
            .build()
    }.build()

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

    /** 每段之前回到干净的收起状态，输入框里放一句话。 */
    private fun reset(scenario: ActivityScenario<ImeTestActivity>, service: EnclaveImeService, field: String = "那个文件我看了一下大概没啥问题就是第三页有个数好像不太对你再看看") {
        main {
            service.ai.debugScene("ask")
            service.ai.debugScene("bar")
            service.ai.updateInstruction("")
            service.ai.onNewField()
            service.currentInputConnection?.deleteSurroundingText(1000, 1000)
            service.currentInputConnection?.commitText(field, 1)
        }
        calls.set(0)
        SystemClock.sleep(600)
    }

    @Test
    fun record() {
        assumeTrue("只在要录屏时跑", InstrumentationRegistry.getArguments().getString("enclave.motion") == "true")
        // 浅色、深色各跑一遍（脚本先切好深浅色再启动，进程一起来就是那个颜色）：同一个进程里中途切深色，
        // 键盘收着时切的键盘没跟上（第三次录屏），开着时切的键盘再也弹不出来（第四次录屏，等不到飞地输入法弹出）。
        val mode = InstrumentationRegistry.getArguments().getString("enclave.motion.mode") ?: "light"
        assertSetUp()
        try {
            shell("cmd uimode night " + if (mode == "dark") "yes" else "no")
            SystemClock.sleep(1500)
            keyboardClips(mode)
            appClips(mode)
            if (mode == "dark") {
                try {
                    nightSwitchedWhileHidden()
                } catch (e: Throwable) {
                    step("切浅色后弹出：$e")
                }
            }
        } finally {
            for (s in listOf("animator_duration_scale", "transition_animation_scale", "window_animation_scale")) shell("settings put global $s 0")
            shell("cmd uimode night no")
            shell("wm size reset")
            shell("wm density reset")
            shell("ime reset")
            AiServices.secrets.set(KeyAccounts.POLISH, null)
            runBlocking {
                for (k in listOf("baseURL", "model", "helpAuto")) AiServices.setNow(k, null)
                Prefs.edit { it.remove(PrefKeys.appLanguage) }
            }
        }
    }

    private fun assertSetUp() {
        step("setUp")
        check(runBlocking { RimeDeployer(context).deploy() }) { "部署失败" }
        AiServices.init(context)
        runBlocking {
            AiServices.setNow("baseURL", JsonPrimitive("https://api.deepseek.com"))
            AiServices.setNow("model", JsonPrimitive("deepseek-chat"))
            AiServices.setNow("helpAuto", JsonPrimitive(true))
            Prefs.edit { it[PrefKeys.appLanguage] = "zh" }
            PrivacyConsent.agree().join()
        }
        AiServices.secrets.set(KeyAccounts.POLISH, "sk-screenshot-placeholder")
        ConsentStore.grant(AiServices.store, ConsentStore.endpoint("https://api.deepseek.com")!!)
        shell("settings put secure show_ime_with_hard_keyboard 1")
        shell("ime enable $imeId")
        shell("ime set $imeId")
        shell("mkdir -p $DIR")
        for (s in listOf("animator_duration_scale", "transition_animation_scale", "window_animation_scale")) shell("settings put global $s 1")
        // CI 模拟器是 320×640、密度 1，录出来太糊：临时放大到 1.5 倍（版面的 dp 不变），录完还原。
        shell("wm size 480x960")
        shell("wm density 240")
        SystemClock.sleep(2500)
    }

    /**
     * 让本进程的 ValueAnimator 认到「系统动画开着」（AiController.fullMotion 看它）：进程起来时读过一次缩放（那时 CI 是 0），
     * 之后只在有窗口会话时收到改动通知；setUp 改成 1 时还没有窗口，就一直是 0（第二次录屏里执行中没有流光、帮回没有笔刷）。
     * 键盘窗口出来以后再改一次。
     */
    private fun kickAnimatorScale() {
        shell("settings put global animator_duration_scale 0.5")
        SystemClock.sleep(400)
        shell("settings put global animator_duration_scale 1")
        waitFor("系统动画开着", 5_000) { android.animation.ValueAnimator.areAnimatorsEnabled().takeIf { it } }
        SystemClock.sleep(300)
    }

    // MARK: 键盘里的几段

    /**
     * 键盘的几段（[mode] 是这一轮的深浅色）。
     */
    private fun keyboardClips(mode: String) {
        ActivityScenario.launch(ImeTestActivity::class.java).use { scenario -> keyboardClips(scenario, mode) }
    }

    private fun night(res: android.content.res.Resources?) = when (res?.configuration?.uiMode?.and(android.content.res.Configuration.UI_MODE_NIGHT_MASK)) {
        null -> "?"
        android.content.res.Configuration.UI_MODE_NIGHT_YES -> "dark"
        else -> "light"
    }

    private fun logNight(service: EnclaveImeService, what: String) {
        var view: String? = null
        main { view = night(service.window?.window?.decorView?.resources) }
        step("$what: service=${night(service.resources)} base=${night(service.baseContext.resources)} app=${night(service.applicationContext.resources)} view=$view")
    }

    /**
     * 键盘收着时系统切深浅色，再弹出来键盘跟不跟（用户真实场景：傍晚自动切深色）。只记下来、截一张图，不判对错。
     * 进来时是深色、键盘上一次是深色；切成浅色后在新的输入框里弹键盘。
     */
    private fun nightSwitchedWhileHidden() {
        shell("cmd uimode night no")
        SystemClock.sleep(2000)
        ActivityScenario.launch(ImeTestActivity::class.java).use { scenario ->
            val service = service(scenario)
            main { service.ai.debugScene("bar") }
            SystemClock.sleep(1500)
            logNight(service, "切浅色后弹出")
            shell("screencap -p $DIR/diag-night-switched-while-hidden.png")
        }
    }

    private fun keyboardClips(scenario: ActivityScenario<ImeTestActivity>, mode: String) {
        run {
            var service = service(scenario)
            logNight(service, "night $mode")
            main {
                service.model.setLayout(KeyboardLayoutSetting.QWERTY)
                service.ai.reload()
                service.ai.clientFactoryForTest = { c, k, w -> LLMClient(c, k, w, http = fakeHttp) }
            }
            waitFor("显示润色键") { service.ai.showsPolishKey.takeIf { it } }
            kickAnimatorScale()
            try {
                // 润色：收起时点（快速模式，键上执行中、绿勾、扫光，结果直接换掉输入框）。
                reset(scenario, service)
                rec("polish-quick-$mode", 2600) { tap(key(service, "AI 润色", "AI Polish")) }
                // 润色：展开后点（回答卡里出结果）。
                reset(scenario, service)
                rec("polish-card-$mode", 2600) {
                    tap(key(service, "展开结果", "Show result"))
                    SystemClock.sleep(700)
                    tap(key(service, "AI 润色", "AI Polish"))
                }
                // 问答：识意框里有问题，点问答键。
                reset(scenario, service)
                replies = listOf("意思差不多。「看看」更随意；「看一下」稍客气，像请对方花点时间。")
                main { service.ai.debugScene("ask") }
                SystemClock.sleep(500)
                rec("ask-run-$mode", 2600) { tap(key(service, "AI 问答", "AI Ask")) }
                replies = listOf("好呀，周六中午怎么样？")

                // B1 帮回键弹出；B3 走满自动回（接着执行到成功）。
                reset(scenario, service, "")
                rec("B1-B3-help-pop-full-$mode", 5000) {
                    main { service.ai.debugScene("help") }
                    SystemClock.sleep(1500)
                    tap(key(service, "AI 帮回", "AI Reply"))
                }
                // B3 点识意框停下。
                reset(scenario, service, "")
                main { service.ai.debugScene("help") }
                SystemClock.sleep(1200)
                rec("B3-stop-$mode", 1800) {
                    tap(key(service, "AI 帮回", "AI Reply"))
                    SystemClock.sleep(700)
                    // 等待条出来时识意框可能被盖住：找不到就直接走点识意框的那条路。
                    tryKey(service, "识意框", "AI input box")?.let(::tap) ?: main { service.ai.focusAsk() }
                }
                // 帮回执行中点停：走满后在执行中再点一下帮回键。
                reset(scenario, service, "")
                main { service.ai.debugScene("help") }
                SystemClock.sleep(1200)
                delayMs = 4000
                rec("help-stop-$mode", 1500) {
                    tap(key(service, "AI 帮回", "AI Reply"))
                    SystemClock.sleep(2600)
                    tap(key(service, "AI 帮回", "AI Reply"))
                }
                delayMs = 1200
                // B3 系统关了动画：卡头「1.5 秒后自动回」，走满时卡边绿色淡入淡出。
                reset(scenario, service, "")
                main { service.ai.debugScene("help") }
                SystemClock.sleep(1200)
                shell("settings put global animator_duration_scale 0")
                SystemClock.sleep(800)
                rec("B3-reduced-$mode", 2600) { tap(key(service, "AI 帮回", "AI Reply")) }
                shell("settings put global animator_duration_scale 1")
                SystemClock.sleep(800)
                service = service(scenario)

                // A3 帮回键绿圈：点帮回、点识意框停下、写要求，键外一圈绿 0.2 秒淡入。
                reset(scenario, service, "")
                main { service.ai.debugScene("help") }
                SystemClock.sleep(1500)
                rec("A3-ring-$mode", 1500) {
                    tap(key(service, "AI 帮回", "AI Reply"))
                    SystemClock.sleep(700)
                    main { service.ai.focusAsk() }
                    SystemClock.sleep(900)
                    main { service.ai.updateInstruction("语气热情一点") }
                }
                // 帮回键收回：复制的那句用掉了（这里用「自己复制」），缩到 0.8、淡出，后面的键补位。
                reset(scenario, service, "")
                main { service.ai.debugScene("help") }
                SystemClock.sleep(1800)
                rec("B1-retract-$mode", 1200) { main { service.ai.noteOwnCopy() } }
                // B2「复制后弹出帮回键」关着：刚复制别人的话，润色键的 ✨ 换成帮回 logo（交叉淡化 0.25 秒加缩放），用掉了换回来。
                runBlocking { AiServices.setNow("helpAuto", JsonPrimitive(false)) }
                main { service.ai.reload() }
                reset(scenario, service, "")
                SystemClock.sleep(600)
                rec("B2-logo-$mode", 1200) {
                    main { service.ai.debugScene("help") }
                    SystemClock.sleep(1800)
                    main { service.ai.noteOwnCopy() }
                }
                runBlocking { AiServices.setNow("helpAuto", JsonPrimitive(true)) }
                main { service.ai.reload() }
                SystemClock.sleep(400)

                // A1 按下：润色、问答、▭、撤销、回答卡小按钮各按住 0.5 秒（不松在键上，不触发）。
                reset(scenario, service)
                main {
                    service.ai.debugScene("polish")
                    service.ai.replace()
                }
                SystemClock.sleep(800)
                rec("A1-press-$mode", 600) {
                    for (label in listOf(arrayOf("AI 润色", "AI Polish"), arrayOf("AI 问答", "AI Ask"), arrayOf("收起结果", "Hide result"), arrayOf("撤销", "Undo"), arrayOf("复制", "Copy"))) {
                        tryKey(service, *label)?.let { hold(it) }
                        SystemClock.sleep(500)
                    }
                }
                // A10 滚轮上滑：按住、往上转过去（过 16 换、轻震）、停一下、松手执行、回弹。另录慢放 ×4。
                for ((suffix, scale) in listOf("" to 1, "-slow4" to 4)) {
                    if (scale != 1 && mode == "dark") continue
                    reset(scenario, service)
                    main { service.ai.debugScene("polish") }
                    shell("settings put global animator_duration_scale $scale")
                    SystemClock.sleep(800)
                    rec("A10-wheel$suffix-$mode", 1500L * scale) {
                        val k = key(service, "替换*", "Replace*")
                        touch(MotionEvent.ACTION_DOWN, k.center.x, k.center.y)
                        SystemClock.sleep(300L * scale)
                        drag(k.center.x, k.center.y, 0f, -44 * density, 450L * scale)
                        SystemClock.sleep(500L * scale)
                        touch(MotionEvent.ACTION_UP, k.center.x, k.center.y - 44 * density)
                    }
                    shell("settings put global animator_duration_scale 1")
                }
                // B5 翻版本（上一版、下一版，0.2 秒 easeOut）。
                reset(scenario, service)
                main { service.ai.debugScene("versions") }
                SystemClock.sleep(800)
                rec("B5-versions-$mode") {
                    main { service.ai.showVersion(-1) }
                    SystemClock.sleep(1000)
                    main { service.ai.showVersion(1) }
                }
                // B6 回答卡 2 行 ↔ 4 行（卡上 ⤢）。
                rec("B6-rows-$mode") {
                    tap(key(service, "展开", "Expand"))
                    SystemClock.sleep(1000)
                    tap(key(service, "收起", "Collapse"))
                }
                // B7 卡里的小提示：「已复制」、替换后的提示。
                rec("B7-notes-$mode", 2500) {
                    tap(key(service, "复制", "Copy"))
                    SystemClock.sleep(1800)
                    main { service.ai.replace() }
                }
                // C1 候选栏 ∨ 展开、收起，动画中途再点立刻反过来。
                reset(scenario, service, "")
                for (c in "nihao") {
                    main { service.onAction(UiAction.Key(KeyAction.Letter(c))) }
                    SystemClock.sleep(60)
                }
                waitFor("拼音在拼") { service.model.composition.takeIf { it.isNotEmpty() } }
                SystemClock.sleep(600)
                rec("C1-candidates-$mode") {
                    val chevron = key(service, "展开候选", "Show all candidates")
                    tap(chevron)
                    SystemClock.sleep(1000)
                    tap(chevron)
                    SystemClock.sleep(1000)
                    main { service.model.toggleCandidates() }
                    SystemClock.sleep(110)
                    main { service.model.toggleCandidates() }
                }
                main { service.onAction(UiAction.Key(KeyAction.Reset)) }
                // C2 键盘上的小提示（淡入 0.15、淡出 0.25）。
                rec("C2-toast-$mode", 600) {
                    main { service.model.showToast("已复制") }
                    SystemClock.sleep(2500)
                }
                // T129 EA1 / EA2 回车识意（回答卡展开、识意框有字）：九宫格按住回车弹十字，拖到上格（润色）、回中间、
                // 拖到左格（问答）、拖出十字松手（取消）；再录一段往上一划直接润色到出结果；全键盘也按住拖一遍。
                for (layout in listOf(KeyboardLayoutSetting.NINE_KEY, KeyboardLayoutSetting.QWERTY)) {
                    val tag = if (layout == KeyboardLayoutSetting.NINE_KEY) "nine" else "qwerty"
                    reset(scenario, service)
                    main {
                        service.model.setLayout(layout)
                        service.ai.debugScene("ask")
                    }
                    SystemClock.sleep(900)
                    rec("EA2-cross-$tag-$mode", 900) { enterCrossTour(key(service, "识意", "Smart Ask")) }
                }
                reset(scenario, service)
                main {
                    service.model.setLayout(KeyboardLayoutSetting.NINE_KEY)
                    service.ai.debugScene("ask")
                }
                SystemClock.sleep(900)
                rec("EA2-swipe-$mode", 2600) {
                    val k = key(service, "识意", "Smart Ask")
                    val y = k.top + k.height * 0.3f
                    touch(MotionEvent.ACTION_DOWN, k.center.x, y)
                    SystemClock.sleep(60)
                    drag(k.center.x, y, 0f, -40 * density, 160)
                    SystemClock.sleep(120)
                    touch(MotionEvent.ACTION_UP, k.center.x, y - 40 * density)
                }
                main { service.model.setLayout(KeyboardLayoutSetting.QWERTY) }
            } finally {
                main {
                    service.ai.clientFactoryForTest = null
                    service.ai.debugScene("bar")
                }
            }
        }
    }

    // MARK: App 里的几段

    private fun appClips(mode: String) {
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, "SETTINGS")
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            var activity: MainActivity? = null
            scenario.onActivity { activity = it }
            val root = { activity?.window?.decorView }
            SystemClock.sleep(1500)
            // 换页：进一页、返回；底部三个标签切换，再进一页、返回。
            // （边缘返回手势 CI 模拟器不认 input swipe 注入的，第三次录屏没有反应；返回手势和返回键走同一个动画。）
            rec("T128-transitions-$mode", 1200) {
                tap(find(root, "语言") { text(it, "语言") })
                SystemClock.sleep(1300)
                instrumentation.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
                SystemClock.sleep(1300)
                tap(find(root, "键盘标签", last = true) { text(it, "键盘") })
                SystemClock.sleep(1000)
                tap(find(root, "首页标签", last = true) { text(it, "首页") })
                SystemClock.sleep(1000)
                tap(find(root, "设置标签", last = true) { text(it, "设置") })
                SystemClock.sleep(1000)
                tap(find(root, "语言") { text(it, "语言") })
                SystemClock.sleep(1300)
                instrumentation.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
            }
        }
        // C3 AI 页：关掉、打开「在键盘上显示润色键」「在键盘上显示问答键」，下面几行收起、联网一组变淡。
        val ai = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, "AI")
        ActivityScenario.launch<MainActivity>(ai).use { scenario ->
            var activity: MainActivity? = null
            scenario.onActivity { activity = it }
            val root = { activity?.window?.decorView }
            SystemClock.sleep(1500)
            val dm = context.resources.displayMetrics
            val switchX = dm.widthPixels - 44 * density
            // 开关在行的右边；开关前后上面几行收起、展开，行会挪：每次点之前重新找。
            fun toggle(title: String) {
                val row = find(root, title) { text(it, title) }
                tap(Rect(switchX - 1, row.center.y - 1, switchX + 1, row.center.y + 1))
            }
            // 先关润色（润色那组收起，问答那行才露在屏幕上），再关、开问答，最后开润色。
            rec("C3-ai-page-$mode", 1200) {
                toggle("在键盘上显示润色键")
                SystemClock.sleep(1400)
                toggle("在键盘上显示问答键")
                SystemClock.sleep(1400)
                toggle("在键盘上显示问答键")
                SystemClock.sleep(1400)
                toggle("在键盘上显示润色键")
            }
        }
        // 万一点错了行：几个开关都回到默认（下一轮深色要用润色键）。
        runBlocking { for (k in listOf("polishEnabled", "answerEnabled", "separateAnswer")) AiServices.setNow(k, null) }
    }

    companion object {
        private const val TAG = "EnclaveMotion"
        const val DIR = "/data/local/tmp/enclave-motion"
    }
}
