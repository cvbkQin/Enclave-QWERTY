package cn.enclavekb.enclave.ai

import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * 「测试联网」（iOS WebSearchProbe）：配好问答接口后真的联网问一次，看这个地址 + 模型能不能联网。
 * 结果按「地址 + 模型」记下来，接口列表和键盘按它标「可联网」/「不能联网」。
 */
object WebSearchProbe {
    enum class Verdict(val raw: String) { ONLINE("online"), OFFLINE("offline") }

    val question: String get() = Prompts.text("probe.question")

    /** 跑一次测试。网络、Key、余额之类的错误照常抛出，只有确定能 / 不能联网才返回结果，并记下来。 */
    suspend fun run(config: AiConfig, apiKey: String?, store: AiStore, now: Instant = Instant.now(), canSend: () -> Boolean = { true }): Verdict {
        Http.checkAccess(canSend)
        val provider = config.searchProvider
        val verdict = when (provider) {
            null -> Verdict.OFFLINE
            SearchProvider.KIMI -> if (WebSearch(config, apiKey).search("上海 今天 天气", canSend).isEmpty()) Verdict.OFFLINE else Verdict.ONLINE
            else -> {
                val client = LLMClient(config, apiKey, webSearch = true)
                try {
                    val body = client.completeRaw(listOf(ChatMessage.system(Prompts.text("probe.system")), ChatMessage.user(question)), canSend = canSend)
                    verdict(body, now)
                } catch (e: LLMError.Http) {
                    if (e.code == 400 && rejectsSearch(e.body)) Verdict.OFFLINE else throw e
                }
            }
        }
        Http.checkAccess(canSend)
        store(store, verdict, config.baseURL, config.model, now)
        return verdict
    }

    /** 从响应体判断。纯函数，单元测试直接喂 JSON。 */
    fun verdict(body: String, now: Instant): Verdict {
        val root = runCatching { AiJson.parseToJsonElement(body) }.getOrNull() ?: return Verdict.OFFLINE
        if (hasSearchResults(root)) return Verdict.ONLINE
        return if (mentionsDate(content(root), now)) Verdict.ONLINE else Verdict.OFFLINE
    }

    private val searchKeys = setOf("web_search", "search_results", "search_info", "citations", "references")

    fun hasSearchResults(node: JsonElement): Boolean = when (node) {
        is JsonObject -> node.entries.any { (key, value) ->
            (key in searchKeys && nonEmpty(value)) || (key != "messages" && hasSearchResults(value))
        }
        is JsonArray -> node.any { hasSearchResults(it) }
        else -> false
    }

    private fun nonEmpty(value: JsonElement): Boolean = when (value) {
        is JsonArray -> value.isNotEmpty()
        is JsonObject -> value.values.any { nonEmpty(it) }
        else -> false
    }

    fun content(root: JsonElement): String {
        val choice = ((root as? JsonObject)?.get("choices") as? JsonArray)?.firstOrNull() as? JsonObject ?: return ""
        val text = ((choice["message"] as? JsonObject)?.get("content") as? JsonPrimitive)?.contentOrNull ?: return ""
        return ModelOutput.clean(text)
    }

    /** 回答里写了今天的日期（11月3日、11 月 3 号、11-03、11/3、Nov 3）。按北京时间算今天。 */
    fun mentionsDate(text: String, now: Instant): Boolean {
        val date = ZonedDateTime.ofInstant(now, ZoneId.of("Asia/Shanghai"))
        val m = date.monthValue
        val d = date.dayOfMonth
        val compact = text.replace(" ", "")
        val patterns = listOf(
            "${m}月${d}日", "${m}月${d}号", "%02d月%02d日".format(m, d),
            "%d-%02d-%02d".format(date.year, m, d), "%02d-%02d".format(m, d), "$m/$d",
        )
        if (patterns.any { it in compact }) return true
        val short = date.format(DateTimeFormatter.ofPattern("MMM d", Locale.US))
        val long = date.format(DateTimeFormatter.ofPattern("MMMM d", Locale.US))
        return text.contains(short, ignoreCase = true) || text.contains(long, ignoreCase = true)
    }

    fun rejectsSearch(body: String): Boolean = body.lowercase().let { lower -> listOf("enable_search", "web_search", "search", "联网").any { it in lower } }

    // MARK: 记下来（和 iOS 同一个键 webSearch.probe：{"地址|模型": {"verdict": "online", "testedAt": 秒}}）

    private const val STORE_KEY = "webSearch.probe"

    @Serializable
    data class Record(val verdict: String, val testedAt: Double)

    private val mapSerializer = MapSerializer(String.serializer(), Record.serializer())

    private fun id(baseURL: String, model: String) = SavedApis.normalized(baseURL).lowercase() + "|" + model.trim()

    private fun records(store: AiStore): Map<String, Record> =
        store.getString(STORE_KEY)?.let { runCatching { AiJson.decodeFromString(mapSerializer, it) }.getOrNull() } ?: emptyMap()

    fun store(store: AiStore, verdict: Verdict, baseURL: String, model: String, at: Instant = Instant.now()) {
        val all = records(store).toMutableMap()
        all[id(baseURL, model)] = Record(verdict.raw, at.toEpochMilli() / 1000.0)
        store.putString(STORE_KEY, AiJson.encodeToString(mapSerializer, all))
    }

    fun stored(store: AiStore, baseURL: String, model: String): Verdict? =
        records(store)[id(baseURL, model)]?.let { r -> Verdict.entries.firstOrNull { it.raw == r.verdict } }

    fun testedAt(store: AiStore, baseURL: String, model: String): Instant? =
        records(store)[id(baseURL, model)]?.let { Instant.ofEpochMilli((it.testedAt * 1000).toLong()) }
}
