package cn.enclavekb.enclave.logic.common

import cn.enclavekb.enclave.logic.pinyin.DoublePinyin

/**
 * 常用词，对应 iOS 的 Shared/CommonWords.swift：用户在 App 里加的、从别的输入法导入的词，打拼音或简码时排在候选最前。
 * 这里只放不碰存储和界面的部分：编码规整、九宫格编码、导入解析、给拼音引擎的短语表。存取和页面由 07-6 做。
 */
data class CommonWord(
    val text: String,
    /** 拼音，音节之间空格隔开，比如「you xiang」。 */
    val pinyin: String,
    /** 简码，可不填，比如 yx。 */
    val shortcut: String = "",
    val source: Source = Source.MANUAL,
    val id: String = java.util.UUID.randomUUID().toString(),
) {
    enum class Source(val id: String) { MANUAL("manual"), IMPORTED("imported"), TEXT_REPLACEMENT("textReplacement"), CONTACT("contact") }

    /** 键盘里能打出这个词的编码：全拼，有简码时再加简码。 */
    val codes: List<String> get() = listOf(CommonWords.normalizeCode(pinyin), CommonWords.normalizeCode(shortcut)).filter { it.isNotEmpty() }

    val isReadOnly: Boolean get() = source == Source.TEXT_REPLACEMENT || source == Source.CONTACT
}

/** 一条键盘常用语：标题（可空）、内容（点一下输入的就是它）、简码（可空，只收字母）。 */
data class KeyboardPhrase(val title: String = "", val text: String, val shortcut: String = "") {
    /** 标题去掉首尾空白后为空就当没填。 */
    val displayTitle: String? get() = title.trim().ifEmpty { null }

    /** 写进候选的样子：换行、制表符换成空格（短语表一行一条）。 */
    val flattened: String
        get() = text.replace("\r\n", " ").replace("\n", " ").replace("\r", " ").replace("\t", " ")

    companion object {
        /** 内容相同的合并成一条：留先出现那条的位置，标题、简码哪条填了用哪条。 */
        fun merged(phrases: List<KeyboardPhrase>): List<KeyboardPhrase> {
            val result = mutableListOf<KeyboardPhrase>()
            val index = HashMap<String, Int>()
            for (phrase in phrases) {
                if (phrase.text.isEmpty()) continue
                val at = index[phrase.text]
                if (at != null) {
                    var merged = result[at]
                    if (merged.displayTitle == null) merged = merged.copy(title = phrase.title)
                    if (merged.shortcut.isEmpty()) merged = merged.copy(shortcut = phrase.shortcut)
                    result[at] = merged
                } else {
                    index[phrase.text] = result.size
                    result.add(phrase)
                }
            }
            return result
        }
    }
}

/** 常用语的显示方式：点一下依次 标题和内容 → 标题 → 内容 → 标题和内容。 */
enum class PhraseDisplay(val id: String) {
    BOTH("both"), TITLE("title"), CONTENT("content");

    val next: PhraseDisplay get() = when (this) { BOTH -> TITLE; TITLE -> CONTENT; CONTENT -> BOTH }
}

/** 短语表里的一条：文字和编码。 */
data class PhraseEntry(val text: String, val code: String)

object CommonWords {
    /** 汉字（含扩展 A）。 */
    fun containsHanzi(text: String): Boolean = text.codePoints().anyMatch { it in 0x3400..0x9FFF }

    /** 编码只留小写字母，ü 写成 v。 */
    fun normalizeCode(code: String): String = code.lowercase().replace("ü", "v").filter { it in 'a'..'z' }

    /** 全拼换成九宫格的数字键，比如 nihao → 64426。 */
    fun nineKeyCode(code: String): String = buildString {
        for (c in code) NINE[c]?.let(::append)
    }

    private val NINE: Map<Char, Char> = mapOf(
        'a' to '2', 'b' to '2', 'c' to '2', 'd' to '3', 'e' to '3', 'f' to '3', 'g' to '4', 'h' to '4', 'i' to '4',
        'j' to '5', 'k' to '5', 'l' to '5', 'm' to '6', 'n' to '6', 'o' to '6', 'p' to '7', 'q' to '7', 'r' to '7', 's' to '7',
        't' to '8', 'u' to '8', 'v' to '8', 'w' to '9', 'x' to '9', 'y' to '9', 'z' to '9',
    )

    /** 填了简码的常用语交给拼音引擎：打简码时内容排在候选第一。候选里换行和制表符写成空格。 */
    fun phraseShortcutEntries(phrases: List<KeyboardPhrase>): List<PhraseEntry> = phrases.mapNotNull { phrase ->
        val code = normalizeCode(phrase.shortcut)
        if (code.isEmpty()) null else PhraseEntry(phrase.flattened, code)
    }

    /** 每个词的每个编码一行。 */
    fun phraseEntries(words: List<CommonWord>): List<PhraseEntry> = words.flatMap { word -> word.codes.map { PhraseEntry(word.text, it) } }

    /**
     * 写成 librime 读的短语表（custom_phrase 格式：词、编码、权重）。九宫格用数字编码另写一份。
     * priority（填了简码的键盘常用语）权重 101，同一个编码排在常用词（100）前面。
     * doublePinyin：全键盘词库是双拼时，全拼编码再加一行双拼编码，排在前面；简码切不成音节，照原样。
     */
    fun phraseTable(
        entries: List<PhraseEntry>,
        nineKey: Boolean,
        priority: List<PhraseEntry> = emptyList(),
        doublePinyin: DoublePinyin? = null,
    ): String {
        val lines = mutableListOf("# 由 Enclave 生成，改动会被覆盖。", "# no comment")
        for ((list, weight) in listOf(priority to 101, entries to 100)) {
            for (entry in list) {
                val text = entry.text.replace("\t", " ").replace("\n", " ")
                if (text.isEmpty()) continue
                val codes = mutableListOf(if (nineKey) nineKeyCode(entry.code) else entry.code)
                if (!nineKey) {
                    val double = doublePinyin?.encode(entry.code)
                    if (double != null && double != entry.code) codes.add(0, double)
                }
                for (code in codes) if (code.isNotEmpty()) lines.add("$text\t$code\t$weight")
            }
        }
        return lines.joinToString("\n") + "\n"
    }

    /** 九宫格拼写栏显示常用词的拼音用（enclave_t9_preedit.lua 读）：同一个词只记第一个编码。 */
    fun nineKeyPinyinTable(entries: List<PhraseEntry>): String {
        val seen = HashSet<String>()
        return entries.filter { seen.add(it.text) }.joinToString("\n") { "${it.text}\t${it.code}" } + "\n"
    }

    /** 导入时认出的格式。名字由界面按 iOS 的文字做成字符串资源。 */
    enum class ImportFormat { BAIDU, SOGOU, RIME, WORD_PER_LINE, PINYIN_WORD, MIXED, UNKNOWN }

    data class ImportResult(val format: ImportFormat, val words: List<CommonWord>, val lines: Int, val unreadable: Int)

    /**
     * 解析别的输入法导出的词库文本：RIME「你好\tni hao\t1」、搜狗「'ni'hao 你好」、百度「你好(ni|hao) 1」、
     * QQ「ni'hao 你好 1」、每行一个词。没写拼音的按汉字自动注音（pinyinOf，安卓上用 ICU 的 Han-Latin）。
     */
    fun parseImport(text: String, pinyinOf: (String) -> String): ImportResult {
        val seen = HashSet<String>()
        val words = mutableListOf<CommonWord>()
        var lines = 0
        var unreadable = 0
        val formats = LinkedHashMap<ImportFormat, Int>()
        var inHeader = text.startsWith("---\n") || text.contains("\n---\n")
        for (raw in text.split(Regex("\r\n|\n|\r"))) {
            val line = raw.trim(' ', '\t')
            if (line == "---") { inHeader = true; continue }
            if (line == "...") { inHeader = false; continue }
            if (inHeader || line.isEmpty() || line.startsWith("#")) continue
            lines++
            var cleaned = line
            var baiduPinyin: String? = null
            val open = line.indexOf('(')
            val close = line.indexOf(')')
            if (open >= 0 && close >= 0 && open < close) {
                baiduPinyin = line.substring(open + 1, close).replace("|", " ")
                cleaned = line.substring(0, open) + " " + line.substring(close + 1)
            }
            val fields = cleaned.split('\t', ' ', ',').filter { it.isNotEmpty() }
            val word = fields.firstOrNull(::containsHanzi)
            if (word == null) { unreadable++; continue }
            val letters = fields.filter { field -> field != word && field.any { it.isLetter() } && field.all { it.code < 128 } }
            val written = baiduPinyin ?: letters.joinToString(" ")
            val spelled = if (written.isEmpty()) pinyinOf(word)
            else written.split('\'', ' ').filter { it.isNotEmpty() }.joinToString(" ").lowercase()
            val format = when {
                baiduPinyin != null -> ImportFormat.BAIDU
                line.startsWith("'") -> ImportFormat.SOGOU
                line.contains("\t") -> ImportFormat.RIME
                written.isEmpty() -> ImportFormat.WORD_PER_LINE
                else -> ImportFormat.PINYIN_WORD
            }
            formats[format] = (formats[format] ?: 0) + 1
            val code = normalizeCode(spelled)
            if (code.isEmpty()) { unreadable++; continue }
            if (!seen.add(word + "\t" + code)) continue
            words.add(CommonWord(word, spelled, source = CommonWord.Source.IMPORTED))
        }
        val format = when {
            formats.size > 1 -> ImportFormat.MIXED
            else -> formats.keys.firstOrNull() ?: ImportFormat.UNKNOWN
        }
        return ImportResult(format, words, lines, unreadable)
    }

    /** 汉字注音的结果规整成「ni hao」：小写、ü 写 v、只留字母，音节之间一个空格。 */
    fun cleanPinyin(latin: String): String =
        latin.lowercase().replace("ü", "v").split(Regex("[^a-z]+")).filter { it.isNotEmpty() }.joinToString(" ")
}
