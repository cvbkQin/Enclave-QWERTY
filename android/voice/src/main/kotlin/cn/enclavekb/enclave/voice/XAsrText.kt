package cn.enclavekb.enclave.voice

/**
 * X-ASR 识别结果的整理（T130）。纯逻辑，JVM 上有单元测试。
 *
 * X-ASR 自己会加标点，但和 SenseVoice 的习惯不一样：
 * - 中文标点后面多一个空格（「这是第一种， 第二种」）：去掉；
 * - 中文句子里偶尔出半角的逗号、句号（「是星期三.」）：前面是汉字的换成全角；英文里的（「Monday, today」）不动；
 * - 数字一律出汉字（「早上九点」）：时间、日期、钱数这类带单位的换成阿拉伯数字（「早上9点」），和 SenseVoice 开了 ITN 一样。
 *   sherpa-onnx 自带的 itn_zh_number.fst 见数字就换，「一般」会变成「1般」、「第一种」变成「第1种」，所以不用它，
 *   只换后面跟着下面这些单位的，单独一个「一」（「快一点」「一年四季」）也不换。
 */
object XAsrText {
    fun normalize(raw: String): String {
        var s = raw.trim()
        s = halfToFullPunct(s)
        s = s.replace(SPACE_AFTER_FULL, "$1")
        s = numbers(s)
        return s
    }

    private val SPACE_AFTER_FULL = Regex("([，。？！；：、])[ \\t]+")

    private fun isCjk(c: Char) = c in '一'..'鿿' || c in '㐀'..'䶿'

    private val FULL = mapOf(',' to '，', '.' to '。', '?' to '？', '!' to '！', ';' to '；', ':' to '：')

    /** 前面是汉字、后面是空白、汉字或到头了的半角标点换成全角。「3.5」「Mr. Li」不动（前面不是汉字）。 */
    private fun halfToFullPunct(s: String): String {
        if (s.none { it in FULL }) return s
        val sb = StringBuilder(s.length)
        for (i in s.indices) {
            val c = s[i]
            val full = FULL[c]
            if (full != null && i > 0 && isCjk(s[i - 1])) {
                val next = s.getOrNull(i + 1)
                if (next == null || next.isWhitespace() || isCjk(next)) {
                    sb.append(full)
                    continue
                }
            }
            sb.append(c)
        }
        return sb.toString()
    }

    private const val NUMERAL = "零〇一二两三四五六七八九十百千万"

    /**
     * 换成阿拉伯数字的单位。
     * - 「点」只认钟点：后面跟着数字的是小数（「三点五米」）不换；单独一个「一」的「一点」多半是「一点儿」，也不换；
     * - 「分」后面跟「之」是分数（「三分之一」），不换；
     * - 前面紧挨着「点」或阿拉伯数字的不换（小数的后半截）。
     */
    private val UNIT = Regex(
        "(?<![点0-9])([$NUMERAL]+)(?=(点钟|点(?![$NUMERAL])|分钟|分(?!之)|秒钟|秒|个小时|小时|年|月|日|号|岁|元|块|毛|角|公里|千米|厘米|米|公斤|斤|克|度|层|楼))",
    )

    /** 「九点三十分」「十一点零五分」：钟点带分钟。 */
    private val CLOCK = Regex("([$NUMERAL]+)点(钟)?([$NUMERAL]+)分(?!之)")

    /** 「百分之五十」→「50%」。 */
    private val PERCENT = Regex("百分之([$NUMERAL]+)")

    fun numbers(s: String): String {
        var out = PERCENT.replace(s) { m -> value(m.groupValues[1])?.let { "$it%" } ?: m.value }
        out = CLOCK.replace(out) { m ->
            // 「零五」逐位读成「05」，照原样留着前面的 0。
            val h = value(m.groupValues[1])
            val min = value(m.groupValues[3])
            if (h == null || min == null || h.toLong() > 24 || min.toLong() > 59) m.value
            else "${h}点${m.groupValues[2]}${min}分"
        }
        out = UNIT.replace(out) { m ->
            val num = m.groupValues[1]
            val unit = m.groupValues[2]
            // 单独一个「一」：「一年四季」「快一点」「一块儿」……不换；「一月」「一号」是日期，换。单独的「零」也不换。
            if (num == "零" || num == "〇" || num == "一" && unit != "月" && unit != "号") return@replace m.value
            // 「十几」「几十」这类约数不会进来（「几」不在 NUMERAL 里）；「三四十」在 value 里认出来不换。
            value(num) ?: m.value
        }
        return out
    }

    private val DIGIT = mapOf('零' to 0, '〇' to 0, '一' to 1, '二' to 2, '两' to 2, '三' to 3, '四' to 4, '五' to 5, '六' to 6, '七' to 7, '八' to 8, '九' to 9)

    /**
     * 汉字数字换成阿拉伯数字的写法；看不懂的返回 null（原样留着）。
     * - 只有 零〇一二…九：逐位读（「二零二五」→「2025」）；
     * - 带 十百千万：按数值算（「三十」→「30」、「十二」→「12」、「一百零五」→「105」、「三万五千」→「35000」）。
     */
    fun value(s: String): String? {
        if (s.isEmpty()) return null
        if (s.all { it in DIGIT }) {
            if (s.length > 1 && s.count { it == '两' } > 0) return null
            return s.map { DIGIT.getValue(it) }.joinToString("")
        }
        var total = 0L
        var section = 0L
        var digit = -1L
        var lastUnit = Long.MAX_VALUE
        for (c in s) {
            when (c) {
                in DIGIT -> {
                    if (digit >= 0 && DIGIT.getValue(c) != 0 && digit != 0L) return null // 两个数字连着又带单位：「三四十」这类约数，不换
                    digit = DIGIT.getValue(c).toLong()
                }
                '十', '百', '千' -> {
                    val unit = when (c) { '十' -> 10L; '百' -> 100L; else -> 1000L }
                    if (unit >= lastUnit) return null
                    lastUnit = unit
                    section += (if (digit < 0) 1 else digit) * unit
                    digit = -1
                }
                '万' -> {
                    section += digit.coerceAtLeast(0)
                    if (section == 0L) return null
                    total += section * 10_000
                    section = 0
                    digit = -1
                    lastUnit = Long.MAX_VALUE
                }
                else -> return null
            }
        }
        section += digit.coerceAtLeast(0)
        return (total + section).toString()
    }
}
