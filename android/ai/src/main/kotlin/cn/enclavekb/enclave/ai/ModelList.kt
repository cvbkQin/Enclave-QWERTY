package cn.enclavekb.enclave.ai

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * 向服务商要可用的模型列表（iOS ModelList）：OpenAI 兼容的 GET {base}/models，Ollama 用 /api/tags。
 * 只在用户点「选择」或「测试」时请求，用的就是接口页填的地址和 Key。
 */
object ModelList {
    sealed class Failure(message: String) : Exception(message) {
        class Unauthorized : Failure(L("API Key 无效或已过期。请检查下方的 API Key 后重试。", "The API key is invalid or expired. Check the API key below and try again.", "API キーが無効か期限切れです。下の API キーを確認してから再試行してください。"))
        class NoBalance : Failure(L("账户余额不足。", "Your account balance is too low.", "アカウントの残高が不足しています。"))
        class Network : Failure(L("无法连接服务商，请检查网络。", "Can't reach the provider. Check your connection.", "サービスに接続できません。ネットワークを確認してください。"))
        class Unsupported : Failure(L("这个服务商不支持获取模型列表。", "This provider doesn't offer a model list.", "このサービスはモデル一覧の取得に対応していません。"))
        class BadURL : Failure(L("API 地址不正确。", "The API URL isn't valid.", "API の URL が正しくありません。"))
        class Other(val code: Int) : Failure(L("获取失败（HTTP $code）。", "Couldn't load the list (HTTP $code).", "取得できませんでした（HTTP $code）。"))
    }

    fun isOllama(baseURL: String) = ":11434" in baseURL

    /** 列表地址：去掉末尾的 / 和 /chat/completions 再接 /models；Ollama 去掉 /v1 接 /api/tags。 */
    fun url(baseURL: String): String? {
        var base = baseURL.trim()
        while (base.endsWith("/")) base = base.dropLast(1)
        base = base.removeSuffix("/chat/completions")
        base = if (isOllama(base)) base.removeSuffix("/v1") + "/api/tags" else "$base/models"
        return base.takeIf { it.toHttpUrlOrNull() != null }
    }

    /** OpenAI 兼容：{"data":[{"id":…}]}；Ollama：{"models":[{"name":…}]}。保持服务商给的顺序，去重。 */
    fun parse(body: String): List<String> {
        val root = runCatching { AiJson.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return emptyList()
        val items = (root["data"] as? JsonArray) ?: (root["models"] as? JsonArray) ?: return emptyList()
        val seen = LinkedHashSet<String>()
        for (item in items) {
            val obj = item as? JsonObject ?: continue
            val name = listOf("id", "name", "model").firstNotNullOfOrNull { (obj[it] as? JsonPrimitive)?.contentOrNull }
            if (!name.isNullOrEmpty()) seen.add(name)
        }
        return seen.toList()
    }

    /** 名字里带 reasoner / thinking 的是深度思考模型（标「较慢」）。 */
    fun isThinking(model: String): Boolean = model.lowercase().let { "reasoner" in it || "thinking" in it }

    /** 不是对话模型的话是哪一类（向量、重排、语音合成…），不进主列表。对话模型是 null。 */
    fun nonChatKind(model: String): String? {
        val lower = model.lowercase()
        val kinds = listOf(
            listOf("embedding", "embed-") to L("向量", "Embedding", "埋め込み"),
            listOf("rerank") to L("重排", "Rerank", "リランク"),
            listOf("tts", "cosyvoice", "sambert") to L("语音合成", "Speech", "音声合成"),
            listOf("asr", "paraformer", "sensevoice") to L("语音识别", "Transcription", "音声認識"),
            listOf("realtime") to L("实时语音", "Realtime", "リアルタイム"),
            listOf("audio") to L("语音", "Audio", "音声"),
            listOf("image", "wanx", "wan2", "flux", "dall-e", "cogview") to L("画图", "Image", "画像生成"),
            listOf("video", "cogvideo") to L("视频", "Video", "動画"),
            listOf("ocr") to L("识字", "OCR", "OCR"),
        )
        return kinds.firstOrNull { (keys, _) -> keys.any { it in lower } }?.second
    }

    /** 这个模型能不能联网（问答页只列能联网的）。只管千问和混元，别的返回 true。 */
    fun supportsWebSearch(model: String, provider: SearchProvider?): Boolean {
        val lower = model.lowercase().trim()
        return when (provider) {
            SearchProvider.QWEN -> {
                if (listOf("qwen-max", "qwen-plus", "qwen-flash").any { lower == it || lower.startsWith("$it-") }) return true
                if (!lower.startsWith("qwen")) return false
                val digits = lower.drop(4).takeWhile { it.isDigit() || it == '.' }
                (digits.toDoubleOrNull() ?: return false) >= 3.5
            }
            SearchProvider.HUNYUAN -> lower.startsWith("hy3") || lower.startsWith("deepseek-v4")
            else -> true
        }
    }

    fun filtersForWebSearch(provider: SearchProvider?) = provider == SearchProvider.QWEN || provider == SearchProvider.HUNYUAN

    /** 当前模型排第一，其余按服务商的顺序。 */
    fun ordered(models: List<String>, current: String): List<String> {
        val c = current.trim()
        return if (c in models) listOf(c) + models.filter { it != c } else models
    }

    suspend fun fetch(baseURL: String, apiKey: String?, store: AiStore? = null, http: OkHttpClient = Http.client, canSend: () -> Boolean = { true }): List<String> {
        val url = url(baseURL) ?: throw Failure.BadURL()
        val builder = Request.Builder().url(url).get()
        if (!apiKey.isNullOrEmpty() && !isOllama(baseURL)) builder.header("Authorization", "Bearer $apiKey")
        val client = Http.guarded(http, canSend).callTimeout(10, TimeUnit.SECONDS).build()
        return withContext(Dispatchers.IO) {
            val response = try {
                Http.checkAccess(canSend)
                client.newCall(builder.build()).execute()
            } catch (e: IOException) {
                throw Failure.Network()
            }
            response.use {
                Http.checkAccess(canSend)
                when (it.code) {
                    in 200..299 -> parse(it.body.string())
                    401, 403 -> throw Failure.Unauthorized()
                    402 -> throw Failure.NoBalance()
                    404 -> {
                        store?.let { s -> markUnsupported(s, baseURL) }
                        throw Failure.Unsupported()
                    }
                    else -> throw Failure.Other(it.code)
                }
            }
        }
    }

    /** 返回过 404 的地址（按主机名）记下来，之后不再显示「选择」。 */
    private fun unsupportedKey(baseURL: String) = AiConfig.host(baseURL)?.let { "models.unsupported.$it" }

    fun isUnsupported(store: AiStore, baseURL: String) = unsupportedKey(baseURL)?.let { store.getBoolean(it) } == true

    private fun markUnsupported(store: AiStore, baseURL: String) {
        unsupportedKey(baseURL)?.let { store.putBoolean(it, true) }
    }
}
