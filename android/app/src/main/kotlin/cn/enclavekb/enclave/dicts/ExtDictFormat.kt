package cn.enclavekb.enclave.dicts

import java.text.Normalizer
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * 扩展词库的文件格式（照 iOS `Shared/ExtDictFormat.swift`）：读细胞词库（.scel）和 Rime 词库（.dict.yaml），
 * 统一写成 Rime 词库，部署时接进 enclave.dict.yaml 的 import_tables。全在本机做，不联网。纯 Kotlin。
 */
object ExtDictFormat {
    data class Entry(val word: String, val code: String, val weight: Int)
    data class Parsed(val title: String?, val entries: List<Entry>)

    class ParseError(val kind: Kind) : Exception(kind.name) {
        enum class Kind { UNSUPPORTED, EMPTY }
    }

    fun parse(data: ByteArray, fileName: String): Parsed {
        val lower = fileName.lowercase()
        val parsed = when {
            lower.endsWith(".scel") -> parseScel(data)
            lower.endsWith(".dict.yaml") || lower.endsWith(".yaml") || lower.endsWith(".txt") -> {
                val text = runCatching { Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(data)).toString() }.getOrNull()
                    ?: throw ParseError(ParseError.Kind.UNSUPPORTED)
                Parsed(null, parseRime(text))
            }
            else -> throw ParseError(ParseError.Kind.UNSUPPORTED)
        }
        if (parsed.entries.isEmpty()) throw ParseError(ParseError.Kind.EMPTY)
        return parsed
    }

    // MARK: 细胞词库（.scel）

    fun parseScel(bytes: ByteArray): Parsed {
        val pinyinStart = 0x1540
        val wordStart = 0x2628
        if (bytes.size <= wordStart || bytes[0] != 0x40.toByte() || bytes[1] != 0x15.toByte() || bytes[2] != 0.toByte() || bytes[3] != 0.toByte()) {
            throw ParseError(ParseError.Kind.UNSUPPORTED)
        }
        fun u16(offset: Int): Int? = if (offset >= 0 && offset + 1 < bytes.size) (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8) else null
        fun utf16(offset: Int, length: Int): String? {
            if (length < 0 || offset + length > bytes.size || length % 2 != 0) return null
            return String(bytes, offset, length, Charsets.UTF_16LE)
        }
        val title = utf16(0x130, 0x338 - 0x130)?.split('\u0000')?.firstOrNull()?.trim()

        val syllables = HashMap<Int, String>()
        var offset = pinyinStart + 4
        val syllableCount = u16(pinyinStart) ?: 0
        while (syllables.size < syllableCount && offset < wordStart) {
            val index = u16(offset) ?: break
            val length = u16(offset + 2) ?: break
            val text = utf16(offset + 4, length) ?: break
            syllables[index] = text
            offset += 4 + length
        }
        if (syllables.isEmpty()) throw ParseError(ParseError.Kind.UNSUPPORTED)

        data class Raw(val word: String, val code: String, val freq: Int)
        val raw = ArrayList<Raw>()
        offset = wordStart
        while (true) {
            val same = u16(offset) ?: break
            val codeLength = u16(offset + 2) ?: break
            if (same <= 0) break
            offset += 4
            val indexes = (offset until offset + codeLength step 2).mapNotNull { u16(it) }
            offset += codeLength
            val parts = indexes.map { syllables[it] }
            val code = if (parts.any { it == null }) null else normalizeCode(parts.filterNotNull().joinToString(" "))
            var complete = true
            repeat(same) {
                if (!complete) return@repeat
                val wordLength = u16(offset)
                val word = wordLength?.let { utf16(offset + 2, it) }
                val extLength = wordLength?.let { u16(offset + 2 + it) }
                if (wordLength == null || word == null || extLength == null) { complete = false; return@repeat }
                val freq = if (extLength >= 2) u16(offset + 4 + wordLength) ?: 0 else 0
                offset += 4 + wordLength + extLength
                if (code != null && isWord(word)) raw += Raw(word, code, freq)
            }
            if (!complete || offset > bytes.size) break
        }
        val top = raw.maxOfOrNull { it.freq } ?: 0
        return Parsed(title?.ifEmpty { null }, dedupe(raw.map { Entry(it.word, it.code, weight(it.freq, top)) }))
    }

    // MARK: Rime 词库（.dict.yaml）

    fun parseRime(text: String): List<Entry> {
        var lines = text.lines()
        val end = lines.indexOfFirst { it.trim() == "..." }
        if (end >= 0) lines = lines.drop(end + 1)
        data class Raw(val word: String, val code: String, val freq: Int)
        val raw = ArrayList<Raw>()
        for (line in lines) {
            if (line.isEmpty() || line.startsWith("#")) continue
            val fields = line.split("\t")
            if (fields.size < 2 || !isWord(fields[0])) continue
            val code = normalizeCode(fields[1]) ?: continue
            val freq = if (fields.size > 2) fields[2].takeWhile { it.isDigit() }.toIntOrNull() ?: 0 else 0
            raw += Raw(fields[0], code, freq)
        }
        val top = raw.maxOfOrNull { it.freq } ?: 0
        return dedupe(raw.map { Entry(it.word, it.code, weight(it.freq, top)) })
    }

    /** 去声调、ü 写成 v、全小写，音节之间一个空格；不是纯拼音字母的返回 null。 */
    fun normalizeCode(code: String): String? {
        val folded = Normalizer.normalize(code, Normalizer.Form.NFD)
            .replace("ü", "v").replace("Ü", "v")
            .replace(Regex("\\p{Mn}+"), "")
            .lowercase()
            .split(' ', '\'').filter { it.isNotEmpty() }
            .joinToString(" ")
        if (folded.isEmpty() || !folded.all { it in 'a'..'z' || it == ' ' }) return null
        return folded
    }

    /** 只收汉字词（可以夹·），最长 20 个字。 */
    fun isWord(text: String): Boolean {
        if (text.isEmpty() || text.codePointCount(0, text.length) > 20) return false
        return text.codePoints().allMatch { c -> c == '·'.code || c in 0x3400..0x9FFF || c in 0x20000..0x2FFFF }
    }

    /** 词频压到 1–9：按对数，最常用的 9；已经是 1–9 的原样留着。 */
    fun weight(freq: Int, top: Int): Int {
        if (top <= 1) return 5
        if (top <= 9) return maxOf(1, freq)
        val scaled = 1 + 8 * ln((maxOf(freq, 0) + 1).toDouble()) / ln((top + 1).toDouble())
        return scaled.roundToInt().coerceIn(1, 9)
    }

    private fun dedupe(entries: List<Entry>): List<Entry> {
        val seen = HashSet<String>()
        return entries.filter { seen.add(it.word + "\t" + it.code) }
    }

    // MARK: 写文件、接进部署

    fun rimeText(entries: List<Entry>, id: String, source: String, version: String): String = buildString {
        append("# 飞地输入法扩展词库 · 来源：$source\n---\nname: ext_$id\nversion: \"$version\"\nsort: by_weight\n...\n")
        for (e in entries) append(e.word).append('\t').append(e.code).append('\t').append(e.weight).append('\n')
    }

    fun entryCount(text: String): Int {
        val end = text.indexOf("\n...\n")
        if (end < 0) return 0
        return text.substring(end + 5).split('\n').count { it.isNotEmpty() && !it.startsWith("#") }
    }

    /**
     * 部署时给打开着的几个扩展词库去重（iOS ExtDictFormat.deduplicate）：同一个词、同一串拼音只留一条，
     * 留在排在前面的词库里，权重取几处里最大的。返回去重后的文本和每个词库去掉的条数。
     */
    fun deduplicate(texts: List<String>): Pair<List<String>, List<Int>> {
        data class Split(val head: String, val lines: List<String>)
        val split = texts.map { text ->
            val end = text.indexOf("\n...\n")
            if (end < 0) null else Split(text.substring(0, end + 5), text.substring(end + 5).split('\n'))
        }
        data class Parsed(val key: String, val weight: String?, val value: Double)
        fun parse(line: String): Parsed? {
            if (line.isEmpty() || line.startsWith("#")) return null
            val fields = line.split('\t', limit = 3)
            if (fields.size < 2) return null
            val key = fields[0] + "\t" + fields[1]
            if (fields.size < 3) return Parsed(key, null, 0.0)
            val value = fields[2].toDoubleOrNull() ?: return null
            return Parsed(key, fields[2], value)
        }
        val best = HashMap<String, Pair<Double, String?>>()
        for (s in split) {
            s ?: continue
            for (line in s.lines) {
                val e = parse(line) ?: continue
                val old = best[e.key]
                if (old != null && old.first >= e.value) continue
                best[e.key] = e.value to e.weight
            }
        }
        val seen = HashSet<String>()
        val removed = IntArray(texts.size)
        val result = texts.toMutableList()
        split.forEachIndexed { index, s ->
            s ?: return@forEachIndexed
            val kept = ArrayList<String>(s.lines.size)
            for (line in s.lines) {
                val e = parse(line)
                val top = e?.let { best[it.key] }
                if (e == null || top == null) { kept += line; continue }
                if (!seen.add(e.key)) { removed[index]++; continue }
                kept += when {
                    top.second == e.weight -> line
                    top.second != null -> e.key + "\t" + top.second
                    else -> e.key
                }
            }
            result[index] = s.head + kept.joinToString("\n")
        }
        return result to removed.toList()
    }

    /** 在 import_tables 列表最后加上扩展词库（相对共享目录的路径，不带 .dict.yaml）。找不到列表就原样返回。 */
    fun patchImportTables(text: String, tables: List<String>): String {
        val header = "\nimport_tables:\n"
        val at = text.indexOf(header)
        if (tables.isEmpty() || at < 0) return text
        var insertAt = at + header.length
        while (text.startsWith("  - ", insertAt)) {
            val newline = text.indexOf('\n', insertAt)
            if (newline < 0) break
            insertAt = newline + 1
        }
        return text.substring(0, insertAt) + tables.joinToString("") { "  - $it\n" } + text.substring(insertAt)
    }
}

/** 整句模型（万象语法模型，iOS `Shared/GrammarModel.swift`）：部署时给方案加 grammar 配置。 */
object GrammarModel {
    const val LANGUAGE = "wanxiang-lts-zh-hans"
    const val FILE_NAME = "$LANGUAGE.gram"
    const val APPROXIMATE_SIZE = 390_786_092L
    val header = "Rime::Grammar/".toByteArray()

    fun versionTag(active: Boolean) = if (active) "+gram" else ""

    fun patchSchema(text: String): String {
        if (text.contains("\ngrammar:")) return text
        return text + """

# Enclave 整句模型（下载后才有）
grammar:
  language: $LANGUAGE
  collocation_max_length: 6
  collocation_min_length: 2
  collocation_penalty: -14
  non_collocation_penalty: -6
  weak_collocation_penalty: -100
  rear_penalty: -18

"""
    }

    /** 下载线路（iOS GrammarLine）：非中国大陆从万象的 GitHub 下，中国大陆从 enclavekb.cn 下；sha256 只在大陆线路上校验。 */
    enum class Line(val raw: String, val defaultUrl: String, val verifiesSha: Boolean) {
        GLOBAL("global", "https://github.com/amzxyz/rime-wanxiang-data/releases/download/LTS/wanxiang-lts-zh-hans.gram", false),
        CN("cn", "https://enclavekb.cn/grammar/wanxiang-lts-zh-hans.gram", true),
        ;

        val other: Line get() = if (this == GLOBAL) CN else GLOBAL

        companion object {
            fun of(raw: String?) = entries.firstOrNull { it.raw == raw }
            fun default(mainland: Boolean) = if (mainland) CN else GLOBAL
        }
    }
}

/**
 * 整句模型从头下的那一刻记下的东西（iOS `Shared/DictUpdatePolicy.swift` 的 GrammarProgress，iOS bug #52）：
 * 清单里的 sha256、版本，下载地址，第一次回应里文件的 ETag / Last-Modified 和总大小。存进设置，跨 App 重启保留。
 * 原来安卓每次点下载、继续都取那一刻的清单：暂停期间清单换了版本，继续以后拿新清单校验旧文件；续传也不带 If-Range，
 * 服务器上的文件换了还接着给后半截，拼出半新半旧的文件（GitHub 线路只看文件头，会装上）。纯 Kotlin，单元测试用。
 */
data class GrammarStart(
    val sha256: String? = null,
    val version: String? = null,
    val url: String? = null,
    /** 续传时放进 If-Range：服务器上的文件换了就回 200 给整个新文件，不再接着给后半截。 */
    val validator: String? = null,
    /** 整个文件多大（第一次回应的长度），续传回 206 时和 Content-Range 里的总长比，不一样就是文件换了。 */
    val total: Long? = null,
) {
    /** 开始时记下了没有（sha256、版本成对记）。 */
    val recorded: Boolean get() = sha256 != null || version != null

    /** 没记过就记下这一份清单的：这版以前下了一半的，从这次继续起算（iOS PR #153 复核小问题 4）。 */
    fun recordingIfMissing(sha256: String?, version: String?): GrammarStart = if (recorded) this else copy(sha256 = sha256, version = version)

    data class Verdict(val ok: Boolean, val version: String?)

    /** 要不要算下下来的文件的 sha256（只有大陆线路校验，而且手里有能比的）。 */
    fun needsFileSha(verifiesSha: Boolean, currentSha: String?): Boolean = verifiesSha && (startSha != null || currentSha != null)

    /**
     * 下完校验（照 iOS GrammarProgress.verdict），currentSha、currentVersion 是现在清单里的：
     * - 和开始时记下的对上：收下，记开始时的版本（中途清单换了也不误判，iOS PR #152 复核第 12 条）。
     * - 对不上、但和现在清单的对上：也收下，记现在清单的版本（暂停期间服务器换了模型，继续时给的是整个新文件，iOS PR #153 复核 A）。
     * - 两份都没有、或者这条线路不校验：不校验。
     */
    fun verdict(verifiesSha: Boolean, fileSha: String?, currentSha: String?, currentVersion: String?): Verdict {
        val startVersion = if (recorded) version else currentVersion
        if (!needsFileSha(verifiesSha, currentSha)) return Verdict(true, startVersion)
        val file = fileSha?.lowercase()
        val started = startSha
        if (started != null && file == started.lowercase()) return Verdict(true, startVersion)
        if (currentSha != null && file == currentSha.lowercase()) return Verdict(true, currentVersion)
        return Verdict(false, null)
    }

    private val startSha: String? get() = if (recorded) sha256 else null

    companion object {
        /** 续传的请求头：Range 接着下；记着文件的 ETag / Last-Modified 就带 If-Range，文件换了服务器回 200 给整个新文件。 */
        fun resumeHeaders(offset: Long, validator: String?): Map<String, String> = buildMap {
            put("Range", "bytes=$offset-")
            if (!validator.isNullOrEmpty()) put("If-Range", validator)
        }

        /** If-Range 只认强 ETag（W/ 开头的不行），没有就用 Last-Modified。 */
        fun validatorOf(etag: String?, lastModified: String?): String? =
            etag?.takeIf { it.isNotEmpty() && !it.startsWith("W/") } ?: lastModified?.takeIf { it.isNotEmpty() }

        /** 续传回 206 时，Content-Range「bytes 100-999/1000」里的总长和记下的一样吗（没记、读不出就当一样）。 */
        fun sameFile(total: Long?, contentRange: String?): Boolean {
            if (total == null || contentRange == null) return true
            val reported = contentRange.substringAfterLast('/', "").trim().toLongOrNull() ?: return true
            return reported == total
        }
    }
}

/** 热门词库自动更新的判断（iOS `Shared/DictUpdatePolicy.swift`）。时间都是毫秒。 */
object DictUpdatePolicy {
    /** AM1：进页面只在同意且开启自动更新时拉清单。主动检查和下载仍须同意，前台定时检查另走 isDue。 */
    fun allowsCatalogRefresh(privacyAgreed: Boolean, autoUpdate: Boolean, onPageOpen: Boolean): Boolean =
        privacyAgreed && (!onPageOpen || autoUpdate)

    const val INTERVAL = 7 * 86_400_000L
    const val RETRY_AFTER_FAILURE = 86_400_000L

    /** privacyAgreed：没同意隐私政策（或撤回了）时不联网查（05 审核意见第九节，07-10）。 */
    fun isDue(now: Long, lastCheck: Long?, lastFailure: Long?, enabled: Boolean, privacyAgreed: Boolean): Boolean {
        if (!enabled || !privacyAgreed) return false
        if (lastFailure != null && now - lastFailure < RETRY_AFTER_FAILURE && (lastCheck == null || lastFailure > lastCheck)) return false
        if (lastCheck == null) return true
        return now - lastCheck >= INTERVAL
    }

    fun isNewer(remoteSha: String?, remoteVersion: String, localSha: String?, localVersion: String): Boolean {
        val remote = remoteSha?.lowercase()?.ifEmpty { null }
        val local = localSha?.lowercase()?.ifEmpty { null }
        if (remote != null && local != null) return remote != local
        return compare(remoteVersion, localVersion) > 0
    }

    /** 版本比大小：日期部分按字符串，「.2」「.3」这种同一天的序号按数字（没写算 1）。 */
    fun compare(a: String, b: String): Int {
        fun split(v: String): Pair<String, Int> {
            val parts = v.split('.', limit = 2)
            return parts[0] to (if (parts.size > 1) parts[1].toIntOrNull() ?: 0 else 1)
        }
        val (da, na) = split(a)
        val (db, nb) = split(b)
        if (da != db) return da.compareTo(db).coerceIn(-1, 1)
        return na.compareTo(nb).coerceIn(-1, 1)
    }

    /** 查一次的结果（iOS DictAutoUpdate.Outcome）。 */
    enum class Outcome {
        /** 拉到了清单，要下的都下好了（或者没有要下的）。 */
        DONE,
        /** 流量节省模式下自动的只查不下（iOS 低数据模式）。 */
        DEFERRED,
        /** 前面有一项没下成，后面又碰上流量节省：照记失败，排着的手动请求照样重跑。 */
        DEFERRED_AFTER_FAILURE,
        /** 没拉到清单、有的没下成。 */
        FAILED,
    }

    fun outcome(failed: Boolean, deferred: Boolean): Outcome = when {
        failed -> if (deferred) Outcome.DEFERRED_AFTER_FAILURE else Outcome.FAILED
        deferred -> Outcome.DEFERRED
        else -> Outcome.DONE
    }

    /** 手动点的碰上在跑的自动检查：自动那次因为流量节省没下，手动的就再跑一次（iOS bug #50）；下完了、失败了就用它的结果。 */
    fun rerunForManual(outcome: Outcome): Boolean = outcome == Outcome.DEFERRED || outcome == Outcome.DEFERRED_AFTER_FAILURE

    fun usesServerCopy(serverVersion: String?, bundledVersion: String?): Boolean {
        if (serverVersion.isNullOrEmpty()) return false
        if (bundledVersion.isNullOrEmpty()) return true
        return compare(serverVersion, bundledVersion) > 0
    }

    /**
     * 服务器新加的词库（标「新」，iOS DictUpdatePolicy.newIDs）：清单里有、以前没看到过的。seen 是 null 表示还没看过热门词库页，
     * 第一次不标（不会一下子全标「新」）；离开热门词库页时把清单里的都记成看过。
     */
    fun newIds(catalog: Collection<String>, seen: Set<String>?): Set<String> = if (seen == null) emptySet() else catalog.toSet() - seen
}
