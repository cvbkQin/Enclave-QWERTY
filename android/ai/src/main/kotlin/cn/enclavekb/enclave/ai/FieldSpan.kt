package cn.enclavekb.enclave.ai

/**
 * AI 这次读输入框里的哪一段（iOS Keyboard/FieldSpan.swift，照搬规则和核对，T131 跟到 iOS 0.99）。默认最多读光标前 100 字左右，按整句截：
 * 往回最多看 150 字找句号、问号、换行这类断点，取不超过 100 字的最长一段整句；100 字内没有断点就放宽到 150 字，
 * 再没有就退到逗号，实在没有才硬截 100 字。光标前后加起来不到 100 字就全读。「处理长文本」打开时是 200 / 250 字。
 * 发给 AI 时记下这一段，替换时先核对光标前后还是它（[matches]），再按 [beforeChars] / [afterChars] 换；不在替换时重算。
 * 字数按码位算（安卓删字用 deleteSurroundingTextInCodePoints，表情不会删一半）；iOS 按字符（Character）算，中文、常见表情两边一样。
 *
 * [afterEdge]：这段后面是什么（读的时候系统给的光标后去掉这段的部分）。替换前核对光标后用：读的时候光标在末尾，现在光标后也要没有字
 * （0.99 审查 B2 同类）；长文本光标在句中，光标后也要还是那些字（0.99 复审 N15）。
 * [beforeEdge]：这段前面是什么。写进去的一段、选中的字记下来（0.99 复审 S1）：替换前核对光标前以「这段前面的字 + 这段」结尾，
 * 光标停在同样几个字的另一处后面就对不上。读输入框得到的一段不核对（Unknown），它本身就从句首或输入框开头起。
 */
data class FieldSpan(
    val beforeCount: Int,
    val afterCount: Int,
    val text: String,
    val afterEdge: Around.Edge = Around.Edge.Unknown,
    val beforeEdge: Around.Edge = Around.Edge.Unknown,
) {

    /** 光标前、后这段各占几个 UTF-16 字符（[beforeCount]、[afterCount] 是码位，表情占 1 个码位、2 个字符）：替换时按它标出要换的那段。 */
    val beforeChars: Int get() = text.offsetByCodePoints(0, beforeCount)
    val afterChars: Int get() = text.length - text.offsetByCodePoints(text.length, -afterCount)

    private val head: String get() = text.substring(0, beforeChars)
    private val tail: String get() = text.substring(text.length - afterChars)

    /**
     * 输入框光标前后还是读到时的样子：光标前以这段的前半截结尾、光标后以后半截开头、再往后还是这段后面的字。
     * 系统这次给的光标前文字比读的时候短（只给了一截），像是真截断（见 [ends]）才算。
     * 记了这段前面是什么（[beforeEdge]）就照撤销的核对法看光标前（[precedes]）：「好的，好的」选中第一个「好的」改写，
     * 取消选中点到句末再替换，原来换掉的是第二个（0.99 复审 S1）。
     * typed：记下这段以后又经键盘打过字（净字数不为 0），见 [precedes]。
     * 光标后核对不了的（选中得到的段，afterEdge 不知道）照严的核对光标前，见 [precedes] 的 strict（0.99 复审 #277 W3）。
     */
    fun matches(before: String, after: String, typed: Boolean = false): Boolean {
        val head = head
        val tail = tail
        if (!precedes(before, head, beforeEdge, typed, strict = afterEdge == Around.Edge.Unknown)) return false
        if (after.startsWith(tail)) return follows(after.substring(tail.length), afterEdge)
        // 系统这次给的光标后比这段的后半截还短：像是真截断（见 starts），给的这截对得上就算，再往后的看不到。
        return starts(after, tail)
    }

    /**
     * 换这段、写进 AI 结果之前，这段前后是什么（照改之前读到的算，0.99 审查 B3）。before、after 是这次核对 [matches] 用的那两截。
     * 系统只给光标附近一截：那截被这段整个读掉了，不等于到了输入框开头、末尾，记成 Stop（0.99 复审 R1、N18）；
     * 系统给的那截本来就是空的，才算开头、末尾。给短了（matches 的容忍）是不知道。
     */
    fun around(before: String, after: String): Around {
        val head = head
        val tail = tail
        val beforeEdge = if (before.endsWith(head)) {
            val rest = before.substring(0, before.length - head.length)
            if (rest.isEmpty() && before.isNotEmpty()) Around.Edge.Stop else Around.Edge.knownBefore(rest)
        } else {
            Around.Edge.Unknown
        }
        val afterEdge = if (after.startsWith(tail)) {
            val rest = after.substring(tail.length)
            if (rest.isEmpty() && after.isNotEmpty()) Around.Edge.Stop else Around.Edge.known(rest)
        } else {
            Around.Edge.Unknown
        }
        return Around(beforeEdge, afterEdge)
    }

    /**
     * AI 改的那段前后的字，撤销、重做前核对光标还停在那段后面（iOS bug #59）。
     * 都是改之前读的：改完马上读，有的输入框给的前后文字慢一拍，读到的还是改之前的（0.99 审查 B3）。
     */
    data class Around(val before: Edge, val after: Edge) {

        /** 系统给的光标前后（插入、选中替换时读的，没被读掉）；null 是不知道。 */
        constructor(before: String?, after: String?) : this(
            before?.let { Edge.knownBefore(it) } ?: Edge.Unknown,
            after?.let { Edge.known(it) } ?: Edge.Unknown,
        )

        /** 那段一边是什么。 */
        sealed interface Edge {
            /** 系统给的那边的字（前面留最后 40 字、后面留前 40 字）。空的：到了输入框开头、末尾（系统给的本来就是空的）。 */
            data class Text(val value: String) : Edge

            /**
             * 系统给的那截正好到那段为止（被那段整个读掉了）：可能是输入框开头、末尾，也可能只是本段的头尾。
             * 核对时那边要么没有字，要么隔着换行（0.99 复审 R1、N18）。
             */
            data object Stop : Edge

            /** 不知道（系统这次给的比那段还短）：只核对那段本身。 */
            data object Unknown : Edge

            companion object {
                /** 光标后读到的字：留前 40 字。 */
                fun known(after: String): Edge = Text(after.prefixCodePoints(KEEP))

                /** 光标前读到的字：留最后 40 字。 */
                fun knownBefore(before: String): Edge = Text(before.suffixCodePoints(KEEP))
            }
        }

        companion object {
            /** 留多少字核对就够了。 */
            const val KEEP = 40
        }
    }

    companion object {
        fun limits(longText: Boolean): Pair<Int, Int> = if (longText) 200 to 250 else 100 to 150

        /**
         * 刚写进去的一段（替换、撤销、重做之后光标正好在它末尾）或选中的字：下次替换就删它。
         * before、after：写之前（选中时）读到的这段前面、后面是什么。
         */
        fun written(
            text: String,
            before: Around.Edge = Around.Edge.Unknown,
            after: Around.Edge = Around.Edge.Unknown,
        ) = FieldSpan(text.codePointCount(0, text.length), 0, text, afterEdge = after, beforeEdge = before)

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
                val edge = if (after.isEmpty()) Around.Edge.Text("") else Around.Edge.Stop
                return FieldSpan(chars.size, afterCount, String(chars, 0, chars.size) + after, afterEdge = edge)
            }
            val start = start(chars, limit, lookahead)
            return FieldSpan(chars.size - start, 0, String(chars, start, chars.size - start), afterEdge = Around.Edge.known(after))
        }

        /**
         * AI 改过的那段还在光标前、光标没挪（撤销、重做前核对，iOS bug #59）：光标前以「那段前面的字 + text」结尾、光标后还是那段后面的字、
         * 没选中文字。系统给的前后文字长短不一时，给的这截都对得上就算（和 [matches] 一样）。
         * 那段在输入框末尾时光标后要一个字都没有，在开头时光标前要正好是 text：「好的」后面插入「好的」、光标点到两个中间不能撤销；
         * 撤销了插入再重做（text 为空）光标挪走了也不能点（0.99 审查 B2）。
         */
        fun caretFollows(
            text: String,
            around: Around,
            before: String,
            after: String,
            selected: String,
            typed: Boolean = false,
        ): Boolean = selected.isEmpty() && precedes(before, text, around.before, typed) && follows(after, around.after)

        /**
         * 光标前以 text 结尾，再往前是 edge。
         * typed：改完（读完）以后又经键盘打过字、删过字，净字数不为 0（含回车）。这时光标前是 text 不一定是 AI 写的那段，
         * 可能是另起一段又打了一遍（0.99 复审 S2）：只有记下了那段前面的字（Text）、能对上时才算；Stop、不知道的一律不算
         * （方向安全：撤销灰、替换报「对不上」）。
         * strict：光标后核对不了（选中得到的段）。记下的前面的字要原样露出来，不容忍截短（0.99 复审 #276 U1、#277 W3）。
         * 撤销、重做能核对光标后，照旧容忍截短（#277 W4）。
         */
        fun precedes(before: String, text: String, edge: Around.Edge, typed: Boolean = false, strict: Boolean = false): Boolean =
            when (edge) {
                is Around.Edge.Text -> when {
                    // 在输入框开头：光标前就是 text（系统给短了的话是它的后半截）。改完又打过字的不算（0.99 复审 #276 U2）。
                    edge.value.isEmpty() -> when {
                        typed -> false
                        strict -> before == text
                        else -> before == text || (before.codePointLength() < text.codePointLength() && ends(before, text))
                    }
                    // 光标前要露出 text 前面的字：改完又打过字、光标后核对不了的要原样看到「前面的字 + text」（U2、W3）。
                    typed || strict -> before.endsWith(edge.value + text)
                    else -> ends(before, edge.value + text)
                }
                Around.Edge.Stop -> stopPrecedes(before, text, typed)
                Around.Edge.Unknown -> !typed && ends(before, text)
            }

        /** 系统给的那截到 text 开头为止：text 前面要么没有字，要么是换行（本段开头）。 */
        private fun stopPrecedes(before: String, text: String, typed: Boolean): Boolean {
            if (typed) return false
            if (before.codePointLength() <= text.codePointLength()) return before == text || ends(before, text)
            if (!before.endsWith(text)) return false
            var lead = before.substring(0, before.length - text.length)
            if (!lead.endsWithNewline()) return false
            // 换行前面又是一模一样的 text：是改完以后另起一段又打了一遍，光标停在新打的那段后面，撤销会删掉新打的（0.99 复审 Q3）。
            while (lead.endsWithNewline()) lead = lead.substring(0, lead.offsetByCodePoints(lead.length, -1))
            return text.isEmpty() || !lead.endsWith(text)
        }

        /**
         * 光标后接着是 edge：系统给长了算，给短了像真截断才算（见 [starts]），但在末尾时光标后要一个字都没有；
         * 到那截为止（Stop）时光标后没有字或者以换行开头；不知道时不核对。
         */
        fun follows(after: String, edge: Around.Edge): Boolean = when (edge) {
            is Around.Edge.Text -> if (edge.value.isEmpty()) after.isEmpty() else starts(after, edge.value)
            Around.Edge.Stop -> after.isEmpty() || isNewline(after.codePointAt(0))
            Around.Edge.Unknown -> true
        }

        /**
         * 光标前以 head 结尾。系统给的光标前比 head 还短时，要像真截断才算：给的够长（40 字以上），或者正好从 head 里一个句末、换行后面开始
         * （系统常常只给到本段、本句）。原来给短了一律算，撤销插入后光标挪到「哈哈哈」这类重复字中间，重做也亮着（0.99 复审 N12）。
         */
        fun ends(before: String, head: String): Boolean {
            if (before.endsWith(head)) return true
            if (before.isEmpty() || !head.endsWith(before)) return false
            val given = before.codePointLength()
            if (given >= Around.KEEP) return true
            val chars = head.codePoints().toArray()
            return startsSentence(chars, chars.size - given)
        }

        /**
         * 光标后以 tail 开头。系统给的光标后比 tail 还短时，和 [ends] 一样要像真截断才算：给的够长（40 字以上），
         * 或者正好截在一个句末、换行处。原来给短了一律算，「哈哈|哈哈」插入、撤销后光标右挪一格到「哈哈哈|哈」，重做也亮着（0.99 复审 Q4）。
         */
        fun starts(after: String, tail: String): Boolean {
            if (after.startsWith(tail)) return true
            if (after.isEmpty() || !tail.startsWith(after)) return false
            val given = after.codePointLength()
            if (given >= Around.KEEP) return true
            val chars = tail.codePoints().toArray()
            return startsSentence(chars, given) || chars.getOrNull(given)?.let(::isNewline) == true
        }

        /**
         * chars 里 index 处是不是一句的开头：前一个字是句末、换行，或者前面是英文「. 」「! 」「? 」（0.99 复审 Q8），
         * 或者正好截在英文句号和后面的空格之间（「.|␣」，0.99 复审 S10）。
         */
        private fun startsSentence(chars: IntArray, index: Int): Boolean {
            if (index <= 0 || index > chars.size) return true
            val previous = chars[index - 1]
            if (previous in SENTENCE_ENDS || isNewline(previous)) return true
            if (previous in LATIN_ENDS && index < chars.size && chars[index] == ' '.code) return true
            return previous == ' '.code && index >= 2 && chars[index - 2] in LATIN_ENDS
        }

        /** 换行（同 Swift Character.isNewline：\n、\r、垂直制表、换页、NEL、行分隔符、段分隔符）。 */
        private fun isNewline(c: Int): Boolean = c in 0x0A..0x0D || c == 0x85 || c == 0x2028 || c == 0x2029

        private fun String.endsWithNewline(): Boolean = isNotEmpty() && isNewline(codePointBefore(length))

        private fun set(s: String) = s.codePoints().toArray().toSet()
        private val LATIN_ENDS = set(".!?")
        private val SENTENCE_ENDS = set("。．！？!?；;…\n\r")

        /** 真正的输入框不会以这些标点开头，光标前那一截以它们开头就是被系统截过的。 */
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

private fun String.codePointLength(): Int = codePointCount(0, length)

private fun String.prefixCodePoints(n: Int): String =
    if (codePointLength() <= n) this else substring(0, offsetByCodePoints(0, n))

private fun String.suffixCodePoints(n: Int): String =
    if (codePointLength() <= n) this else substring(offsetByCodePoints(length, -n))
