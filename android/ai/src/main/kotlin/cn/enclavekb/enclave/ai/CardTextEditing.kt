package cn.enclavekb.enclave.ai

import java.text.BreakIterator
import java.util.Locale

/**
 * 在结果卡里改字用到的纯文字计算（iOS CardTextEditing）。位置一律按「第几个字」（码点）算。
 */
object CardTextEditing {
    /** Compose 的位置按 UTF-16 算。选区两端和移动、退格必须落在完整字符的边界。 */
    fun move(text: String, index: Int, steps: Int = 0): Int {
        val bounds = BreakIterator.getCharacterInstance().apply { setText(text) }
        var pos = index.coerceIn(0, text.length)
        if (!bounds.isBoundary(pos)) pos = bounds.preceding(pos).coerceAtLeast(0)
        repeat(kotlin.math.abs(steps)) {
            pos = if (steps < 0) bounds.preceding(pos) else bounds.following(pos)
            if (pos == BreakIterator.DONE) return if (steps < 0) 0 else text.length
        }
        return pos
    }

    fun wordAt(text: String, offset: Int): IntRange? {
        if (text.isEmpty()) return null
        val start = move(text, offset.coerceAtMost(text.lastIndex))
        val word = wordRange(text.codePointCount(0, start), text) ?: return null
        val lo = move(text, text.offsetByCodePoints(0, word.first))
        val end = text.offsetByCodePoints(0, word.last + 1)
        return lo until maxOf(move(text, end), move(text, start, 1))
    }

    private fun chars(text: String): IntArray = text.codePoints().toArray()

    fun length(text: String) = text.codePointCount(0, text.length)

    /** 长按选词：点到的那个字所在的词；点在空格、标点上就只选这一个字。没有字时返回 null。 */
    fun wordRange(index: Int, text: String): IntRange? {
        val n = length(text)
        if (n == 0) return null
        val at = index.coerceIn(0, n - 1)
        val target = text.offsetByCodePoints(0, at)
        val it = BreakIterator.getWordInstance(Locale.CHINESE)
        it.setText(text)
        var start = it.first()
        var end = it.next()
        while (end != BreakIterator.DONE) {
            if (target in start until end) {
                val word = text.substring(start, end)
                if (word.any { c -> c.isLetterOrDigit() }) {
                    val lo = text.codePointCount(0, start)
                    val hi = text.codePointCount(0, end)
                    return lo until hi
                }
                break
            }
            start = end
            end = it.next()
        }
        return at until at + 1
    }

    /** range 里的字，超出的部分不算。 */
    fun substring(range: IntRange, text: String): String {
        val c = chars(text)
        val lo = range.first.coerceIn(0, c.size)
        val hi = (range.last + 1).coerceIn(lo, c.size)
        return String(c, lo, hi - lo)
    }

    /** 把 range 换成 replacement，返回新的文字和光标（放在换进去的字后面）。 */
    fun replacing(range: IntRange, text: String, replacement: String): Pair<String, Int> {
        val c = chars(text)
        val lo = range.first.coerceIn(0, c.size)
        val hi = (range.last + 1).coerceIn(lo, c.size)
        val result = String(c, 0, lo) + replacement + String(c, hi, c.size - hi)
        return result to minOf(lo + length(replacement), length(result))
    }
}
