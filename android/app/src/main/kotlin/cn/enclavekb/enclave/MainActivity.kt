package cn.enclavekb.enclave

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import cn.enclavekb.enclave.ime.EnclaveImeService
import cn.enclavekb.enclave.dicts.ExtDictStore
import cn.enclavekb.enclave.rime.RimeDeployer
import cn.enclavekb.enclave.settings.PrefKeys
import cn.enclavekb.enclave.settings.Prefs
import cn.enclavekb.enclave.ui.AppLanguage
import cn.enclavekb.enclave.ui.AppRoot
import cn.enclavekb.enclave.ui.EnclaveTheme
import cn.enclavekb.enclave.ui.Page
import cn.enclavekb.enclave.ui.ResumeTick
import cn.enclavekb.enclave.ui.Route
import cn.enclavekb.enclave.ui.routeNamed
import kotlinx.coroutines.runBlocking

/**
 * 主 App（07-6）：首页、键盘、设置三个标签页，照 iOS 0.98 的设置 App；第一次打开、输入法还没启用时先进启用引导。
 * P0 的部署、试打、按键耗时那一页留作「测试工具」（设置 → 诊断里进），07 和 CI 还在用。
 */
class MainActivity : ComponentActivity() {
    private val deployer get() = Deploy.deployer
    private var metricsText by mutableStateOf("")
    /** App 开着时又收到的打开请求（键盘「去配置」等）。 */
    private var link by mutableStateOf<cn.enclavekb.enclave.ui.AppLink?>(null)

    override fun attachBaseContext(newBase: Context) {
        // App 里的语言跟 iOS 一样可以单独选（设置 → 语言），不跟系统走。
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 只有 debug 包：截图脚本先改几项设置再开页面（双拼方案页要先选上双拼）。
        if (BuildConfig.DEBUG) intent.getStringExtra(EXTRA_SETTINGS)?.let(::applyDebugSettings)
        // 只有 debug 包（12-11，T127）：截图脚本切安卓独有角标的两版，robot 整个机器人、head 只有头。
        if (BuildConfig.DEBUG) intent.getStringExtra("enclave.androidMark")?.let { mark ->
            runBlocking { Prefs.edit { it[PrefKeys.androidMarkHead.key] = mark == "head" } }
        }
        // AI 页的文字跟着 App 语言（07-8）。
        cn.enclavekb.enclave.aiapp.AiServices.refreshLanguage(this)
        // 没同意隐私政策前不联网：autoUpdateIfDue 自己看同意情况；点「同意」后马上查一次（05 审核意见第九节）。
        cn.enclavekb.enclave.settings.PrivacyConsent.afterAgree = { ExtDictStore.autoUpdateIfDue() }
        enableEdgeToEdge()
        // 只有 debug 包：截图脚本放一个示例配置和几条历史（假 Key，不发请求）。
        if (BuildConfig.DEBUG && intent.getBooleanExtra("enclave.demoAi", false)) cn.enclavekb.enclave.aiapp.DemoData.seedAi()
        // 只有 debug 包（07-8，02 复查 #252）：润色接口「最近 20 次」放一组成功、慢、失败都有的记录（mixed），截完清掉（clear）。
        if (BuildConfig.DEBUG) intent.getStringExtra("enclave.demoRecent")?.let { cn.enclavekb.enclave.aiapp.DemoData.seedRecent(it == "mixed") }
        // 只有 debug 包：截图脚本放一份假的手指习惯，看「按键判定」页的格子（07-4）。
        if (BuildConfig.DEBUG && intent.getBooleanExtra("enclave.demoTouch", false)) cn.enclavekb.enclave.ui.seedDemoTouchCalibration()
        // 只有 debug 包：截图脚本放一份假的双拼练习记录，看练习首页的统计、老按错的、进度（07-4）。
        if (BuildConfig.DEBUG && intent.getBooleanExtra("enclave.demoPractice", false)) cn.enclavekb.enclave.ui.seedDemoPractice(this)
        // 同上，词组只练会四分之一，看「短句」没解锁时那一行（02 复查要的）。
        if (BuildConfig.DEBUG && intent.getBooleanExtra("enclave.demoPracticeEarly", false)) cn.enclavekb.enclave.ui.seedDemoPractice(this, wordsMastered = 100)
        // 只有 debug 包（07-11）：截图脚本放几个常用词、常用语和上屏次数。
        if (BuildConfig.DEBUG && intent.getBooleanExtra("enclave.demoWords", false)) kotlinx.coroutines.runBlocking { cn.enclavekb.enclave.words.WordDemo.seed() }
        // 只有 debug 包（07-6）：截图脚本放一条假的「自动更新了…」和几个「新」「有更新」（02 词库更新标签），只在内存里；expanded 是提示展开着。
        if (BuildConfig.DEBUG) intent.getStringExtra("enclave.demoDictUpdate")?.let {
            cn.enclavekb.enclave.ui.demoRecentExpanded = it == "expanded"
            ExtDictStore.seedDemoUpdates()
        }
        intent.getStringExtra(EXTRA_QUERY)?.let { cn.enclavekb.enclave.ui.gameDictsStartQuery = it }
        val start: Route? = intent.getStringExtra(EXTRA_ROUTE)?.let(::routeNamed)
        // 截图脚本直接开某一页、某个标签时不先弹隐私说明（07-10）；debug 包可以用 enclave.privacy 先设好同意情况。
        if (BuildConfig.DEBUG) when (intent.getStringExtra(EXTRA_PRIVACY)) {
            "agree" -> runBlocking { cn.enclavekb.enclave.settings.PrivacyConsent.agree().join() }
            "basic" -> runBlocking { cn.enclavekb.enclave.settings.PrivacyConsent.useBasicOnly().join() }
            // 同意了、示例接口测通过、这几天用过几次（首页摘要截图用；要和 enclave.demoAi 一起用）。
            "agree-tested" -> runBlocking {
                cn.enclavekb.enclave.settings.PrivacyConsent.agree().join()
                val store = cn.enclavekb.enclave.aiapp.AiServices.store
                val polish = demoPolishConfig()
                cn.enclavekb.enclave.ai.AiSettings.recordTest(store, polish, true)
                // 测试连接时会先同意发送到这个地址：隐私页才有「AI 发送」那组（02 要的截图）。
                cn.enclavekb.enclave.ai.ConsentStore.endpoint(polish.baseURL)?.let { cn.enclavekb.enclave.ai.ConsentStore.grant(store, it) }
                cn.enclavekb.enclave.ai.UsageStats.clear(store, answer = false)
                val now = System.currentTimeMillis() / 1000.0 - cn.enclavekb.enclave.ai.UsageStats.REFERENCE_OFFSET
                // 记录是按发生的先后往后加的（「最近 20 次」页、小柱都靠这个顺序，旧 → 新）：按时间先旧后新写，
                // 原来新的先写，最近 20 次页成了旧的在上（02 复查 #258）。带上提示词和模型，和真的一样有第二行。
                listOf(0, 0, 0, 1, 1, 3, 4, 4, 4, 4, 6).mapIndexed { i, ago ->
                    cn.enclavekb.enclave.ai.UsageStats.Request(ms = 900 + i * 70, ok = true, at = now - ago * 86_400.0 - i * 60, styleName = "正式", model = polish.model)
                }.sortedBy { it.at }.forEach { cn.enclavekb.enclave.ai.UsageStats.record(store, it, answer = false) }
            }
            // 同意了、示例接口还没测过（首次设置第 3 步「测试连接」那一屏）。
            "agree-untested" -> runBlocking {
                cn.enclavekb.enclave.settings.PrivacyConsent.agree().join()
                val store = cn.enclavekb.enclave.aiapp.AiServices.store
                val polish = demoPolishConfig()
                store.putBoolean(cn.enclavekb.enclave.ai.AiSettings.testKey(polish.baseURL, polish.model), null)
            }
        }
        // 只有 debug 包（07-10 截图）：CI 里 ime set 以后系统不一定认飞地是默认输入法，这里让首次设置前两步算做完（或只算第 1 步）；
        // 隐私说明直接弹出「不同意」后的提示框；反馈页直接显示「收到了，谢谢」。
        if (BuildConfig.DEBUG) {
            cn.enclavekb.enclave.ui.SetupProgress.demoSetup = intent.getStringExtra("enclave.demoSetup")
            cn.enclavekb.enclave.ui.demoAskBasic = intent.getBooleanExtra("enclave.demoAskBasic", false)
            cn.enclavekb.enclave.ui.demoFeedbackSent = intent.getBooleanExtra("enclave.demoFeedbackSent", false)
        }
        val direct = start != null || intent.getStringExtra(EXTRA_TAB) != null
        val welcome = !direct && cn.enclavekb.enclave.settings.PrivacyConsent.needsPrompt()
        // 首次设置自动弹（iOS showSetupGuideIfNeeded）：同意了隐私政策、没看过、AI 也没配。没同意的首页自己显示没做完的两步。
        val firstSetup = if (!direct && !welcome && cn.enclavekb.enclave.ui.SetupProgress.opensGuide(
                cn.enclavekb.enclave.settings.PrivacyConsent.isAgreed(), Prefs.bool(PrefKeys.setupSeen), cn.enclavekb.enclave.ui.aiConfigured(),
            )
        ) Route.SetupGuide else null
        setContent {
            EnclaveTheme {
                AppRoot(startRoute = start ?: firstSetup, initialTab = intent.getStringExtra(EXTRA_TAB), welcome = welcome, link = link) { back ->
                    Page(stringResource(R.string.test_tools_title), back) {
                        val state by RimeDeployer.state.collectAsState()
                        TestToolsScreen(
                            deploy = deployText(state),
                            deploying = state is RimeDeployer.State.Copying || state is RimeDeployer.State.Building,
                            progress = (state as? RimeDeployer.State.Copying)?.let { it.done.toFloat() / it.total.coerceAtLeast(1) },
                            metrics = metricsText,
                            onRedeploy = { Deploy.deployNow() },
                            onRefreshMetrics = ::refreshMetrics,
                            onOpenImeSettings = { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) },
                            onPickIme = { getSystemService(InputMethodManager::class.java).showInputMethodPicker() },
                        )
                    }
                }
            }
        }
    }

    /**
     * App 已经开着时从键盘点「去配置」「添加风格」（07-8）：输入法带 CLEAR_TOP | SINGLE_TOP 打开，请求送到这里，
     * 照 enclave.route、enclave.tab 换页。以前只把 App 拉到前台，停在原来那一页。
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val route = intent.getStringExtra(EXTRA_ROUTE)?.let(::routeNamed)
        val tab = intent.getStringExtra(EXTRA_TAB)
        if (route == null && tab == null) return
        cn.enclavekb.enclave.aiapp.aiTabStartSegment = if (tab == "AI_PROMPTS") 1 else 0
        link = cn.enclavekb.enclave.ui.AppLink(route, tab, (link?.serial ?: 0) + 1)
    }

    override fun onResume() {
        super.onResume()
        // 打开 App、回到前台都看一次（iOS EnclaveApp 的 didBecomeActive）：首次启动、装了带新词库的版本、扩展词库和整句模型变了时部署；
        // 热门词库满 7 天自动查一次更新。原来只在 onCreate 里做，App 留在后台过了 7 天再切回来不查。
        Deploy.ensureCurrent()
        ExtDictStore.autoUpdateIfDue()
        ResumeTick.value++
        refreshMetrics()
    }

    // 系统的输入法选择框关掉时不走 onResume，靠焦点变化刷新「是否默认输入法」。
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) ResumeTick.value++
    }

    private fun refreshMetrics() {
        val file = EnclaveImeService.metricsFile(this)
        metricsText = if (file.exists()) file.readText().trim() else "还没有数据：切到飞地输入法打几个字，收起键盘后回来看。"
    }

    private fun deployText(state: RimeDeployer.State): String = when (state) {
        RimeDeployer.State.Idle ->
            if (deployer.isDeployed) "词库已部署（${deployer.deployedVersion}${deployer.lastDeployMillis?.let { "，用时 $it ms" } ?: ""}）"
            else "词库还没部署"
        is RimeDeployer.State.Copying -> "正在拷贝词库文件 ${state.done}/${state.total}…"
        RimeDeployer.State.Building -> "正在部署词库…"
        is RimeDeployer.State.Done -> "词库已部署（${state.version}，用时 ${state.millis} ms）"
        is RimeDeployer.State.Failed -> "部署失败：${state.code ?: "词库编译失败"}"
    }

    /**
     * 只给 debug 截图用：润色现在用的接口。刚放的示例配置（enclave.demoAi）写进设置是异步的，这时 AiServices.settings 还是旧的，
     * 测试结果会记到旧地址上（02 复查 #224：94、95 停在第 3 步），所以有示例配置时直接用它的地址和模型。
     */
    private fun demoPolishConfig(): cn.enclavekb.enclave.ai.AiConfig {
        val settings = cn.enclavekb.enclave.aiapp.AiServices.settings
        val demo = cn.enclavekb.enclave.aiapp.AiServices.savedApis.all.firstOrNull { it.name == "DeepSeek" && it.apiKey(cn.enclavekb.enclave.aiapp.AiServices.secrets) == "sk-demo-not-a-real-key" }
        return demo?.config(settings) ?: settings.polish
    }

    companion object {
        /** 直接打开某一页（CI 截图用）：值是 Route 的名字，如 Dicts、Backup。 */
        const val EXTRA_ROUTE = "enclave.route"
        /** 打开哪个标签页：HOME、KEYBOARD、SETTINGS。 */
        const val EXTRA_TAB = "enclave.tab"
        /** 游戏词库页先填好的搜索词（CI 截图用）。 */
        const val EXTRA_QUERY = "enclave.query"
        /** 先改的设置（只有 debug 包认，CI 截图用）：「键=值,键=值」，值空是删掉这项（回到默认），true / false 是开关。 */
        const val EXTRA_SETTINGS = "enclave.settings"
        /** 先设好隐私政策同意情况（只有 debug 包认，CI 截图用）：agree、basic。 */
        const val EXTRA_PRIVACY = "enclave.privacy"

        private fun applyDebugSettings(spec: String) = runBlocking {
            Prefs.updateSettings { settings ->
                spec.split(',').filter { '=' in it }.fold(settings) { acc, item ->
                    val (key, value) = item.split('=', limit = 2)
                    acc.with(key, value.toBooleanStrictOrNull() ?: value.ifEmpty { null })
                }
            }
        }
    }
}

@Composable
private fun TestToolsScreen(
    deploy: String,
    deploying: Boolean,
    progress: Float?,
    metrics: String,
    onRedeploy: () -> Unit,
    onRefreshMetrics: () -> Unit,
    onOpenImeSettings: () -> Unit,
    onPickIme: () -> Unit,
) {
    var text by remember { mutableStateOf("") }
    Column(
        Modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(deploy)
        if (deploying) {
            if (progress != null) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
            else LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        OutlinedButton(
            onClick = onRedeploy, enabled = !deploying, modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.outlinedButtonColors(disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant),
        ) { Text("重新部署") }
        Text("1. 在系统设置里打开「飞地输入法」。\n2. 切换到飞地输入法。\n3. 在下面的框里试着打字。")
        Button(onClick = onOpenImeSettings, modifier = Modifier.fillMaxWidth()) { Text("打开输入法设置") }
        Button(onClick = onPickIme, modifier = Modifier.fillMaxWidth()) { Text("切换输入法") }
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("试打") },
        )
        Text("按键耗时", style = MaterialTheme.typography.titleMedium)
        Text(metrics)
        OutlinedButton(onClick = onRefreshMetrics, modifier = Modifier.fillMaxWidth()) { Text("刷新耗时") }
        // 安卓独有角标试验（12-11，T127）：整个机器人和只有头两版，在手机上比一比，定了以后删掉。
        Text("安卓独有角标", style = MaterialTheme.typography.titleMedium)
        val prefs by Prefs.data.collectAsState()
        val head = prefs[PrefKeys.androidMarkHead.key] ?: PrefKeys.androidMarkHead.default
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("语音输入", style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.width(4.dp))
            cn.enclavekb.enclave.ui.AndroidOnlyMark(Modifier.align(Alignment.Top))
        }
        cn.enclavekb.enclave.ui.Segmented(listOf(false, true), head, { if (it) "只有头" else "整个机器人" }) {
            Prefs.setBool(PrefKeys.androidMarkHead, it)
        }
        VoiceSetupSection()
    }
}
