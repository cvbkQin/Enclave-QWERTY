package cn.enclavekb.enclave.settings

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/**
 * 设置（对应 iOS 的 `Shared/Settings.swift` 里的 EnclaveSettings）。
 *
 * 存法和 iOS 一样：整份设置是一个 JSON 对象，存在键 `settings.v1` 下，字段名、取值、默认值都照 iOS。
 * 安卓还用不到的字段（AI 接口、风格……）原样留在 [json] 里，备份恢复时不丢，iOS ⇄ 安卓来回倒也不丢。
 * 纯 Kotlin，单元测试在 JVM 上跑。
 */
data class EnclaveSettings(val json: JsonObject = JsonObject(emptyMap())) {

    // 键盘
    val inputLanguage: InputLanguage get() = enumValue("inputLanguage", InputLanguage.entries, InputLanguage.CHINESE)
    val keyboardLayout: KeyboardLayout get() = enumValue("keyboardLayout", KeyboardLayout.entries, KeyboardLayout.QWERTY)
    val pinyinDisplay: PinyinDisplay get() = enumValue("pinyinDisplay", PinyinDisplay.entries, PinyinDisplay.ROW)
    val traditionalOutput: Boolean get() = bool("traditionalOutput", false)
    val keyHaptics: Boolean get() = bool("keyHaptics", true)
    val keyPopup: Boolean get() = bool("keyPopup", true)
    val keySound: Boolean get() = bool("keySound", true)
    val autoCapitalize: Boolean get() = bool("autoCapitalize", true)
    val fuzzyPinyin: Set<FuzzyPinyin>
        get() = (json["fuzzyPinyin"] as? JsonArray).orEmpty()
            .mapNotNull { e -> FuzzyPinyin.entries.firstOrNull { it.raw == (e as? JsonPrimitive)?.contentOrNull } }.toSet()
    val doublePinyin: DoublePinyin? get() = DoublePinyin.entries.firstOrNull { it.raw == string("doublePinyin") }
    val doublePinyinHintMode: DoublePinyinHintMode
        get() = enumValue("doublePinyinHintMode", DoublePinyinHintMode.entries, DoublePinyinHintMode.FIXED)
    val doublePinyinMixFull: Boolean get() = bool("doublePinyinMixFull", false)
    val quickPunctSide: Side get() = enumValue("quickPunctSide", Side.entries, Side.RIGHT)
    val appearance: Appearance get() = enumValue("appearance", Appearance.entries, Appearance.SYSTEM)

    fun with(key: String, value: Any?): EnclaveSettings {
        val map = json.toMutableMap()
        val element = toJson(value)
        if (element == null) map.remove(key) else map[key] = element
        return EnclaveSettings(JsonObject(map))
    }

    fun with(key: String, value: RawValue?): EnclaveSettings = with(key, value?.raw)

    fun withFuzzy(groups: Set<FuzzyPinyin>): EnclaveSettings =
        with("fuzzyPinyin", JsonArray(FuzzyPinyin.entries.filter { it in groups }.map { JsonPrimitive(it.raw) }))

    fun encode(): String = JSON.encodeToString(JsonObject.serializer(), json)

    /** 没设过时为 null（:logic 的存储接口要分得清「没设」和「关」）。 */
    fun optBool(key: String): Boolean? = (json[key] as? JsonPrimitive)?.booleanOrNull

    private fun bool(key: String, default: Boolean) = (json[key] as? JsonPrimitive)?.booleanOrNull ?: default

    /** 字符串设置的原值，没设过是 null（键盘照 iOS 的默认值兜底）。 */
    fun string(key: String): String? = (json[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun <T : RawValue> enumValue(key: String, all: List<T>, default: T): T =
        string(key)?.let { raw -> all.firstOrNull { it.raw == raw } } ?: default

    companion object {
        const val KEY = "settings.v1"
        val JSON = Json { ignoreUnknownKeys = true; prettyPrint = false }

        /** 读不懂的（坏了、不是对象）当没有设置，和 iOS 一样用默认值。 */
        fun decode(text: String?): EnclaveSettings {
            if (text.isNullOrBlank()) return EnclaveSettings()
            val element = runCatching { JSON.parseToJsonElement(text) }.getOrNull()
            return EnclaveSettings(element as? JsonObject ?: JsonObject(emptyMap()))
        }

        fun toJson(value: Any?): JsonElement? = when (value) {
            null -> null
            is JsonElement -> if (value is JsonNull) null else value
            is Boolean -> JsonPrimitive(value)
            is Number -> JsonPrimitive(value)
            is String -> JsonPrimitive(value)
            is RawValue -> JsonPrimitive(value.raw)
            else -> error("不支持的设置值：$value")
        }
    }
}

/** 和 iOS 的 enum rawValue 一样的取值。 */
interface RawValue {
    val raw: String
}

enum class InputLanguage(override val raw: String) : RawValue { CHINESE("chinese"), ENGLISH_FIRST("englishFirst"), ENGLISH_ONLY("englishOnly") }

enum class KeyboardLayout(override val raw: String) : RawValue { QWERTY("qwerty"), NINE_KEY("nineKey") }

enum class PinyinDisplay(override val raw: String) : RawValue { ROW("row"), SIDE("side") }

enum class Appearance(override val raw: String) : RawValue { SYSTEM("system"), LIGHT("light"), DARK("dark") }

enum class Side(override val raw: String) : RawValue { LEFT("left"), RIGHT("right") }

enum class DoublePinyin(override val raw: String) : RawValue { FLYPY("flypy"), ZIRANMA("ziranma") }

enum class DoublePinyinHintMode(override val raw: String) : RawValue { OFF("off"), FIXED("fixed"), DYNAMIC("dynamic") }

enum class FuzzyPinyin(override val raw: String, val title: String) : RawValue {
    ZH("zh", "z = zh"), CH("ch", "c = ch"), SH("sh", "s = sh"), NL("nl", "n = l"), LR("lr", "l = r"), FH("fh", "f = h"),
    ANG("ang", "an = ang"), ENG("eng", "en = eng"), ING("ing", "in = ing"), IANG("iang", "ian = iang"), UANG("uang", "uan = uang"),
}
