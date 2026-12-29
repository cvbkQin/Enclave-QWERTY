package cn.enclavekb.enclave.aiapp

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.enclavekb.enclave.ai.AiConfig
import cn.enclavekb.enclave.ai.AiSettings
import cn.enclavekb.enclave.ai.ChatMessage
import cn.enclavekb.enclave.ai.ConsentStore
import cn.enclavekb.enclave.ai.KeyAccounts
import cn.enclavekb.enclave.ai.L
import cn.enclavekb.enclave.ai.LLMClient
import cn.enclavekb.enclave.ai.LLMFailure
import cn.enclavekb.enclave.ai.ModelList
import cn.enclavekb.enclave.ai.SavedApi
import cn.enclavekb.enclave.ai.SavedApis
import cn.enclavekb.enclave.ai.UsageStats
import cn.enclavekb.enclave.ai.WebSearchProbe
import cn.enclavekb.enclave.settings.PrivacyConsent
import cn.enclavekb.enclave.ui.ActionRow
import cn.enclavekb.enclave.ui.CardText
import cn.enclavekb.enclave.ui.Dot
import cn.enclavekb.enclave.ui.Group
import cn.enclavekb.enclave.ui.Page
import cn.enclavekb.enclave.ui.RowDivider
import cn.enclavekb.enclave.ui.SwitchRow
import java.net.URI
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 * 接口配置（07-8 第二轮，照 iOS 0.98 / T102）：
 * 接口页 = 状态卡（正在用的配置 +「测试」）→（问答）「和润色用同一个配置」→ 我的配置（点一条换成用它，› 编辑）→「＋ 添加配置」；
 * 「添加配置」直接进新建配置页：服务商卡 → 名称 → 连接（API 地址 +「☰ 常用 API 地址」→ API Key → 模型「⤓ 拉取模型」→ 测试连接）→ 生成参数；
 * 常用 API 地址是一张按服务商分块的列表，每家「非中国大陆 / 中国大陆」各一个地址按钮。不列海外服务商（用户 11-26 定）。
 */

private val Purple = Color(0xFF7C5CFF)

/**
 * 搜索框、API 地址框的底色（02 复查，照 iOS tertiarySystemFill）：#767680 浅色 12%、深色 24% 的中性灰，
 * 不用 Material 默认带紫的 surfaceVariant。按 App 自己的深浅色（设置里可以和系统不一样）。
 */
@Composable
internal fun fieldFill(): Color =
    if (MaterialTheme.colorScheme.background.luminance() < 0.5f) Color(0x3D767680) else Color(0x1F767680)

/**
 * 搜索框里面（BasicTextField 的 decorationBox）：左边一直是矢量放大镜（20dp，次要色；02 复查：不用 🔍 emoji），
 * 右边是输入的字，没字时是灰字提示。和 iOS 搜索框一样，打字时放大镜还在。
 */
@Composable
internal fun SearchDecoration(empty: Boolean, hint: String, style: TextStyle, inner: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.material3.Icon(cn.enclavekb.enclave.ime.ai.AiIcons.search, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(6.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (empty) Text(hint, style = style, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            inner()
        }
    }
}

private val PurpleSoft = Color(0x1F7C5CFF)
private val Green = Color(0xFF34C759)
private val Red = Color(0xFFFF3B30)
private val Orange = Color(0xFFEA580C)

/** 中国大陆（按手机地区）：不列硅基流动，最下面写备案那句（iOS 大陆店面）。 */
private val mainland: Boolean get() = cn.enclavekb.enclave.Region.isMainland

// MARK: 测试连接（接口页状态卡、「接口和提示词」的「测试连接」共用）

object ApiTest {
    sealed interface State {
        data object Running : State
        data class Ok(val seconds: Double) : State
        data class Failed(val message: String) : State
    }

    /** 润色（false）、问答（true）两边各自的测试状态。 */
    val states = mutableStateMapOf<Boolean, State>()

    /** 测一次：发一句很短的话，记进最近 20 次和「测试通过」。成功了返回要先同意的地址（还没同意过的话）。 */
    suspend fun run(config: AiConfig, key: String?, answer: Boolean): String? {
        // 没同意隐私政策前不发（测试会把 Key 发到外部地址；入口处先弹 AiPrivacyAlert，iOS runTest 同样再挡一次）。
        if (!PrivacyConsent.isAgreed()) return null
        states[answer] = State.Running
        val started = System.currentTimeMillis()
        val error = try {
            LLMClient(config, key).completeRaw(listOf(ChatMessage.user("Reply with OK.")), 30_000)
            null
        } catch (e: Exception) {
            e
        }
        val ms = (System.currentTimeMillis() - started).toInt()
        AiSettings.recordTest(AiServices.store, config, error == null)
        UsageStats.record(
            AiServices.store,
            UsageStats.Request(ms = ms, ok = error == null, error = error?.let { UsageStats.Failure.of(it) }, model = config.model, test = true),
            answer = answer,
        )
        if (error != null) {
            val name = providerName(config)
            states[answer] = State.Failed(LLMFailure.of(error).let { it.title(name) + "：" + it.note(name) })
            return null
        }
        states[answer] = State.Ok(ms / 1000.0)
        val endpoint = ConsentStore.endpoint(config.baseURL) ?: return null
        return endpoint.takeIf { !ConsentStore.isConsented(AiServices.store, it) }
    }

    /**
     * 用上一条配置后在后台测的那一次（iOS applySavedAPI 之后的 runTest）：编辑页保存后马上返回，测完要先同意的地址记在这里，
     * 接口页看到就弹确认框。
     */
    var pendingConsent by mutableStateOf<String?>(null)

    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate)

    fun runInBackground(config: AiConfig, key: String?, answer: Boolean) {
        // 保存配置后的后台测试：没同意就不测，也不弹框（iOS applySavedAPI）。
        if (!PrivacyConsent.isAgreed()) return
        scope.launch { run(config, key, answer)?.let { pendingConsent = it } }
    }

    /** 正在用的配置（问答没分开时用润色的）。 */
    fun current(settings: AiSettings, answer: Boolean): Pair<AiConfig, String?> {
        val own = answer && settings.separateAnswer
        return if (own) settings.answer to AiServices.answerKeyRaw else settings.polish to AiServices.polishKey
    }
}

/** 「连接正常 · 1.0 秒」/「连不上」/「还没测试」：颜色 + 文字。 */
fun testStatus(settings: AiSettings, answer: Boolean): Pair<String, Color> {
    val own = answer && settings.separateAnswer
    val config = if (own) settings.answer else settings.polish
    if (!config.isConfigured) return L("还没有配置", "Not set up", "未設定") to Orange
    return when (val s = ApiTest.states[own]) {
        ApiTest.State.Running -> L("正在测试…", "Testing…", "テスト中…") to Orange
        is ApiTest.State.Ok -> L("正常", "Working", "正常") + " · " + L("%.1f 秒", "%.1f s", "%.1f 秒").format(s.seconds) to Green
        is ApiTest.State.Failed -> L("连不上", "Can't connect", "接続できません") to Red
        null -> when (AiSettings.testOK(AiServices.store, config)) {
            true -> L("正常", "Working", "正常") to Green
            false -> L("连不上", "Can't connect", "接続できません") to Red
            null -> L("还没测试", "Not tested", "未テスト") to Color(0xFF8E8E93)
        }
    }
}

/** 测试成功后第一次用这个地址：先同意发送（文案同键盘上的同意卡）。 */
@Composable
fun ConsentDialog(endpoint: String, onDone: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text(L("同意发送到这个接口？", "Send text to this API?", "この API に送信しますか？")) },
        text = {
            Text(
                L("在键盘上点润色、问答、帮回时，输入框里的文字（选中时只发选中的部分）和你写的要求会发送到 $endpoint，由它处理后返回结果；无第三方中转，飞地输入法收不到你的文字。",
                    "When you tap Polish, Ask or Reply on the keyboard, the text in the field (just the selection, if any) and your prompt are sent to $endpoint, which returns the result. No third-party relay; Enclave never receives your text.",
                    "キーボードで「整える」「質問」「返信」をタップすると、入力欄の文章（選択時はその部分だけ）と指示が $endpoint に送られ、結果が返されます。第三者の中継はなく、Enclave が文章を受け取ることはありません。"),
            )
        },
        confirmButton = { TextButton(onClick = { ConsentStore.grant(AiServices.store, endpoint, ConsentStore.paired(AiServices.settings, endpoint)); onDone() }) { Text(L("同意", "Agree", "同意する")) } },
        dismissButton = { TextButton(onClick = onDone) { Text(L("以后再说", "Later", "後で")) } },
    )
}

// MARK: logo

@Composable
fun TemplateLogo(template: ConfigTemplate, size: Int, corner: Int) {
    val dark = isSystemInDarkTheme()
    Box(
        Modifier.size(size.dp).clip(RoundedCornerShape(corner.dp)).background(Color(template.logoColor(dark))),
        contentAlignment = Alignment.Center,
    ) {
        Text(template.logoLetter, color = Color.White, fontSize = (size * 0.5f).sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/** 地址按钮前的小标签：紫「非中国大陆」、蓝「中国大陆」、灰「通用」。 */
@Composable
private fun SideTag(side: ConfigTemplate.Side) {
    val (fg, bg) = when (side) {
        ConfigTemplate.Side.GLOBAL -> Purple to PurpleSoft
        ConfigTemplate.Side.CHINA -> Color(0xFF0A84FF) to Color(0x1F0A84FF)
        ConfigTemplate.Side.UNIVERSAL -> Color(0xFF8E8E93) to Color(0x1F8E8E93)
    }
    Text(
        ConfigTemplate.Endpoint(side, "").sideTitle,
        Modifier.clip(RoundedCornerShape(5.dp)).background(bg).padding(horizontal = 5.dp, vertical = 1.dp),
        color = fg, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
    )
}

private fun hostOf(url: String): String = runCatching {
    URI(url.trim()).let { u -> if (u.port > 0) "${u.host}:${u.port}" else u.host }
}.getOrNull() ?: url

// MARK: 接口页

/**
 * 用一条配置（iOS applySavedAPI）：换这一边的地址、模型、Key（问答顺便分开），再测一次。
 *
 * 「测试通过」是按地址 + 模型记的（test.ok.地址|模型，和 iOS 同一个键），不含 Key。以前这里不重测：之前用错 Key 测失败过的
 * 地址 + 模型，换了对的 Key 保存后仍记着「失败」，键盘就一直不出润色键，看上去像「保存要点好几次才成功」。
 * 现在先清掉旧结果（算没测过，键盘照常显示），再在后台测一次，和 iOS 一样。
 * test = false 只给 debug 截图的示例配置用（DemoData，假 Key）：不发请求，免得后台测失败把截图开关记的「测试通过」盖掉（02 复查 #231）。
 */
fun applySavedApi(item: SavedApi, answer: Boolean, test: Boolean = true) {
    val key = item.apiKey(AiServices.secrets)
    val config = item.config(AiServices.settings)
    AiSettings.clearTest(AiServices.store, config)
    if (answer) {
        AiServices.setBool("separateAnswer", true)
        AiServices.setString("answerBaseURL", item.baseURL)
        AiServices.setString("answerModel", item.model)
        AiServices.setNumber("answerTemperature", item.temperature)
        AiServices.setNumber("answerMaxTokens", item.maxTokens)
        AiServices.secrets.set(KeyAccounts.ANSWER, key)
    } else {
        AiServices.setString("baseURL", item.baseURL)
        AiServices.setString("model", item.model)
        item.temperature?.let { AiServices.setNumber("temperature", it) }
        item.maxTokens?.let { AiServices.setNumber("maxTokens", it) }
        AiServices.secrets.set(KeyAccounts.POLISH, key)
    }
    ApiTest.states.remove(answer)
    if (test) ApiTest.runInBackground(config, key, answer)
}

/**
 * 删一条配置（iOS deleteSavedAPI，bug #54）：删之前记下润色、问答是不是正在用列表里的某一条（删的时候 Key 一起删，删完再比就对不上）；
 * 删完一条都对不上了，就清空那一页的地址、模型和 Key（iOS clearEndpoint），状态卡、键盘回到「还没有配置」。
 * 原来只删列表里这一条：删掉正在用的那条以后，润色页顶上的状态卡、键盘还在用它。问答页清了以后「单独设问答接口」照旧开着。
 */
fun deleteSavedApi(id: String) {
    val settings = AiServices.settings
    val polishUsed = currentSavedApi(settings, false) != null
    val answerUsed = settings.separateAnswer && currentSavedApi(settings, true) != null
    AiServices.savedApis.delete(id)
    if (polishUsed && currentSavedApi(settings, false) == null) clearEndpoint(answer = false)
    if (answerUsed && currentSavedApi(settings, true) == null) clearEndpoint(answer = true)
}

/** 清空润色页或问答页的地址、模型和 Key（iOS EnclaveSettings.clearEndpoint）。 */
private fun clearEndpoint(answer: Boolean) {
    if (answer) {
        AiServices.setString("answerBaseURL", "")
        AiServices.setString("answerModel", "")
        AiServices.secrets.set(KeyAccounts.ANSWER, null)
    } else {
        AiServices.setString("baseURL", "")
        AiServices.setString("model", "")
        AiServices.secrets.set(KeyAccounts.POLISH, null)
    }
    ApiTest.states.remove(answer)
}

/** 正在用的是哪一条（按地址 + 模型 + Key 认）。 */
fun currentSavedApi(settings: AiSettings, answer: Boolean): SavedApi? {
    val list = AiServices.savedApis.all
    return if (answer) list.firstOrNull { it.matches(settings.answerBaseURL, settings.answerModel, AiServices.answerKeyRaw, AiServices.secrets) }
    else list.firstOrNull { it.matches(settings.baseURL, settings.model, AiServices.polishKey, AiServices.secrets) }
}

/** 第一次打开新的接口页：原来正在用的接口各存成一条配置（iOS migrateConfigsIfNeeded）。 */
private fun migrateIfNeeded(settings: AiSettings) {
    val store = AiServices.store
    if (store.getBoolean(MIGRATED) == true) return
    store.putBoolean(MIGRATED, true)
    if (AiServices.savedApis.all.isNotEmpty()) return
    fun add(c: AiConfig, key: String?) {
        val t = ConfigTemplate.detect(c.baseURL)
        val name = if (t == ConfigTemplate.CUSTOM) hostOf(c.baseURL) else t.defaultName
        AiServices.savedApis.add(SavedApi(name = AiServices.savedApis.uniqueName(name), baseURL = c.baseURL, model = c.model, template = t.raw, temperature = c.temperature, maxTokens = c.maxTokens), key)
    }
    if (settings.polish.isConfigured) add(settings.polish, AiServices.polishKey)
    if (settings.usesAnswerEndpoint && currentSavedApi(settings, true) == null) add(settings.answer, AiServices.answerKeyRaw)
}

private const val MIGRATED = "aiConfigs.migrated"

/** 润色接口 / 问答接口页（iOS ModelSettingsView）。 */
@Composable
fun ApiPageScreen(answer: Boolean, onBack: () -> Unit, push: (AiRoute) -> Unit) {
    val settings = aiSettings()
    val scope = rememberCoroutineScope()
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { migrateIfNeeded(settings); tick++ }
    val configs = remember(tick, settings) { AiServices.savedApis.all }
    val own = answer && settings.separateAnswer
    val showsList = !answer || settings.separateAnswer
    val current = remember(tick, settings) { currentSavedApi(settings, own) }
    var consentFor by remember { mutableStateOf<String?>(null) }
    Page(if (answer) L("问答接口", "Q&A API", "質問の API") else L("润色接口", "Polish API", "整える API"), onBack) {
        StatusCard(settings, answer, current) {
            if (!AiPrivacy.allows()) return@StatusCard
            val (config, key) = ApiTest.current(settings, answer)
            scope.launch { consentFor = ApiTest.run(config, key, own) }
        }
        if (answer) {
            Group {
                SwitchRow(
                    L("和润色用同一个配置", "Same setup as Polish", "整えると同じ設定"), !settings.separateAnswer,
                    subtitle = if (!settings.polish.isConfigured) L("润色还没设置", "Polish isn't set up", "整えるは未設定")
                    else providerName(settings.polish).let { L("打开后问答也用「$it」", "When on, Q&A also uses “$it”", "オンにすると質問も「$it」を使います") },
                ) { AiServices.setBool("separateAnswer", !it) }
            }
        }
        if (showsList) {
            if (configs.isEmpty()) {
                EmptyConfigCard { push(AiRoute.Editor(answer, null)) }
                cn.enclavekb.enclave.ui.Note(L("配置只存在这台手机上，API Key 加密存放，不进备份。", "Setups stay on this phone; API keys are encrypted and never backed up.", "設定はこの端末にだけ保存され、API キーは暗号化され、バックアップされません。"))
            } else {
                Group(
                    header = L("我的配置", "My setups", "保存した設定"),
                    footer = if (answer) L("标签来自你在配置里点的「联网 · 测试」。不能联网的灰着，也可以选，只是答不了最新消息；没测过的点进去测一下。",
                        "Tags come from the Web search test inside each setup. Grey ones can't search but still work, just not for the latest news. Open an untested one to test it.",
                        "タグは各設定の「Web 検索・テスト」の結果です。グレーは検索できませんが選べます。未テストのものは開いてテストしてください。")
                    else L("点一条换成用它；点 › 编辑。润色和问答用的是同一组配置，各选各的。", "Tap one to switch to it; tap › to edit. Polish and Q&A share these setups and pick their own.", "タップで切り替え、› で編集。整えると質問は同じ設定一覧からそれぞれ選びます。"),
                ) {
                    configs.forEach { item ->
                        ConfigRow(item, current = item.id == current?.id && (!answer || own), answer = answer,
                            onSelect = {
                                applySavedApi(item, answer)
                                tick++
                            },
                            onEdit = { push(AiRoute.Editor(answer, item.id)) })
                        RowDivider()
                    }
                    Row(
                        Modifier.fillMaxWidth().clickable { push(AiRoute.Editor(answer, null)) }.padding(horizontal = 16.dp, vertical = 15.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("＋", color = Purple, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.width(8.dp))
                        Text(L("添加配置", "Add setup", "設定を追加"), color = Purple, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
    (consentFor ?: ApiTest.pendingConsent)?.let { ConsentDialog(it) { consentFor = null; ApiTest.pendingConsent = null } }
}

@Composable
private fun StatusCard(settings: AiSettings, answer: Boolean, current: SavedApi?, onTest: () -> Unit) {
    val own = answer && settings.separateAnswer
    val config = if (own) settings.answer else settings.polish
    val configured = config.isConfigured
    val (statusText, statusColor) = testStatus(settings, answer)
    val running = ApiTest.states[own] == ApiTest.State.Running
    Surface(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            if (configured) TemplateLogo(ConfigTemplate.detect(config.baseURL), 42, 11)
            else Box(Modifier.size(42.dp).clip(RoundedCornerShape(11.dp)).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                Text("?", fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (configured) current?.name ?: providerName(config) else L("还没有配置", "Not set up yet", "まだ設定されていません"),
                    fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (configured) {
                    Text(config.model, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Dot(statusColor)
                        Spacer(Modifier.width(5.dp))
                        Text(statusText, color = statusColor, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                        if (answer && WebSearchProbe.stored(AiServices.store, config.baseURL, config.model) == WebSearchProbe.Verdict.ONLINE) {
                            Text(" · ", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(L("可联网", "Web", "ウェブ可"), fontSize = 13.sp, color = Color(0xFF0A84FF))
                        }
                    }
                    (ApiTest.states[own] as? ApiTest.State.Failed)?.let { Text(it.message, fontSize = 12.sp, color = Red, maxLines = 3) }
                } else {
                    Text(
                        if (answer) L("问答要先接上一个大模型", "Connect a model for Q&A first", "質問にはまずモデルをつなぎます")
                        else L("润色要先接上一个大模型", "Connect a model for Polish first", "整えるにはまずモデルをつなぎます"),
                        fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, lineHeight = 17.sp,
                        style = androidx.compose.ui.text.TextStyle(lineBreak = androidx.compose.ui.text.style.LineBreak.Heading),
                    )
                }
            }
            Spacer(Modifier.width(6.dp))
            val enabled = configured && !running
            Box(
                Modifier.heightIn(min = 34.dp).clip(CircleShape).background(Purple.copy(alpha = if (configured) 0.12f else 0.16f))
                    .clickable(enabled = enabled, onClick = onTest).padding(horizontal = 16.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(if (running) "…" else L("测试", "Test", "テスト"), color = if (configured) Purple else Purple.copy(alpha = 0.45f), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun EmptyConfigCard(onAdd: () -> Unit) {
    Surface(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 22.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            androidx.compose.material3.Icon(cn.enclavekb.enclave.ime.ai.AiIcons.plug, null, Modifier.size(34.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(L("还没有接口配置", "No API setups yet", "API の設定はまだありません"), fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Text(
                L("填上 API 地址和 Key 就能用，常用服务商的地址点一下就填好。可以加好几个，随时切换。",
                    "Enter an API URL and key to get started. Common providers fill in with one tap. Add as many as you like and switch any time.",
                    "API の URL とキーを入れるだけ。よく使うサービスはタップで入力できます。いくつでも追加して切り替えられます。"),
                fontSize = 13.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            // 填充的主按钮和全 App 同一个紫（Components.kt 的 PrimaryButton，#5B4BE8）；照 iOS 只有文字那么宽、42 高。
            Box(
                Modifier.padding(top = 4.dp).height(42.dp).clip(RoundedCornerShape(12.dp)).background(cn.enclavekb.enclave.ui.EnclaveColors.purple)
                    .clickable(onClick = onAdd).padding(horizontal = 26.dp),
                contentAlignment = Alignment.Center,
            ) { Text("＋ " + L("添加配置", "Add setup", "設定を追加"), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
        }
    }
}

/** 列表里的一条：logo、名称（正在用的加粗）、下行等宽小字「模型 · 地址」；右边 ✓ 和 ›。问答页按联网测试加标签。 */
@Composable
private fun ConfigRow(item: SavedApi, current: Boolean, answer: Boolean, onSelect: () -> Unit, onEdit: () -> Unit) {
    val probe = WebSearchProbe.stored(AiServices.store, item.baseURL, item.model)
    val alpha = if (answer && probe == WebSearchProbe.Verdict.OFFLINE) 0.45f else 1f
    Row(Modifier.fillMaxWidth().heightIn(min = 58.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).clickable(onClick = onSelect).padding(start = 16.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.then(if (alpha < 1f) Modifier.background(Color.Transparent) else Modifier)) {
                TemplateLogo(ConfigTemplate.of(item.template)?.takeIf { it != ConfigTemplate.CUSTOM } ?: ConfigTemplate.detect(item.baseURL), 30, 8)
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(item.name, fontSize = 16.sp, fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha), modifier = Modifier.weight(1f, fill = false))
                    if (answer) {
                        Spacer(Modifier.width(6.dp))
                        WebProbeTag(probe)
                    }
                }
                Text("${item.model} · ${hostOf(item.baseURL)}", fontSize = 12.sp, fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (current) Text("✓", color = Purple, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp))
        }
        Box(Modifier.size(width = 40.dp, height = 50.dp).clickable(onClick = onEdit), contentAlignment = Alignment.Center) {
            Text("›", fontSize = 22.sp, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f))
        }
    }
}

@Composable
private fun WebProbeTag(verdict: WebSearchProbe.Verdict?) {
    val dark = isSystemInDarkTheme()
    when (verdict) {
        WebSearchProbe.Verdict.ONLINE -> Text("🌐 " + L("可联网", "Web", "検索可"),
            Modifier.clip(RoundedCornerShape(5.dp)).background(Color(if (dark) 0xFF173A24 else 0xFFE3F4EA)).padding(horizontal = 5.dp, vertical = 1.dp),
            fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, color = Color(if (dark) 0xFF6EE7A0 else 0xFF248A3D), maxLines = 1)
        WebSearchProbe.Verdict.OFFLINE -> Text(L("不能联网", "No web", "検索不可"),
            Modifier.clip(RoundedCornerShape(5.dp)).background(Color(if (dark) 0xFF2C2C2E else 0xFFF2F2F7)).padding(horizontal = 5.dp, vertical = 1.dp),
            fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, color = Color(if (dark) 0xFFAEAEB2 else 0xFF8E8E93), maxLines = 1)
        null -> Text(L("联网未测试", "Web untested", "検索未テスト"),
            Modifier.border(0.5.dp, Color(if (dark) 0xFF48484A else 0xFFC7C7CC), RoundedCornerShape(5.dp)).padding(horizontal = 5.dp, vertical = 1.dp),
            fontSize = 10.5.sp, color = Color(if (dark) 0xFFAEAEB2 else 0xFF8E8E93), maxLines = 1)
    }
}

// MARK: 新建 / 编辑配置

/** 名称还是服务商名（或「Kimi 2」这样加了号的）：算自动填的，换服务商时跟着换。 */
private fun isAutoName(name: String, t: ConfigTemplate): Boolean {
    val base = t.defaultName
    if (name == base) return true
    return name.startsWith("$base ") && name.removePrefix("$base ").toIntOrNull() != null
}

/**
 * 新建 / 编辑配置（iOS ConfigEditor，T102 NC1）。[existingId] 为 null 是新建；[template] 是新建时预先填好的一家（引导里选了 Ollama）。
 * 保存后进列表；这一边还没有正在用的配置时直接用上它。
 */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ConfigEditorScreen(answer: Boolean, existingId: String?, onBack: () -> Unit, openCommonUrls: Boolean = false) {
    val settings = aiSettings()
    val scope = rememberCoroutineScope()
    val existing = remember(existingId) { existingId?.let { id -> AiServices.savedApis.all.firstOrNull { it.id == id } } }
    var name by rememberSaveable { mutableStateOf(existing?.name.orEmpty()) }
    var autoName by rememberSaveable { mutableStateOf(existing?.let { e -> e.name.takeIf { isAutoName(it, ConfigTemplate.detect(e.baseURL)) } }) }
    var url by remember { mutableStateOf(TextFieldValue(existing?.baseURL.orEmpty())) }
    var key by rememberSaveable { mutableStateOf(existing?.apiKey(AiServices.secrets).orEmpty()) }
    var model by rememberSaveable { mutableStateOf(existing?.model.orEmpty()) }
    var temperature by rememberSaveable { mutableStateOf((existing?.temperature ?: settings.temperature).toString()) }
    var maxTokens by rememberSaveable { mutableStateOf((existing?.maxTokens ?: ConfigTemplate.detect(existing?.baseURL.orEmpty()).maxTokens).toString()) }
    var models by remember { mutableStateOf<List<String>?>(null) }
    var modelMenu by remember { mutableStateOf(false) }
    var modelNote by remember { mutableStateOf<String?>(null) }
    var fetching by remember { mutableStateOf(false) }
    var connection by remember { mutableStateOf<String?>(null) }
    var connectionOk by remember { mutableStateOf<Boolean?>(null) }
    var testing by remember { mutableStateOf(false) }
    var urlNote by remember { mutableStateOf<String?>(null) }
    var urlFlash by remember { mutableStateOf(false) }
    var showsCommon by remember { mutableStateOf(openCommonUrls) }
    var confirmDelete by remember { mutableStateOf(false) }
    var consentFor by remember { mutableStateOf<String?>(null) }
    val keyFocus = remember { FocusRequester() }
    val urlFocus = remember { FocusRequester() }
    var focusKey by remember { mutableStateOf(false) }
    var focusUrl by remember { mutableStateOf(false) }

    val trimmedURL = url.text.trim()
    val detected = ConfigTemplate.detect(trimmedURL)
    val side = detected.side(trimmedURL)
    val canSave = trimmedURL.isNotEmpty() && model.trim().isNotEmpty()
    // 地址和存进列表时一样去掉末尾的「/」：测试结果、联网测试按地址记，和列表里、设置里的对得上。
    fun draft() = AiConfig(cn.enclavekb.enclave.ai.SavedApis.normalized(trimmedURL), model.trim(), temperature.toDoubleOrNull() ?: 0.3, maxTokens.toIntOrNull() ?: 1024)

    /** 从常用地址里选了一家（NC1 ④，NC2 ⑧⑩）。 */
    fun pick(t: ConfigTemplate, endpoint: ConfigTemplate.Endpoint) {
        val before = ConfigTemplate.detect(trimmedURL)
        val beforeSide = before.side(trimmedURL)
        val sameURL = trimmedURL.trimEnd('/') == endpoint.url.trimEnd('/')
        val ip = ConfigTemplate.SAMPLE_IP
        url = if (t.isLocal) TextFieldValue(endpoint.url, TextRange(endpoint.url.indexOf(ip), endpoint.url.indexOf(ip) + ip.length)) else TextFieldValue(endpoint.url)
        urlNote = null
        if (existing != null && !sameURL && trimmedURL.isNotEmpty()) {
            val providerChanged = before != t
            if (providerChanged || beforeSide != endpoint.side) {
                key = ""
                if (providerChanged) { model = ""; models = null }
                urlNote = L("换成了 ${t.title}：模型和 API Key 已清空。点「返回」原来的配置不变。", "Switched to ${t.title}: model and API key cleared. Go back to keep the original setup.", "${t.title} に切り替えました。モデルと API キーを消去しました。戻ると元の設定のままです。")
            }
        }
        if (name.isBlank() || name == autoName) {
            val auto = AiServices.savedApis.uniqueName(t.defaultName)
            name = auto
            autoName = auto
        }
        if (before != t) maxTokens = t.maxTokens.toString()
        if (t.isLocal) {
            urlNote = L("把选中的 IP 换成运行 ${t.title} 的电脑的局域网地址。", "Replace the selected IP with the local address of the computer running ${t.title}.", "選択中の IP を ${t.title} を動かしているパソコンのローカルアドレスに置き換えてください。")
            focusUrl = true
        } else if (key.isBlank()) focusKey = true
        urlFlash = true
    }

    LaunchedEffect(urlFlash) { if (urlFlash) { delay(800); urlFlash = false } }
    LaunchedEffect(focusKey) { if (focusKey) { delay(300); runCatching { keyFocus.requestFocus() }; focusKey = false } }
    LaunchedEffect(focusUrl) { if (focusUrl) { delay(300); runCatching { urlFocus.requestFocus() }; focusUrl = false } }

    fun fetchModels() {
        if (!AiPrivacy.allows()) return
        modelMenu = true
        if (detected.needsKey && key.isBlank()) {
            models = emptyList()
            modelNote = L("先填上 API Key 再拉取", "Enter your API key first", "先に API キーを入力してください") + "\n" +
                L("${detected.title} 要用 Key 才能列出模型。还没有 Key 的话，到服务商网站申请一个。", "${detected.title} needs a key to list its models. Get one from the provider's website.", "${detected.title} はキーがないとモデルを一覧にできません。サービスのサイトで取得してください。")
            return
        }
        fetching = true
        modelNote = null
        scope.launch {
            try {
                models = ModelList.ordered(ModelList.fetch(trimmedURL, key.trim().ifEmpty { null }, AiServices.store), detected.model)
            } catch (e: Exception) {
                models = emptyList()
                modelNote = L("未能获取模型列表", "Couldn't load the model list", "モデル一覧を取得できませんでした") + (e.message?.let { "：$it" } ?: "")
            }
            fetching = false
        }
    }

    fun save() {
        val c = draft()
        val finalName = name.trim().ifEmpty { if (detected == ConfigTemplate.CUSTOM) hostOf(c.baseURL) else AiServices.savedApis.uniqueName(detected.defaultName) }
        val item = (existing ?: SavedApi(name = finalName, baseURL = c.baseURL, model = c.model))
            .copy(name = finalName, baseURL = c.baseURL, model = c.model, template = detected.raw, temperature = c.temperature, maxTokens = c.maxTokens)
        if (existing == null) {
            val listWasEmpty = AiServices.savedApis.all.isEmpty()
            val hadCurrent = currentSavedApi(settings, answer && settings.separateAnswer) != null || (if (answer) settings.usesAnswerEndpoint else settings.polish.isConfigured)
            val saved = AiServices.savedApis.add(item, key.trim().ifEmpty { null })
            // 列表原来是空的也直接用上（iOS SavedAPIStore.usesNewConfig，bug #54 后续）：删掉唯一一条留下的旧状态，新存的第一条不用再点一下。
            if (SavedApis.usesNewConfig(listWasEmpty, hadCurrent)) applySavedApi(saved, answer)
        } else {
            val polishUses = currentSavedApi(settings, false)?.id == existing.id
            val answerUses = settings.separateAnswer && currentSavedApi(settings, true)?.id == existing.id
            AiServices.savedApis.update(item, key.trim().ifEmpty { null })
            val updated = AiServices.savedApis.all.firstOrNull { it.id == existing.id } ?: item
            if (polishUses) applySavedApi(updated, false)
            if (answerUses) applySavedApi(updated, true)
        }
        onBack()
    }

    Page(
        if (existing == null) L("新建配置", "New setup", "新しい設定") else L("编辑配置", "Edit setup", "設定を編集"), onBack,
        actions = {
            TextButton(onClick = ::save, enabled = canSave) { Text(L("保存", "Save", "保存"), fontWeight = FontWeight.SemiBold) }
        },
    ) {
        ProviderCard(detected, trimmedURL, side)
        Group(header = L("名称", "Name", "名前")) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                PlainField(name, { name = it }, L("比如：公司 Kimi", "e.g. Work Kimi", "例：仕事用 Kimi"), Modifier.weight(1f))
                Text(L("在列表里显示", "Shown in the list", "一覧に表示"), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Group(
            header = L("连接", "Connection", "接続"),
            footer = L("地址填好后点「拉取模型」，从服务商那里列出能用的模型。", "After entering the URL, tap Fetch Models to list the provider's models.", "URL を入れたら「モデルを取得」で使えるモデルを一覧にします。") + "\n" +
                L("Key 只存在这台手机上（加密），不上传、不进备份。", "Your key stays on this phone, encrypted. It is never uploaded or backed up.", "キーはこの端末にだけ暗号化して保存され、アップロードもバックアップもされません。"),
        ) {
            // API 地址：上面左边标题、右上「☰ 常用 API 地址」；下面整行输入框。
            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(L("API 地址", "API URL", "API の URL"), fontSize = 16.sp, modifier = Modifier.weight(1f))
                    Box(
                        Modifier.height(30.dp).clip(RoundedCornerShape(15.dp)).background(PurpleSoft).clickable { showsCommon = true }.padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text("☰ " + L("常用 API 地址", "Common API URLs", "よく使う API の URL"), color = Purple, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1) }
                }
                // iOS 同一个 tertiarySystemFill（APIConfigViews.swift:943），02 复查。
                val fill = fieldFill()
                BasicTextField(
                    url, { url = it; if (urlNote != null && it.text != url.text) urlNote = null },
                    Modifier.fillMaxWidth().heightIn(min = 40.dp).focusRequester(urlFocus)
                        .clip(RoundedCornerShape(10.dp)).background(if (urlFlash) PurpleSoft else fill)
                        .then(if (urlFlash) Modifier.border(1.5.dp, Purple, RoundedCornerShape(10.dp)) else Modifier)
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                    singleLine = true,
                    textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(Purple),
                    decorationBox = { inner ->
                        if (url.text.isEmpty()) Text("https://…/v1", fontFamily = FontFamily.Monospace, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f))
                        inner()
                    },
                )
                urlNote?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            RowDivider()
            Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("API Key", fontSize = 16.sp, modifier = Modifier.width(96.dp))
                PlainField(
                    key, { key = it },
                    if (detected.isLocal) L("自建服务可以留空", "Optional for self-hosted", "自前のサービスなら空欄可") else L("必填", "Required", "必須"),
                    Modifier.weight(1f).focusRequester(keyFocus), password = true,
                )
            }
            RowDivider()
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(L("模型", "Model", "モデル"), fontSize = 16.sp, modifier = Modifier.width(96.dp))
                    if (model.isBlank() && !modelMenu) {
                        Spacer(Modifier.weight(1f))
                        Box(
                            Modifier.height(30.dp).clip(RoundedCornerShape(15.dp)).background(PurpleSoft)
                                .clickable(enabled = trimmedURL.isNotEmpty()) { fetchModels() }.padding(horizontal = 12.dp),
                            contentAlignment = Alignment.Center,
                        ) { Text("⤓ " + L("拉取模型", "Fetch Models", "モデルを取得"), color = if (trimmedURL.isNotEmpty()) Purple else Purple.copy(alpha = 0.4f), fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
                    } else {
                        PlainField(model, { model = it }, L("模型名", "Model name", "モデル名"), Modifier.weight(1f), mono = true)
                        Text(if (modelMenu) "▲" else "▼", color = Purple, fontSize = 12.sp,
                            modifier = Modifier.clickable { if (modelMenu) modelMenu = false else fetchModels() }.padding(8.dp))
                    }
                }
                if (modelMenu) {
                    Column(Modifier.padding(top = 6.dp).fillMaxWidth().border(1.5.dp, Purple, RoundedCornerShape(10.dp)).padding(vertical = 4.dp)) {
                        when {
                            fetching -> Text(L("正在获取…", "Loading…", "取得中…"), Modifier.padding(12.dp), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            else -> {
                                modelNote?.let { Text(it, Modifier.padding(12.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                models.orEmpty().take(60).forEachIndexed { i, m ->
                                    Row(Modifier.fillMaxWidth().clickable { model = m; modelMenu = false }.padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Text(m, fontSize = 14.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        if (i == 0 && m == detected.model && m.isNotEmpty()) Text(L("推荐", "Recommended", "おすすめ"), fontSize = 11.sp, color = Purple, fontWeight = FontWeight.SemiBold)
                                        if (m == model) Text(" ✓", color = Purple)
                                    }
                                }
                                Text(L("↻ 重新获取", "↻ Reload", "↻ 再取得"), Modifier.fillMaxWidth().clickable { fetchModels() }.padding(12.dp), color = Purple, fontSize = 14.sp)
                            }
                        }
                    }
                }
            }
            RowDivider()
            Row(Modifier.fillMaxWidth().clickable(enabled = canSave && !testing) {
                if (!AiPrivacy.allows()) return@clickable
                testing = true
                connection = L("正在测试…", "Testing…", "テスト中…")
                connectionOk = null
                scope.launch {
                    val started = System.currentTimeMillis()
                    val c = draft()
                    val error = try {
                        LLMClient(c, key.trim().ifEmpty { null }).completeRaw(listOf(ChatMessage.user("Reply with OK.")), 30_000)
                        null
                    } catch (e: Exception) {
                        e
                    }
                    val ms = System.currentTimeMillis() - started
                    AiSettings.recordTest(AiServices.store, c, error == null)
                    connectionOk = error == null
                    connection = if (error == null) L("连接正常 · %.1f 秒", "Connected · %.1f s", "接続 OK・%.1f 秒").format(ms / 1000.0)
                    else LLMFailure.of(error).let { val n = detected.title; it.title(n) + "：" + it.note(n) }
                    testing = false
                    if (error == null) ConsentStore.endpoint(c.baseURL)?.takeIf { !ConsentStore.isConsented(AiServices.store, it) }?.let { consentFor = it }
                }
            }.padding(horizontal = 16.dp, vertical = 15.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(L("测试连接", "Test Connection", "接続テスト"), color = if (canSave && !testing) Purple else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f), fontSize = 16.sp, modifier = Modifier.weight(1f))
                connection?.let {
                    Text(it, fontSize = 13.sp, maxLines = 2, color = when (connectionOk) { true -> Green; false -> Red; null -> Orange })
                }
            }
        }
        if (answer) {
            Group(header = L("联网", "Web search", "ウェブ検索")) { ProbeRowFor(draft(), key.trim().ifEmpty { null }) }
        }
        Group(header = L("生成参数", "Generation", "生成パラメータ")) {
            Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(temperature, { temperature = it }, Modifier.weight(1f), label = { Text(L("温度", "Temperature", "温度")) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                OutlinedTextField(maxTokens, { maxTokens = it }, Modifier.weight(1f), label = { Text(L("最多字数", "Max tokens", "最大トークン")) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            }
        }
        if (existing != null) {
            Group { ActionRow(L("删除这个配置", "Delete Setup", "この設定を削除"), destructive = true) { confirmDelete = true } }
        }
    }

    if (showsCommon) {
        CommonUrlSheet(current = trimmedURL, onDismiss = { showsCommon = false }) { t, e ->
            showsCommon = false
            pick(t, e)
        }
    }
    if (confirmDelete && existing != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(L("删除「${existing.name}」？", "Delete “${existing.name}”?", "「${existing.name}」を削除しますか？")) },
            confirmButton = { TextButton(onClick = { deleteSavedApi(existing.id); confirmDelete = false; onBack() }) { Text(L("删除", "Delete", "削除"), color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(L("取消", "Cancel", "キャンセル")) } },
        )
    }
    consentFor?.let { ConsentDialog(it) { consentFor = null } }
}

/** 卡片里的无框输入框。 */
@Composable
private fun PlainField(value: String, onChange: (String) -> Unit, placeholder: String, modifier: Modifier, password: Boolean = false, mono: Boolean = false) {
    BasicTextField(
        value, onChange, modifier.padding(vertical = 12.dp),
        singleLine = true,
        textStyle = TextStyle(fontSize = if (mono) 14.sp else 16.sp, fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default, color = MaterialTheme.colorScheme.onSurface),
        visualTransformation = if (password) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        cursorBrush = androidx.compose.ui.graphics.SolidColor(Purple),
        decorationBox = { inner ->
            if (value.isEmpty()) Text(placeholder, fontSize = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f), maxLines = 1)
            inner()
        },
    )
}

/** 服务商卡：按地址认是哪家。一开始是灰「+」「新的接口」。 */
@Composable
private fun ProviderCard(t: ConfigTemplate, url: String, side: ConfigTemplate.Side?) {
    Surface(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            TemplateLogo(t, 42, 11)
            Spacer(Modifier.width(12.dp))
            Column {
                val title = when {
                    url.isEmpty() -> L("新的接口", "New API", "新しい API")
                    else -> t.title
                }
                Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                val sub = when {
                    url.isEmpty() -> L("填 API 地址，或者从「常用 API 地址」里选", "Enter a URL, or pick one from Common API URLs", "URL を入力するか、「よく使う API の URL」から選んでください")
                    t == ConfigTemplate.CUSTOM -> hostOf(url)
                    t.isLocal -> t.platform(side)
                    else -> t.platform(side) + (side?.let { " · " + ConfigTemplate.Endpoint(it, "").sideTitle } ?: "")
                }
                Text(sub, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
            }
        }
    }
}

@Composable
private fun ProbeRowFor(config: AiConfig, key: String?) {
    val scope = rememberCoroutineScope()
    var result by remember(config.baseURL, config.model) { mutableStateOf(WebSearchProbe.stored(AiServices.store, config.baseURL, config.model)) }
    var running by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    Row(Modifier.fillMaxWidth().clickable(enabled = config.isConfigured && !running) {
        if (!AiPrivacy.allows()) return@clickable
        running = true
        error = null
        scope.launch {
            try {
                result = WebSearchProbe.run(config, key, AiServices.store)
            } catch (e: Exception) {
                error = LLMFailure.of(e).title(providerName(config))
            }
            running = false
        }
    }.padding(horizontal = 16.dp, vertical = 15.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(L("联网 · 测试", "Web search · Test", "ウェブ検索・テスト"), color = if (config.isConfigured) Purple else MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 16.sp, modifier = Modifier.weight(1f))
        Text(
            when {
                running -> L("测试中…", "Testing…", "テスト中…")
                error != null -> error!!
                result == WebSearchProbe.Verdict.ONLINE -> L("能联网", "Can search", "検索できます")
                result == WebSearchProbe.Verdict.OFFLINE -> L("没有联网", "No web access", "検索できません")
                else -> L("还没测试", "Not tested", "未テスト")
            },
            fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// MARK: 常用 API 地址

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CommonUrlSheet(current: String, onDismiss: () -> Unit, onPick: (ConfigTemplate, ConfigTemplate.Endpoint) -> Unit) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var query by remember { mutableStateOf("") }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state, containerColor = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 24.dp)) {
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(L("常用 API 地址", "Common API URLs", "よく使う API の URL"), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text("✕", Modifier.clip(CircleShape).clickable(onClick = onDismiss).padding(8.dp), fontSize = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().height(40.dp).clip(RoundedCornerShape(10.dp)).background(fieldFill()).padding(horizontal = 12.dp), contentAlignment = Alignment.CenterStart) {
                BasicTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                    textStyle = TextStyle(fontSize = 16.sp, color = MaterialTheme.colorScheme.onSurface),
                    decorationBox = { inner -> SearchDecoration(query.isEmpty(), L("搜索服务商", "Search providers", "サービスを検索"), TextStyle(fontSize = 16.sp), inner) })
            }
            Text(
                L("点一行，自动填好 API 地址。同一家的中国大陆站和非中国大陆站是两个平台，在哪个站申请的 Key 就点哪一行：两边的 Key 不通用。",
                    "Tap a row to fill in its URL. A provider's Mainland China and overseas sites are separate platforms: pick the one where you got your key. Keys don't work across the two.",
                    "タップすると URL が入ります。中国本土と海外は別のプラットフォームです。キーを取得した方を選んでください。両方のキーは共通ではありません。"),
                Modifier.padding(horizontal = 32.dp, vertical = 4.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            fun matches(t: ConfigTemplate): Boolean {
                val q = query.trim().lowercase()
                return q.isEmpty() || t.title.lowercase().contains(q) || t.defaultName.lowercase().contains(q) || t.endpoints.any { it.url.lowercase().contains(q) }
            }
            val catalog = ConfigTemplate.catalog.filter { !(mainland && it == ConfigTemplate.SILICONFLOW) && matches(it) }
            val local = ConfigTemplate.local.filter(::matches)
            if (catalog.isNotEmpty()) Group(header = L("服务商", "Providers", "サービス")) {
                catalog.forEachIndexed { i, t ->
                    if (i > 0) RowDivider()
                    ProviderBlock(t, current, onPick)
                }
            }
            if (local.isNotEmpty()) Group(header = L("自己电脑上", "On your computer", "自分のパソコン"),
                footer = L("填好后把地址里的 IP 换成运行它的电脑的局域网地址。", "Then replace the IP with the local address of the computer running it.", "入力後、IP を動かしているパソコンのローカルアドレスに置き換えてください。")) {
                local.forEachIndexed { i, t ->
                    if (i > 0) RowDivider()
                    ProviderBlock(t, current, onPick)
                }
            }
            if (mainland) Text("列表里的服务商均已完成生成式人工智能服务备案。飞地输入法不提供模型，用你自己的 API Key 直接连接服务商。",
                Modifier.padding(horizontal = 32.dp, vertical = 8.dp), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ProviderBlock(t: ConfigTemplate, current: String, onPick: (ConfigTemplate, ConfigTemplate.Endpoint) -> Unit) {
    val dark = isSystemInDarkTheme()
    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TemplateLogo(t, 30, 8)
            Spacer(Modifier.width(10.dp))
            Text(t.title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        }
        t.endpoints.forEach { e ->
            val inUse = current.trimEnd('/') == e.url.trimEnd('/')
            Row(
                Modifier.padding(start = 40.dp).fillMaxWidth().height(40.dp).clip(RoundedCornerShape(11.dp))
                    .background(if (inUse) PurpleSoft else Color(if (dark) 0xFF3A3A3C else 0xFFF2F2F7))
                    .border(if (inUse) BorderStroke(1.5.dp, Purple) else BorderStroke(0.5.dp, Color(if (dark) 0xFF48484A else 0xFFD1D1D6)), RoundedCornerShape(11.dp))
                    .clickable { onPick(t, e) }.padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SideTag(e.side)
                Spacer(Modifier.width(8.dp))
                Text(e.host, fontFamily = FontFamily.Monospace, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                Text(if (inUse) "✓ " + L("正在用", "In use", "使用中") else L("填入", "Use", "入力") + " ›", color = Purple, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        }
    }
}
