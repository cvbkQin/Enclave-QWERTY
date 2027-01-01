package cn.enclavekb.enclave.voice

/**
 * X-ASR 识别结果的整理（T130）。纯逻辑，JVM 上有单元测试。
 *
 * X-ASR 自己会加标点，但和 SenseVoice 的习惯不一样：
 * - 中文标点后面多一个空格（「这是第一种， 第二种」）：去掉；
 * - 中文句子里偶尔出半角的逗号、句号（「是星期三.」）：前面是汉字的换成全角；英文里的（「Monday, today」）不动；
 * - 数字只整理明确的百分比、时间和带单位的数值，口语省略、约数、专名等保留原文。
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

    private const val DIGITS = "零〇一二两三四五六七八九"
    private const val NUMBER = DIGITS + "十百千万亿兆0123456789"
    private const val MONEY = "港元|港币|美元|美金|欧元|日元|澳元|加元|人民币|元|块|角|毛"
    // 先吃完数串再分类，连同不支持的混写、重复小数点一起保留，不能从中间重新匹配。
    private val expression = Regex(
        "(百分之)?([$NUMBER]++点钟[$NUMBER]++(?=分)|[$NUMBER][${NUMBER}点]*+)" +
            "($MONEY|个百分点|分钟|秒钟|个小时|小时|公里|千米|厘米|毫米|公斤|分|秒|年|月|日|号|岁|米|斤|克|度|层|楼)?"
    )
    private val moneyUnits = MONEY.split('|').toSet()
    private val minor = Regex("([${NUMBER}点]++)(分|$MONEY)?")
    private val wholeUnits = setOf("年", "月", "日", "号", "楼", "层", "角", "毛")
    private val protectedSuffix = Regex("元(?:里|素|旦|宵|年|化|一次|二次|方程)|角(?:形|星|函数|洲|架)|块儿|度(?:空间|假)|秒杀")
    private val priceSuffix = Regex("钱|整|起|以上|以下|左右|以内|每|包邮|纸币|硬币|就送|优惠")
    private val listSuffix = Regex("建议|原因|意见|看法|要求|区别|说明|问题|注意事项")

    fun numbers(s: String): String = buildString {
        var pos = 0
        while (pos < s.length) {
            val match = expression.find(s, pos) ?: break
            val start = match.range.first
            append(s, pos, start)
            val (_, percentPrefix, token, suffix) = match.groupValues
            // 「千克」「千米」的千属于单位，尤其不能吞掉小数后的千。
            val kilo = (suffix == "克" || suffix == "米") && token.endsWith('千')
            val raw = if (kilo) token.dropLast(1) else token
            val unit = if (kilo) "千$suffix" else suffix
            var end = match.range.last + 1
            val unitStart = end - unit.length
            // 元角分作为一个整体。后面多了一个金额、位数不明或单位倒序时整段不改。
            var tail = ""
            var valid = true
            if (unit in moneyUnits) {
                var previous = if (unit == "角" || unit == "毛") 1 else 2
                while (true) {
                    val next = minor.matchAt(s, end) ?: break
                    val (_, digit, name) = next.groupValues
                    val place = when (name) {
                        "角", "毛" -> 1
                        "分" -> 0
                        else -> -1
                    }
                    if (place !in 0 until previous || digit.length != 1 || digit[0] !in DIGITS || '点' in raw) {
                        valid = false
                    } else if (valid) {
                        tail += digitValue(digit[0]).toString() + name
                    }
                    previous = place
                    end = next.range.last + 1
                }
            }
            val converted = when {
                !valid || raw.isEmpty() || raw.length > 32 || raw.any { it in '0'..'9' } -> null
                s.getOrNull(start - 1) == '几' || s.startsWith("分之", start - 2) -> null
                percentPrefix.isNotEmpty() -> percent(raw, unit)
                protectedSuffix.matchesAt(s, unitStart) -> null
                else -> format(raw, unit, s, start, end, tail.isNotEmpty())
            }
            if (converted == null) append(s, start, end) else append(converted).append(tail)
            pos = end
        }
        append(s, pos, s.length)
    }

    private fun percent(raw: String, unit: String): String? {
        if (unit.isNotEmpty() || raw.any { it in "万亿兆" }) return null
        val text = when {
            raw == "百" -> "100"
            '点' in raw -> decimal(raw)
            else -> integer(raw)
        }
        return text?.plus("%")
    }

    private fun format(raw: String, unit: String, s: String, start: Int, end: Int, hasMinor: Boolean): String? {
        val before = s.getOrNull(start - 1)
        val after = s.getOrNull(end)
        if ('点' in raw) {
            val hour = raw.substringBefore('点')
            val separator = if ("点钟" in raw) "点钟" else "点"
            val rest = raw.substringAfter(separator)
            if (unit == "分" || (rest.isEmpty() && unit.isEmpty())) {
                if (before == '第' || before == '这' || before == '那' || after == '之' || after == '儿') return null
                val h = integer(hour) ?: return null
                if (h.toIntOrNull() !in 0..23) return null
                if (rest.isEmpty()) {
                    if (listSuffix.matchesAt(s, end) || (before == '有' && after == null)) return null
                    return if (unit.isEmpty() && (hour != "一" || after == '钟')) h + "点" else null
                }
                val minute = integer(rest) ?: return null
                if (minute.toIntOrNull() !in 0..59) return null
                return h + separator + minute + "分"
            }
            if (unit.isEmpty() || unit in wholeUnits) return null
            return decimal(raw)?.plus(unit)
        }
        if (unit.isEmpty() || raw == "零" || raw == "〇") return null
        if (unit == "分") return null
        // 「三元」后面还跟着汉字，可能是地名或术语（三元桥、四元数）。有明确金额线索再转。
        if (unit == "元" && !hasMinor && raw.length == 1 && after != null && isCjk(after) &&
            !priceSuffix.matchesAt(s, end)) return null
        if (!hasMinor && after != '钱' && (unit == "角" || unit == "毛" || unit == "块" && raw == "一")) return null
        if (unit == "月" && after == '天' && !s.startsWith("天气", end)) return null
        if (raw == "一" && unit !in setOf("月", "号") && !(unit == "日" && before == '月') && unit !in moneyUnits) return null
        // 逐位报数保留每一个零和末尾的量级；不能把「七零零万」按七百万的位权猜算。
        if (unit in moneyUnits && raw.last() in "万亿") {
            val prefix = raw.dropLast(1)
            if (prefix.length > 1 && prefix.any { it == '零' || it == '〇' } && prefix.all { it in DIGITS }) {
                return value(prefix)?.plus(raw.last())?.plus(unit)
            }
        }
        val text = if (unit == "年" && raw.length == 4) value(raw) else integer(raw)
        if (text == null) return null
        if (unit == "月" && text.toIntOrNull() !in 1..12) return null
        if (unit == "日" && text.toIntOrNull() !in 1..31) return null
        return text + unit
    }

    // 多个单字数字可能是约数（「五六年」）。逐位数只在年份、编号、小数位等明确位置使用。
    private fun integer(s: String): String? {
        if (s.length > 1 && s.all { it in DIGITS } && s.first() !in "零〇") return null
        return value(s)
    }

    private fun decimal(s: String): String? {
        val whole = integer(s.substringBefore('点')) ?: return null
        val right = s.substringAfter('点')
        val scale = if (right.lastOrNull() == '万' || right.lastOrNull() == '亿') right.takeLast(1) else ""
        val fraction = right.removeSuffix(scale)
        if (fraction.isEmpty() || !fraction.all { it in DIGITS && it != '两' }) return null
        val digits = value(fraction) ?: return null
        return "$whole.$digits$scale"
    }

    private fun digitValue(c: Char): Int = when (c) {
        '〇' -> 0
        '两' -> 2
        else -> "零一二三四五六七八九".indexOf(c)
    }

    /** 亿、万分节，每节最多四位。只有明确读出零才允许跳过中间位。 */
    fun value(s: String): String? {
        if (s.isEmpty() || s.length > 32) return null
        if (s.all { it in DIGITS }) {
            if (s.length > 1 && '两' in s) return null
            return s.map { digitValue(it) }.joinToString("")
        }
        if (s == "千万") return "10000000"
        var total = 0L
        var start = 0
        var lastScale = 1_000_000_000L
        for (i in 0..s.length) {
            val scale = when (s.getOrNull(i)) {
                '亿' -> 100_000_000L
                '万' -> 10_000L
                null -> 1L
                else -> continue
            }
            if (scale >= lastScale) return null
            if (i == start) return if (i == s.length) total.toString() else null
            val section = s.substring(start, i)
            val zero = section.first() in "零〇"
            val number = block(if (zero) section.drop(1) else section) ?: return null
            if (zero && total == 0L) return null
            if (total > 0 && zero != (number * scale < lastScale / 10)) return null
            total += number * scale
            lastScale = scale
            start = i + 1
        }
        return total.toString()
    }

    private fun block(s: String): Int? {
        var sum = 0
        var last = 10_000
        var digit = 0
        var zero = false
        for ((index, c) in s.withIndex()) {
            when (c) {
                '零', '〇' -> {
                    if (zero || digit != 0 || last <= 10 || index == 0) return null
                    zero = true
                }
                '十', '百', '千' -> {
                    val place = when (c) { '十' -> 10; '百' -> 100; else -> 1000 }
                    if (place >= last || (sum > 0 && zero != (place * 10 < last))) return null
                    if (digit == 0 && !(index == 0 && place == 10)) return null
                    sum += maxOf(1, digit) * place
                    digit = 0
                    last = place
                    zero = false
                }
                else -> {
                    if (digit != 0 || c !in DIGITS) return null
                    digit = digitValue(c)
                }
            }
        }
        if (digit == 0 && (zero || sum == 0)) return null
        if (digit != 0 && sum > 0 && last != 10 && !zero) return null
        return sum + digit
    }
}
