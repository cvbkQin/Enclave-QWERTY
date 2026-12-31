package cn.enclavekb.enclave.aiapp

import android.os.Build
import android.os.SystemClock
import android.view.inspector.WindowInspector
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.enclavekb.enclave.ai.AiSettings
import cn.enclavekb.enclave.ai.Withdrawal
import cn.enclavekb.enclave.settings.SendAccess
import cn.enclavekb.enclave.ai.ConsentStore
import cn.enclavekb.enclave.ai.CloudVoiceSettings
import cn.enclavekb.enclave.ui.PrivacyScreen
import cn.enclavekb.enclave.ui.AppLanguage
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import cn.enclavekb.enclave.settings.PrefKeys
import cn.enclavekb.enclave.aiapp.WithdrawalCopy as W
import cn.enclavekb.enclave.ai.L
import cn.enclavekb.enclave.ai.LLMClient
import cn.enclavekb.enclave.ai.Loc
import cn.enclavekb.enclave.ai.StylePreset
import cn.enclavekb.enclave.ai.UsageStats
import cn.enclavekb.enclave.ime.ComposeHostActivity
import cn.enclavekb.enclave.settings.Prefs
import cn.enclavekb.enclave.settings.PrivacyConsent
import cn.enclavekb.enclave.ui.AppRoot
import cn.enclavekb.enclave.ui.EnclaveTheme
import cn.enclavekb.enclave.ui.Route
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** 仅在 CI 隔离安装中使用合成风格和内存拦截器，不触达任何实际模型。 */
@RunWith(AndroidJUnit4::class)
class PromptEditorScreenTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val address = "polish.team.suggestions.example.test:11434"
    private val second = "answer.example.test:9443"
    private val id = "E05-test"
    private val sample = StylePreset(id, "正式", "先说结论。")
    private val store get() = AiServices.store
    private val count = AtomicInteger()
    private val release = CountDownLatch(1)
    private var oldLanguage = Loc.lang
    private val oldSetting = Prefs.snapshot[PrefKeys.appLanguage]
    private val saved = AiServices.settings.json
    private val keys = listOf("styles", "answerStyles", "separateAnswer", "baseURL", "model", "answerBaseURL", "answerModel")
    private val previous = listOf("consent.endpoint", "consent.endpoints", "consent.date", "consent.dates", UsageStats.RECENT_KEY)
        .associateWith { store.getString(it) }
    private val seen = store.getBoolean("answerOptimizeSeen")
    private val wasAgreed = PrivacyConsent.isAgreed()
    private val afterAgree = PrivacyConsent.afterAgree
    private lateinit var scenario: ActivityScenario<ComposeHostActivity>
    private lateinit var retained: StyleEditorOwner
    @Volatile private var content = "【优化后】简短说明理由。【建议】\n- 附上出处\n- 先说结论"

    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        if (request.url.host != "polish.team.suggestions.example.test" || request.url.port != 11434) {
            throw java.io.IOException("unexpected mock address")
        }
        count.incrementAndGet()
        if (!release.await(40, TimeUnit.SECONDS)) throw java.io.IOException("mock timeout")
        val json = """{"choices":[{"message":{"content":${JsonPrimitive(content)}}}]}"""
        okhttp3.Response.Builder().request(request).protocol(okhttp3.Protocol.HTTP_1_1)
            .code(200).message("OK").header("Content-Type", "application/json")
            .body(json.toResponseBody("application/json".toMediaType())).build()
    }.build()

    @Before fun prepare() {
        oldLanguage = Loc.lang
        Loc.lang = Loc.Lang.ZH
        PrivacyConsent.afterAgree = null
        runBlocking {
            PrivacyConsent.agree().join()
            Prefs.updateSettings {
                it.with("baseURL", "https://$address/v1").with("model", "demo")
                    .with("separateAnswer", true).with("answerBaseURL", "https://$second").with("answerModel", "other")
                    .with("styles", AiSettings.stylesJson(listOf(sample)))
                    .with("answerStyles", AiSettings.stylesJson(listOf(sample.copy(name = "简明", prompt = ""))))
            }
        }
        // 同一进程中上一条用例可能刚给主地址授过权，明确建立仅 B 获准的前置。
        ConsentStore.revoke(store, address)
        ConsentStore.grant(store, second)
        assertFalse(ConsentStore.isConsented(store, address))
        assertTrue(ConsentStore.isConsented(store, second))
        waitFor("测试设置") {
            PrivacyConsent.isAgreed() && PrivacyConsent.agreedAt() != null &&
                AiServices.settings.styles.singleOrNull() == sample && AiServices.settings.polish.model == "demo" &&
                !ConsentStore.isConsented(store, address) && ConsentStore.isConsented(store, second)
        }
        scenario = ActivityScenario.launch(ComposeHostActivity::class.java)
    }

    @After fun restore() {
        release.countDown()
        if (::scenario.isInitialized) scenario.close()
        runBlocking {
            Prefs.updateSettings { before -> keys.fold(before) { next, key -> next.with(key, saved[key]) } }
            Prefs.edit { prefs ->
                if (oldSetting == null) prefs.remove(PrefKeys.appLanguage) else prefs[PrefKeys.appLanguage] = oldSetting
            }
            if (!wasAgreed) PrivacyConsent.revoke().join()
        }
        val grants = previous.filterKeys { it in ConsentStore.keys }
        store.putConsent(grants, grant = grants.values.any { it != null })
        assertTrue(runBlocking { store.consentSettled() })
        store.putString(UsageStats.RECENT_KEY, previous[UsageStats.RECENT_KEY])
        store.putBoolean("answerOptimizeSeen", seen)
        PrivacyConsent.afterAgree = afterAgree
        Loc.lang = oldLanguage
    }

    private fun mount(answer: Boolean, resume: Boolean = false) {
        scenario.onActivity { activity ->
            val factory = object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T = StyleEditorOwner { target ->
                    LLMClient(target.config, null, http = http, limits = LLMClient.Limits(45_000, 10_000))
                } as T
            }
            val owner = ViewModelProvider(activity, factory)[StyleEditorOwner::class.java]
            if (resume) assertSame(retained, owner) else retained = owner
            activity.setContent {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, if (answer) 1.3f else 1f)) {
                    EnclaveTheme {
                        Box(Modifier.widthIn(max = 320.dp).fillMaxHeight()) {
                            AppRoot(if (resume) null else Route.Ai(AiRoute.Style(id, answer)), initialTab = "AI") { }
                        }
                    }
                }
            }
        }
        waitFor("编辑页") { tag("prompt.original") }
        scenario.onActivity { activity ->
            activity.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                .hideSoftInputFromWindow(activity.window.decorView.windowToken, 0)
        }
    }

    private fun waitFor(what: String, condition: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 15_000
        while (SystemClock.uptimeMillis() < end) {
            if (condition()) return
            SystemClock.sleep(35)
        }
        shot("failure")
        val approved = ConsentStore.isConsented(store, address)
        throw AssertionError("未等到$what，模拟主地址许可=$approved，请求数=${count.get()}")
    }

    private fun roots(view: View): List<ViewRootForTest> = when (view) {
        is ViewRootForTest -> listOf(view)
        is ViewGroup -> (0 until view.childCount).flatMap { roots(view.getChildAt(it)) }
        else -> emptyList()
    }

    private fun nodes(check: (SemanticsNode) -> Boolean): Boolean {
        var ok = false
        scenario.onActivity { activity ->
            ok = roots(activity.window.decorView).any { root ->
                root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true).any(check)
            }
        }
        return ok
    }

    private fun tag(value: String, action: (SemanticsNode) -> Boolean = { true }) =
        nodes { it.config.getOrNull(SemanticsProperties.TestTag) == value && action(it) }

    private fun click(value: String) = waitFor(value) {
        tag(value) { it.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true }
    }

    private fun original(text: String) = tag("prompt.original") {
        it.config.getOrNull(SemanticsProperties.EditableText)?.text == text
    }

    private fun edit(text: String) = waitFor("修改正文") {
        tag("prompt.original") { it.config.getOrNull(SemanticsActions.SetText)?.action?.invoke(AnnotatedString(text)) == true }
    }

    private fun hasText(text: String) = nodes {
        it.config.getOrNull(SemanticsProperties.Text)?.any { item -> item.text == text } == true
    }

    // Material AlertDialog 有独立窗口。API 34 模拟器上直接检查这个窗口中的实际 Compose 文本和操作。
    private fun dialog(text: String, click: Boolean = false): Boolean {
        if (Build.VERSION.SDK_INT < 29) {
            val root = instrumentation.uiAutomation.rootInActiveWindow ?: return false
            var node = root.findAccessibilityNodeInfosByText(text).firstOrNull { it.text?.toString() == text } ?: return false
            if (!click) return true
            while (!node.isClickable) node = node.parent ?: return false
            return node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }
        var matched = false
        scenario.onActivity { activity ->
            val windows = WindowInspector.getGlobalWindowViews()
                .filter { it !== activity.window.decorView && it.isAttachedToWindow && it.isShown }
            matched = windows.flatMap { roots(it) }.any { root ->
                root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true).any { node ->
                    val sameText = node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true
                    sameText && (!click || node.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
                }
            }
        }
        return matched
    }

    private fun scrollToDraft() {
        var top = 0f
        if (tag("prompt.draft") { top = it.positionInRoot.y; true } && top > 180f) {
            nodes { it.config.getOrNull(SemanticsActions.ScrollBy)?.action?.invoke(0f, top - 155f) == true }
            SystemClock.sleep(450)
        }
    }

    private fun shot(name: String) {
        val file = if (name.startsWith("t149-")) name else "e05-$name"
        SystemClock.sleep(450)
        val dir = "/data/local/tmp/enclave-shots"
        for (command in listOf("mkdir -p $dir", "screencap -p $dir/$file.png")) {
            instrumentation.uiAutomation.executeShellCommand(command).use { fd ->
                java.io.FileInputStream(fd.fileDescriptor).use { it.readBytes() }
            }
        }
    }

    @Test fun originalAndCandidateSurviveRecreationAndReturnDoesNotAdopt() {
        mount(false)
        waitFor("固定建议") { tag("prompt.original.19") && original("先说结论。") }
        click("prompt.original.0")
        waitFor("固定建议加入") { original("先说结论，语气礼貌客观。") }
        click("prompt.original.0")
        waitFor("恢复原稿") { original("先说结论。") }
        shot("polish")
        assertTrue(PrivacyConsent.isAgreed())
        assertFalse(ConsentStore.isConsented(store, address))
        assertTrue(ConsentStore.isConsented(store, second))
        click("prompt.optimize")
        waitFor("主地址") { dialog(address) }
        assertEquals(0, count.get())
        assertFalse(ConsentStore.isConsented(store, address))
        shot("confirm")
        waitFor("取消授权") { dialog("取消", true) }
        waitFor("关闭确认框") { !dialog(address) }
        assertEquals(0, count.get())
        assertFalse(ConsentStore.isConsented(store, address))
        click("prompt.optimize")
        waitFor("再次确认主地址") { dialog(address) }
        instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        waitFor("系统返回关闭确认") { !dialog(address) }
        assertEquals(0, count.get())
        assertFalse(ConsentStore.isConsented(store, address))
        click("prompt.optimize")
        waitFor("同意主地址") { dialog("同意并优化", true) }
        waitFor("开始生成") { count.get() == 1 }
        assertTrue(ConsentStore.isConsented(store, second))
        shot("busy")
        scenario.recreate()
        mount(false, resume = true)
        edit("手改原稿。")
        waitFor("手改原稿") { original("手改原稿。") }
        release.countDown()
        waitFor("完整候选") { tag("prompt.draft.0") }
        click("prompt.draft.0")
        waitFor("候选建议") { hasText("简短说明理由，附上出处。") }
        assertTrue(original("手改原稿。"))
        scrollToDraft()
        shot("candidate")
        scenario.recreate()
        mount(false, resume = true)
        waitFor("恢复候选") { hasText("简短说明理由，附上出处。") }
        assertEquals(1, count.get())
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        waitFor("返回后仅保存原稿") { AiServices.settings.styles.singleOrNull()?.prompt == "手改原稿。" && !tag("prompt.original") }
    }

    private fun pageClick(label: String) = waitFor(label) {
        nodes { node ->
            node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true &&
                node.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true
        }
    }

    private fun mountPrivacy() {
        runBlocking { Prefs.edit { it[PrefKeys.appLanguage] = AppLanguage.ZH.raw } }
        waitFor("应用语言") { AppLanguage.setting == AppLanguage.ZH }
        scenario.onActivity { activity ->
            // 使用与 MainActivity 相同的资源语言与 AI 文案选择，不改变模拟器系统语言。
            val localized = AppLanguage.wrap(activity)
            AiServices.refreshLanguage(localized)
            assertEquals("zh", AppLanguage.code(localized))
            assertEquals(Loc.Lang.ZH, Loc.lang)
            activity.setContent {
                val density = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density.density, 1.3f),
                    LocalResources provides localized.resources,
                    LocalConfiguration provides localized.resources.configuration,
                ) {
                    EnclaveTheme {
                        Box(Modifier.widthIn(max = 320.dp).fillMaxHeight()) {
                            PrivacyScreen({}, {})
                        }
                    }
                }
            }
        }
        waitFor("隐私页") { tag("withdraw.policy") || hasText(W.readAgree) }
        waitFor("资源和动态文案语言一致") { hasText("隐私") && hasText("AI 发送") && hasText(W.policyEntry) }
    }

    private fun scrollBy(pixels: Float) {
        if (kotlin.math.abs(pixels) < 2f) return
        nodes { it.config.getOrNull(SemanticsActions.ScrollBy)?.action?.invoke(0f, pixels) == true }
        SystemClock.sleep(400)
    }

    /** 找得到屏外语义节点不等于画面可见。将分组标题滚到顶栏下方，确认本次目标整行可见。 */
    private fun aiShot(name: String, label: String) {
        val metrics = instrumentation.targetContext.resources.displayMetrics
        val scale = metrics.density
        fun SemanticsNode.matches(text: String) =
            config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true
        var header = 0f
        waitFor("AI 发送分组") { nodes {
            if (it.matches("AI 发送")) { header = it.positionInRoot.y; true } else false
        } }
        scrollBy(header - 96f * scale)
        waitFor("完整显示 $label") {
            nodes { node ->
                node.matches(label) && node.positionInRoot.y >= 60f * scale &&
                    node.positionInRoot.y + node.size.height < metrics.heightPixels - 16f * scale
            }
        }
        shot(name)
    }

    @Test fun t149AllOnlyCancelLeaveRestartThenWithdraw() {
        val voice = CloudVoiceSettings.wantsCloud(store)
        val autoUpdate = Prefs.bool(PrefKeys.dictsAutoUpdate)
        val agreedAt = PrivacyConsent.agreedAt()
        val oldSettings = AiServices.settings.polish
        val gate = SendAccess.ai
        try {
            // 在旧版许可旁增加主地址，保留原有容量。
            CloudVoiceSettings.setCloud(store, true)
            assertTrue(runBlocking { SendAccess.Ticket().grant(address) { true } })
            mountPrivacy()
            waitFor("两个只读地址") { hasText(address) && hasText(second) && hasText(W.allEntry) }
            assertFalse(hasText("撤回"))
            assertFalse(nodes { node ->
                node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == second || it.text == address } == true &&
                    node.config.getOrNull(SemanticsActions.OnClick) != null
            })
            aiShot("t149-01-readonly", W.allEntry)
            scrollBy(-3000f)
            pageClick(W.policyEntry)
            waitFor("政策先暂停") { dialog(W.policyTitle) && dialog(W.paused) }
            assertTrue(PrivacyConsent.isAgreed())
            shot("t149-02-policy")
            waitFor("取消政策撤回") { dialog(W.cancelPolicy, true) }
            waitFor("仅恢复政策") { SendAccess.policy.state.value.step == Withdrawal.Step.IDLE && hasText(W.cancelled) }
            assertEquals(agreedAt, PrivacyConsent.agreedAt())
            pageClick(W.allEntry)
            waitFor("全部授权确认") { dialog(W.allTitle) && dialog(W.allCount(2)) }
            val stale = gate.state.value
            assertEquals(Withdrawal.Step.CHOOSE, stale.step)
            assertFalse(SendAccess.Ticket().approved(address))
            shot("t149-03-all")
            scenario.recreate()
            mountPrivacy()
            waitFor("重进只给继续选择") { hasText(W.resume) && !dialog(W.allTitle) }
            gate.choose(stale, true)
            assertEquals(Withdrawal.Step.CHOOSE, gate.state.value.step)
            assertTrue(ConsentStore.isConsented(store, address))
            aiShot("t149-04-continue", W.resume)
            pageClick(W.resume)
            waitFor("新选择取消撤回") { dialog(W.cancelAll, true) }
            waitFor("只恢复已许可地址") { SendAccess.Ticket().approved(address) && SendAccess.Ticket().approved(second) }
            pageClick(W.allEntry)
            waitFor("明确撤回") { dialog(W.allTitle) && dialog(W.allEntry, true) }
            waitFor("本页显示成功") { hasText(W.allDone) && hasText(W.empty) }
            assertFalse(hasText(W.readAgree))
            assertFalse(hasText(W.allEntry))
            assertEquals(agreedAt, PrivacyConsent.agreedAt())
            assertTrue(CloudVoiceSettings.wantsCloud(store))
            assertEquals(autoUpdate, Prefs.bool(PrefKeys.dictsAutoUpdate))
            assertEquals(oldSettings, AiServices.settings.polish)
            assertEquals(0, count.get())
            aiShot("t149-05-done", W.empty)
            scenario.recreate()
            mountPrivacy()
            waitFor("重进只显示空列表") { hasText(W.empty) && !hasText(W.allDone) && !hasText(W.allEntry) }
            aiShot("t149-06-reenter", W.empty)
        } finally {
            CloudVoiceSettings.setCloud(store, voice)
            for (flow in listOf(SendAccess.policy, gate)) {
                waitFor("结束暂停写入") { flow.state.value.step != Withdrawal.Step.SAVING }
                if (flow.state.value.step == Withdrawal.Step.CHOOSE) {
                    flow.choose(flow.state.value, false)
                    waitFor("恢复测试状态") { flow.state.value.step == Withdrawal.Step.IDLE }
                }
            }
        }
    }

    @Test fun t149AppConfirmationsCancelBeforeAnyTransmission() {
        val sent = AtomicInteger()
        val config = AiServices.settings.polish
        scenario.onActivity { activity ->
            activity.setContent {
                EnclaveTheme {
                    val sender = rememberAppSend()
                    androidx.compose.foundation.layout.Column {
                        for (use in AppSend.Use.values()) {
                            androidx.compose.material3.TextButton(onClick = {
                                sender.request(config, use, { config == AiServices.settings.polish }, hasKey = true) {
                                    if (it()) sent.incrementAndGet()
                                }
                            }) { androidx.compose.material3.Text(use.name) }
                        }
                    }
                }
            }
        }
        for (use in AppSend.Use.values()) {
            Loc.lang = when (use) {
                AppSend.Use.SEARCH -> Loc.Lang.EN
                AppSend.Use.MODELS -> Loc.Lang.JA
                else -> Loc.Lang.ZH
            }
            pageClick(use.name)
            val detail = when (use) {
                AppSend.Use.CONNECTION -> W.connectionWithKey
                AppSend.Use.SEARCH -> W.search
                AppSend.Use.MODELS -> W.modelsWithKey
                AppSend.Use.SAMPLE -> W.sample
            }
            waitFor("完整地址和用途") { dialog(address) && dialog(detail) }
            assertEquals(0, sent.get())
            shot("t149-07-" + use.name.lowercase())
            waitFor("取消不发送") { dialog(W.cancel, true) }
            waitFor("弹窗已关") { !dialog(address) }
            assertFalse(ConsentStore.isConsented(store, address))
        }
        Loc.lang = Loc.Lang.ZH
        pageClick(AppSend.Use.CONNECTION.name)
        waitFor("明确同意并测试") { dialog(W.test, true) }
        waitFor("仅本次操作一次") { sent.get() == 1 }
        pageClick(AppSend.Use.SAMPLE.name)
        waitFor("同址不重复问") { sent.get() == 2 && !dialog(address) }
        assertTrue(ConsentStore.isConsented(store, second))
    }

    @Test fun withdrawalThenSameAddressApprovalDoesNotBringBackTheDraft() {
        mount(false)
        click("prompt.optimize")
        waitFor("同意主地址") { dialog("同意并优化", true) }
        waitFor("请求已交给模拟服务") { count.get() == 1 }
        val gate = SendAccess.ai
        gate.pause()
        waitFor("已暂停") { gate.state.value.step == Withdrawal.Step.CHOOSE }
        gate.choose(gate.state.value, true)
        waitFor("确认全部撤回") { gate.state.value.step == Withdrawal.Step.IDLE }
        assertFalse(ConsentStore.isConsented(store, address))
        assertFalse(ConsentStore.isConsented(store, second))
        assertTrue(runBlocking { SendAccess.Ticket().grant(address) { true } })
        release.countDown()
        waitFor("仅保留原稿") { original(sample.prompt) && !tag("prompt.draft") }
        assertFalse(tag("prompt.error"))
        assertEquals(1, count.get())
        content = "【优化后】新请求"
        click("prompt.optimize")
        waitFor("第二次操作才生成") { count.get() == 2 && hasText("新请求") }
        assertEquals(sample, AiServices.settings.styles.single())
    }

    @Test fun answerPlaceholderMissingMainDismissAndExplicitAdoption() {
        Loc.lang = Loc.Lang.EN
        runBlocking { AiServices.setNow("model", JsonPrimitive("")) }
        waitFor("主配置缺失") { !AiServices.settings.polish.isConfigured }
        mount(true)
        assertFalse(tag("prompt.original.0"))
        assertTrue(original(""))
        shot("answer-empty")
        edit("Write briefly.")
        waitFor("输入问答要求") { original("Write briefly.") }
        click("prompt.optimize")
        waitFor("主接口指引") { hasText("Set up the Polish API under API & Prompts › API first. It also improves Q&A styles.") }
        assertEquals(0, count.get())
        shot("answer-no-main")
        edit("")
        waitFor("清空后灰字与错误并存") {
            original("") && hasText("Write a few words first, then AI can sharpen it") && tag("prompt.error")
        }
        assertEquals(0, count.get())
        edit("Write briefly.")
        waitFor("重新输入") { original("Write briefly.") }
        runBlocking { AiServices.setNow("model", JsonPrimitive("demo")) }
        waitFor("恢复主接口") { AiServices.settings.polish.isConfigured }
        ConsentStore.grant(store, address, second)
        content = "【优化后】Answer in one sentence."
        release.countDown()
        click("prompt.optimize")
        waitFor("仅正文") { tag("prompt.draft") }
        assertFalse(tag("prompt.draft.0"))
        scrollToDraft()
        shot("answer-body")
        click("prompt.dismiss")
        nodes { it.config.getOrNull(SemanticsActions.ScrollBy)?.action?.invoke(0f, -1000f) == true }
        waitFor("原稿仍在") { !tag("prompt.draft") && original("Write briefly.") }
        content = "【建议】no body"
        click("prompt.optimize")
        waitFor("无法使用的结果") { hasText("The model's reply wasn't usable. Try again.") }
        assertTrue(original("Write briefly."))
        shot("answer-failed")
        edit("")
        waitFor("格式错误后清空") { original("") && tag("prompt.hint") && tag("prompt.error") }
        edit("Write briefly.")
        waitFor("再次输入问答要求") { original("Write briefly.") }
        content = "【优化后】Keep it short.【建议】\n- Give an example"
        click("prompt.optimize")
        waitFor("问答结果") { tag("prompt.draft.0") }
        click("prompt.draft.0")
        waitFor("采用前") { hasText("Keep it short，Give an example。") }
        click("prompt.adopt")
        waitFor("接受候选") { !tag("prompt.draft") && original("Keep it short，Give an example。") }
        assertEquals("", AiServices.settings.answerStyles.single().prompt)
        waitFor("保存") {
            nodes { node ->
                node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == L("保存", "Save", "保存") } == true &&
                    node.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true
            }
        }
        waitFor("仅问答风格写回") { AiServices.settings.answerStyles.single().prompt == "Keep it short，Give an example。" }
        assertEquals(sample, AiServices.settings.styles.single())
        assertEquals(3, count.get())
    }
}
