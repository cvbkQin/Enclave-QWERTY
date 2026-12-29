package cn.enclavekb.enclave.logic.engine

import cn.enclavekb.enclave.logic.pinyin.DoublePinyin
import cn.enclavekb.enclave.logic.pinyin.PinyinSyllables
import cn.enclavekb.enclave.logic.pinyin.PinyinTable
import cn.enclavekb.enclave.logic.predict.EmojiTable

/** 只读检查完整候选。主菜单由 Rime 提供实际覆盖范围和这个候选自己的拼写，不试选。 */
internal object EmojiCandidate {
    data class Match(val source: Int, val emoji: String, val learnsWord: Boolean)
    private val syllables = PinyinTable.syllables.toHashSet()

    fun fullChoice(syllable: String, raw: String) =
        syllable in syllables && PinyinSyllables.digits(syllable) == raw

    fun match(words: List<String>, nineKey: Boolean, chosen: Boolean, table: EmojiTable, complete: (Int) -> Boolean): Match? {
        val limit = if (nineKey) 4 else EmojiTable.LOOKAHEAD
        var single: Match? = null
        for (index in 0 until minOf(words.size, if (nineKey && chosen) 6 else limit)) {
            val extra = index >= limit
            if (extra && single != null) return single
            val word = words[index]
            val emoji = table.emoji(word) ?: continue
            if (emoji in words || !complete(index)) continue
            val match = Match(index, emoji, !extra)
            if (extra || word.codePointCount(0, word.length) > 1) return match
            if (single == null) single = match
        }
        return single
    }

    fun matches(raw: String, spelling: String, single: Boolean, nineKey: Boolean,
                doublePinyin: DoublePinyin? = null, mixFull: Boolean = false): Boolean {
        if (raw.isEmpty()) return false
        if (!nineKey) {
            if (!single) return true
            if (doublePinyin != null) {
                if (doublePinyin.isSyllableCode(raw)) return true
                if (!mixFull) return false
            }
            return raw in syllables
        }
        val parts = spelling.split(' ', '\'').filter { it.isNotEmpty() }
        if (parts.isEmpty() || (single && (parts.size != 1 || parts.first() !in syllables))) return false
        var pos = 0
        for ((i, part) in parts.withIndex()) {
            if (i > 0 && raw.getOrNull(pos) == '\'') pos++
            for (letter in part) {
                val digit = PinyinTable.digitOfLetter[letter] ?: return false
                val key = raw.getOrNull(pos++) ?: return false
                if (key != digit && key != letter) return false
            }
        }
        return pos == raw.length
    }
}
