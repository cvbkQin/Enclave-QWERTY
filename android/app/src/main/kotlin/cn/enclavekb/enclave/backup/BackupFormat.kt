package cn.enclavekb.enclave.backup

import cn.enclavekb.enclave.ai.AIHistoryEntry
import cn.enclavekb.enclave.settings.EnclaveSettings
import cn.enclavekb.enclave.words.CommonWord
import cn.enclavekb.enclave.words.KeyboardPhrase
import cn.enclavekb.enclave.words.str
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * .enclave 备份的格式和恢复规则，照 iOS 的 `App/Backup/Backup.swift`、`BackupMerge.swift`（格式版本 1）：
 * zip 包里 manifest.json + 每项一个文件，只有 Key 加密（keys.enc）。纯 Kotlin，读写存储在 [BackupService]。
 *
 * 学到的词（learned-words.txt）是 librime 用户词库导出的文本快照，和 iOS 同一个格式；导出、合并交给 [LearnedWords]，这里只读写文本。
 * AI 历史（ai-history.json）和 iOS 同一个格式（JSON 数组，时间是 1970 年起的秒）；接口 Key 加密放在 keys.enc（07-11 起安卓也导出、恢复）。
 */
enum class BackupItem(val raw: String, val fileName: String) {
    SETTINGS("settings", "settings.json"),
    STYLES("styles", "styles.json"),
    COMMON_WORDS("commonWords", "common-words.json"),
    LEARNED_WORDS("learnedWords", "learned-words.txt"),
    HISTORY("history", "ai-history.json"),
    ;

    companion object {
        fun of(raw: String) = entries.firstOrNull { it.raw == raw }
        val defaultOn = setOf(SETTINGS, STYLES, COMMON_WORDS, LEARNED_WORDS)
    }
}

enum class MergeMode { MERGE, REPLACE }

/** 现在的数据（导出时读、恢复后写回）。 */
data class BackupData(
    val settings: EnclaveSettings = EnclaveSettings(),
    /** iOS settingsDefaultsKeys 那些键现在的值（没设过的不放）。 */
    val defaults: Map<String, JsonElement> = emptyMap(),
    val commonWords: List<CommonWord> = emptyList(),
    val phrases: List<KeyboardPhrase> = emptyList(),
    /** iOS「我的预设」原样（安卓还没有）：没有时导出不带这一项，免得 iOS 恢复时把那边的预设清掉。 */
    val savedApis: JsonElement? = null,
    /** 接口 Key：账户名 → Key（安卓 07-8 之前一直是空的）。 */
    val keys: Map<String, String> = emptyMap(),
    /** 学到的词的快照（*.userdb.txt 的文本，没打过字是空字符串）；null 是没导出（没选这一项）。 */
    val learnedWords: String? = null,
    /** AI 历史（新的在前）；null 是没读（没选这一项、恢复时没选）。 */
    val history: List<AIHistoryEntry>? = null,
) {
    val hasStyles: Boolean get() = settings.json["styles"] is JsonArray
}

class BackupManifest(
    val format: Int,
    val app: String,
    val device: String,
    /** 导出时间，Unix 秒（iOS 写的是带小数的秒）。 */
    val exportedAt: Double,
    val counts: Map<String, Int>,
    val items: List<String>,
    val keys: KeyInfo?,
) {
    class KeyInfo(val count: Int, val salt: String, val iterations: Int)

    fun toJson(): JsonObject {
        val map = linkedMapOf<String, JsonElement>(
            "app" to JsonPrimitive(app),
            "counts" to JsonObject(counts.toSortedMap().mapValues { JsonPrimitive(it.value) }),
            "device" to JsonPrimitive(device),
            "exportedAt" to JsonPrimitive(exportedAt),
            "format" to JsonPrimitive(format),
            "items" to JsonArray(items.map(::JsonPrimitive)),
        )
        keys?.let {
            map["keys"] = JsonObject(
                linkedMapOf("count" to JsonPrimitive(it.count), "iterations" to JsonPrimitive(it.iterations), "salt" to JsonPrimitive(it.salt)),
            )
        }
        return JsonObject(map.toSortedMap())
    }

    companion object {
        const val CURRENT_FORMAT = 1

        fun fromJson(o: JsonObject): BackupManifest {
            fun req(key: String) = o[key] ?: throw BackupException(BackupError.DAMAGED)
            val keys = (o["keys"] as? JsonObject)?.let { k ->
                BackupManifest.KeyInfo(
                    count = k["count"]?.jsonPrimitive?.intOrNull ?: 0,
                    salt = k.str("salt") ?: throw BackupException(BackupError.DAMAGED),
                    iterations = k["iterations"]?.jsonPrimitive?.intOrNull ?: throw BackupException(BackupError.DAMAGED),
                )
            }
            return BackupManifest(
                format = req("format").jsonPrimitive.intOrNull ?: throw BackupException(BackupError.DAMAGED),
                app = req("app").jsonPrimitive.contentOrNull ?: "",
                device = req("device").jsonPrimitive.contentOrNull ?: "",
                exportedAt = req("exportedAt").jsonPrimitive.doubleOrNull ?: throw BackupException(BackupError.DAMAGED),
                counts = (req("counts") as? JsonObject)?.mapValues { it.value.jsonPrimitive.intOrNull ?: 0 } ?: emptyMap(),
                items = (req("items") as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull } ?: emptyList(),
                keys = keys,
            )
        }
    }
}

enum class BackupError {
    NOT_BACKUP, TOO_NEW, DAMAGED, WRONG_PASSWORD,
    /** 拼音词库打不开（还没部署好、或引擎同步失败），学到的词没能读写（iOS BackupError.learnedWords）。 */
    LEARNED_WORDS,
}

class BackupException(val error: BackupError) : Exception(error.name)

/** 打开的备份文件：读出来、校验过，还没恢复。 */
class BackupFile(val name: String, val manifest: BackupManifest, val files: Map<String, ByteArray>) {
    /** 文件里实际有的项目，按页面顺序。 */
    val items: List<BackupItem> get() = BackupItem.entries.filter { it.raw in manifest.items && files[it.fileName] != null }
    val keyCount: Int get() = if (files[BackupFormat.KEYS_FILE] == null) 0 else manifest.keys?.count ?: 0
    fun count(item: BackupItem): Int? = if (item == BackupItem.STYLES) null else manifest.counts[item.raw]
    val polishStyles: Int get() = manifest.counts["polishStyles"] ?: 0
    val answerStyles: Int get() = manifest.counts["answerStyles"] ?: 0
}

/** 恢复结果的一行：界面按 [kind] 和数字拼文字。 */
data class ReportRow(val kind: Kind, val added: Int = 0, val existing: Int = 0) {
    enum class Kind { LEARNED_WORDS, SETTINGS, POLISH_STYLES, ANSWER_STYLES, COMMON_WORDS, HISTORY, KEYS_RESTORED, KEYS_NOT_RESTORED, KEYS_UNSUPPORTED }
}

object BackupFormat {
    const val FILE_EXTENSION = "enclave"
    const val MANIFEST_FILE = "manifest.json"
    const val KEYS_FILE = "keys.enc"

    /**
     * 备份「设置」一项里除了 settings.v1 还带上的键（和 iOS BackupService.settingsDefaultsKeys 同一张表）。
     * 值：布尔；history.retentionDays 是整数；appLanguage 是字符串。
     */
    val settingsDefaultsKeys = listOf(
        "prediction.enabled", "prediction.english", "prediction.spaceChain", "emojiSuggestions.enabled",
        "correction.qwerty", "correction.nineKey", "touch.calibration.enabled", "pick.autoClose",
        "history.enabled", "history.retentionDays", "appLanguage",
        "commonWords.useTextReplacement", "commonWords.useContacts", "grammar.enabled",
    )

    /** 设置里属于「润色风格 · 问答风格」的几项：设置和风格分开备份、分开恢复。 */
    val styleKeys = listOf("styles", "selectedStyleID", "answerStyles", "selectedAnswerStyleID")

    private val pretty = Json { prettyPrint = true; prettyPrintIndent = "  " }

    /** AI 历史的读写：和 :ai 里存文件的规则一样（缺的可选项不写，非可选的默认值要写，iOS 解码要这些键）。 */
    private val historyJson = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }

    private fun encode(element: JsonElement) = pretty.encodeToString(JsonElement.serializer(), sorted(element)).toByteArray()

    /** 和 iOS 的 sortedKeys 一样按键排好，方便对比两边导出的文件。 */
    private fun sorted(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> JsonObject(element.toSortedMap().mapValues { sorted(it.value) })
        is JsonArray -> JsonArray(element.map(::sorted))
        else -> element
    }

    // MARK: 导出

    fun makeArchive(
        data: BackupData,
        items: Set<BackupItem>,
        keysPassword: String?,
        app: String,
        device: String,
        nowSeconds: Double,
        iterations: Int = BackupCrypto.ITERATIONS,
    ): ByteArray {
        val files = ArrayList<Pair<String, ByteArray>>()
        val counts = sortedMapOf<String, Int>()
        val written = ArrayList<BackupItem>()
        for (item in BackupItem.entries) {
            if (item !in items) continue
            when (item) {
                BackupItem.SETTINGS -> {
                    val settings = JsonObject(data.settings.json.filterKeys { it !in styleKeys })
                    val map = linkedMapOf<String, JsonElement>("defaults" to JsonObject(data.defaults), "settings" to settings)
                    data.savedApis?.let { map["savedAPIs"] = it }
                    files += item.fileName to encode(JsonObject(map))
                    counts[item.raw] = 1
                }
                BackupItem.STYLES -> {
                    if (!data.hasStyles) continue
                    val json = data.settings.json
                    fun styles(list: String, selected: String) = JsonObject(
                        buildMap {
                            put("list", json[list] as? JsonArray ?: JsonArray(emptyList()))
                            json[selected]?.let { put("selectedID", it) }
                        },
                    )
                    files += item.fileName to encode(
                        JsonObject(mapOf("answer" to styles("answerStyles", "selectedAnswerStyleID"), "polish" to styles("styles", "selectedStyleID"))),
                    )
                    counts["polishStyles"] = (json["styles"] as? JsonArray)?.size ?: 0
                    counts["answerStyles"] = (json["answerStyles"] as? JsonArray)?.size ?: 0
                }
                BackupItem.COMMON_WORDS -> {
                    val words = data.commonWords.filter { !it.isReadOnly }
                    files += item.fileName to encode(
                        JsonObject(
                            mapOf(
                                "keyboardPhrases" to KeyboardPhrase.listToJson(data.phrases),
                                "keyboardTexts" to JsonArray(data.phrases.map { JsonPrimitive(it.text) }),
                                "words" to CommonWord.listToJson(words),
                            ),
                        ),
                    )
                    counts[item.raw] = words.size
                }
                BackupItem.LEARNED_WORDS -> {
                    val snapshot = data.learnedWords ?: continue
                    files += item.fileName to snapshot.toByteArray()
                    counts[item.raw] = learnedCount(snapshot)
                }
                BackupItem.HISTORY -> {
                    val entries = data.history ?: continue
                    files += item.fileName to encode(historyJson.encodeToJsonElement(AIHistoryEntry.listSerializer, entries))
                    counts[item.raw] = entries.size
                }
            }
            written += item
        }
        var keyInfo: BackupManifest.KeyInfo? = null
        val keys = data.keys.filterValues { it.isNotEmpty() }
        if (!keysPassword.isNullOrEmpty() && keys.isNotEmpty()) {
            val plain = Json.encodeToString(JsonObject.serializer(), JsonObject(keys.mapValues { JsonPrimitive(it.value) })).toByteArray()
            val sealed = BackupCrypto.seal(plain, keysPassword, iterations)
            files += KEYS_FILE to sealed.data
            keyInfo = BackupManifest.KeyInfo(keys.size, Base64.getEncoder().encodeToString(sealed.salt), sealed.iterations)
        }
        val manifest = BackupManifest(BackupManifest.CURRENT_FORMAT, app, device, nowSeconds, counts, written.map { it.raw }, keyInfo)
        files.add(0, MANIFEST_FILE to encode(manifest.toJson()))
        return BackupArchive.write(files)
    }

    // MARK: 打开

    fun open(bytes: ByteArray, name: String): BackupFile {
        val files = try {
            BackupArchive.read(bytes)
        } catch (_: BackupArchive.Error) {
            throw BackupException(BackupError.NOT_BACKUP)
        }
        val manifestData = files[MANIFEST_FILE] ?: throw BackupException(BackupError.NOT_BACKUP)
        val obj = runCatching { Json.parseToJsonElement(manifestData.decodeToString()) as JsonObject }.getOrNull()
            ?: throw BackupException(BackupError.DAMAGED)
        val manifest = BackupManifest.fromJson(obj)
        if (manifest.format > BackupManifest.CURRENT_FORMAT) throw BackupException(BackupError.TOO_NEW)
        return BackupFile(name.substringBeforeLast('.'), manifest, files)
    }

    /** 密码对的话解出 Key（账户名 → Key），不对返回 null。 */
    fun decryptKeys(file: BackupFile, password: String): Map<String, String>? {
        val info = file.manifest.keys ?: return null
        val data = file.files[KEYS_FILE] ?: return null
        val salt = runCatching { Base64.getDecoder().decode(info.salt) }.getOrNull() ?: return null
        val plain = BackupCrypto.open(BackupCrypto.Sealed(data, salt, info.iterations), password) ?: return null
        val obj = runCatching { Json.parseToJsonElement(plain.decodeToString()) as JsonObject }.getOrNull() ?: return null
        return obj.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }.toMap()
    }

    // MARK: 恢复

    /**
     * [learnedWords]：要合并进拼音词库的学到的词（备份里的快照文本），没选这一项时为 null。
     * 这一步要引擎来做，由 [BackupService.restore] 在写回别的数据之前做，再把结果行加到 [report] 最前面。
     */
    class RestoreResult(val data: BackupData, val report: List<ReportRow>, val keysRestored: Boolean?, val learnedWords: String? = null)

    /**
     * 恢复选中的几项（iOS BackupService.restore 第 4–8 步）。先把要用的内容全部读出来、校验过，再拼新数据；
     * 内容坏了抛 DAMAGED，密码错了抛 WRONG_PASSWORD，这时 [current] 一点没动。
     * [keyAccountsSupported]：安卓能存的 Key 账户（润色、问答、语音；空集合表示这台机器存不了 Key）。「我的配置」的账户按恢复后的列表另算。
     */
    fun restore(
        file: BackupFile,
        items: Set<BackupItem>,
        keysPassword: String?,
        mode: MergeMode,
        current: BackupData,
        keyAccountsSupported: Set<String> = emptySet(),
    ): RestoreResult {
        fun json(item: BackupItem): JsonObject {
            val bytes = file.files[item.fileName] ?: throw BackupException(BackupError.DAMAGED)
            return runCatching { Json.parseToJsonElement(bytes.decodeToString()) as JsonObject }.getOrNull()
                ?: throw BackupException(BackupError.DAMAGED)
        }
        val settingsObj = if (BackupItem.SETTINGS in items) json(BackupItem.SETTINGS) else null
        val stylesObj = if (BackupItem.STYLES in items) json(BackupItem.STYLES) else null
        val wordsObj = if (BackupItem.COMMON_WORDS in items) json(BackupItem.COMMON_WORDS) else null
        val learned = if (BackupItem.LEARNED_WORDS in items && BackupItem.LEARNED_WORDS in file.items) {
            file.files[BackupItem.LEARNED_WORDS.fileName]!!.decodeToString()
        } else null
        val history = if (BackupItem.HISTORY in items && BackupItem.HISTORY in file.items) {
            runCatching { historyJson.decodeFromString(AIHistoryEntry.listSerializer, file.files[BackupItem.HISTORY.fileName]!!.decodeToString()) }
                .getOrElse { throw BackupException(BackupError.DAMAGED) }
        } else null
        var keys: Map<String, String>? = null
        if (keysPassword != null && file.keyCount > 0) {
            keys = decryptKeys(file, keysPassword) ?: throw BackupException(BackupError.WRONG_PASSWORD)
        }

        val report = ArrayList<ReportRow>()
        var data = current

        // 设置：总是直接用备份里的，风格那几项留现有的。
        if (settingsObj != null) {
            (settingsObj["settings"] as? JsonObject)?.let { backup ->
                val merged = backup.filterKeys { it !in styleKeys }.toMutableMap()
                for (key in styleKeys) current.settings.json[key]?.let { merged[key] = it }
                data = data.copy(settings = EnclaveSettings(JsonObject(merged)))
            }
            (settingsObj["defaults"] as? JsonObject)?.let { defaults ->
                data = data.copy(defaults = defaults.filterKeys { it in settingsDefaultsKeys })
            }
            settingsObj["savedAPIs"]?.let { data = data.copy(savedApis = it) }
            report += ReportRow(ReportRow.Kind.SETTINGS)
        }

        // 风格。
        if (stylesObj != null) {
            var json = data.settings.json
            for ((part, listKey, selectedKey, kind) in listOf(
                StyleSlot("polish", "styles", "selectedStyleID", ReportRow.Kind.POLISH_STYLES),
                StyleSlot("answer", "answerStyles", "selectedAnswerStyleID", ReportRow.Kind.ANSWER_STYLES),
            )) {
                val backup = stylesObj[part] as? JsonObject ?: continue
                val result = mergeStyles(
                    current = Styles((json[listKey] as? JsonArray).orEmpty().mapNotNull(Style::from), (json[selectedKey] as? JsonPrimitive)?.contentOrNull),
                    backup = Styles((backup["list"] as? JsonArray).orEmpty().mapNotNull(Style::from), backup.str("selectedID")),
                    mode = mode,
                )
                val map = json.toMutableMap()
                map[listKey] = JsonArray(result.styles.list.map { it.toJson() })
                if (result.styles.selectedID != null) map[selectedKey] = JsonPrimitive(result.styles.selectedID) else map.remove(selectedKey)
                json = JsonObject(map)
                report += ReportRow(kind, added = result.added)
            }
            data = data.copy(settings = EnclaveSettings(json))
        }

        // 常用词和键盘常用语。新备份带标题和简码（keyboardPhrases）；老备份只有内容（keyboardTexts）。
        if (wordsObj != null) {
            val result = mergeWords(current.commonWords, CommonWord.listFromJson(wordsObj["words"]), mode)
            val backupPhrases = (wordsObj["keyboardPhrases"] as? JsonArray)?.let(KeyboardPhrase::listFromJson)
                ?: (wordsObj["keyboardTexts"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.let(::KeyboardPhrase) }
            val phrases = if (mode == MergeMode.REPLACE) KeyboardPhrase.merged(backupPhrases) else KeyboardPhrase.merged(current.phrases + backupPhrases)
            data = data.copy(commonWords = result.words, phrases = phrases)
            report += ReportRow(ReportRow.Kind.COMMON_WORDS, added = result.added, existing = result.existing)
        }

        // AI 历史：合并是按 id 加上没有的，替换是直接用备份里的；都按时间新的在前（iOS BackupMerge.history）。
        if (history != null) {
            val result = mergeHistory(current.history.orEmpty(), history, mode)
            data = data.copy(history = result.entries)
            report += ReportRow(ReportRow.Kind.HISTORY, added = result.added)
        }

        // Key：只给安卓能存的账户，加上恢复完以后「我的配置」里每条的 Key（iOS keyAccounts(savedAPIs:) 也是按恢复后的列表算）。
        var keysRestored: Boolean? = null
        if (file.keyCount > 0) {
            if (keys != null) {
                val accounts = keyAccountsSupported + savedKeyAccounts(data.savedApis)
                val usable = keys.filterKeys { it in accounts }
                if (keyAccountsSupported.isEmpty()) {
                    report += ReportRow(ReportRow.Kind.KEYS_UNSUPPORTED, added = keys.size)
                    keysRestored = false
                } else {
                    data = data.copy(keys = data.keys + usable)
                    report += ReportRow(ReportRow.Kind.KEYS_RESTORED, added = usable.size)
                    keysRestored = true
                }
            } else {
                report += ReportRow(ReportRow.Kind.KEYS_NOT_RESTORED)
                keysRestored = false
            }
        }
        return RestoreResult(data, report, keysRestored, learned)
    }

    /**
     * 恢复了「我的配置」（restored 不为 null）以后，现在有、恢复后没了的那几条的 Key 账户：要删掉，不留没人用的 Key
     * （iOS restore 里 `old.deleteKey()`）。
     */
    fun droppedSavedKeyAccounts(current: JsonElement?, restored: JsonElement?): Set<String> =
        if (restored == null) emptySet() else savedKeyAccounts(current) - savedKeyAccounts(restored)

    /** 「我的配置」每条的 Key 账户（apiKey.saved.<id>），和 iOS 同名。 */
    fun savedKeyAccounts(savedApis: JsonElement?): Set<String> =
        (savedApis as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.str("id")?.let { id -> "apiKey.saved.$id" } }.toSet()

    /** 学到的词的快照（librime 的 *.userdb.txt）里有几个词：去掉 # 开头的元数据和删掉的（c 为负）。和 iOS BackupMerge.learnedCount 一样。 */
    fun learnedCount(snapshot: String): Int = snapshot.split('\n').count { line ->
        if (line.startsWith("#")) return@count false
        val fields = line.split('\t').filter { it.isNotEmpty() }
        fields.size >= 3 && fields[2].split(' ').none { it.startsWith("c=-") }
    }

    private data class StyleSlot(val part: String, val list: String, val selected: String, val kind: ReportRow.Kind)

    // MARK: 合并规则（iOS BackupMerge）

    data class Style(val id: String, val name: String, val prompt: String, val raw: JsonObject) {
        fun toJson(): JsonObject = JsonObject(raw + mapOf("id" to JsonPrimitive(id), "name" to JsonPrimitive(name), "prompt" to JsonPrimitive(prompt)))

        companion object {
            fun from(e: JsonElement): Style? {
                val o = e as? JsonObject ?: return null
                return Style(o.str("id") ?: return null, o.str("name") ?: return null, o.str("prompt") ?: "", o)
            }
        }
    }

    data class Styles(val list: List<Style>, val selectedID: String?)
    data class StylesResult(val styles: Styles, val added: Int)

    /** 合并：同名的用备份里的提示词、id 留现有的；没有的加在后面。替换：直接用备份里的。 */
    fun mergeStyles(current: Styles, backup: Styles, mode: MergeMode): StylesResult {
        if (mode == MergeMode.REPLACE) {
            val selected = backup.selectedID?.takeIf { id -> backup.list.any { it.id == id } }
            return StylesResult(Styles(backup.list, selected), backup.list.size)
        }
        val list = current.list.toMutableList()
        var added = 0
        var selected = current.selectedID
        for (item in backup.list) {
            val index = list.indexOfFirst { it.name == item.name }
            if (index >= 0) {
                list[index] = list[index].copy(prompt = item.prompt)
                if (backup.selectedID == item.id) selected = list[index].id
            } else {
                list += item
                added++
                if (backup.selectedID == item.id) selected = item.id
            }
        }
        return StylesResult(Styles(list, selected), added)
    }

    data class HistoryResult(val entries: List<AIHistoryEntry>, val added: Int)

    fun mergeHistory(current: List<AIHistoryEntry>, backup: List<AIHistoryEntry>, mode: MergeMode): HistoryResult {
        if (mode == MergeMode.REPLACE) return HistoryResult(backup.sortedByDescending { it.date }, backup.size)
        val ids = current.map { it.id }.toSet()
        val new = backup.filter { it.id !in ids }
        return HistoryResult((current + new).sortedByDescending { it.date }, new.size)
    }

    data class WordsResult(val words: List<CommonWord>, val added: Int, val existing: Int)

    /** 常用词：同样的字算同一个词（拼音、简码以现有的为准）；系统来源的不带。 */
    fun mergeWords(current: List<CommonWord>, backup: List<CommonWord>, mode: MergeMode): WordsResult {
        val incoming = backup.filter { !it.isReadOnly }
        if (mode == MergeMode.REPLACE) return WordsResult(incoming, incoming.size, 0)
        val words = current.toMutableList()
        val seen = current.map { it.text }.toMutableSet()
        var added = 0
        var existing = 0
        for (word in incoming) {
            if (word.text in seen) existing++ else { words += word; seen += word.text; added++ }
        }
        return WordsResult(words, added, existing)
    }
}
