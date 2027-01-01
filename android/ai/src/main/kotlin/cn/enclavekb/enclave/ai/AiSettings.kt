package cn.enclavekb.enclave.ai

import java.net.URI
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

internal val AiJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    encodeDefaults = true
}

/** iOS 的 UUID().uuidString：大写。 */
fun newId(): String = UUID.randomUUID().toString().uppercase()

/** 一种风格：名字 + 提示词（iOS StylePreset）。 */
@Serializable
data class StylePreset(val id: String = newId(), val name: String, val prompt: String) {
    /** 界面上显示的名字：自带的风格按界面语言翻译，用户自己起的名字原样显示。提示词不翻。 */
    val displayName: String
        get() = when (name) {
            "润色" -> L("润色", "Polish", "整える")
            "正式" -> L("正式", "Formal", "丁寧")
            "口语" -> L("口语", "Casual", "カジュアル")
            "简短" -> L("简短", "Concise", "簡潔に")
            "结构" -> L("结构", "Bullets", "箇条書き")
            "直击要害" -> L("直击要害", "To the point", "要点だけ")
            "详细" -> L("详细", "Detailed", "詳しく")
            "列要点" -> L("列要点", "Key points", "要点を列挙")
            "通俗" -> L("通俗", "Plain words", "やさしく")
            "正常" -> L("正常", "Natural", "ふつう")
            "客气" -> L("客气", "Polite", "丁寧に")
            "高情商" -> L("高情商", "Tactful", "気配り")
            "幽默" -> L("幽默", "Playful", "ユーモア")
            "委婉拒绝" -> L("委婉拒绝", "Say no nicely", "やんわり断る")
            "英文回复" -> L("英文回复", "In English", "英語で")
            else -> if (name.isBlank()) L("未命名", "Untitled", "名前なし") else name
        }

    companion object {
        /** 键盘上的润色风格（iOS StylePreset.defaults）。「润色」没有额外要求。 */
        /** 安卓上 id 固定（iOS 是第一次存设置时随机生成）：还没存过风格时，选中、固定到 AI 栏也认得出来。 */
        val defaults: List<StylePreset> = listOf(
            StylePreset("A5C0E002-0000-4000-8000-000000000001", name = "润色", prompt = ""),
            StylePreset("A5C0E002-0000-4000-8000-000000000002", name = "正式", prompt = "风格：正式。用书面、得体、礼貌的表达，适合工作沟通和对外发送；不用口语词、语气词和表情。"),
            StylePreset("A5C0E002-0000-4000-8000-000000000003", name = "口语", prompt = "风格：口语。像本人平时说话一样自然随意，句子简短；不加标题、不分点编号，不用书面套话。"),
            StylePreset("A5C0E002-0000-4000-8000-000000000004", name = "简短", prompt = "风格：简短。只保留核心意思，删掉客套、铺垫和重复，能一句说清就只写一句。"),
            StylePreset("A5C0E002-0000-4000-8000-000000000005", name = "结构", prompt = "风格：结构。提炼原文里的关键信息，删掉无关细节和铺垫，整理成「1.」「2.」「3.」编号要点，每点一行、一句话说清；要点较多且能归类时先分组，每组一行小标题，组内编号。即使原文很短也按要点列出。"),
        )

        /** 问答风格（AI 栏蓝色那颗），id 固定，和 iOS 一样。 */
        val answerDefaults: List<StylePreset> = listOf(
            StylePreset("A5C0E001-0000-4000-8000-000000000001", "直击要害", "先给结论，直击要害，言简意赅。一般不超过三句，不铺垫、不重复问题、不加客套和免责声明。"),
            StylePreset("A5C0E001-0000-4000-8000-000000000002", "详细", "先给结论，再用几句话解释原因和要点，必要时举一个例子。"),
            StylePreset("A5C0E001-0000-4000-8000-000000000003", "列要点", "用「1.」「2.」分点回答，每点一句，最多五点。"),
            StylePreset("A5C0E001-0000-4000-8000-000000000004", "通俗", "像跟朋友解释一样，用大白话，少用术语，术语要顺带解释。"),
        )

        /** 以前各版的默认风格：用户没改过时升级成新的默认列表。 */
        internal val legacyDefaults: List<List<Pair<String, String>>> = listOf(
            listOf(
                "聊天" to "场景是微信等即时聊天。语气自然口语化，句子简短，不要用书面套话。",
                "邮件" to "场景是工作邮件。语气礼貌、清晰、专业，结构分明。",
                "汇报" to "场景是向上级汇报工作。先说结论，再说要点，简洁具体。",
            ),
            listOf(
                "自动" to "",
                "消息" to "场景是微信等即时聊天消息。语气自然，句子简短，像本人在说话；不加标题、不分点编号，不用书面套话。",
                "邮件" to "场景是工作邮件。开头一句称呼问候，正文分段、礼貌清晰；结尾署名只在用户提到自己名字时才加，否则不加署名。",
                "周报" to "场景是工作周报。第一行写标题，然后按「本周进展：」「问题：」「下周计划：」分组，组内用「1.」「2.」编号；原文没有提到的组省略，不要编造内容。",
                "纪要" to "场景是会议纪要。第一行写会议主题作标题，然后分「结论：」和「待办：」两组编号列出；待办里原文提到负责人或时间的写在后面，没提到的不要编。",
            ),
        )

        val listSerializer = ListSerializer(serializer())
    }
}

/** 识意问答联网三档（iOS WebSearchMode）。 */
enum class WebSearchMode(val raw: String) {
    ON("on"), ASK("ask"), OFF("off");

    val title: String
        get() = when (this) {
            ON -> L("开", "On", "オン")
            ASK -> L("每次询问", "Ask each time", "毎回確認")
            OFF -> L("禁止", "Off", "オフ")
        }

    companion object {
        fun of(raw: String?) = entries.firstOrNull { it.raw == raw }
    }
}

/** 能联网的服务商（iOS SearchProvider）。 */
enum class SearchProvider(val raw: String) {
    KIMI("kimi"), QWEN("qwen"), GLM("glm"), HUNYUAN("hunyuan");

    val title: String
        get() = when (this) {
            KIMI -> "Kimi"
            QWEN -> L("通义千问", "Qwen", "Qwen")
            GLM -> L("智谱", "Zhipu GLM", "Zhipu GLM")
            HUNYUAN -> L("腾讯混元", "Tencent Hunyuan", "Tencent Hunyuan")
        }

    /** 运营公司（iOS SearchProvider.company）：大陆打开联网前的确认框里写问题发给谁。 */
    val company: String
        get() = when (this) {
            KIMI -> "北京月之暗面科技有限公司"
            QWEN -> "阿里云"
            GLM -> "北京智谱华章科技股份有限公司"
            HUNYUAN -> "深圳市腾讯计算机系统有限公司"
        }

    /** 服务商自带联网（一次请求里搜完答完），不用键盘另外去搜。 */
    val builtin: Boolean get() = this != KIMI

    companion object {
        fun of(baseURL: String): SearchProvider? = when {
            baseURL.contains("moonshot.") -> KIMI
            AiConfig.isQwen(baseURL) -> QWEN
            baseURL.contains("bigmodel.cn") || baseURL.contains("api.z.ai") -> GLM
            baseURL.contains("tokenhub.tencentmaas.com") -> HUNYUAN
            else -> null
        }
    }
}

/** 结果卡左边那颗键点一下做什么（iOS ResultKeyAction）。 */
enum class ResultKeyAction(val raw: String) {
    REPLACE("replace"), INSERT("insert");

    val other: ResultKeyAction get() = if (this == REPLACE) INSERT else REPLACE
    val title: String get() = if (this == REPLACE) L("替换", "Replace", "置き換え") else L("插入", "Insert", "挿入")
}

/**
 * 一路接口（润色或问答）：地址、模型、温度、最多字数。iOS 里就是 EnclaveSettings 的那几项，问答用 forAnswers 换过的一份。
 */
data class AiConfig(
    val baseURL: String,
    val model: String,
    val temperature: Double = 0.3,
    val maxTokens: Int = 1024,
) {
    val isConfigured: Boolean get() = baseURL.isNotBlank() && model.isNotBlank()

    /** Kimi 的 kimi-k 系列温度是固定的：请求里不发温度。 */
    val usesFixedTemperature: Boolean
        get() = baseURL.contains("moonshot.") && model.trim().lowercase().startsWith("kimi-k")

    val isKimi: Boolean get() = baseURL.contains("moonshot.")
    val searchProvider: SearchProvider? get() = SearchProvider.of(baseURL)

    /** 出错卡里写的服务商名字：认得出的写服务商，自定义的写主机名。savedName：接口配置里存过的名字。 */
    fun providerName(savedName: String? = null): String {
        if (!savedName.isNullOrBlank()) return savedName
        val base = baseURL.lowercase()
        return when {
            base.contains("api.deepseek.com") -> "DeepSeek"
            base.contains("moonshot.") -> "Kimi"
            isQwen(baseURL) -> L("通义千问", "Qwen", "Qwen")
            base.contains("bigmodel.cn") || base.contains("api.z.ai") -> L("智谱", "Zhipu", "Zhipu")
            base.contains("tokenhub.tencentmaas.com") -> L("腾讯混元", "Tencent Hunyuan", "Tencent Hunyuan")
            base.contains("api.openai.com") -> "OpenAI"
            base.contains(":11434") -> "Ollama"
            else -> host(baseURL) ?: baseURL
        }
    }

    /** 联网确认卡上写的模型名：服务商预设的模型写模型名，自己改过的写「自定义模型」。 */
    val searchModelLabel: String
        get() {
            val name = model.trim()
            val presets = setOf("kimi-k3.1-pro", "kimi-k3.1-pro-highspeed", "qwen-plus", "glm-5.3", "hy3")
            return if (name in presets) name else L("自定义模型", "custom model", "カスタムモデル")
        }

    companion object {
        /** 千问：阿里云百炼各地域的 dashscope 子域，以及千问 AI 平台。按主机名认。 */
        fun isQwen(baseURL: String): Boolean {
            val raw = baseURL.trim().lowercase()
            val host = host(raw) ?: host("https://$raw") ?: raw
            if (host == "qianwenaiapi.com" || host.endsWith(".qianwenaiapi.com")) return true
            return host.endsWith(".aliyuncs.com") && host.contains("dashscope")
        }

        fun host(url: String): String? = runCatching { URI(url.trim()).host }.getOrNull()?.takeIf { it.isNotEmpty() }

        /** DeepSeek 停用的旧模型名，读设置时换成 deepseek-flash（iOS migrateRetiredModels）。 */
        val retiredDeepSeekModels = setOf("deepseek-chat", "deepseek-reasoner", "deepseek-v4-flash")

        /** 实际会用的模型名：DeepSeek 的旧名换成 deepseek-flash。配置列表认「正在用」时两边都过一遍，存着旧名的配置也认得出。 */
        fun liveModel(baseURL: String, model: String): String {
            val m = model.trim()
            return if (baseURL.contains("api.deepseek.com") && m.lowercase() in retiredDeepSeekModels) "deepseek-flash" else m
        }
    }
}

/**
 * AI 相关的设置：读 `settings.v1` 那份 JSON（和 iOS 的 EnclaveSettings 同一份、同样的字段名和默认值）。
 * 只读；改的时候用 [field] 系列函数拿到要写回的 JSON 值，交给 App 的设置存储写进同一份 JSON。
 */
class AiSettings(val json: JsonObject = JsonObject(emptyMap())) {
    private fun str(key: String) = (json[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun bool(key: String) = (json[key] as? JsonPrimitive)?.booleanOrNull
    private fun double(key: String) = (json[key] as? JsonPrimitive)?.doubleOrNull
    private fun int(key: String) = (json[key] as? JsonPrimitive)?.intOrNull

    val baseURL: String get() = str("baseURL").orEmpty()
    val model: String
        get() {
            val raw = str("model").orEmpty()
            return if (baseURL.contains("api.deepseek.com") && raw.trim().lowercase() in AiConfig.retiredDeepSeekModels) "deepseek-flash" else raw
        }
    val temperature: Double get() = double("temperature") ?: 0.3
    val maxTokens: Int get() = int("maxTokens") ?: 1024

    val styles: List<StylePreset>
        get() {
            val list = decodeStyles("styles") ?: return StylePreset.defaults
            // 旧版按内容识别默认项。用户明确排过序或加回预设后，即使文字、顺序碰巧相同也保留原 ID。
            if (bool("styleOrderManaged") == true) return list
            val pairs = list.map { it.name to it.prompt }
            if (StylePreset.legacyDefaults.any { it == pairs }) return StylePreset.defaults
            if (list.none { it.name == "润色" }) {
                val index = list.indexOfFirst { it.name.trim() == "自动" }
                if (index >= 0) return list.toMutableList().also { it[index] = it[index].copy(name = "润色") }
            }
            return list
        }
    val selectedStyleID: String? get() = str("selectedStyleID")
    val answerStyles: List<StylePreset> get() = decodeStyles("answerStyles") ?: StylePreset.answerDefaults
    val selectedAnswerStyleID: String? get() = str("selectedAnswerStyleID")
    val searchTendency: Int? get() = int("searchTendency")
    val pinnedStyleIDs: List<String>
        get() = (json["pinnedStyleIDs"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
    val closeAfterPicking: Boolean get() = bool("pick.autoClose") ?: true
    val helpAuto: Boolean get() = (bool("helpAuto") ?: true) || bool("helpPinned") == true
    val longText: Boolean get() = bool("longText") ?: false
    val polishAnimation: Boolean get() = bool("polishAnimation") ?: true
    val webSearchMode: WebSearchMode?
        get() = WebSearchMode.of(str("webSearchMode")) ?: bool("webSearch")?.let { if (it) WebSearchMode.ON else WebSearchMode.OFF }
    val separateAnswer: Boolean get() = bool("separateAnswer") ?: false
    val answerBaseURL: String get() = str("answerBaseURL").orEmpty()
    val answerModel: String get() = str("answerModel").orEmpty()
    val answerTemperature: Double? get() = double("answerTemperature")
    val answerMaxTokens: Int? get() = int("answerMaxTokens")
    val polishEnabled: Boolean get() = bool("polishEnabled") ?: true
    val answerEnabled: Boolean get() = bool("answerEnabled") ?: true
    val resultKeyPrimary: ResultKeyAction get() = ResultKeyAction.entries.firstOrNull { it.raw == str("resultKeyPrimary") } ?: ResultKeyAction.REPLACE

    private fun decodeStyles(key: String): List<StylePreset>? {
        val element = json[key] as? JsonArray ?: return null
        return runCatching { AiJson.decodeFromJsonElement(StylePreset.listSerializer, element) }.getOrNull()
    }

    // MARK: 派生

    /** 润色这一路（主接口）。 */
    val polish: AiConfig get() = AiConfig(baseURL, model, temperature, maxTokens)

    /** 问答真的走另一个接口：开着、地址和模型都填了。 */
    val usesAnswerEndpoint: Boolean get() = separateAnswer && answerBaseURL.isNotBlank() && answerModel.isNotBlank()

    /** 问答用的接口：单独设了就换成问答接口（Kimi K3、智谱会先思考，最多字数至少 4096）。 */
    val answer: AiConfig
        get() {
            if (!usesAnswerEndpoint) return polish
            val c = AiConfig(answerBaseURL, answerModel, answerTemperature ?: temperature, answerMaxTokens ?: maxTokens)
            return if (c.usesFixedTemperature || c.searchProvider == SearchProvider.GLM) c.copy(maxTokens = maxOf(c.maxTokens, 4096)) else c
        }

    val selectedStyle: StylePreset? get() = styles.firstOrNull { it.id == selectedStyleID } ?: styles.firstOrNull()
    val selectedAnswerStyle: StylePreset? get() = answerStyles.firstOrNull { it.id == selectedAnswerStyleID } ?: answerStyles.firstOrNull()

    /** 联网倾向 0–4，没设过是 2。 */
    val tendency: Int get() = (searchTendency ?: 2).coerceIn(0, 4)

    /** 固定在 AI 栏的风格（按固定的先后；删掉了的跳过）。second：是问答风格。 */
    val pinnedStyles: List<Pair<StylePreset, Boolean>>
        get() {
            val s = styles
            val a = answerStyles
            return pinnedStyleIDs.mapNotNull { id ->
                s.firstOrNull { it.id == id }?.let { it to false } ?: a.firstOrNull { it.id == id }?.let { it to true }
            }
        }

    fun isPinned(id: String) = pinnedStyles.any { it.first.id == id }

    /** 固定 / 取消固定后的 pinnedStyleIDs；满 5 个时不加，返回 null。顺序跟着提示词列表走（先润色、再问答）。 */
    fun togglePin(id: String): List<String>? {
        val current = pinnedStyles.map { it.first.id }
        if (id in current) return current - id
        if (current.size >= MAX_PINNED) return null
        val pinned = (current + id).toSet()
        return styles.map { it.id }.filter { it in pinned } + answerStyles.map { it.id }.filter { it in pinned }
    }

    /** 服务商支持哪种搜索协议。配置页即使上次测试失败也要能重测。 */
    val answerSearch: SearchProvider? get() = answer.searchProvider

    /** 首页和键盘按当前地址、模型的实测结果判断。没测过沿用服务商能力，测试通过也不增加新协议。 */
    fun availableAnswerSearch(store: AiStore): SearchProvider? {
        val config = answer
        return config.searchProvider?.takeUnless {
            WebSearchProbe.stored(store, config.baseURL, config.model) == WebSearchProbe.Verdict.OFFLINE
        }
    }

    // MARK: 键盘上显不显示润色键 / 问答键（QE），testOK 由「测试连接」记下

    fun polishUsable(store: AiStore): Boolean = polish.isConfigured && testOK(store, polish) != false

    fun answerUsable(store: AiStore): Boolean {
        if (separateAnswer && !usesAnswerEndpoint) return false
        val c = answer
        return c.isConfigured && testOK(store, c) != false
    }

    fun showsPolishKey(store: AiStore) = polishEnabled && polishUsable(store)
    fun showsAnswerKey(store: AiStore) = answerEnabled && answerUsable(store)
    /** 帮回走润色接口：润色开着、能用才有。 */
    fun helpReplyUsable(store: AiStore) = showsPolishKey(store)

    companion object {
        const val MAX_PINNED = 5

        /** 键名和 iOS 一样；模型名先换成实际会用的（DeepSeek 旧名 → deepseek-flash），存着旧名的配置和设置读出来的对得上。 */
        fun testKey(baseURL: String, model: String) = "test.ok.$baseURL|${AiConfig.liveModel(baseURL, model)}"
        fun testOK(store: AiStore, config: AiConfig): Boolean? = store.getBoolean(testKey(config.baseURL, config.model))
        fun recordTest(store: AiStore, config: AiConfig, ok: Boolean) = store.putBoolean(testKey(config.baseURL, config.model), ok)
        /** 换了 Key 再用：旧的测试结果作废（不含 Key 的记录会把新 Key 也当成失败）。 */
        fun clearTest(store: AiStore, config: AiConfig) = store.putBoolean(testKey(config.baseURL, config.model), null)

        fun stylesJson(list: List<StylePreset>): JsonElement = AiJson.encodeToJsonElement(StylePreset.listSerializer, list)
        fun idsJson(list: List<String>): JsonElement = JsonArray(list.map(::JsonPrimitive))
        fun stringJson(value: String?): JsonElement? = value?.let(::JsonPrimitive)
    }
}
