package cn.enclavekb.enclave.dicts

import java.time.Instant
import java.time.ZoneId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/**
 * 自动更新（或者手动「检查更新」）换过的词库（iOS DictAutoUpdate.Recent，design/android-对齐/词库更新标签 HD1–HD3）：
 * 热门词库页顶上的浅绿提示「12月9日自动更新了 成语、医学」，点开看每个多了多少词；这些行标「刚更新」。
 * 存进设置（关掉 App 再打开还在），离开热门词库页时清掉。纯 Kotlin，单元测试用。
 */
data class RecentUpdate(val date: Long, val items: List<Item>) {
    /**
     * 一个词库：name 是下载时的名字（显示时内置的、清单里还有的按 App 语言重新取，这个只在取不到时用），
     * added 是多了多少词（新的减旧的，可能是负数），builtin 是内置词库的服务器新版。
     */
    data class Item(val id: String, val name: String, val version: String, val added: Int, val builtin: Boolean)

    val ids: Set<String> get() = items.mapTo(HashSet()) { it.id }

    fun encode(): String = Json.encodeToString(
        JsonObject.serializer(),
        JsonObject(
            mapOf(
                "date" to JsonPrimitive(date),
                "items" to JsonArray(
                    items.map {
                        JsonObject(
                            mapOf(
                                "id" to JsonPrimitive(it.id), "name" to JsonPrimitive(it.name), "version" to JsonPrimitive(it.version),
                                "added" to JsonPrimitive(it.added), "builtin" to JsonPrimitive(it.builtin),
                            ),
                        )
                    },
                ),
            ),
        ),
    )

    companion object {
        fun decode(text: String?): RecentUpdate? {
            if (text.isNullOrEmpty()) return null
            return runCatching {
                val o = Json.parseToJsonElement(text) as JsonObject
                val items = (o["items"] as JsonArray).mapNotNull { e ->
                    val i = e as? JsonObject ?: return@mapNotNull null
                    fun s(k: String) = (i[k] as? JsonPrimitive)?.contentOrNull
                    Item(
                        s("id") ?: return@mapNotNull null, s("name").orEmpty(), s("version").orEmpty(),
                        (i["added"] as? JsonPrimitive)?.intOrNull ?: 0, (i["builtin"] as? JsonPrimitive)?.booleanOrNull ?: false,
                    )
                }
                RecentUpdate((o["date"] as JsonPrimitive).longOrNull!!, items).takeIf { items.isNotEmpty() }
            }.getOrNull()
        }

        /**
         * 这次下好的并进提示（iOS DictAutoUpdate.perform）：同一天又更新了几个，并进同一条，同一个词库换成新版本、词数加起来；
         * 上一条不是今天的就换掉。这次一个都没下成就不动。
         */
        fun merge(previous: RecentUpdate?, items: List<Item>, now: Long, zone: ZoneId = ZoneId.systemDefault()): RecentUpdate? {
            if (items.isEmpty()) return previous
            val day = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
            val merged = previous?.takeIf { Instant.ofEpochMilli(it.date).atZone(zone).toLocalDate() == day }?.items?.toMutableList() ?: mutableListOf()
            for (item in items) {
                val index = merged.indexOfFirst { it.id == item.id }
                if (index >= 0) merged[index] = merged[index].copy(version = item.version, added = merged[index].added + item.added)
                else merged += item
            }
            return RecentUpdate(now, merged)
        }
    }
}
