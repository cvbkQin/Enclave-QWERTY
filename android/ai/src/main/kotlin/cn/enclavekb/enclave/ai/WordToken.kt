package cn.enclavekb.enclave.ai

import java.text.BreakIterator
import java.util.Locale

/** iOS WordToken。按原文索引选择，重复的词可分开选；标点和 emoji 各占一块。 */
data class WordToken(val text: String, val punctuation: Boolean) {
    private val latin = !punctuation && text.any { it in 'A'..'Z' || it in 'a'..'z' }

    companion object {
        fun split(text: String): List<WordToken> = buildList {
            val words = BreakIterator.getWordInstance(Locale.CHINESE).apply { setText(text) }
            val chars = BreakIterator.getCharacterInstance().apply { setText(text) }
            var start = 0
            var end = words.next()
            while (end != BreakIterator.DONE) {
                if (chars.isBoundary(end)) {
                    val piece = text.substring(start, end)
                    if (piece.codePoints().anyMatch { Character.isLetterOrDigit(it) }) {
                        add(WordToken(piece, false))
                    } else {
                        var pos = start
                        while (pos < end) {
                            val next = chars.following(pos)
                            val mark = text.substring(pos, next)
                            if (mark.isNotBlank()) add(WordToken(mark, true))
                            pos = next
                        }
                    }
                    start = end
                }
                end = words.next()
            }
        }

        fun join(tokens: List<WordToken>, selected: Set<Int>): String = buildString {
            var latin = false
            for ((index, token) in tokens.withIndex()) {
                if (index !in selected) continue
                if (latin && token.latin) append(' ')
                append(token.text)
                latin = token.latin
            }
        }

        /** 每次从按下前的选区重算，折返时恢复划过的部分。 */
        fun sweep(base: Set<Int>, start: Int, end: Int): Set<Int> {
            val span = minOf(start, end)..maxOf(start, end)
            return if (start in base) base - span else base + span
        }
    }
}
