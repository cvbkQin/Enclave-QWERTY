package cn.enclavekb.enclave.ai

import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Kimi 的联网搜索（iOS WebSearch）：POST {地址}/tools/search，和对话用同一个地址、同一个 Key。
 * 识意问答里模型说要查最新信息时调用一次，搜索由 Kimi 另外按次计费。
 */
class WebSearch(private val config: AiConfig, private val apiKey: String?, private val http: OkHttpClient = Http.client) {
    @Serializable
    data class Result(
        val title: String? = null,
        val url: String? = null,
        val site_name: String? = null,
        val date: String? = null,
        val snippet: String? = null,
    )

    @Serializable
    private data class Response(val search_results: List<Result>? = null)

    fun endpoint(): String {
        var base = config.baseURL.trim()
        while (base.endsWith("/")) base = base.dropLast(1)
        base = base.removeSuffix("/chat/completions")
        val url = "$base/tools/search"
        url.toHttpUrlOrNull() ?: throw LLMError.BadURL(config.baseURL)
        return url
    }

    /** 搜 query，最多 8 条（按次收费，多拿几条不加钱）。 */
    suspend fun search(query: String, canSend: () -> Boolean = { true }): List<Result> {
        val body = buildJsonObject {
            put("text_query", query)
            put("limit", 8)
            put("timeout_seconds", 15)
        }
        val builder = Request.Builder().url(endpoint()).post(Http.privateBody(body.toString()))
        if (!apiKey.isNullOrEmpty()) builder.header("Authorization", "Bearer $apiKey")
        val client = Http.guarded(http, canSend).callTimeout(20, TimeUnit.SECONDS).build()
        return withContext(Dispatchers.IO) {
            val call = client.newCall(builder.build())
            currentCoroutineContext().job.invokeOnCompletion { call.cancel() }
            Http.checkAccess(canSend)
            call.execute().use { response ->
                Http.checkAccess(canSend)
                val text = response.body.string()
                if (!response.isSuccessful) throw LLMError.Http(response.code, text.take(500))
                AiJson.decodeFromString(Response.serializer(), text).search_results.orEmpty()
            }
        }
    }

    companion object {
        /** 键盘第一次用某一家联网问答前，在确认卡上点了同意。按服务商分开记；0.87 的 webSearch.consented 算 Kimi。 */
        private const val LEGACY_KEY = "webSearch.consented"
        private fun key(provider: SearchProvider) = "webSearch.consented.${provider.raw}"

        fun isConsented(store: AiStore, provider: SearchProvider): Boolean =
            store.getBoolean(key(provider)) == true || (provider == SearchProvider.KIMI && store.getBoolean(LEGACY_KEY) == true)

        fun grantConsent(store: AiStore, provider: SearchProvider) = store.putBoolean(key(provider), true)

        /** 确认卡上那一行：发什么、发给谁、谁收费。 */
        fun consentNote(provider: SearchProvider): String = when (provider) {
            SearchProvider.KIMI -> L("联网问答会调用 Kimi 搜索：问题会发给 Kimi 的搜索接口，每次约 0.01 元从你的 Kimi 账户扣。", "Web search in Ask uses Kimi search: your question goes to Kimi's search API, about ¥0.01 per search from your Kimi account.", "質問のウェブ検索は Kimi 検索を使います。質問が Kimi の検索 API に送られ、1 回約 0.01 元が Kimi アカウントから引かれます。")
            SearchProvider.QWEN -> L("联网会调用通义千问的搜索：只把你的问题发给千问，由阿里云根据问题生成搜索词去搜，按次计费，从你的阿里云百炼账户扣。", "Web search uses Qwen search: only your question is sent to Qwen, and Alibaba Cloud searches with terms based on it, billed per search to your Model Studio account.", "ウェブ検索には Qwen の検索を使います。質問だけを Qwen に送り、Alibaba Cloud が質問から検索語を作って検索します。回数ごとに Model Studio アカウントに課金されます。")
            SearchProvider.GLM -> L("联网会调用智谱的搜索：只把你的问题发给智谱，由智谱根据问题生成搜索词去搜，每次约 0.01 元，从你的智谱账户扣。", "Web search uses Zhipu search: only your question is sent to Zhipu, which searches with terms based on it, about ¥0.01 per search from your Zhipu account.", "ウェブ検索には Zhipu の検索を使います。質問だけを Zhipu に送り、Zhipu が質問から検索語を作って検索します。1 回約 0.01 元が Zhipu アカウントから引かれます。")
            SearchProvider.HUNYUAN -> L("联网会调用腾讯混元的搜索：只把你的问题发给腾讯云，由腾讯根据问题生成搜索词去搜，按次计费，从你的腾讯云账户扣。", "Web search uses Tencent Hunyuan search: only your question is sent to Tencent Cloud, which searches with terms based on it, billed per search to your Tencent Cloud account.", "ウェブ検索には Tencent Hunyuan の検索を使います。質問だけを Tencent Cloud に送り、Tencent が質問から検索語を作って検索します。回数ごとに Tencent Cloud アカウントに課金されます。")
        }

        private val relative = listOf(
            "今天", "今日", "现在", "目前", "当前", "最新", "最近", "刚刚", "实时", "明天", "昨天", "后天", "本周", "这周", "下周", "今晚", "今年",
            "today", "latest", "tonight", "tomorrow", "yesterday",
        )

        /** 问题里带「今天、现在、最新」这类说法时，在后面加上今天的日期再搜（Kimi 不改写搜索词）。只加日期。 */
        fun query(question: String, today: LocalDate = LocalDate.now(ZoneId.systemDefault())): String {
            val trimmed = question.trim()
            val lower = trimmed.lowercase()
            if (relative.none { it in lower }) return trimmed
            return "$trimmed ${today.year}年${today.monthValue}月${today.dayOfMonth}日"
        }

        /** 交给模型的资料：最多 5 条，写了日期的排前面，摘要截到 400 字。 */
        fun digest(results: List<Result>): String {
            val useful = results.filter { !it.snippet.isNullOrEmpty() || !it.title.isNullOrEmpty() }
            val ordered = useful.filter { !it.date.isNullOrEmpty() } + useful.filter { it.date.isNullOrEmpty() }
            return ordered.take(5).mapIndexed { index, item ->
                val lines = mutableListOf("[${index + 1}] ${item.title.orEmpty()}")
                val source = listOfNotNull(item.site_name, item.date).filter { it.isNotEmpty() }.joinToString(" · ")
                if (source.isNotEmpty()) lines.add(source)
                item.snippet?.takeIf { it.isNotEmpty() }?.let { lines.add(it.take(400)) }
                lines.joinToString("\n")
            }.joinToString("\n\n")
        }
    }
}
