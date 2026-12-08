package cn.enclavekb.enclave.diag

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import cn.enclavekb.enclave.BuildConfig
import cn.enclavekb.enclave.settings.KeyboardLayout
import cn.enclavekb.enclave.settings.Prefs
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64
import java.util.Locale
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * 反馈接口（iOS `App/FeedbackForm.swift` 的 FeedbackAPI，05 定的约定见 compliance/A3-A4-服务器与反馈合规.md 第 2 节）：
 * POST JSON 到 enclavekb.cn/api/feedback，整个请求不超过 6MB；截图是 base64 的 JPEG，最多 3 张、每张不超过 1.5MB。
 * 服务器转成邮件发给开发者，正文不留存。附带的版本机型信息不含 API Key、接口地址，也不含输入过的文字。
 */
object Feedback {
    const val URL_STRING = "https://enclavekb.cn/api/feedback"
    const val MAX_BYTES = 6 * 1024 * 1024
    const val MAX_IMAGE_BYTES = 1_500_000
    const val MAX_IMAGES = 3
    const val MAX_MESSAGE = 1000

    enum class Category(val raw: String) { BUG("bug"), SUGGESTION("suggestion") }

    enum class Failure { INVALID, TOO_LARGE, RATE_LIMITED, SERVER, NETWORK }

    class FeedbackException(val failure: Failure) : Exception(failure.name)

    /** 发一次（在后台线程调）。失败抛 [FeedbackException]。 */
    fun submit(category: Category, message: String, contact: String, images: List<ByteArray>, diagnostics: JsonElement?) {
        val body = buildMap<String, JsonElement> {
            put("category", JsonPrimitive(category.raw))
            put("message", JsonPrimitive(message))
            put("meta", JsonObject(meta().mapValues { JsonPrimitive(it.value) }))
            if (contact.isNotEmpty()) put("contact", JsonPrimitive(contact))
            if (images.isNotEmpty()) put("images", JsonArray(images.map { JsonPrimitive(Base64.getEncoder().encodeToString(it)) }))
            if (diagnostics != null) put("diagnostics", diagnostics)
        }
        val data = Json.encodeToString(JsonObject.serializer(), JsonObject(body)).toByteArray()
        if (data.size > MAX_BYTES) throw FeedbackException(Failure.TOO_LARGE)
        val code = try {
            val conn = (URL(URL_STRING).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 20_000
                readTimeout = 20_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
            conn.outputStream.use { it.write(data) }
            conn.responseCode
        } catch (_: java.io.IOException) {
            throw FeedbackException(Failure.NETWORK)
        }
        when (code) {
            in 200..299 -> return
            400 -> throw FeedbackException(Failure.INVALID)
            413 -> throw FeedbackException(Failure.TOO_LARGE)
            429 -> throw FeedbackException(Failure.RATE_LIMITED)
            else -> throw FeedbackException(Failure.SERVER)
        }
    }

    /** 会一起发送的版本机型信息（界面上照实列出来给用户看）。 */
    fun meta(): Map<String, String> = linkedMapOf(
        "version" to cn.enclavekb.enclave.AppVersion.display,
        "build" to BuildConfig.VERSION_CODE.toString(),
        "channel" to if (BuildConfig.DEBUG) "dev" else "android",
        "device" to Diagnostics.device,
        "os" to Diagnostics.os,
        "locale" to Locale.getDefault().toLanguageTag(),
        "storefront" to "",
        "keyboard" to if (Prefs.currentSettings().keyboardLayout == KeyboardLayout.NINE_KEY) "九宫格" else "全键盘",
        "providers" to providers(cn.enclavekb.enclave.ai.AiSettings(Prefs.currentSettings().json)),
    )

    /** 「润色 / 问答」：服务商名（iOS FeedbackForm.providers），不写地址和 Key；没配置时为空。 */
    fun providers(ai: cn.enclavekb.enclave.ai.AiSettings): String {
        if (!ai.polish.isConfigured) return ""
        fun name(c: cn.enclavekb.enclave.ai.AiConfig) =
            if (cn.enclavekb.enclave.aiapp.AiServices.isReady) cn.enclavekb.enclave.aiapp.providerName(c) else c.providerName()
        val polish = name(ai.polish)
        val answer = if (ai.usesAnswerEndpoint) name(ai.answer) else polish
        return "$polish / $answer"
    }

    /** 截图压成长边 1600 的 JPEG；还超过 1.5MB 就降质量再压。 */
    fun compress(context: Context, uri: Uri): ByteArray? = runCatching {
        val bitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                val long = maxOf(info.size.width, info.size.height)
                if (long > 1600) {
                    val scale = 1600f / long
                    decoder.setTargetSize((info.size.width * scale).toInt(), (info.size.height * scale).toInt())
                }
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } else {
            @Suppress("DEPRECATION")
            MediaStore.Images.Media.getBitmap(context.contentResolver, uri).let { b ->
                val long = maxOf(b.width, b.height)
                if (long <= 1600) b else Bitmap.createScaledBitmap(b, b.width * 1600 / long, b.height * 1600 / long, true)
            }
        }
        listOf(80, 60, 40, 25).firstNotNullOfOrNull { quality ->
            ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray().takeIf { it.size <= MAX_IMAGE_BYTES }
        }
    }.getOrNull()
}
