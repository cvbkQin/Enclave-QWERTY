package cn.enclavekb.enclave.clipboard

import java.io.File
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/**
 * 剪贴板记录的一条（iOS `Shared/ClipboardHistory.swift` 的 ClipItem）。JSON 和 iOS 一样：id（大写 UUID）、text、date（1970 年起的秒）。
 * time 是毫秒。
 */
data class ClipItem(val text: String, val time: Long, val id: String = UUID.randomUUID().toString().uppercase()) {
    fun toJson() = JsonObject(
        mapOf("id" to JsonPrimitive(id), "text" to JsonPrimitive(text), "date" to JsonPrimitive(time / 1000.0)),
    )

    companion object {
        fun fromJson(element: Any?): ClipItem? {
            val o = element as? JsonObject ?: return null
            val text = (o["text"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
            val date = (o["date"] as? JsonPrimitive)?.doubleOrNull ?: return null
            val id = (o["id"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: UUID.randomUUID().toString().uppercase()
            return ClipItem(text, (date * 1000).toLong(), id)
        }
    }
}

/**
 * 剪贴板记录的纯逻辑（照 iOS ClipboardHistory）：最多 N 条（10 / 20 / 50 / 100，默认 20），超过 24 小时自动删除，
 * 新的在前，和已有的一条相同时不重复存、挪到最前。纯 Kotlin，单元测试在 JVM 上跑。
 */
object ClipboardHistory {
    val limitOptions = listOf(10, 20, 50, 100)
    const val DEFAULT_LIMIT = 20
    const val LIFETIME_MS = 24L * 3600 * 1000

    /** 存的值不在几档里时按 20。 */
    fun limit(stored: Int?): Int = stored?.takeIf { it in limitOptions } ?: DEFAULT_LIMIT

    fun inserting(text: String, items: List<ClipItem>, now: Long, limit: Int): List<ClipItem> {
        val list = pruned(items, now, limit).toMutableList()
        val index = list.indexOfFirst { it.text == text }
        if (index >= 0) {
            val item = list.removeAt(index)
            list.add(0, item.copy(time = now))
        } else {
            list.add(0, ClipItem(text, now))
        }
        return list.take(limit)
    }

    fun pruned(items: List<ClipItem>, now: Long, limit: Int): List<ClipItem> =
        trimmed(items.filter { it.time > now - LIFETIME_MS }, limit)

    /** 新的在前，只留 limit 条：超过就删掉最早的。 */
    fun trimmed(items: List<ClipItem>, limit: Int): List<ClipItem> = items.sortedByDescending { it.time }.take(limit)

    /** 改成 limit 条会删掉几条（App 的确认框用）。 */
    fun removedCount(current: Int, limit: Int): Int = maxOf(0, current - limit)

    /** 拨自动保存开关时要不要先弹确认卡：每次从关拨到开都弹；从开拨到关不弹（iOS needsAutoSaveConsent）。 */
    fun needsAutoSaveConsent(wasOn: Boolean, turningOn: Boolean): Boolean = turningOn && !wasOn

    /** 键盘里标「新」：上次离开面板以后存进来的。 */
    fun isNew(item: ClipItem, since: Long): Boolean = item.time > since

    /**
     * 像验证码、手机号、卡号这类纯数字（iOS 用系统的 detectPatterns(.number) 判断）：不存。
     * 数字中间可以夹空格、横线、加号（+86 138 0000 0000）。
     */
    fun looksLikeDigits(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || trimmed.none { it.isDigit() }) return false
        return trimmed.all { it.isDigit() || it == ' ' || it == '-' || it == '+' }
    }

    /** 列表右上角的时间：刚刚 / N 分钟前 / N 小时前（键盘里只用中文，和键盘别处一样）。 */
    fun age(time: Long, now: Long): String {
        val seconds = maxOf(0L, now - time) / 1000
        if (seconds < 60) return "刚刚"
        val minutes = seconds / 60
        if (minutes < 60) return "$minutes 分钟前"
        return "${minutes / 60} 小时前"
    }

    fun decode(text: String?): List<ClipItem> {
        if (text.isNullOrBlank()) return emptyList()
        val array = runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonArray ?: return emptyList()
        return array.mapNotNull { ClipItem.fromJson(it) }
    }

    fun encode(items: List<ClipItem>): String = Json.encodeToString(JsonArray.serializer(), JsonArray(items.map { it.toJson() }))
}

/**
 * 记录存在 App 私有目录的一个 JSON 文件里（iOS 是 App Group 的 Clipboard/history.json），只在本机。
 * App 设置了 android:allowBackup="false"，不进系统备份；也不在「备份与恢复」里。键盘和 App 在同一个进程，按顺序读写。
 */
class ClipboardFile(private val file: File, private val limit: () -> Int, private val clock: () -> Long = System::currentTimeMillis) {
    private val lock = Any()

    /** 新的在前，读的时候顺手删掉过期的。 */
    fun load(): List<ClipItem> = synchronized(lock) {
        val items = read()
        val kept = ClipboardHistory.pruned(items, clock(), limit())
        if (kept.size != items.size) write(kept)
        kept
    }

    fun add(text: String): List<ClipItem> = synchronized(lock) {
        if (text.isEmpty()) return@synchronized load()
        ClipboardHistory.inserting(text, read(), clock(), limit()).also(::write)
    }

    fun remove(id: String) = synchronized(lock) { write(read().filter { it.id != id }) }

    fun clear() = synchronized(lock) { file.delete(); Unit }

    /** 改小上限时删掉最早的几条。 */
    fun trim(limit: Int) = synchronized(lock) {
        val items = read()
        val kept = ClipboardHistory.trimmed(items, limit)
        if (kept.size != items.size) write(kept)
    }

    private fun read(): List<ClipItem> = if (file.exists()) ClipboardHistory.decode(runCatching { file.readText() }.getOrNull()) else emptyList()

    private fun write(items: List<ClipItem>) {
        if (items.isEmpty()) {
            file.delete()
            return
        }
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(ClipboardHistory.encode(items))
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }
}
