package cn.enclavekb.enclave.ai

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString

/**
 * 云端语音识别（安卓专有，07-8）：用用户自己的 Key，手机直接连服务商，我们不经手。
 * - 百炼整段识别：qwen-audio-3.1-asr-flash-message，走 OpenAI 兼容的 /chat/completions（input_audio 带 base64 的 WAV）。
 * - 百炼实时识别：fun-asr-realtime，WebSocket（/api-ws/v1/inference，run-task → 二进制音频 → finish-task），边说边出字。
 * - OpenAI 兼容的整段转写：POST {地址}/audio/transcriptions（multipart，file + model）。
 */
enum class CloudVoiceProvider(val raw: String) {
    BAILIAN_FLASH("bailianFlash"),
    BAILIAN_REALTIME("bailianRealtime"),
    OPENAI("openai");

    val title: String
        get() = when (this) {
            BAILIAN_FLASH -> L("阿里云百炼 · 整段识别", "Alibaba Model Studio · whole clip", "Alibaba Model Studio・一括認識")
            BAILIAN_REALTIME -> L("阿里云百炼 · 实时识别", "Alibaba Model Studio · real-time", "Alibaba Model Studio・リアルタイム")
            OPENAI -> L("OpenAI 兼容 · 整段转写", "OpenAI-compatible · transcription", "OpenAI 互換・文字起こし")
        }

    val defaultBaseURL: String
        get() = when (this) {
            BAILIAN_FLASH -> "https://dashscope.aliyuncs.com/compatible-mode/v1"
            BAILIAN_REALTIME -> "wss://dashscope.aliyuncs.com/api-ws/v1/inference"
            OPENAI -> "https://api.openai.com/v1"
        }

    val defaultModel: String
        get() = when (this) {
            BAILIAN_FLASH -> "qwen-audio-3.1-asr-flash-message"
            BAILIAN_REALTIME -> "fun-asr-realtime"
            OPENAI -> "gpt-4o-mini-transcribe"
        }

    /** 边说边出字。 */
    val streaming: Boolean get() = this == BAILIAN_REALTIME

    companion object {
        fun of(raw: String?) = entries.firstOrNull { it.raw == raw }
    }
}

data class CloudVoiceConfig(val provider: CloudVoiceProvider, val baseURL: String, val model: String) {
    val effectiveBaseURL: String get() = baseURL.trim().ifEmpty { provider.defaultBaseURL }
    val effectiveModel: String get() = model.trim().ifEmpty { provider.defaultModel }
}

/** 云端识别出错：http 码和服务端原文（截到 300 字）。 */
class CloudAsrError(val code: Int?, val body: String) : IOException(if (code != null) "HTTP $code: $body" else body) {
    val failure: LLMFailure get() = if (code != null) LLMFailure.of(LLMError.Http(code, body)) else LLMFailure.Other
}

object Wav {
    /** 单声道 16 位 PCM 的 WAV。samples 取值 -1..1。 */
    fun encode(samples: FloatArray, sampleRate: Int): ByteArray {
        val pcm = pcm16(samples)
        val out = ByteArrayOutputStream(44 + pcm.size)
        fun int(v: Int) = out.write(byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte()))
        fun short(v: Int) = out.write(byteArrayOf(v.toByte(), (v shr 8).toByte()))
        out.write("RIFF".toByteArray()); int(36 + pcm.size); out.write("WAVE".toByteArray())
        out.write("fmt ".toByteArray()); int(16); short(1); short(1); int(sampleRate); int(sampleRate * 2); short(2); short(16)
        out.write("data".toByteArray()); int(pcm.size); out.write(pcm)
        return out.toByteArray()
    }

    fun pcm16(samples: FloatArray): ByteArray {
        val bytes = ByteArray(samples.size * 2)
        for (i in samples.indices) {
            val v = (samples[i].coerceIn(-1f, 1f) * 32767f).toInt()
            bytes[2 * i] = v.toByte()
            bytes[2 * i + 1] = (v shr 8).toByte()
        }
        return bytes
    }
}

object CloudAsr {
    /** 整段识别：百炼 flash 或 OpenAI 兼容转写。在协程里调，网络在 IO 线程。 */
    suspend fun transcribe(
        config: CloudVoiceConfig,
        apiKey: String,
        samples: FloatArray,
        sampleRate: Int,
        http: OkHttpClient = Http.client,
    ): String {
        val wav = Wav.encode(samples, sampleRate)
        val request = when (config.provider) {
            CloudVoiceProvider.OPENAI -> openAiRequest(config, apiKey, wav)
            else -> bailianFlashRequest(config, apiKey, wav)
        }
        val client = http.newBuilder().callTimeout(60, TimeUnit.SECONDS).build()
        return withContext(Dispatchers.IO) {
            val call = client.newCall(request)
            currentCoroutineContext().job.invokeOnCompletion { call.cancel() }
            call.execute().use { response ->
                val body = response.body.string()
                if (!response.isSuccessful) throw CloudAsrError(response.code, body.take(300))
                if (config.provider == CloudVoiceProvider.OPENAI) parseOpenAi(body) else SseParser.fullContent(body).trim()
            }
        }
    }

    private fun endpoint(base: String, path: String): String {
        var b = base.trim().trimEnd('/')
        b = b.removeSuffix("/chat/completions").removeSuffix("/audio/transcriptions")
        val url = "$b/$path"
        url.toHttpUrlOrNull() ?: throw CloudAsrError(null, L("地址不正确：$base", "Invalid URL: $base", "URL が正しくありません：$base"))
        return url
    }

    fun bailianFlashBody(model: String, wav: ByteArray): JsonObject = buildJsonObject {
        put("model", model)
        put("stream", false)
        put("messages", buildJsonArray {
            add(buildJsonObject {
                put("role", "user")
                put("content", buildJsonArray {
                    add(buildJsonObject {
                        put("type", "input_audio")
                        putJsonObject("input_audio") { put("data", "data:audio/wav;base64," + Base64.getEncoder().encodeToString(wav)) }
                    })
                })
            })
        })
        // 数字转成阿拉伯数字（只对中英文有效）。
        putJsonObject("asr_options") { put("enable_itn", true) }
    }

    private fun bailianFlashRequest(config: CloudVoiceConfig, apiKey: String, wav: ByteArray): Request =
        Request.Builder()
            .url(endpoint(config.effectiveBaseURL, "chat/completions"))
            .header("Authorization", "Bearer $apiKey")
            .post(bailianFlashBody(config.effectiveModel, wav).toString().toRequestBody(Http.JSON))
            .build()

    private fun openAiRequest(config: CloudVoiceConfig, apiKey: String, wav: ByteArray): Request {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("model", config.effectiveModel)
            .addFormDataPart("response_format", "json")
            .addFormDataPart("file", "speech.wav", wav.toRequestBody("audio/wav".toMediaType()))
            .build()
        return Request.Builder()
            .url(endpoint(config.effectiveBaseURL, "audio/transcriptions"))
            .header("Authorization", "Bearer $apiKey")
            .post(body)
            .build()
    }

    /** {"text": "..."}；有的服务商直接回纯文本。 */
    fun parseOpenAi(body: String): String {
        val root = runCatching { AiJson.parseToJsonElement(body).jsonObject }.getOrNull() ?: return body.trim()
        return (root["text"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
    }
}

/**
 * 百炼实时识别（fun-asr-realtime）的一次会话：连上发 run-task，收到 task-started 后发二进制 PCM（16 kHz、16 位、单声道），
 * 说完发 finish-task，等 task-finished。每收到 result-generated 回调一次当前文字（已说完的句子 + 正在说的这句）。
 * 所有回调在 OkHttp 的线程上。
 */
class RealtimeAsr(
    private val config: CloudVoiceConfig,
    private val apiKey: String,
    private val sampleRate: Int = 16_000,
    private val onText: (text: String, preview: String) -> Unit,
    private val http: OkHttpClient = Http.client,
) {
    private val taskId = newId().replace("-", "").lowercase()
    private var socket: WebSocket? = null
    private val started = CompletableDeferred<Unit>()
    private val finished = CompletableDeferred<String>()
    private val pending = ArrayList<ByteString>()
    private val sentences = LinkedHashMap<Long, String>()
    private var preview = ""
    @Volatile private var ready = false

    val text: String @Synchronized get() = sentences.values.joinToString("")

    fun start() {
        val request = Request.Builder()
            .url(config.effectiveBaseURL.replaceFirst("wss://", "https://").replaceFirst("ws://", "http://"))
            .header("Authorization", "Bearer $apiKey")
            .build()
        socket = http.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(runTask().toString())
            }

            override fun onMessage(webSocket: WebSocket, text: String) = handle(webSocket, text)

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val error = response?.let { CloudAsrError(it.code, it.message) } ?: (t as? IOException ?: IOException(t))
                started.completeExceptionally(error)
                finished.completeExceptionally(error)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                finished.complete(text)
            }
        })
    }

    fun runTask(): JsonObject = buildJsonObject {
        putJsonObject("header") {
            put("action", "run-task")
            put("task_id", taskId)
            put("streaming", "duplex")
        }
        putJsonObject("payload") {
            put("task_group", "audio")
            put("task", "asr")
            put("function", "recognition")
            put("model", config.effectiveModel)
            putJsonObject("parameters") {
                put("format", "pcm")
                put("sample_rate", sampleRate)
            }
            putJsonObject("input") {}
        }
    }

    private fun finishTask(): JsonObject = buildJsonObject {
        putJsonObject("header") {
            put("action", "finish-task")
            put("task_id", taskId)
            put("streaming", "duplex")
        }
        putJsonObject("payload") { putJsonObject("input") {} }
    }

    internal fun handle(webSocket: WebSocket?, message: String) {
        val root = runCatching { AiJson.parseToJsonElement(message).jsonObject }.getOrNull() ?: return
        val header = root["header"] as? JsonObject ?: return
        when ((header["event"] as? JsonPrimitive)?.contentOrNull) {
            "task-started" -> {
                val queued = synchronized(this) {
                    ready = true
                    pending.toList().also { pending.clear() }
                }
                queued.forEach { webSocket?.send(it) }
                started.complete(Unit)
            }
            "result-generated" -> {
                val sentence = ((root["payload"] as? JsonObject)?.get("output") as? JsonObject)?.get("sentence") as? JsonObject ?: return
                val text = (sentence["text"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                val begin = (sentence["begin_time"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: 0L
                val end = sentence["end_time"] as? JsonPrimitive
                val sentenceEnd = (sentence["sentence_end"] as? JsonPrimitive)?.booleanOrNull
                    ?: (end != null && end.contentOrNull != null && end.contentOrNull != "null")
                val (done, current) = synchronized(this) {
                    if (sentenceEnd) {
                        sentences[begin] = text
                        preview = ""
                    } else {
                        preview = text
                    }
                    sentences.values.joinToString("") to preview
                }
                onText(done, current)
            }
            "task-finished" -> {
                val result = synchronized(this) { (sentences.values.joinToString("") + preview).trim() }
                finished.complete(result)
                webSocket?.close(1000, null)
            }
            "task-failed" -> {
                val code = (header["error_code"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                val msg = (header["error_message"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                val error = CloudAsrError(null, "$code $msg".trim())
                started.completeExceptionally(error)
                finished.completeExceptionally(error)
                webSocket?.close(1000, null)
            }
        }
    }

    /** 一段录音（-1..1）。task-started 之前的先排着。 */
    fun feed(samples: FloatArray) {
        val bytes = Wav.pcm16(samples).toByteString()
        val ws = socket ?: return
        synchronized(this) {
            if (!ready) {
                pending.add(bytes)
                return
            }
        }
        ws.send(bytes)
    }

    /** 说完了：发 finish-task，等最后的结果（最多 timeoutMs）。 */
    suspend fun finish(timeoutMs: Long = 15_000): String {
        val ws = socket ?: return ""
        return withTimeout(timeoutMs) {
            started.await()
            ws.send(finishTask().toString())
            finished.await()
        }
    }

    fun cancel() {
        socket?.cancel()
        socket = null
        finished.cancel()
        started.cancel()
    }
}

/**
 * 语音用本地还是云端（安卓专有，iOS 没有云端语音）。存在 AiStore 里：
 * `voice.mode`（local / cloud）、`voice.cloudProvider`、`voice.cloudBaseURL`、`voice.cloudModel`；Key 在 [KeyAccounts.VOICE]。
 * 选了云端但没填 Key 时照样用本地。
 */
object CloudVoiceSettings {
    const val MODE = "voice.mode"
    const val PROVIDER = "voice.cloudProvider"
    const val BASE_URL = "voice.cloudBaseURL"
    const val MODEL = "voice.cloudModel"

    fun wantsCloud(store: AiStore) = store.getString(MODE) == "cloud"
    fun setCloud(store: AiStore, cloud: Boolean) = store.putString(MODE, if (cloud) "cloud" else null)

    fun config(store: AiStore) = CloudVoiceConfig(
        CloudVoiceProvider.of(store.getString(PROVIDER)) ?: CloudVoiceProvider.BAILIAN_FLASH,
        store.getString(BASE_URL).orEmpty(),
        store.getString(MODEL).orEmpty(),
    )

    fun save(store: AiStore, config: CloudVoiceConfig) {
        store.putString(PROVIDER, config.provider.raw)
        store.putString(BASE_URL, config.baseURL.trim().ifEmpty { null })
        store.putString(MODEL, config.model.trim().ifEmpty { null })
    }

    /** 用户同意过发录音的地址（按地址记，换服务商或地址要再问一次，05 意见）。 */
    const val CONSENTED = "voice.consentedEndpoint"

    /** 发往的地址（主机名），确认框里写给用户看。 */
    fun endpoint(config: CloudVoiceConfig): String =
        runCatching { java.net.URI(config.effectiveBaseURL).host }.getOrNull() ?: config.effectiveBaseURL

    fun isConsented(store: AiStore, config: CloudVoiceConfig) = store.getString(CONSENTED) == endpoint(config)
    fun grant(store: AiStore, config: CloudVoiceConfig) = store.putString(CONSENTED, endpoint(config))

    /** 这一次按住说话用不用云端：选了云端、同意过这个地址、而且有 Key。 */
    fun active(store: AiStore, secrets: SecretStore): Pair<CloudVoiceConfig, String>? {
        if (!wantsCloud(store)) return null
        if (!isConsented(store, config(store))) return null
        val key = secrets.get(KeyAccounts.VOICE)?.takeIf { it.isNotBlank() } ?: return null
        return config(store) to key
    }
}
