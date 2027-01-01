package cn.enclavekb.enclave.diag

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import cn.enclavekb.enclave.BuildConfig
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/**
 * 诊断记录（iOS `Shared/CrashLog.swift` + `App/DiagnosticsView.swift` 的安卓版）：闪退、无响应（ANR）、原生崩溃。
 * 来源是系统的 ApplicationExitInfo（Android 11 起）和我们自己记的 Java 异常堆栈；只存在手机上（filesDir/diagnostics/），
 * 用户在「反馈问题」里勾选附上时才发出去。不记打过的字。
 */
object Diagnostics {
    enum class Kind(val raw: String) { CRASH("crash"), NATIVE_CRASH("nativeCrash"), ANR("anr"), OTHER("exit") }

    data class Entry(
        val id: String,
        val kind: Kind,
        val time: Long,
        val version: String,
        val os: String,
        val device: String,
        val summary: String,
        /** 完整的堆栈或系统给的说明，可能很长。 */
        val detail: String,
    ) {
        fun toJson() = JsonObject(
            mapOf(
                "id" to JsonPrimitive(id), "kind" to JsonPrimitive(kind.raw), "time" to JsonPrimitive(time),
                "version" to JsonPrimitive(version), "os" to JsonPrimitive(os), "device" to JsonPrimitive(device),
                "summary" to JsonPrimitive(summary), "detail" to JsonPrimitive(detail),
            ),
        )

        companion object {
            fun from(o: JsonObject): Entry? {
                fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
                return Entry(
                    s("id") ?: return null, Kind.entries.firstOrNull { it.raw == s("kind") } ?: Kind.OTHER,
                    (o["time"] as? JsonPrimitive)?.longOrNull ?: 0, s("version") ?: "", s("os") ?: "", s("device") ?: "",
                    s("summary") ?: "", s("detail") ?: "",
                )
            }
        }
    }

    private const val MAX_ENTRIES = 50
    private const val MAX_DETAIL = 64 * 1024
    private val _entries = MutableStateFlow<List<Entry>>(emptyList())
    val entries: StateFlow<List<Entry>> = _entries.asStateFlow()
    private lateinit var dir: File

    val version: String get() = "${cn.enclavekb.enclave.AppVersion.display} (${BuildConfig.VERSION_CODE})"
    val os: String get() = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
    val device: String get() = "${Build.MANUFACTURER} ${Build.MODEL}"

    /** Application.onCreate 里调：装上未捕获异常的记录，读一次系统的退出记录。 */
    fun init(context: Context) {
        if (::dir.isInitialized) return
        dir = File(context.filesDir, "diagnostics").apply { mkdirs() }
        _entries.value = load()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                File(dir, "pending-crash.txt").writeText("${System.currentTimeMillis()}\n${thread.name}\n${error.stackTraceToString().take(MAX_DETAIL)}")
            }
            previous?.uncaughtException(thread, error)
        }
        collect(context)
    }

    /** 把系统记下的上次退出原因、自己记的堆栈并进记录。 */
    private fun collect(context: Context) {
        val list = _entries.value.toMutableList()
        val seen = list.map { it.id }.toMutableSet()
        val pending = File(dir, "pending-crash.txt")
        var pendingTrace: String? = null
        var pendingTime = 0L
        if (pending.isFile) {
            val lines = pending.readText().split('\n', limit = 3)
            pendingTime = lines.getOrNull(0)?.toLongOrNull() ?: 0
            pendingTrace = lines.getOrNull(2)
        }
        var usedPending = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val am = context.getSystemService(ActivityManager::class.java)
            val exits = runCatching { am.getHistoricalProcessExitReasons(context.packageName, 0, 20) }.getOrDefault(emptyList())
            for (info in exits) {
                val kind = when (info.reason) {
                    ApplicationExitInfo.REASON_CRASH -> Kind.CRASH
                    ApplicationExitInfo.REASON_CRASH_NATIVE -> Kind.NATIVE_CRASH
                    ApplicationExitInfo.REASON_ANR -> Kind.ANR
                    else -> null
                } ?: continue
                val id = "${info.timestamp}-${info.pid}"
                if (id in seen) continue
                seen += id
                var detail = buildString {
                    append(info.description ?: "")
                    append("\nprocess=").append(info.processName).append(" importance=").append(info.importance)
                    append(" pss=").append(info.pss).append("KB rss=").append(info.rss).append("KB")
                }
                if (kind == Kind.CRASH && pendingTrace != null && kotlin.math.abs(pendingTime - info.timestamp) < 60_000) {
                    detail = pendingTrace + "\n\n" + detail
                    usedPending = true
                } else if (kind != Kind.CRASH) {
                    // ANR 和原生崩溃系统给了跟踪文件（ANR 是线程堆栈，原生崩溃是 tombstone 的 protobuf，只取文字部分）。
                    runCatching { info.traceInputStream?.use { it.readBytes() } }.getOrNull()?.let { bytes ->
                        val text = if (kind == Kind.ANR) bytes.decodeToString() else bytes.decodeToString().filter { it.isLetterOrDigit() || it in " .:_/()\n#-" }
                        detail += "\n\n" + text.take(MAX_DETAIL)
                    }
                }
                list += Entry(id, kind, info.timestamp, version, os, device, summary(kind, detail), detail.take(MAX_DETAIL))
            }
        }
        if (pendingTrace != null && !usedPending) {
            val id = "$pendingTime-java"
            if (id !in seen) list += Entry(id, Kind.CRASH, pendingTime, version, os, device, summary(Kind.CRASH, pendingTrace), pendingTrace)
        }
        pending.delete()
        save(list.sortedByDescending { it.time }.take(MAX_ENTRIES))
    }

    /** 列表上那一行：异常类名和第一行我们自己的代码。 */
    private fun summary(kind: Kind, detail: String): String {
        val first = detail.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        val ours = detail.lineSequence().firstOrNull { "cn.enclavekb" in it }?.trim()
        return listOfNotNull(first.take(120), ours?.take(120)).distinct().joinToString(" · ").ifEmpty { kind.raw }
    }

    fun clear() = save(emptyList())

    fun delete(id: String) = save(_entries.value.filter { it.id != id })

    private fun file() = File(dir, "entries.json")

    private fun load(): List<Entry> = runCatching {
        (Json.parseToJsonElement(file().readText()) as JsonArray).mapNotNull { (it as? JsonObject)?.let(Entry::from) }
    }.getOrDefault(emptyList())

    private fun save(list: List<Entry>) {
        _entries.value = list
        runCatching { file().writeText(Json.encodeToString(JsonArray.serializer(), JsonArray(list.map { it.toJson() }))) }
    }

    /** 反馈附件「诊断记录.json」：每条的摘要和完整内容（iOS FeedbackInfo.attachment）。 */
    fun attachment(list: List<Entry>): JsonArray = JsonArray(
        list.map {
            JsonObject(
                mapOf(
                    "source" to JsonPrimitive("android"), "kind" to JsonPrimitive(it.kind.raw),
                    "date" to JsonPrimitive(java.time.Instant.ofEpochMilli(it.time).toString()),
                    "version" to JsonPrimitive(it.version), "os" to JsonPrimitive(it.os), "device" to JsonPrimitive(it.device),
                    "summary" to JsonPrimitive(it.summary), "detail" to JsonPrimitive(it.detail),
                ),
            )
        },
    )
}
