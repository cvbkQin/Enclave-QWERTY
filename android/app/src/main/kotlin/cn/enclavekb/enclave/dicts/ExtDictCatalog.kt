package cn.enclavekb.enclave.dicts

import cn.enclavekb.enclave.words.str
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/**
 * 在线词库清单 enclavekb.cn/dicts/catalog.json（iOS `App/ExtDicts.swift` 的 ExtDictCatalog）。
 * 读不懂的条目（以后加的新许可等）只跳过那一条。纯 Kotlin。
 */
data class ExtDictCatalog(
    val dicts: List<Item>,
    val grammar: Grammar? = null,
    val builtinUpdates: List<BuiltinUpdate> = emptyList(),
    /** 二级页（game、gongye）的名字和页底灰字（T109）。 */
    val families: Map<String, Family> = emptyMap(),
    /** 只收了游戏名、没有单独词库的游戏（游戏词库页搜索的第二组，iOS GameTitle）。 */
    val gameTitles: List<GameTitle> = emptyList(),
) {
    /** 同 ID 的名称、许可、下载地址和摘要始终取自同一条。无地址的占位项不遮住可下载项。 */
    val effectiveItems: List<Item> by lazy {
        dicts.groupBy { it.id }.values.map { rows -> rows.firstOrNull { it.downloadable } ?: rows.first() }
    }

    fun itemFor(id: String) = effectiveItems.firstOrNull { it.id == id }

    data class Family(val name: Text, val note: Text?)

    data class GameTitle(val name: String, val platform: String)

    /** 三种语言的文字；缺的用中文。 */
    data class Text(val zh: String, val en: String? = null, val ja: String? = null) {
        fun value(lang: String) = when (lang) {
            "en" -> en ?: zh
            "ja" -> ja ?: zh
            else -> zh
        }
    }

    data class Item(
        val id: String,
        val name: Text,
        val summary: Text?,
        val license: License,
        val entries: Int,
        val size: Long,
        val version: String,
        val sha256: String?,
        val url: String?,
        val group: String?,
        /** 收进二级页的（game、gongye）：同一个 family 在首页合成一行。 */
        val family: String? = null,
        /** 游戏词库页的分类：hot、general、mobile、pc、steam、console、retro。 */
        val platform: String? = null,
        /** 搜索用的简称和合进来的游戏名。 */
        val aliases: List<String> = emptyList(),
        /** 热门里的游戏在哪些平台上玩（第二行先写「手机、电脑」）。 */
        val platforms: List<String> = emptyList(),
    ) {
        /** 服务器上还是 T109 以前的清单（没有 group、family）时按 id 和许可猜（照 iOS）。 */
        val downloadable: Boolean get() = !url.isNullOrBlank() && runCatching { resolve(url) }.getOrNull() != null
        private val isLegacy get() = group == null && family == null

        val section: DictSection
            get() {
                if (!isLegacy) return DictSection.of(group)
                if (familyId == "gongye" || id in setOf("medical", "law", "yaoxie", "huaxue")) return DictSection.INDUSTRY
                if (id in setOf("renwu", "daka")) return DictSection.POP
                return if (familyId == "game") DictSection.GAME else DictSection.COMMON
            }

        val familyId: String?
            get() {
                if (!isLegacy) return family
                if (id.startsWith("gongye_")) return "gongye"
                return if (license == License.OWN && id != "daka") "game" else null
            }
    }

    data class BuiltinUpdate(val id: String, val entries: Int, val size: Long, val version: String, val sha256: String?, val url: String?)

    data class Grammar(val version: String, val size: Long?, val sha256: String?, val urls: Map<String, String>)

    companion object {
        const val BASE_URL = "https://enclavekb.cn/dicts/"
        const val CATALOG_URL = BASE_URL + "catalog.json"

        fun parse(text: String): ExtDictCatalog? {
            val root = runCatching { Json.parseToJsonElement(text) as JsonObject }.getOrNull() ?: return null
            val dicts = (root["dicts"] as? JsonArray ?: return null).mapNotNull { runCatching { item(it) }.getOrNull() }
            val grammar = (root["grammar"] as? JsonObject)?.let { g ->
                runCatching {
                    Grammar(
                        version = g.str("version")!!,
                        size = (g["size"] as? JsonPrimitive)?.longOrNull,
                        sha256 = g.str("sha256"),
                        urls = (g["urls"] as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }?.toMap().orEmpty(),
                    )
                }.getOrNull()
            }
            val updates = (root["builtinUpdates"] as? JsonArray).orEmpty().mapNotNull { e ->
                runCatching {
                    val o = e as JsonObject
                    BuiltinUpdate(o.str("id")!!, o.int("entries"), o.long("size"), o.str("version")!!, o.str("sha256"), o.str("url"))
                }.getOrNull()
            }
            val families = (root["families"] as? JsonObject).orEmpty().mapNotNull { (k, v) ->
                val o = v as? JsonObject ?: return@mapNotNull null
                text(o["name"])?.let { k to Family(it, text(o["note"])) }
            }.toMap()
            val titles = (root["gameTitles"] as? JsonArray).orEmpty().mapNotNull { e ->
                val o = e as? JsonObject ?: return@mapNotNull null
                GameTitle(o.str("name") ?: return@mapNotNull null, o.str("platform") ?: "")
            }
            return ExtDictCatalog(dicts, grammar, updates, families, titles)
        }

        private fun item(e: JsonElement): Item {
            val o = e as JsonObject
            return Item(
                id = o.str("id")!!,
                name = text(o["name"])!!,
                summary = text(o["summary"]),
                license = License.of(o.str("license"))!!,
                entries = o.int("entries"),
                size = o.long("size"),
                version = o.str("version") ?: "",
                sha256 = o.str("sha256"),
                url = o.str("url"),
                group = o.str("group"),
                family = o.str("family"),
                platform = o.str("platform"),
                aliases = (o["aliases"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
                platforms = (o["platforms"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
            )
        }

        private fun text(e: JsonElement?): Text? {
            val o = e as? JsonObject ?: return null
            return Text(o.str("zh") ?: return null, o.str("en"), o.str("ja"))
        }

        private fun JsonObject.int(key: String) = (this[key] as? JsonPrimitive)?.intOrNull ?: error("缺 $key")
        private fun JsonObject.long(key: String) = (this[key] as? JsonPrimitive)?.longOrNull ?: error("缺 $key")

        /** 相对地址按清单所在目录解析。 */
        fun resolve(url: String?): String? {
            if (url.isNullOrEmpty()) return null
            return java.net.URI(BASE_URL).resolve(url).toString()
        }

        /** 服务器拉不到时用的（和 iOS 的 fallback 一样）。 */
        val fallback = ExtDictCatalog(
            listOf(
                Item("baike", Text("百科词库", "Wikipedia", "ウィキペディア辞書"), Text("人名、地名、作品、游戏角色", "People, places, works and game characters", "人名、地名、作品、ゲームキャラクター"), License.WIKI, 200_000, 5_467_811, "", null, null, null),
                Item("medical", Text("医学", "Medicine", "医学"), null, License.THUOCL, 18_749, 621_167, "2026-10-31", null, "ext_medical.dict.yaml", "industry"),
                Item("law", Text("法律", "Law", "法律"), null, License.THUOCL, 9_896, 586_974, "2026-10-31", null, "ext_law.dict.yaml", "industry"),
                Item("poem", Text("诗词", "Poetry", "詩詞"), null, License.THUOCL, 13_703, 633_781, "2026-10-31", null, "ext_poem.dict.yaml", null),
                Item("lishimingren", Text("历史名人", "Historical figures", "歴史上の人物"), null, License.THUOCL, 13_654, 305_860, "2026-10-31", null, "ext_lishimingren.dict.yaml", null),
            ),
        )
    }
}

/** 来源和许可（iOS ExtDict.License）：决定署名文字。 */
enum class License(val raw: String) {
    OWN("own"), THUOCL("thuocl"), WIKI("wiki"), WIKIDATA("wikidata"), OSM("osm"), GOV("gov");

    companion object {
        fun of(raw: String?) = entries.firstOrNull { it.raw == raw }
    }
}
