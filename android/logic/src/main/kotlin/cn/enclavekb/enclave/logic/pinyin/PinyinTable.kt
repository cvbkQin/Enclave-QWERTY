package cn.enclavekb.enclave.logic.pinyin

/**
 * 拼音音节表：按声母列出能跟的韵母，拼起来就是全部合法音节。对应 iOS 的 Shared/Correction/PinyinTable.swift，
 * 纠错（Corrector）、双拼、动态热区共用。表的内容和 iOS 一字不差（Python 参考实现也是从 Swift 那份读的）。
 */
object PinyinTable {
    val finalsByInitial: Map<String, String> = linkedMapOf(
        "" to "a ai an ang ao e ei en eng er o ou",
        "b" to "a ai an ang ao ei en eng i ian iao ie in ing o u",
        "p" to "a ai an ang ao ei en eng i ian iao ie in ing o ou u",
        "m" to "a ai an ang ao e ei en eng i ian iao ie in ing iu o ou u",
        "f" to "a an ang ei en eng o ou u",
        "d" to "a ai an ang ao e ei en eng i ia ian iao ie ing iu ong ou u uan ui un uo",
        "t" to "a ai an ang ao e ei eng i ian iao ie ing ong ou u uan ui un uo",
        "n" to "a ai an ang ao e ei en eng i ian iang iao ie in ing iu ong ou u uan un uo v ve",
        "l" to "a ai an ang ao e ei eng i ia ian iang iao ie in ing iu o ong ou u uan un uo v ve",
        "g" to "a ai an ang ao e ei en eng ong ou u ua uai uan uang ui un uo",
        "k" to "a ai an ang ao e ei en eng ong ou u ua uai uan uang ui un uo",
        "h" to "a ai an ang ao e ei en eng ong ou u ua uai uan uang ui un uo",
        "j" to "i ia ian iang iao ie in ing iong iu u uan ue un",
        "q" to "i ia ian iang iao ie in ing iong iu u uan ue un",
        "x" to "i ia ian iang iao ie in ing iong iu u uan ue un",
        "zh" to "a ai an ang ao e ei en eng i ong ou u ua uai uan uang ui un uo",
        "ch" to "a ai an ang ao e en eng i ong ou u ua uai uan uang ui un uo",
        "sh" to "a ai an ang ao e ei en eng i ou u ua uai uan uang ui un uo",
        "r" to "an ang ao e en eng i ong ou u ua uan ui un uo",
        "z" to "a ai an ang ao e ei en eng i ong ou u uan ui un uo",
        "c" to "a ai an ang ao e en eng i ong ou u uan ui un uo",
        "s" to "a ai an ang ao e en eng i ong ou u uan ui un uo",
        "y" to "a an ang ao e i in ing o ong ou u uan ue un",
        "w" to "a ai an ang ei en eng o u",
    )

    /** 全部完整音节（不含单独的 zh/ch/sh）。 */
    val syllables: List<String> = finalsByInitial.flatMap { (initial, finals) -> finals.split(' ').map { initial + it } }

    /** 九宫格数字键上的字母。 */
    val nineKeyLetters: Map<Char, String> = linkedMapOf(
        '2' to "abc", '3' to "def", '4' to "ghi", '5' to "jkl", '6' to "mno", '7' to "pqrs", '8' to "tuv", '9' to "wxyz",
    )

    /** 字母 → 九宫格数字。 */
    val digitOfLetter: Map<Char, Char> = buildMap {
        for ((digit, letters) in nineKeyLetters) for (c in letters) put(c, digit)
    }
}

/** 对应 iOS 的 Keyboard/PinyinSyllables.swift：九宫格选拼音、全键盘切音节。 */
object PinyinSyllables {
    /** 全部音节，外加单独的 zh/ch/sh（简拼时用）。 */
    val all: List<String> = listOf("zh", "ch", "sh") + PinyinTable.syllables

    fun digits(syllable: String): String = buildString {
        for (c in syllable) append(PinyinTable.digitOfLetter[c.lowercaseChar()] ?: c)
    }

    private val byDigits: Map<String, List<String>> = all.groupBy(::digits)

    private val full: Set<String> = all.toSet() - setOf("zh", "ch", "sh")

    /** 全键盘：一串字母切成整音节的几种切法（xian → xian、xi'an），音节少的在前，最多 limit 种。切不成整音节时是空的。 */
    fun segmentations(letters: String, limit: Int = 6): List<String> {
        val results = mutableListOf<List<String>>()
        fun walk(start: Int, path: List<String>) {
            if (results.size >= limit * 4) return
            if (start == letters.length) { results.add(path); return }
            var end = minOf(letters.length, start + 6)
            while (end > start) {
                val piece = letters.substring(start, end)
                if (piece in full) walk(end, path + piece)
                end--
            }
        }
        walk(0, emptyList())
        return results.sortedBy { it.size }.take(limit).map { it.joinToString("'") }
    }

    /** 这串数字开头能拼出的音节，长的在前；最后补上第一个数字键上的单个字母。 */
    fun optionsForDigits(digits: String): List<String> {
        val first = digits.firstOrNull() ?: return emptyList()
        val result = mutableListOf<String>()
        for (length in minOf(digits.length, 6) downTo 2) {
            result += (byDigits[digits.take(length)] ?: emptyList()).sorted()
        }
        val letters = PinyinTable.nineKeyLetters[first]?.map { it.toString() } ?: emptyList()
        return result + letters
    }
}
