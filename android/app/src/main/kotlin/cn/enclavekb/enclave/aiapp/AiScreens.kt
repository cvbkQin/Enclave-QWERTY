package cn.enclavekb.enclave.aiapp

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.enclavekb.enclave.R
import cn.enclavekb.enclave.ai.AIHistory
import cn.enclavekb.enclave.ai.AIHistoryEntry
import cn.enclavekb.enclave.ai.AiConfig
import cn.enclavekb.enclave.ai.AiSettings
import cn.enclavekb.enclave.ai.ChatMessage
import cn.enclavekb.enclave.ai.ConsentStore
import cn.enclavekb.enclave.ai.KeyAccounts
import cn.enclavekb.enclave.ai.L
import cn.enclavekb.enclave.ai.LLMClient
import cn.enclavekb.enclave.ai.LLMFailure
import cn.enclavekb.enclave.ai.ModelList
import cn.enclavekb.enclave.ai.ResultKeyAction
import cn.enclavekb.enclave.ai.SavedApi
import cn.enclavekb.enclave.ai.StylePreset
import cn.enclavekb.enclave.ai.UsageStats
import cn.enclavekb.enclave.ai.WebSearch
import cn.enclavekb.enclave.ai.WebSearchMode
import cn.enclavekb.enclave.ai.WebSearchProbe
import cn.enclavekb.enclave.settings.Prefs
import cn.enclavekb.enclave.ui.ActionRow
import cn.enclavekb.enclave.ui.CardText
import cn.enclavekb.enclave.ui.CheckRow
import cn.enclavekb.enclave.ui.Dot
import cn.enclavekb.enclave.ui.Group
import cn.enclavekb.enclave.ui.Note
import cn.enclavekb.enclave.ui.Page
import cn.enclavekb.enclave.ui.RowDivider
import cn.enclavekb.enclave.ui.Segmented
import cn.enclavekb.enclave.ui.SegmentedRow
import cn.enclavekb.enclave.ui.SettingRow
import cn.enclavekb.enclave.ui.SwitchRow
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive

/** AI 相关的二级页（MainActivity 的 enclave.route 用同样的名字）。 */
sealed interface AiRoute {
    data class Api(val answer: Boolean) : AiRoute
    data class Recent(val answer: Boolean) : AiRoute
    data class Style(val id: String, val answer: Boolean) : AiRoute
    data class HistoryDetail(val id: String) : AiRoute
}

/** 现在的 AI 设置，跟着存储变。 */
@Composable
fun aiSettings(): AiSettings {
    val settings by Prefs.settings.collectAsState()
    return remember(settings) { AiSettings(settings.json) }
}

private fun providerName(config: AiConfig) = config.providerName(AiServices.savedApis.name(config.baseURL, config.model))

// MARK: 接口和提示词

/**
 * 「接口和提示词」标签（iOS AITab）：顶上分段「接口 | 提示词」。
 * 接口：润色、问答各一组（正在用的配置、最近 20 次、在键盘上显示开关）→ 联网搜索 → 键盘里的 AI。
 * 提示词：润色风格、问答风格两组，点进去改，图钉固定到 AI 栏。
 */
@Composable
fun AiTabScreen(push: (AiRoute) -> Unit, bottomBar: @Composable () -> Unit) {
    var segment by rememberSaveable { mutableIntStateOf(0) }
    val settings = aiSettings()
    Page(L("接口和提示词", "API & Prompts", "API とプロンプト"), onBack = null, bottomBar = bottomBar) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
            Segmented(listOf(0, 1), segment, { if (it == 0) L("接口", "API", "API") else L("提示词", "Prompts", "プロンプト") }) { segment = it }
        }
        if (segment == 0) ApiSegment(settings, push) else PromptsSegment(settings, push)
    }
}

@Composable
private fun ApiSegment(settings: AiSettings, push: (AiRoute) -> Unit) {
    val store = AiServices.store
    Note(caption(settings))
    // 润色
    Group(header = L("润色", "Polish", "整える"), footer = L("Key 只存在这台手机上（加密），不上传、不进备份。", "Your key stays on this phone, encrypted. It is never uploaded or backed up.", "キーはこの端末にだけ暗号化して保存され、アップロードもバックアップもされません。")) {
        SettingRow(
            L("接口配置", "API setup", "API の設定"),
            subtitle = if (settings.polish.isConfigured) "${providerName(settings.polish)} · ${settings.model}" else L("还没有配置", "Not set up", "未設定"),
            onClick = { push(AiRoute.Api(answer = false)) },
        )
        RowDivider()
        RecentRow(answer = false, push)
        RowDivider()
        TestStatusRow(settings.polish)
        RowDivider()
        SwitchRow(L("在键盘上显示润色键", "Show Polish on the keyboard", "キーボードに「整える」を表示"), settings.polishEnabled) { AiServices.setBool("polishEnabled", it) }
        RowDivider()
        SwitchRow(
            L("复制后弹出帮回键", "Show Reply after copying", "コピー後に「返信」を表示"), settings.helpAuto,
            subtitle = L("复制对方的话后 1 分钟内，问答键右边弹出帮回键。", "For a minute after you copy a message, a Reply key appears next to Ask.", "相手のメッセージをコピーしてから 1 分間、「質問」の右に「返信」が出ます。"),
        ) {
            AiServices.setBool("helpAuto", it)
            AiServices.setBool("helpPinned", null)
        }
    }
    // 问答
    Group(header = L("问答", "Q&A", "質問")) {
        SwitchRow(L("和润色用同一个接口", "Use the same API as Polish", "「整える」と同じ API を使う"), !settings.separateAnswer) { AiServices.setBool("separateAnswer", !it) }
        if (settings.separateAnswer) {
            RowDivider()
            SettingRow(
                L("接口配置", "API setup", "API の設定"),
                subtitle = if (settings.usesAnswerEndpoint) "${providerName(settings.answer)} · ${settings.answerModel}" else L("还没有配置", "Not set up", "未設定"),
                onClick = { push(AiRoute.Api(answer = true)) },
            )
            RowDivider()
            RecentRow(answer = true, push)
            RowDivider()
            TestStatusRow(settings.answer)
        }
        RowDivider()
        SwitchRow(L("在键盘上显示问答键", "Show Ask on the keyboard", "キーボードに「質問」を表示"), settings.answerEnabled) { AiServices.setBool("answerEnabled", it) }
    }
    // 联网搜索
    val provider = settings.answerSearch
    Group(
        header = L("联网搜索", "Web Search", "ウェブ検索"),
        footer = provider?.let { WebSearch.consentNote(it) } ?: L("现在的问答接口不支持联网搜索（Kimi、千问、智谱、混元支持）。", "The current Q&A API can't search the web (Kimi, Qwen, Zhipu and Hunyuan can).", "現在の質問用 API はウェブ検索に対応していません（Kimi、Qwen、Zhipu、Hunyuan は対応）。"),
    ) {
        SegmentedRow(L("问题需要最新信息时", "When a question needs fresh info", "最新情報が必要なとき")) {
            Segmented(listOf(WebSearchMode.ON, WebSearchMode.ASK, WebSearchMode.OFF), settings.webSearchMode ?: WebSearchMode.OFF, { it.title }) {
                AiServices.setString("webSearchMode", it.raw)
            }
        }
        RowDivider()
        SegmentedRow(L("联网倾向", "How often to search", "検索する頻度")) {
            Segmented((0..4).toList(), settings.tendency, { "$it" }) { AiServices.setNumber("searchTendency", it) }
        }
        if (provider != null) {
            RowDivider()
            ProbeRow(settings)
        }
    }
    // 键盘里的 AI
    Group(header = L("键盘里的 AI", "AI on the Keyboard", "キーボードの AI")) {
        SegmentedRow(L("回答卡左边的键", "Key next to the result", "結果の横のキー")) {
            Segmented(ResultKeyAction.entries.toList(), settings.resultKeyPrimary, { it.title }) { AiServices.setString("resultKeyPrimary", it.raw) }
        }
        RowDivider()
        SwitchRow(
            L("处理长文本", "Handle long text", "長い文章を扱う"), settings.longText,
            subtitle = L("一次最多读光标前约 200 字（平时 100 字）。", "Reads up to about 200 characters before the cursor (normally 100).", "カーソル前の約 200 文字まで読みます（通常は 100 文字）。"),
        ) { AiServices.setBool("longText", it) }
        RowDivider()
        SwitchRow(L("执行时的动画", "Animation while running", "実行中のアニメーション"), settings.polishAnimation) { AiServices.setBool("polishAnimation", it) }
    }
}

private fun caption(s: AiSettings): String {
    if (!s.polish.isConfigured) return L("还没有配置接口", "No API set up yet", "API はまだ設定されていません")
    val main = providerName(s.polish)
    if (s.separateAnswer && !s.usesAnswerEndpoint) return L("润色 $main · 问答未配置", "Polish $main · Q&A not set up", "整える $main・質問は未設定")
    if (!s.usesAnswerEndpoint) return L("润色、问答都用 $main", "Polish & Q&A: $main", "整える・質問とも $main")
    val ask = providerName(s.answer)
    return L("润色 $main · 问答 $ask", "Polish $main · Q&A $ask", "整える $main・質問 $ask")
}

@Composable
private fun RecentRow(answer: Boolean, push: (AiRoute) -> Unit) {
    val recent = remember { UsageStats.recent(AiServices.store, answer) }
    val ok = recent.count { it.ok }
    val median = recent.filter { it.ok }.map { it.ms }.sorted().let { if (it.isEmpty()) null else it[it.size / 2] }
    SettingRow(
        L("最近 20 次", "Last 20 requests", "直近 20 回"),
        value = if (recent.isEmpty()) L("还没有", "None yet", "まだありません")
        else L("成功 $ok / ${recent.size}", "$ok / ${recent.size} OK", "成功 $ok / ${recent.size}") + (median?.let { " · %.1fs".format(it / 1000.0) } ?: ""),
        onClick = { push(AiRoute.Recent(answer)) },
    )
}

@Composable
private fun TestStatusRow(config: AiConfig) {
    val ok = AiSettings.testOK(AiServices.store, config)
    SettingRow(
        L("测试连接", "Test connection", "接続テスト"),
        value = when (ok) {
            true -> L("通过", "Passed", "成功")
            false -> L("没通过：键盘上先不显示", "Failed: hidden on the keyboard", "失敗：キーボードには表示しません")
            null -> L("还没测试", "Not tested", "未テスト")
        },
        chevron = false,
        trailing = { Dot(if (ok == true) Color(0xFF34C759) else if (ok == false) Color(0xFFFF3B30) else Color(0xFFC7C7CC)) },
    )
}

@Composable
private fun ProbeRow(settings: AiSettings) {
    val scope = rememberCoroutineScope()
    val config = settings.answer
    var result by remember(config) { mutableStateOf(WebSearchProbe.stored(AiServices.store, config.baseURL, config.model)?.let { probeText(it) }) }
    var running by remember { mutableStateOf(false) }
    SettingRow(
        L("联网测试", "Web search test", "ウェブ検索テスト"),
        value = if (running) L("测试中…", "Testing…", "テスト中…") else result ?: L("还没测试", "Not tested", "未テスト"),
        onClick = if (running) null else ({
            running = true
            scope.launch {
                result = try {
                    probeText(WebSearchProbe.run(config, AiServices.answerKey(settings), AiServices.store))
                } catch (e: Exception) {
                    LLMFailure.of(e).title(providerName(config))
                }
                running = false
            }
        }),
    )
}

private fun probeText(v: WebSearchProbe.Verdict) = if (v == WebSearchProbe.Verdict.ONLINE) L("能联网", "Can search", "検索できます") else L("没有联网", "No web access", "検索できません")

// MARK: 接口配置页

/**
 * 一个接口的配置（iOS ModelSettingsView）：服务商模板、地址、模型（可获取列表）、API Key、温度、最多字数；
 * 测试连接（成功后第一次用这个地址先确认）、存成「我的预设」，点预设一键换上。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ApiConfigScreen(answer: Boolean, onBack: () -> Unit) {
    val settings = aiSettings()
    val scope = rememberCoroutineScope()
    val keyAccount = if (answer) KeyAccounts.ANSWER else KeyAccounts.POLISH
    var baseURL by rememberSaveable { mutableStateOf(if (answer) settings.answerBaseURL else settings.baseURL) }
    var model by rememberSaveable { mutableStateOf(if (answer) settings.answerModel else settings.model) }
    var key by rememberSaveable { mutableStateOf("") }
    val savedKey = AiServices.secrets.get(keyAccount)
    var temperature by rememberSaveable { mutableStateOf(((if (answer) settings.answerTemperature else null) ?: settings.temperature).toString()) }
    var maxTokens by rememberSaveable { mutableStateOf(((if (answer) settings.answerMaxTokens else null) ?: settings.maxTokens).toString()) }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var models by remember { mutableStateOf<List<String>>(emptyList()) }
    var consentFor by remember { mutableStateOf<String?>(null) }
    var presets by remember { mutableStateOf(AiServices.savedApis.all) }
    val template = ConfigTemplate.detect(baseURL)

    fun currentConfig() = AiConfig(baseURL.trim(), model.trim(), temperature.toDoubleOrNull() ?: 0.3, maxTokens.toIntOrNull() ?: 1024)
    fun currentKey() = key.trim().ifEmpty { savedKey }

    fun save() {
        val c = currentConfig()
        if (answer) {
            AiServices.setString("answerBaseURL", c.baseURL)
            AiServices.setString("answerModel", c.model)
            AiServices.setNumber("answerTemperature", c.temperature)
            AiServices.setNumber("answerMaxTokens", c.maxTokens)
            AiServices.setBool("separateAnswer", true)
        } else {
            AiServices.setString("baseURL", c.baseURL)
            AiServices.setString("model", c.model)
            AiServices.setNumber("temperature", c.temperature)
            AiServices.setNumber("maxTokens", c.maxTokens)
        }
        if (key.isNotBlank()) AiServices.secrets.set(keyAccount, key.trim())
        key = ""
    }

    fun test() {
        save()
        val c = currentConfig()
        busy = true
        status = L("测试中…", "Testing…", "テスト中…")
        scope.launch {
            val started = System.currentTimeMillis()
            val outcome = try {
                LLMClient(c, currentKey()).completeRaw(listOf(ChatMessage.user("Reply with OK.")), 30_000)
                null
            } catch (e: Exception) {
                e
            }
            val ms = (System.currentTimeMillis() - started).toInt()
            AiSettings.recordTest(AiServices.store, c, outcome == null)
            UsageStats.record(
                AiServices.store,
                UsageStats.Request(ms = ms, ok = outcome == null, error = outcome?.let { UsageStats.Failure.of(it) }, model = c.model, test = true),
                answer = answer,
            )
            status = if (outcome == null) L("连接成功（%.1f 秒）".format(ms / 1000.0), "Connected (%.1fs)".format(ms / 1000.0), "接続成功（%.1f 秒）".format(ms / 1000.0))
            else LLMFailure.of(outcome).let { it.title(providerName(c)) + "：" + it.note(providerName(c)) }
            busy = false
            if (outcome == null) {
                val endpoint = ConsentStore.endpoint(c.baseURL)
                if (endpoint != null && !ConsentStore.isConsented(AiServices.store, endpoint)) consentFor = endpoint
            }
        }
    }

    Page(if (answer) L("问答接口", "Q&A API", "質問用 API") else L("润色接口", "Polish API", "整える用 API"), onBack) {
        Group(header = L("服务商", "Provider", "サービス")) {
            FlowRow(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                ConfigTemplate.entries.forEach { t ->
                    FilterChip(
                        selected = t == template && baseURL.isNotBlank(),
                        onClick = {
                            baseURL = t.baseURL
                            model = if (answer) t.answerModel else t.model
                            models = emptyList()
                        },
                        label = { Text(t.title, maxLines = 1) },
                    )
                }
            }
            if (template.endpoints.size > 1) {
                RowDivider()
                SegmentedRow(L("地址", "URL", "URL")) {
                    val selected = template.endpoints.firstOrNull { it.url.trimEnd('/') == baseURL.trim().trimEnd('/') }
                    Segmented(template.endpoints, selected ?: template.endpoints.first(), { it.sideTitle }) { baseURL = it.url }
                }
            }
        }
        Group(header = L("配置", "Setup", "設定")) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(baseURL, { baseURL = it }, Modifier.fillMaxWidth(), label = { Text(L("API 地址", "API URL", "API の URL")) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                OutlinedTextField(model, { model = it }, Modifier.fillMaxWidth(), label = { Text(L("模型", "Model", "モデル")) }, singleLine = true)
                if (models.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        models.take(40).forEach { m ->
                            FilterChip(selected = m == model, onClick = { model = m }, label = { Text(m, maxLines = 1) })
                        }
                    }
                }
                OutlinedTextField(
                    key, { key = it }, Modifier.fillMaxWidth(),
                    label = { Text("API Key") },
                    placeholder = { Text(savedKey?.let { L("已保存（尾号 ${it.takeLast(4)}）", "Saved (ends in ${it.takeLast(4)})", "保存済み（末尾 ${it.takeLast(4)}）") } ?: L("粘贴你自己的 Key", "Paste your own key", "自分のキーを貼り付け")) },
                    singleLine = true, visualTransformation = PasswordVisualTransformation(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(temperature, { temperature = it }, Modifier.weight(1f), label = { Text(L("温度", "Temperature", "温度")) }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    OutlinedTextField(maxTokens, { maxTokens = it }, Modifier.weight(1f), label = { Text(L("最多字数", "Max tokens", "最大トークン")) }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                }
            }
            status?.let {
                RowDivider()
                CardText(it)
            }
            RowDivider()
            ActionRow(L("保存", "Save", "保存"), enabled = !busy && baseURL.isNotBlank() && model.isNotBlank()) {
                save()
                status = L("已保存", "Saved", "保存しました")
            }
            RowDivider()
            ActionRow(L("测试连接", "Test Connection", "接続テスト"), enabled = !busy && baseURL.isNotBlank() && model.isNotBlank()) { test() }
            RowDivider()
            ActionRow(L("获取模型列表", "Load Model List", "モデル一覧を取得"), enabled = !busy && baseURL.isNotBlank()) {
                busy = true
                scope.launch {
                    try {
                        models = ModelList.ordered(ModelList.fetch(baseURL.trim(), currentKey(), AiServices.store), model)
                        status = null
                    } catch (e: Exception) {
                        status = e.message
                    }
                    busy = false
                }
            }
            if (savedKey != null) {
                RowDivider()
                ActionRow(L("删除这台手机上的 Key", "Delete Key from This Phone", "この端末のキーを削除"), destructive = true) {
                    AiServices.secrets.set(keyAccount, null)
                    status = L("已删除", "Deleted", "削除しました")
                }
            }
        }
        Group(
            header = L("我的预设", "My Presets", "マイプリセット"),
            footer = L("存下几套接口，点一下就换上（Key 一起换）。", "Save a few setups and switch with a tap (keys included).", "いくつかの設定を保存して、タップで切り替えます（キーも一緒に）。"),
        ) {
            presets.forEachIndexed { i, preset ->
                if (i > 0) RowDivider()
                SettingRow(
                    preset.name, subtitle = "${preset.model} · ${ConfigTemplate.detect(preset.baseURL).title}" + (preset.keySuffix(AiServices.secrets)?.let { " · …$it" } ?: ""),
                    chevron = false,
                    onClick = {
                        baseURL = preset.baseURL
                        model = preset.model
                        preset.temperature?.let { temperature = it.toString() }
                        preset.maxTokens?.let { maxTokens = it.toString() }
                        preset.apiKey(AiServices.secrets)?.let { key = it }
                        status = L("已换上「${preset.name}」，点保存生效", "Loaded “${preset.name}”. Tap Save to use it.", "「${preset.name}」を読み込みました。保存で反映します")
                    },
                    trailing = {
                        TextButton(onClick = {
                            AiServices.savedApis.delete(preset.id)
                            presets = AiServices.savedApis.all
                        }) { Text(L("删除", "Delete", "削除"), color = MaterialTheme.colorScheme.error) }
                    },
                )
            }
            if (presets.isNotEmpty()) RowDivider()
            ActionRow(L("把现在的配置存成预设", "Save Current Setup as Preset", "現在の設定をプリセットに保存"), enabled = baseURL.isNotBlank() && model.isNotBlank()) {
                val c = currentConfig()
                val name = AiServices.savedApis.uniqueName(SavedApi.defaultName(c.baseURL, c.model))
                AiServices.savedApis.add(SavedApi(name = name, baseURL = c.baseURL, model = c.model, template = template.raw, temperature = c.temperature, maxTokens = c.maxTokens), currentKey())
                presets = AiServices.savedApis.all
            }
        }
    }

    consentFor?.let { endpoint ->
        AlertDialog(
            onDismissRequest = { consentFor = null },
            title = { Text(L("同意发送到这个接口？", "Send text to this API?", "この API に送信しますか？")) },
            text = {
                Text(
                    L("在键盘上点润色、问答、帮回时，输入框里的文字（选中时只发选中的部分）和你写的要求会发送到 $endpoint，由它处理后返回结果；无第三方中转，飞地输入法收不到你的文字。",
                        "When you tap Polish, Ask or Reply on the keyboard, the text in the field (just the selection, if any) and your prompt are sent to $endpoint, which returns the result. No third-party relay; Enclave never receives your text.",
                        "キーボードで「整える」「質問」「返信」をタップすると、入力欄の文章（選択時はその部分だけ）と指示が $endpoint に送られ、結果が返されます。第三者の中継はなく、Enclave が文章を受け取ることはありません。"),
                )
            },
            confirmButton = { TextButton(onClick = { ConsentStore.grant(AiServices.store, endpoint); consentFor = null }) { Text(L("同意", "Agree", "同意する")) } },
            dismissButton = { TextButton(onClick = { consentFor = null }) { Text(L("以后再说", "Later", "後で")) } },
        )
    }
}

// MARK: 最近 20 次

@Composable
fun RecentRequestsScreen(answer: Boolean, onBack: () -> Unit) {
    var list by remember { mutableStateOf(UsageStats.recent(AiServices.store, answer).reversed()) }
    val format = remember { DateFormat.getTimeInstance(DateFormat.SHORT) }
    Page(L("最近 20 次", "Last 20 Requests", "直近 20 回"), onBack) {
        if (list.isEmpty()) Note(L("还没有请求记录。只记耗时、成败和模型，不记你打的字。", "No requests yet. Only timing, result and model are kept, never your text.", "まだ記録がありません。所要時間・結果・モデルだけを記録し、入力内容は記録しません。"))
        else Group(footer = L("只记耗时、成败和模型，不记你打的字。", "Only timing, result and model are kept, never your text.", "所要時間・結果・モデルだけを記録し、入力内容は記録しません。")) {
            list.forEachIndexed { i, r ->
                if (i > 0) RowDivider()
                SettingRow(
                    (if (r.test == true) L("测试 · ", "Test · ", "テスト・") else "") + (r.styleName ?: r.model ?: ""),
                    subtitle = format.format(Date(r.atMillis)) + (r.webSearchMs?.let { L(" · 联网 %.1fs".format(it / 1000.0), " · web %.1fs".format(it / 1000.0), "・検索 %.1f 秒".format(it / 1000.0)) } ?: ""),
                    value = if (r.ok) "%.1fs".format(r.ms / 1000.0) else r.failureText,
                    chevron = false,
                    trailing = { Dot(if (!r.ok) Color(0xFFFF3B30) else if (r.slow) Color(0xFFFF9F0A) else Color(0xFF34C759)) },
                )
            }
            RowDivider()
            ActionRow(L("清空记录", "Clear", "記録を消去"), destructive = true) {
                UsageStats.clear(AiServices.store, answer)
                list = emptyList()
            }
        }
    }
}

// MARK: 提示词

@Composable
private fun PromptsSegment(settings: AiSettings, push: (AiRoute) -> Unit) {
    StyleGroup(settings, answer = false, push)
    StyleGroup(settings, answer = true, push)
}

@Composable
private fun StyleGroup(settings: AiSettings, answer: Boolean, push: (AiRoute) -> Unit) {
    val styles = if (answer) settings.answerStyles else settings.styles
    val selected = if (answer) settings.selectedAnswerStyle?.id else settings.selectedStyle?.id
    Group(
        header = if (answer) L("问答风格", "Answer Styles", "回答スタイル") else L("润色风格", "Polish Styles", "整えるスタイル"),
        footer = L("点名字左边选用，点右边的图钉固定到 AI 栏（最多 5 个），点行进去改。", "Tap the circle to use a style, the pin to put it on the AI bar (up to 5), or the row to edit.", "丸で選択、ピンで AI バーに固定（最大 5 つ）、行をタップで編集します。"),
    ) {
        styles.forEachIndexed { i, style ->
            if (i > 0) RowDivider()
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable { push(AiRoute.Style(style.id, answer)) }.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { AiServices.setString(if (answer) "selectedAnswerStyleID" else "selectedStyleID", style.id) }) {
                    Text(if (style.id == selected) "●" else "○", color = MaterialTheme.colorScheme.primary)
                }
                Column(Modifier.weight(1f)) {
                    Text(style.displayName, style = MaterialTheme.typography.bodyLarge)
                    Text(style.prompt, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                val pinned = settings.isPinned(style.id)
                TextButton(onClick = { settings.togglePin(style.id)?.let { AiServices.set("pinnedStyleIDs", AiSettings.idsJson(it)) } }) {
                    Text(if (pinned) L("已固定", "Pinned", "固定中") else L("固定", "Pin", "固定"), color = if (pinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        RowDivider()
        ActionRow(if (answer) L("添加问答风格", "Add Answer Style", "回答スタイルを追加") else L("添加润色风格", "Add Polish Style", "整えるスタイルを追加")) {
            val style = StylePreset(name = if (answer) L("新问答风格", "New answer style", "新しい回答スタイル") else L("新风格", "New style", "新しいスタイル"), prompt = "")
            AiServices.set(if (answer) "answerStyles" else "styles", AiSettings.stylesJson(styles + style))
            push(AiRoute.Style(style.id, answer))
        }
    }
}

/** 改一条风格：名字、提示词；删掉。 */
@Composable
fun StyleEditorScreen(id: String, answer: Boolean, onBack: () -> Unit) {
    val settings = aiSettings()
    val styles = if (answer) settings.answerStyles else settings.styles
    val style = styles.firstOrNull { it.id == id }
    var name by rememberSaveable(id) { mutableStateOf(style?.name.orEmpty()) }
    var prompt by rememberSaveable(id) { mutableStateOf(style?.prompt.orEmpty()) }
    val key = if (answer) "answerStyles" else "styles"
    fun commit() {
        val list = (if (answer) AiServices.settings.answerStyles else AiServices.settings.styles)
        if (list.none { it.id == id }) return
        AiServices.set(key, AiSettings.stylesJson(list.map { if (it.id == id) it.copy(name = name.trim().ifEmpty { it.name }, prompt = prompt) else it }))
    }
    Page(if (answer) L("问答风格", "Answer Style", "回答スタイル") else L("润色风格", "Polish Style", "整えるスタイル"), onBack = { commit(); onBack() }) {
        if (style == null) {
            Note(L("这条风格已经删掉了。", "This style was deleted.", "このスタイルは削除されました。"))
            return@Page
        }
        Group {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text(L("名字", "Name", "名前")) }, singleLine = true)
                OutlinedTextField(prompt, { prompt = it }, Modifier.fillMaxWidth().heightIn(min = 160.dp), label = { Text(L("提示词", "Prompt", "プロンプト")) })
            }
            RowDivider()
            ActionRow(L("保存", "Save", "保存")) { commit(); onBack() }
            if (styles.size > 1) {
                RowDivider()
                ActionRow(L("删除这条风格", "Delete Style", "このスタイルを削除"), destructive = true) {
                    AiServices.set(key, AiSettings.stylesJson(styles.filter { it.id != id }))
                    settings.pinnedStyleIDs.takeIf { id in it }?.let { AiServices.set("pinnedStyleIDs", AiSettings.idsJson(it - id)) }
                    onBack()
                }
            }
        }
    }
}

// MARK: 历史

/** 历史标签（iOS HistoryTab）：键盘里每一轮润色、问答、帮回一条；只存在这台手机上。 */
@Composable
fun HistoryTabScreen(push: (AiRoute) -> Unit, bottomBar: @Composable () -> Unit) {
    val history = AiServices.history
    var entries by remember { mutableStateOf<List<AIHistoryEntry>>(emptyList()) }
    var enabled by remember { mutableStateOf(history.isEnabled) }
    var retention by remember { mutableStateOf(history.retention) }
    var query by rememberSaveable { mutableStateOf("") }
    var confirmClear by remember { mutableStateOf(false) }
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(tick) { entries = withContext(Dispatchers.IO) { history.prune(); history.load() } }
    val format = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
    Page(L("历史", "History", "履歴"), onBack = null, bottomBar = bottomBar) {
        Group(footer = L("只存在这台手机上，不上传。", "Kept only on this phone, never uploaded.", "この端末にだけ保存し、アップロードしません。")) {
            SwitchRow(L("记录润色和问答", "Keep Polish & Q&A history", "整えると質問を記録"), enabled) {
                history.isEnabled = it
                enabled = it
            }
            RowDivider()
            SegmentedRow(L("保留", "Keep for", "保存期間")) {
                Segmented(AIHistory.Retention.entries.toList(), retention, { it.title }) {
                    history.retention = it
                    retention = it
                    tick++
                }
            }
        }
        Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), placeholder = { Text(L("搜索", "Search", "検索")) }, singleLine = true)
        }
        val shown = entries.filter { it.matches(query) }
        if (shown.isEmpty()) {
            Note(if (entries.isEmpty()) L("还没有记录。在键盘上用过润色、问答或帮回后会出现在这里。", "Nothing yet. Polish, Q&A and replies from the keyboard show up here.", "まだありません。キーボードで使った「整える」「質問」「返信」がここに表示されます。")
            else L("没有找到", "No results", "見つかりません"))
        } else {
            Group {
                shown.take(200).forEachIndexed { i, e ->
                    if (i > 0) RowDivider()
                    SettingRow(
                        e.shown.ifEmpty { e.original },
                        subtitle = kindTitle(e.kind) + " · " + format.format(Date((e.date * 1000).toLong())) + (if (e.versions.size > 1) " · " + L("${e.versions.size} 版", "${e.versions.size} versions", "${e.versions.size} 版") else ""),
                        onClick = { push(AiRoute.HistoryDetail(e.id)) },
                    )
                }
            }
        }
        if (entries.isNotEmpty()) {
            Group {
                ActionRow(L("清空历史", "Clear History", "履歴を消去"), destructive = true) { confirmClear = true }
            }
        }
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(L("清空全部历史？", "Clear all history?", "すべての履歴を消去しますか？")) },
            confirmButton = {
                TextButton(onClick = {
                    history.clear()
                    confirmClear = false
                    tick++
                }) { Text(L("清空", "Clear", "消去"), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(L("取消", "Cancel", "キャンセル")) } },
        )
    }
}

private fun kindTitle(kind: AIHistoryEntry.Kind) = when (kind) {
    AIHistoryEntry.Kind.POLISH -> L("润色", "Polish", "整える")
    AIHistoryEntry.Kind.ANSWER -> L("问答", "Q&A", "質問")
    AIHistoryEntry.Kind.REPLY -> L("帮回", "Reply", "返信")
}

@Composable
fun HistoryDetailScreen(id: String, onBack: () -> Unit) {
    val history = AiServices.history
    var entry by remember { mutableStateOf<AIHistoryEntry?>(null) }
    LaunchedEffect(id) { entry = withContext(Dispatchers.IO) { history.load().firstOrNull { it.id == id } } }
    val context = androidx.compose.ui.platform.LocalContext.current
    Page(L("历史", "History", "履歴"), onBack) {
        val e = entry ?: return@Page
        Group(header = when (e.kind) {
            AIHistoryEntry.Kind.POLISH -> L("原文", "Original", "原文")
            AIHistoryEntry.Kind.ANSWER -> L("问题", "Question", "質問")
            AIHistoryEntry.Kind.REPLY -> L("对方的话", "Their message", "相手のメッセージ")
        }) { CardText(e.original, MaterialTheme.colorScheme.onSurface) }
        if (e.context.isNotEmpty()) Group(header = L("一起发送的上下文", "Context sent", "一緒に送った文脈")) { CardText(e.context) }
        e.versions.forEachIndexed { i, v ->
            val label = buildString {
                append(L("第 ${i + 1} 版", "Version ${i + 1}", "第 ${i + 1} 版"))
                append(" · ").append(kindTitle(e.versionKind(i)))
                v.style?.let { append(" · ").append(it) }
                v.provider?.let { append(" · ").append(it) }
                if (v.edited) append(L(" · 改过", " · edited", "・編集済み"))
                v.use?.let { append(if (it == AIHistoryEntry.Use.REPLACED) L(" · 已替换", " · replaced", "・置換済み") else L(" · 已插入", " · inserted", "・挿入済み")) }
            }
            Group(header = label) {
                CardText(v.text, MaterialTheme.colorScheme.onSurface)
                RowDivider()
                ActionRow(L("复制", "Copy", "コピー")) {
                    val cm = context.getSystemService(android.content.ClipboardManager::class.java)
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("Enclave", v.text))
                }
            }
        }
        Group {
            ActionRow(L("删除这条", "Delete", "削除"), destructive = true) {
                history.delete(id)
                onBack()
            }
        }
    }
}
