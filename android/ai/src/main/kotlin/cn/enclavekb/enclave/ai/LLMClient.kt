package cn.enclavekb.enclave.ai

import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink

@Serializable
data class ChatMessage(val role: String, val content: String) {
    companion object {
        fun system(text: String) = ChatMessage("system", text)
        fun user(text: String) = ChatMessage("user", text)
        fun assistant(text: String) = ChatMessage("assistant", text)
    }
}

/** 请求出的错（iOS LLMError）。网络不通是 IOException，不在这里。 */
sealed class LLMError(message: String) : Exception(message) {
    // App 名跟手机语言，和桌面上一样（iOS bug #58）。
    class NotConfigured : LLMError(
        L(
            "还没有配置 API，请先打开${Loc.systemAppNameAfterHan} App 填写。",
            "No API set up yet. Open the ${Loc.systemAppName()} app to add one.",
            "API が未設定です。${Loc.systemAppName()} アプリで設定してください。",
        ),
    )
    class BadURL(val url: String) : LLMError(L("API 地址不正确：$url", "Invalid API URL: $url", "API の URL が正しくありません：$url"))
    class Http(val code: Int, val body: String) : LLMError(L("请求失败（HTTP $code）：$body", "Request failed (HTTP $code): $body", "リクエストに失敗しました（HTTP $code）：$body"))
    /** 分段超时：firstData 为 true 是连上后一直没收到数据，否则是中途断流。 */
    class Timeout(val firstData: Boolean) : LLMError(
        if (firstData) L("模型一直没有响应", "The model didn't respond", "モデルから応答がありません")
        else L("模型中途没有新内容了", "The model stopped sending", "モデルからの送信が途中で止まりました"),
    )
}

/** 失败原因分六类（iOS LLMFailure）：超时、网络不通、Key 无效、余额不足、请求太频繁、服务端出错。 */
sealed class LLMFailure {
    object TimedOut : LLMFailure()
    object Network : LLMFailure()
    object Unauthorized : LLMFailure()
    object NoBalance : LLMFailure()
    object RateLimited : LLMFailure()
    data class Server(val code: Int) : LLMFailure()
    object Other : LLMFailure()

    /** 自动重试一次的：超时、429、5xx（还没出字时 1.5 秒后重发）。 */
    val autoRetry: Boolean get() = this == TimedOut || this == RateLimited || this is Server

    /** 要去 App 接口页改的：Key 无效、余额不足（出错卡上多一颗「去设置」）。 */
    val needsSettings: Boolean get() = this == Unauthorized || this == NoBalance

    fun title(provider: String): String = when (this) {
        TimedOut -> L("模型太久没响应", "The model took too long", "モデルの応答がありません")
        Network -> L("连不上服务商", "Can't reach the provider", "サービスに接続できません")
        Unauthorized -> L("API Key 无效", "Invalid API key", "API キーが無効です")
        NoBalance -> L("账户余额不足", "Not enough credit", "残高が足りません")
        RateLimited -> L("请求太频繁", "Too many requests", "リクエストが多すぎます")
        is Server -> L("服务商出错了", "The provider had an error", "サービス側のエラー")
        Other -> L("出错了", "Something went wrong", "エラーが発生しました")
    }

    fun note(provider: String): String = when (this) {
        TimedOut -> L("可能是网络慢或服务商忙", "The network may be slow or the provider busy", "ネットワークが遅いか、サービスが混雑しています")
        Network -> L("检查一下网络，或稍后再试", "Check your network or try again later", "ネットワークを確認するか、後で再試行してください")
        Unauthorized -> L("到 App 接口页检查 Key", "Check the key on the API page in the app", "アプリの API ページでキーを確認してください")
        NoBalance -> L("到 $provider 充值后再试", "Top up with $provider and try again", "$provider でチャージしてから再試行してください")
        RateLimited -> L("等几秒再试", "Wait a few seconds and try again", "数秒待ってから再試行してください")
        is Server -> L("$provider 那边暂时有问题，稍后再试", "$provider is having trouble. Try again later", "$provider で一時的な問題が起きています。後で再試行してください")
        Other -> L("点重试再试一次", "Tap Retry to try again", "再試行してください")
    }

    companion object {
        fun of(error: Throwable): LLMFailure = when (error) {
            is LLMError.Timeout -> TimedOut
            is LLMError.Http -> {
                val lower = error.body.lowercase()
                when (error.code) {
                    401, 403 -> Unauthorized
                    402 -> NoBalance
                    // Kimi 余额不足也回 429（exceeded_current_quota_error），按正文认。
                    429 -> if ("quota" in lower || "balance" in lower) NoBalance else RateLimited
                    in 500..599 -> Server(error.code)
                    else -> Other
                }
            }
            is SocketTimeoutException -> TimedOut
            is IOException -> Network
            else -> Other
        }

        /** 「· 详情」里的原文：第一行「{服务商} · HTTP {码}」，下面是服务端返回。 */
        fun detail(error: Throwable, provider: String): String = when (error) {
            is LLMError.Http -> "$provider · HTTP ${error.code}\n${error.body}"
            is LLMError.Timeout -> "$provider · " + if (error.firstData) "timeout (no data)" else "timeout (stalled)"
            is IOException -> "$provider · ${error.javaClass.simpleName}\n${error.message.orEmpty()}"
            else -> "$provider\n${error.message.orEmpty()}"
        }
    }
}

/** 共用的 HTTP 客户端。超时由各处自己的看门狗管，这里只兜底。 */
object Http {
    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    /** 应用拦截器或 DNS 可能挂起很久。发出请求头前再核对，不跟随跳转。 */
    internal fun guarded(http: OkHttpClient, valid: () -> Boolean) = http.newBuilder()
        .followRedirects(false)
        .addNetworkInterceptor { chain ->
            checkAccess(valid)
            chain.proceed(chain.request())
        }

    internal fun checkAccess(valid: () -> Boolean) {
        if (!valid()) throw CancellationException("Request no longer authorized")
    }

    val JSON = "application/json".toMediaType()

    /** 文本、搜索和录音只发给确认过的地址。禁止 OkHttp 在 307/308 或 Retry-After=0 时自行重放正文。 */
    fun privateBody(json: String): RequestBody {
        val body = json.toRequestBody(JSON)
        return object : RequestBody() {
            override fun contentType() = body.contentType()
            override fun contentLength() = body.contentLength()
            override fun writeTo(sink: BufferedSink) = body.writeTo(sink)
            override fun isOneShot() = true
        }
    }
}

/**
 * OpenAI 兼容的 /chat/completions 客户端，流式输出（iOS LLMClient）。
 * webSearch：打开服务商自带的联网（千问 enable_search、智谱 web_search 工具、混元 web_search_options），
 * 只在模型说了要联网、并且允许之后的那次问答请求上打开；Kimi 和别的服务商不发这些字段。
 */
class LLMClient(
    val config: AiConfig,
    private val apiKey: String?,
    val webSearch: Boolean = false,
    private val http: OkHttpClient = Http.client,
    /** 测试用：换掉看门狗的时限（毫秒）。 */
    private val limits: Limits? = null,
) {
    data class Limits(val firstDataMs: Long, val stallMs: Long, val retryDelayMs: Long = 1500)

    fun endpoint(): String {
        var base = config.baseURL.trim()
        while (base.endsWith("/")) base = base.dropLast(1)
        val full = if (base.endsWith("/chat/completions")) base else "$base/chat/completions"
        full.toHttpUrlOrNull() ?: throw LLMError.BadURL(config.baseURL)
        return full
    }

    /** Kimi 的 kimi-k 系列模型名（小写），别的是 null。 */
    private val kimiModel: String? get() = if (config.usesFixedTemperature) config.model.trim().lowercase() else null

    /** 等第一段数据的时限：本机或局域网 45 秒；Kimi K 系列先思考、开着联网要先搜，30 秒；其他云端 20 秒。 */
    val firstDataLimitMs: Long
        get() {
            limits?.let { return it.firstDataMs }
            val base = config.baseURL.lowercase()
            if (":11434" in base || base.startsWith("http://")) return 45_000
            if (config.usesFixedTemperature || webSearch) return 30_000
            return 20_000
        }

    /** 收到数据以后，两段之间超过这么久没有新内容算断流。总时长不限。 */
    val stallLimitMs: Long get() = limits?.stallMs ?: 20_000

    /** 拼好请求体（流式问答和「测试联网」共用，按服务商带上联网字段）。 */
    fun body(messages: List<ChatMessage>, stream: Boolean): JsonObject = buildJsonObject {
        put("model", config.model.trim())
        put("messages", buildJsonArray { messages.forEach { add(AiJson.encodeToJsonElement(ChatMessage.serializer(), it)) } })
        put("stream", stream)
        if (kimiModel == null) put("temperature", config.temperature)
        put("max_tokens", config.maxTokens)
        val provider = config.searchProvider
        when {
            kimiModel?.startsWith("kimi-k3") == true -> put("reasoning_effort", "low")
            // 混元 hy3 默认会先思考：键盘里要快，发 no_think。
            provider == SearchProvider.HUNYUAN -> put("reasoning_effort", "no_think")
        }
        if (webSearch) when (provider) {
            SearchProvider.QWEN -> {
                put("enable_search", true)
                putJsonObject("search_options") { put("forced_search", true) }
            }
            SearchProvider.GLM -> put("tools", JsonArray(listOf(buildJsonObject {
                put("type", "web_search")
                putJsonObject("web_search") {
                    put("enable", true)
                    // 基础版搜索引擎，约 ¥0.01/次。
                    put("search_engine", "search_std")
                    put("search_result", true)
                    put("count", 5)
                }
            })))
            SearchProvider.HUNYUAN -> putJsonObject("web_search_options") { put("enable", true) }
            else -> {}
        }
    }

    fun makeRequest(messages: List<ChatMessage>, stream: Boolean): Request {
        if (!config.isConfigured) throw LLMError.NotConfigured()
        val builder = Request.Builder()
            .url(endpoint())
            .post(Http.privateBody(body(messages, stream).toString()))
        if (!apiKey.isNullOrEmpty()) builder.header("Authorization", "Bearer $apiKey")
        return builder.build()
    }

    /** 不流式发一次，原样返回响应体（「测试联网」要看返回里有没有搜索结果）。非 2xx 抛 [LLMError.Http]。 */
    suspend fun completeRaw(messages: List<ChatMessage>, timeoutMs: Long = 40_000, canSend: () -> Boolean = { true }): String {
        val request = makeRequest(messages, stream = false)
        val client = Http.guarded(http, canSend).callTimeout(timeoutMs, TimeUnit.MILLISECONDS).build()
        return withContext(Dispatchers.IO) {
            val call = client.newCall(request)
            currentCoroutineContext().job.invokeOnCompletion { call.cancel() }
            Http.checkAccess(canSend)
            call.execute().use { response ->
                Http.checkAccess(canSend)
                val text = response.body.string()
                if (!response.isSuccessful) throw LLMError.Http(response.code, text.take(500))
                text
            }
        }
    }

    /**
     * 逐段返回模型输出的文字。retries：还没出字就失败、而且是 429 / 5xx / 超时时，1.5 秒后自动重发（默认一次）。
     * 已经出了字的不重发，错误照常抛出。
     */
    fun stream(messages: List<ChatMessage>, retries: Int = 1, canSend: () -> Boolean = { true }): Flow<String> = flow {
        var attempt = 0
        while (true) {
            var yielded = false
            try {
                if (!canSend()) throw CancellationException("Request no longer authorized")
                once(messages, canSend).collect {
                    Http.checkAccess(canSend)
                    yielded = true
                    emit(it)
                }
                return@flow
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (attempt < retries && !yielded && LLMFailure.of(e).autoRetry) {
                    attempt++
                    delay(limits?.retryDelayMs ?: 1500)
                    continue
                }
                throw e
            }
        }
    }

    /**
     * 发一次请求。旁边一个看门狗：连上后 [firstDataLimitMs] 内没收到任何数据、或之后 [stallLimitMs] 没有新数据，就断开并抛超时。
     * 推理模型先发思考内容（这里不显示），也算收到数据。
     */
    private fun once(messages: List<ChatMessage>, canSend: () -> Boolean): Flow<String> = channelFlow {
        val request = makeRequest(messages, stream = true)
        val call = Http.guarded(http, canSend).build().newCall(request)
        val activity = Activity()
        var timedOut: LLMError.Timeout? = null
        val firstLimit = firstDataLimitMs
        val stall = stallLimitMs
        val watchdog = launch {
            while (true) {
                delay(minOf(500L, maxOf(firstLimit, 50L) / 4))
                val (last, received) = activity.state()
                if (System.nanoTime() - last > (if (received) stall else firstLimit) * 1_000_000) {
                    timedOut = LLMError.Timeout(firstData = !received)
                    call.cancel()
                    return@launch
                }
            }
        }
        currentCoroutineContext().job.invokeOnCompletion { call.cancel() }
        try {
            withContext(Dispatchers.IO) {
                Http.checkAccess(canSend)
                call.execute().use { response ->
                    activity.touch()
                    val source = response.body.source()
                    if (!response.isSuccessful) {
                        val body = StringBuilder()
                        while (body.length <= 500) {
                            val line = source.readUtf8Line() ?: break
                            body.append(line)
                        }
                        throw LLMError.Http(response.code, body.toString().take(500))
                    }
                    val contentType = response.header("Content-Type").orEmpty()
                    if ("application/json" in contentType) {
                        // 服务端忽略了 stream 参数，直接返回完整结果。
                        val text = source.readUtf8()
                        activity.touch()
                        send(SseParser.fullContent(text))
                    } else {
                        while (true) {
                            val line = source.readUtf8Line() ?: break
                            activity.touch()
                            when (val event = SseParser.line(line)) {
                                SseParser.Event.Done -> break
                                is SseParser.Event.Text -> send(event.text)
                                null -> {}
                            }
                        }
                    }
                }
            }
        } catch (e: IOException) {
            throw timedOut ?: e
        } catch (e: InterruptedIOException) {
            throw timedOut ?: e
        } finally {
            watchdog.cancel()
        }
    }

    /** 看门狗看的：最近一次收到数据的时间、收到过没有。 */
    private class Activity {
        private var last = System.nanoTime()
        private var received = false

        @Synchronized fun touch() {
            last = System.nanoTime()
            received = true
        }

        @Synchronized fun state(): Pair<Long, Boolean> = last to received
    }
}

/** 解析 OpenAI 兼容的流式响应（SSE）。 */
object SseParser {
    sealed interface Event {
        data class Text(val text: String) : Event
        object Done : Event
    }

    /** 一行：`data: {...}` 里 choices[0].delta.content 不为空才算；`data: [DONE]` 结束；别的行（思考内容、注释）跳过。 */
    fun line(line: String): Event? {
        if (!line.startsWith("data:")) return null
        val payload = line.substring(5).trim()
        if (payload == "[DONE]") return Event.Done
        val root = runCatching { AiJson.parseToJsonElement(payload).jsonObject }.getOrNull() ?: return null
        val choice = (root["choices"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return null
        val delta = choice["delta"] as? JsonObject ?: return null
        val text = (delta["content"] as? JsonPrimitive)?.contentOrNull
        return if (text.isNullOrEmpty()) null else Event.Text(text)
    }

    /** 不流式的完整响应：choices[0].message.content。 */
    fun fullContent(body: String): String {
        val root = runCatching { AiJson.parseToJsonElement(body).jsonObject }.getOrNull() ?: return ""
        val choice = (root["choices"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return ""
        val message = choice["message"] as? JsonObject ?: return ""
        return (message["content"] as? JsonPrimitive)?.contentOrNull.orEmpty()
    }
}

object ModelOutput {
    /** 去掉推理模型输出的 <think>…</think>。思考还没结束时返回空串。 */
    fun clean(raw: String): String {
        var text = raw
        while (true) {
            val start = text.indexOf("<think>")
            if (start < 0) break
            val end = text.indexOf("</think>", start + 7)
            if (end < 0) {
                text = text.substring(0, start)
                break
            }
            text = text.removeRange(start, end + 8)
        }
        return text.trim()
    }
}
