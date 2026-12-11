package cn.enclavekb.enclave.ai

/**
 * AI 这次读输入框里的哪一段（iOS Keyboard/FieldSpan.swift，照搬规则）。默认最多读光标前 100 字左右，按整句截：
 * 往回最多看 150 字找句号、问号、换行这类断点，取不超过 100 字的最长一段整句；100 字内没有断点就放宽到 150 字，
 * 再没有就退到逗号，实在没有才硬截 100 字。光标前后加起来不到 100 字就全读。「处理长文本」打开时是 200 / 250 字。
 * 字数按码位算（安卓删字用 deleteSurroundingTextInCodePoints，表情不会删一半）。
 */
data class FieldSpan(val beforeCount: Int, val afterCount: Int, val text: String) {

    /** 光标前、后这段各占几个 UTF-16 字符（[beforeCount]、[afterCount] 是码位，表情占 1 个码位、2 个字符）：替换时按它标出要换的那段。 */
    val beforeChars: Int get() = text.offsetByCodePoints(0, beforeCount)
    val afterChars: Int get() = text.length - text.offsetByCodePoints(text.length, -afterCount)

    /** 输入框光标前后还是读到时的样子。系统这次给的光标前文字比读的时候短，只要给的这截都对得上也算。 */
    fun matches(before: String, after: String): Boolean {
        val cps = text.codePoints().toArray()
        val head = String(cps, 0, beforeCount)
        val tail = String(cps, cps.size - afterCount, afterCount)
        val beforeOK = before.endsWith(head) || (before.isNotEmpty() && head.endsWith(before))
        val afterOK = after.startsWith(tail) || (after.isNotEmpty() && tail.startsWith(after))
        return beforeOK && afterOK
    }

    companion object {
        fun limits(longText: Boolean): Pair<Int, Int> = if (longText) 200 to 250 else 100 to 150

        /** 刚写进去的一段（替换、撤销、重做之后光标正好在它末尾）：下次替换就删它。 */
        fun written(text: String) = FieldSpan(text.codePointCount(0, text.length), 0, text)

        fun of(before: String, after: String, longText: Boolean): FieldSpan {
            val (limit, lookahead) = limits(longText)
            var chars = before.codePoints().toArray()
            // 以标点开头的肯定是被系统截过的：跳到第一个句末之后再读；找不到句末就跳过开头的标点。
            if (chars.isNotEmpty() && chars[0] in CUT_MARKS) {
                val next = (1 until chars.size).firstOrNull { chars[it - 1] in SENTENCE_ENDS && chars[it] !in CUT_MARKS }
                    ?: chars.indices.firstOrNull { chars[it] !in CUT_MARKS }
                    ?: chars.size
                chars = chars.copyOfRange(next, chars.size)
            }
            val afterCount = after.codePointCount(0, after.length)
            if (chars.size + afterCount <= limit) {
                return FieldSpan(chars.size, afterCount, String(chars, 0, chars.size) + after)
            }
            val start = start(chars, limit, lookahead)
            return FieldSpan(chars.size - start, 0, String(chars, start, chars.size - start))
        }

        private fun set(s: String) = s.codePoints().toArray().toSet()
        private val SENTENCE_ENDS = set("。！？!?；;…\n\r")
        private val CUT_MARKS = set("，,、。．；;：:！!？?」』）)”")
        private val CLAUSE_ENDS = set("，,、：:")

        /** 从哪个下标开始读（含）。 */
        fun start(chars: IntArray, limit: Int, lookahead: Int): Int {
            val count = chars.size
            if (count <= limit) return 0
            fun isBoundary(index: Int, ends: Set<Int>): Boolean {
                if (index <= 0) return true
                val previous = chars[index - 1]
                if (previous in ends) return true
                if (ends === SENTENCE_ENDS && previous == ' '.code && index >= 2 && chars[index - 2] == '.'.code) return true
                return false
            }
            fun earliest(length: Int, ends: Set<Int>): Int? {
                val lowest = maxOf(0, count - length)
                return (lowest until count).firstOrNull { isBoundary(it, ends) }
            }
            return earliest(limit, SENTENCE_ENDS) ?: earliest(lookahead, SENTENCE_ENDS) ?: earliest(limit, CLAUSE_ENDS) ?: (count - limit)
        }
    }
}
