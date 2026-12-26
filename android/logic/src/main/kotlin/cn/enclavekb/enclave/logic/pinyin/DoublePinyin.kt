package cn.enclavekb.enclave.logic.pinyin

/**
 * 双拼：一个音节打两个键（声母键 + 韵母键），对应 iOS 的 Shared/DoublePinyin.swift。
 * 词库、整句模型、常用词都和全拼共用，部署词库时把全键盘方案的拼写规则换成这一套（见 [patchSchema]），九宫格不动。
 * 只做小鹤和自然码。规则按键位表给音节表里每个音节算出两键编码再生成。
 *
 * 界面文字（方案名）不在这里，由设置页（07-6）按 iOS 的 L(...) 抽成字符串资源。
 */
enum class DoublePinyin(val id: String) {
    FLYPY("flypy"),
    ZIRANMA("ziranma");

    // MARK: 键位

    /** 韵母打哪个键。音节表里的写法：ü 写 v（lv、lve），j q x y 后面的 ü 写 u（ju、xue、yuan、jun）。 */
    val finalKeys: Map<String, Char> by lazy { makeFinalKeys() }

    private fun makeFinalKeys(): Map<String, Char> {
        val keys = linkedMapOf("a" to 'a', "o" to 'o', "e" to 'e', "i" to 'i', "u" to 'u', "v" to 'v', "uo" to 'o')
        val table: Map<Char, List<String>> = when (this) {
            FLYPY -> mapOf(
                'q' to listOf("iu"), 'w' to listOf("ei"), 'r' to listOf("uan"), 't' to listOf("ue", "ve"), 'y' to listOf("un"),
                'p' to listOf("ie"), 's' to listOf("ong", "iong"), 'd' to listOf("ai"), 'f' to listOf("en"), 'g' to listOf("eng"),
                'h' to listOf("ang"), 'j' to listOf("an"), 'k' to listOf("ing", "uai"), 'l' to listOf("iang", "uang"),
                'z' to listOf("ou"), 'x' to listOf("ia", "ua"), 'c' to listOf("ao"), 'v' to listOf("ui"), 'b' to listOf("in"),
                'n' to listOf("iao"), 'm' to listOf("ian"),
            )
            ZIRANMA -> mapOf(
                'q' to listOf("iu"), 'w' to listOf("ia", "ua"), 'r' to listOf("uan"), 't' to listOf("ue", "ve"),
                'y' to listOf("ing", "uai"), 'p' to listOf("un"), 's' to listOf("ong", "iong"), 'd' to listOf("iang", "uang"),
                'f' to listOf("en"), 'g' to listOf("eng"), 'h' to listOf("ang"), 'j' to listOf("an"), 'k' to listOf("ao"),
                'l' to listOf("ai"), 'z' to listOf("ei"), 'x' to listOf("ie"), 'c' to listOf("iao"), 'v' to listOf("ui"),
                'b' to listOf("ou"), 'n' to listOf("in"), 'm' to listOf("ian"),
            )
        }
        for ((key, finals) in table) for (final in finals) keys[final] = key
        return keys
    }

    /** 键上的提示（UI 稿 SP1/SP3）：每个键除了字母本身还管的 zh/ch/sh（排第一行）和韵母，最多两行。 */
    val keyHints: Map<Char, List<String>> by lazy {
        val common = mapOf(
            'q' to listOf("iu"), 'r' to listOf("uan"), 't' to listOf("ue"), 'u' to listOf("sh"), 'i' to listOf("ch"),
            'o' to listOf("uo"), 's' to listOf("iong", "ong"), 'f' to listOf("en"), 'g' to listOf("eng"), 'h' to listOf("ang"),
            'j' to listOf("an"), 'v' to listOf("zh", "ui"), 'm' to listOf("ian"),
        )
        val own = when (this) {
            FLYPY -> mapOf(
                'w' to listOf("ei"), 'y' to listOf("un"), 'p' to listOf("ie"), 'd' to listOf("ai"), 'k' to listOf("uai", "ing"),
                'l' to listOf("iang", "uang"), 'z' to listOf("ou"), 'x' to listOf("ia", "ua"), 'c' to listOf("ao"),
                'b' to listOf("in"), 'n' to listOf("iao"),
            )
            ZIRANMA -> mapOf(
                'w' to listOf("ia", "ua"), 'y' to listOf("ing", "uai"), 'p' to listOf("un"), 'd' to listOf("iang", "uang"),
                'k' to listOf("ao"), 'l' to listOf("ai"), 'z' to listOf("ei"), 'x' to listOf("ie"), 'c' to listOf("iao"),
                'b' to listOf("ou"), 'n' to listOf("in"),
            )
        }
        common + own
    }

    /** 零声母音节（a、ai、ang、er……）的两键编码：单韵母双击，两个字母的照打，三个字母的打首字母 + 韵母键。 */
    private fun zeroInitialCode(final: String): String? = when (final.length) {
        1 -> final + final
        2 -> final
        else -> finalKeys[final]?.let { "${final[0]}$it" }
    }

    /**
     * 同一个音节还能这样打（和 Rime 参考方案 rime-double-pinyin 一样认）：
     * j q x y 后面的 ü 也认 v（jv）；零声母两个字母的韵母照打之外，也认「首字母 + 韵母键」（小鹤 ad、自然码 al）。
     */
    private fun alternateCodes(initial: String, final: String): List<String> {
        val codes = mutableListOf<String>()
        if (initial in listOf("j", "q", "x", "y") && final == "u") codes.add(initial + "v")
        if (initial.isEmpty() && final.length == 2) finalKeys[final]?.let { codes.add("${final[0]}$it") }
        return codes
    }

    /** 一个全拼音节的两键编码；不在音节表里时为 null。 */
    fun code(syllable: String): String? {
        val (initial, final) = split(syllable)
        if (initial.isEmpty()) return zeroInitialCode(final)
        val first = retroflexKeys[initial]?.toString() ?: initial
        return finalKeys[final]?.let { first + it }
    }

    data class Code(val syllable: String, val code: String, val alternates: List<String>)

    /** 音节表里每个音节的编码（主编码 + 别的打法），按音节排序。 */
    val codes: List<Code> by lazy {
        PinyinTable.syllables.sorted().mapNotNull { syllable ->
            val code = code(syllable) ?: return@mapNotNull null
            val (initial, final) = split(syllable)
            val first = retroflexKeys[initial]?.toString() ?: initial
            Code(syllable, code, alternateCodes(first, final).filter { it != code })
        }
    }

    /** 编码 → 拼写栏显示的全拼。别的打法（自然码的 al）也换回全拼，不和主编码抢。 */
    val readings: Map<String, String> by lazy {
        val result = HashMap<String, String>()
        for (entry in codes) {
            val existing = result[entry.code]
            if (existing != null && existing == preferredReading[entry.code]) continue
            if (existing == null || preferredReading[entry.code] == entry.syllable) result[entry.code] = entry.syllable
        }
        for (entry in codes) for (alternate in entry.alternates) if (result[alternate] == null) result[alternate] = entry.syllable
        result
    }

    // MARK: 键对、提示

    /** 两个键拼不拼得成音节（主编码和别的打法都算）。 */
    fun isSyllableCode(pair: String): Boolean = pair in readings

    /** 某个阶段每个键上写的小字。 */
    fun hints(phase: HintPhase): Map<Char, List<String>> = when (phase) {
        HintPhase.All -> keyHints
        HintPhase.Initial -> retroflexHints
        is HintPhase.Final -> finalHintTable[phase.first] ?: emptyMap()
    }

    /** 「跟着按键变」该按韵母时，这个键能不能和前一个键拼上；拼不上的键变淡（照样能按）。别的阶段都算能。 */
    fun keyFits(key: Char, phase: HintPhase): Boolean {
        if (phase !is HintPhase.Final) return true
        return fittingKeys[phase.first]?.contains(key) ?: false
    }

    /** 第一个键 → 第二个键 → 键上写的韵母（SP7）。只写主编码的；韵母就是字母本身的不写字。 */
    private val finalHintTable: Map<Char, Map<Char, List<String>>> by lazy {
        val table = HashMap<Char, HashMap<Char, List<String>>>()
        for (entry in codes) {
            val final = split(readings[entry.code] ?: entry.syllable).second
            table.getOrPut(entry.code[0]) { HashMap() }[entry.code[1]] = if (final == entry.code[1].toString()) emptyList() else listOf(final)
        }
        table
    }

    /** 第一个键 → 能接的第二个键（主编码和别的打法都算）。 */
    private val fittingKeys: Map<Char, Set<Char>> by lazy {
        val table = HashMap<Char, HashSet<Char>>()
        for (code in readings.keys) table.getOrPut(code[0]) { HashSet() }.add(code[1])
        table
    }

    data class ZeroInitialExample(val example: String, val syllable: String, val code: String, val alternates: List<String>)

    /** 零声母音节怎么打：「双拼方案」页的说明卡用。 */
    val zeroInitialExamples: List<ZeroInitialExample> by lazy {
        val examples = listOf(
            "啊" to "a", "爱" to "ai", "安" to "an", "昂" to "ang", "熬" to "ao", "鹅" to "e",
            "诶" to "ei", "恩" to "en", "鞥" to "eng", "而" to "er", "哦" to "o", "欧" to "ou",
        )
        val bySyllable = codes.associateBy { it.syllable }
        examples.mapNotNull { (example, syllable) ->
            bySyllable[syllable]?.let { ZeroInitialExample(example, syllable, it.code, it.alternates) }
        }
    }

    // MARK: 方案

    /**
     * speller/algebra：模糊拼音（插在最前）派生出的拼写也是音节表里的音节，一样换成编码。
     * 先换成大写，最后统一转回小写；换不了的生僻拼写删掉。mixFull（也能打全拼）：全拼拼写留着。
     */
    fun algebra(mixFull: Boolean = false): List<String> {
        val rules = mutableListOf<String>()
        for (entry in codes) {
            for (alternate in entry.alternates) rules.add("derive/^${entry.syllable}$/${alternate.uppercase()}/")
            rules.add("${if (mixFull) "derive" else "xform"}/^${entry.syllable}$/${entry.code.uppercase()}/")
        }
        if (!mixFull) rules.add("erase/^.*[a-z].*$/")
        rules.add("xlit/ABCDEFGHIJKLMNOPQRSTUVWXYZ/abcdefghijklmnopqrstuvwxyz/")
        // 只打声母键也能出字（简拼）。
        rules.add("abbrev/^(.).+$/$1/")
        return rules
    }

    /** translator/preedit_format：拼写栏把编码换回全拼（xl hc → xiang hao）。 */
    val preeditFormat: List<String>
        get() {
            val rules = readings.entries.sortedBy { it.key }.map { (code, syllable) ->
                "xform/(^|[ '])$code\\b/$1${syllable.uppercase()}/"
            }.toMutableList()
            rules.add("xlit/ABCDEFGHIJKLMNOPQRSTUVWXYZ/abcdefghijklmnopqrstuvwxyz/")
            return rules
        }

    /** 把全键盘方案的拼写规则换成这一套双拼。找不到要换的段落就原样返回。 */
    fun patchSchema(text: String, mixFull: Boolean = false): String {
        val lines = text.split("\n").toMutableList()
        val speller = lines.indexOf("speller:")
        if (speller < 0) return text
        val algebraStart = indexFrom(lines, speller, "  algebra:") ?: return text
        val translator = lines.indexOf("translator:")
        if (translator < 0) return text
        val preedit = indexFrom(lines, translator, "  preedit_format:") ?: return text
        fun ruleEnd(start: Int): Int {
            var end = start + 1
            while (end < lines.size && lines[end].startsWith("    ")) end++
            return end
        }
        val preeditLines = listOf("    # Enclave 双拼（$id）：拼写栏显示全拼") + preeditFormat.map { "    - $it" }
        lines.addAll(preedit + 1, preeditLines)
        // preedit 在 algebra 后面，插进去不影响 algebra 的位置。
        val algebraEnd = ruleEnd(algebraStart)
        val rules = listOf("    # Enclave 双拼（$id${if (mixFull) "，也能打全拼" else ""}）") + algebra(mixFull).map { "    - $it" }
        if (mixFull) {
            lines.addAll(algebraEnd, rules)
        } else {
            for (i in (algebraStart + 1) until algebraEnd) lines.removeAt(algebraStart + 1)
            lines.addAll(algebraStart + 1, rules)
        }
        return lines.joinToString("\n")
    }

    /** 常用词的全拼编码换成双拼编码（youxiang → yzxl）。切不成音节的（简码、英文）返回 null。 */
    fun encode(pinyin: String): String? {
        val syllables = segment(pinyin) ?: return null
        val parts = syllables.mapNotNull(::code)
        return if (parts.size == syllables.size) parts.joinToString("") else null
    }

    /** 键上提示该写什么（「跟着按键变」档，SP7）。 */
    sealed interface HintPhase {
        /** 固定档：每个键写它管的韵母和 zh/ch/sh。 */
        data object All : HintPhase
        /** 该按声母：只在 u、i、v 上写 sh / ch / zh。 */
        data object Initial : HintPhase
        /** 按了声母键（或零声母的首字母），该按第二个键。 */
        data class Final(val first: Char) : HintPhase
    }

    data class Pair(val start: Int, val end: Int, val keys: String)

    companion object {
        /** zh ch sh 打哪个键；别的声母就是它自己。 */
        val retroflexKeys: Map<String, Char> = linkedMapOf("zh" to 'v', "ch" to 'i', "sh" to 'u')

        /** 同一个编码对应几个音节时（lo 和 luo 都打 lo），拼写栏显示常用的那个。 */
        private val preferredReading = mapOf("lo" to "luo")

        private val retroflexHints: Map<Char, List<String>> = retroflexKeys.entries.associate { it.value to listOf(it.key) }

        private val syllableSet = PinyinTable.syllables.toHashSet()

        private const val MIX_TAG = "+spmix"

        private fun indexFrom(lines: List<String>, from: Int, value: String): Int? {
            for (i in from until lines.size) if (lines[i] == value) return i
            return null
        }

        fun fromId(id: String?): DoublePinyin? = entries.firstOrNull { it.id == id }

        fun split(syllable: String): kotlin.Pair<String, String> {
            listOf("zh", "ch", "sh").firstOrNull { syllable.startsWith(it) }?.let { return it to syllable.drop(2) }
            val first = syllable.firstOrNull()
            if (first == null || first in "aoe") return "" to syllable
            return first.toString() to syllable.drop(1)
        }

        /** 按音节表切全拼，音节最少的切法（xian 是一个音节）。 */
        fun segment(pinyin: String): List<String>? {
            val n = pinyin.length
            if (n == 0 || n > 64) return null
            val best = arrayOfNulls<List<String>>(n + 1)
            best[0] = emptyList()
            for (end in 1..n) {
                for (length in 1..minOf(6, end)) {
                    val prefix = best[end - length] ?: continue
                    val piece = pinyin.substring(end - length, end)
                    if (piece !in syllableSet) continue
                    val current = best[end]
                    if (current == null || prefix.size + 1 < current.size) best[end] = prefix + piece
                }
            }
            return best[n]
        }

        /** 按键串怎么配对：从 from 往后，遇到 ' 重新配；每两个键一对，最后单下的一个键自己一组。范围按字符数。 */
        fun pairs(raw: String, from: Int = 0): List<Pair> {
            val chars = raw.lowercase()
            val result = mutableListOf<Pair>()
            var start: Int? = null
            var index = from.coerceIn(0, chars.length)
            while (index < chars.length) {
                val c = chars[index]
                if (c in 'a'..'z') {
                    val begin = start
                    if (begin != null) {
                        result.add(Pair(begin, index + 1, chars.substring(begin, index + 1)))
                        start = null
                    } else {
                        start = index
                    }
                } else {
                    val begin = start
                    if (begin != null) {
                        result.add(Pair(begin, begin + 1, chars[begin].toString()))
                        start = null
                    }
                }
                index++
            }
            start?.let { result.add(Pair(it, it + 1, chars[it].toString())) }
            return result
        }

        /** 按键串最后该按什么（配对规则和 pairs 一样）。 */
        fun hintPhase(raw: String, from: Int = 0): HintPhase {
            val last = pairs(raw, from).lastOrNull() ?: return HintPhase.Initial
            if (last.keys.length != 1 || last.end != raw.length) return HintPhase.Initial
            return HintPhase.Final(last.keys[0])
        }

        // MARK: 版本

        /** 写进已部署版本号的后缀；键盘看它知道词库是不是双拼、是哪一套、能不能也打全拼。 */
        fun versionTag(scheme: DoublePinyin?, mixFull: Boolean = false): String =
            scheme?.let { "+sp:" + it.id + if (mixFull) MIX_TAG else "" } ?: ""

        /** 部署的双拼词库也能打全拼（版本号带 +spmix）。 */
        fun mixesFull(versionString: String): Boolean = fromVersion(versionString) != null && versionString.contains(MIX_TAG)

        /** 从已部署的版本号读出双拼方案；全拼时为 null。 */
        fun fromVersion(versionString: String): DoublePinyin? {
            val at = versionString.indexOf("+sp:")
            if (at < 0) return null
            val tail = versionString.substring(at + 4).takeWhile { it.isLetter() }
            return fromId(tail)
        }
    }
}

/** 双拼键上的提示：不写、固定写每个键管的韵母、跟着按键变。 */
enum class DoublePinyinHintMode(val id: String) { OFF("off"), FIXED("fixed"), DYNAMIC("dynamic") }
