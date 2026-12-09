package cn.enclavekb.enclave.words

import java.util.UUID
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * 常用词（对应 iOS `Shared/CommonWords.swift` 的 CommonWord）。JSON 字段和 iOS 一样：id（大写 UUID）、text、pinyin、shortcut、source。
 * 纯 Kotlin。
 */
data class CommonWord(
    val text: String,
    val pinyin: String,
    val shortcut: String = "",
    val source: String = SOURCE_MANUAL,
    val id: String = newId(),
) {
    /** 系统「文本替换」、通讯录来的只读，不备份（安卓没有这两种来源，从 iOS 备份里读到也跳过）。 */
    val isReadOnly: Boolean get() = source == "textReplacement" || source == "contact"

    /** 键盘里能打出这个词的编码：全拼，有简码时再加简码（iOS CommonWord.codes）。 */
    val codes: List<String> get() = listOf(normalizeCode(pinyin), normalizeCode(shortcut)).filter { it.isNotEmpty() }

    fun toJson() = JsonObject(
        mapOf(
            "id" to JsonPrimitive(id), "text" to JsonPrimitive(text), "pinyin" to JsonPrimitive(pinyin),
            "shortcut" to JsonPrimitive(shortcut), "source" to JsonPrimitive(source),
        ),
    )

    companion object {
        const val SOURCE_MANUAL = "manual"
        const val SOURCE_IMPORTED = "imported"

        fun newId(): String = UUID.randomUUID().toString().uppercase()

        fun fromJson(element: JsonElement): CommonWord? {
            val o = element as? JsonObject ?: return null
            val text = o.str("text") ?: return null
            return CommonWord(
                text = text,
                pinyin = o.str("pinyin") ?: "",
                shortcut = o.str("shortcut") ?: "",
                source = o.str("source") ?: SOURCE_MANUAL,
                id = o.str("id") ?: newId(),
            )
        }

        fun listFromJson(element: JsonElement?): List<CommonWord> = (element as? JsonArray).orEmpty().mapNotNull(::fromJson)

        fun listToJson(words: List<CommonWord>) = JsonArray(words.map { it.toJson() })

        /** 编码只留小写字母，ü 写成 v（iOS CommonWordStore.normalizeCode）。 */
        fun normalizeCode(code: String): String = code.lowercase().replace("ü", "v").filter { it in 'a'..'z' }
    }
}

/** 键盘常用语（iOS 的 KeyboardPhrase）：内容是身份，标题、简码可空。 */
data class KeyboardPhrase(val text: String, val title: String = "", val shortcut: String = "") {
    val displayTitle: String? get() = title.trim().ifEmpty { null }

    fun toJson() = JsonObject(mapOf("title" to JsonPrimitive(title), "text" to JsonPrimitive(text), "shortcut" to JsonPrimitive(shortcut)))

    companion object {
        /** 标题最多 10 个字（iOS 的 prefix(10) 按「字」数，emoji、带声调的组合字都算一个），保存时截；不把一个 emoji 截成半个。 */
        const val TITLE_LIMIT = 10

        fun clipTitle(title: String): String {
            val trimmed = title.trim()
            val chars = java.text.BreakIterator.getCharacterInstance()
            chars.setText(trimmed)
            var end = 0
            repeat(TITLE_LIMIT) {
                val next = chars.next()
                if (next == java.text.BreakIterator.DONE) return trimmed
                end = next
            }
            return trimmed.substring(0, end)
        }

        fun fromJson(element: JsonElement): KeyboardPhrase? {
            val o = element as? JsonObject ?: return null
            val text = o.str("text") ?: return null
            return KeyboardPhrase(text = text, title = o.str("title") ?: "", shortcut = o.str("shortcut") ?: "")
        }

        fun listFromJson(element: JsonElement?): List<KeyboardPhrase> = (element as? JsonArray).orEmpty().mapNotNull(::fromJson)

        fun listToJson(list: List<KeyboardPhrase>) = JsonArray(list.map { it.toJson() })

        /** 内容相同的合并成一条：留先出现那条的位置，标题、简码哪条填了用哪条（iOS KeyboardPhrase.merged）。 */
        fun merged(phrases: List<KeyboardPhrase>): List<KeyboardPhrase> {
            val result = ArrayList<KeyboardPhrase>()
            val index = HashMap<String, Int>()
            for (phrase in phrases) {
                if (phrase.text.isEmpty()) continue
                val at = index[phrase.text]
                if (at != null) {
                    var existing = result[at]
                    if (existing.displayTitle == null) existing = existing.copy(title = phrase.title)
                    if (existing.shortcut.isEmpty()) existing = existing.copy(shortcut = phrase.shortcut)
                    result[at] = existing
                } else {
                    index[phrase.text] = result.size
                    result.add(phrase)
                }
            }
            return result
        }
    }
}

internal fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

internal fun JsonElement.stringOrNull(): String? = runCatching { jsonPrimitive.contentOrNull }.getOrNull()
