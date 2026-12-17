package cn.enclavekb.enclave.logic.quick

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.LocalDateTime
import java.util.Locale
import kotlin.math.abs

/**
 * 快捷输入（iOS 0.95 A6），对应 Keyboard/QuickInput.swift：
 * - 全键盘打 rq、sj、xq：候选第二个起给出今天的日期、现在的时间、星期几；
 * - 全键盘先打 v 再打数字（123.45）：候选是大写金额、大写数字、中文数字；
 * - 打完「1+2=」这样的算式：候选栏给出结果。
 */
object QuickInput {
    // MARK: 日期、时间、星期

    /** rq、sj、xq 对应的候选；别的输入为 null。 */
    fun dateCandidates(raw: String, now: LocalDateTime = LocalDateTime.now()): List<String>? {
        val year = now.year
        val month = now.monthValue
        val day = now.dayOfMonth
        val hour = now.hour
        val minute = now.minute
        // java.time 的星期一是 1、星期日是 7。
        val week = listOf("一", "二", "三", "四", "五", "六", "日")[now.dayOfWeek.value - 1]
        val time = String.format(Locale.ROOT, "%02d:%02d", hour, minute)
        return when (raw) {
            "rq" -> listOf("${year}年${month}月${day}日", String.format(Locale.ROOT, "%04d-%02d-%02d", year, month, day), "${month}月${day}日")
            "sj" -> listOf(time, "${hour}点${minute}分", "${year}年${month}月${day}日 $time")
            "xq" -> listOf("星期$week", "周$week", "${month}月${day}日 星期$week")
            else -> null
        }
    }

    // MARK: v + 数字

    /** v 后面能接的键：数字和小数点。 */
    fun isNumberKey(key: String): Boolean = key.length == 1 && (key[0] in '0'..'9' || key == ".")

    /** v 后面打的数字：大写金额、大写数字、中文数字，最后是数字本身。 */
    fun numberCandidates(digits: String): List<String> {
        val (integer, fraction) = split(digits) ?: return listOf(digits)
        val result = mutableListOf<String>()
        amount(integer, fraction)?.let { result.add(it) }
        val upper = chinese(integer, true) + if (fraction.isEmpty()) "" else "点" + fraction.map { UPPER[it - '0'] }.joinToString("")
        val lower = chinese(integer, false) + if (fraction.isEmpty()) "" else "点" + fraction.map { LOWER[it - '0'] }.joinToString("")
        for (text in listOf(upper, lower, digits)) if (text !in result) result.add(text)
        return result
    }

    private val UPPER = listOf("零", "壹", "贰", "叁", "肆", "伍", "陆", "柒", "捌", "玖")
    private val LOWER = listOf("零", "一", "二", "三", "四", "五", "六", "七", "八", "九")

    /** 整数部分去掉开头的 0，最多 16 位；小数点只能有一个。 */
    private fun split(digits: String): kotlin.Pair<String, String>? {
        val parts = digits.split('.')
        if (parts.size > 2 || digits.isEmpty() || digits == ".") return null
        if (parts.any { p -> p.any { it !in '0'..'9' } }) return null
        val integer = parts[0].trimStart('0').ifEmpty { "0" }
        if (integer.length > 16) return null
        return integer to (if (parts.size == 2) parts[1] else "")
    }

    /** 大写金额：小数最多两位（角、分）；整数是 0 时只写角分，都是 0 写「零元整」。 */
    private fun amount(integer: String, fraction: String): String? {
        if (fraction.length > 2) return null
        val jiao = fraction.firstOrNull()?.let { it - '0' } ?: 0
        val fen = if (fraction.length > 1) fraction.last() - '0' else 0
        var text = if (integer == "0") "" else chinese(integer, true) + "元"
        if (jiao == 0 && fen == 0) return (text.ifEmpty { "零元" }) + "整"
        if (jiao > 0) text += UPPER[jiao] + "角" else if (text.isNotEmpty()) text += "零"
        text += if (fen > 0) UPPER[fen] + "分" else "整"
        return text
    }

    /** 整数读成中文：四位一节（个、万、亿、兆），节内拾佰仟，中间的 0 读一个「零」。 */
    private fun chinese(integer: String, upper: Boolean): String {
        val digits = if (upper) UPPER else LOWER
        val units = if (upper) listOf("", "拾", "佰", "仟") else listOf("", "十", "百", "千")
        val sections = listOf("", "万", "亿", "兆")
        val values = integer.map { it - '0' }
        if (values.all { it == 0 }) return digits[0]
        val groups = mutableListOf<List<Int>>()
        var rest = values
        while (rest.isNotEmpty()) {
            groups.add(0, rest.takeLast(4))
            rest = rest.dropLast(4)
        }
        val result = StringBuilder()
        var needZero = false
        for ((g, group) in groups.withIndex()) {
            val section = sections[groups.size - 1 - g]
            if (group.all { it == 0 }) {
                needZero = result.isNotEmpty()
                continue
            }
            val padded = List(4 - group.size) { 0 } + group
            for ((i, value) in padded.withIndex()) {
                if (value == 0) {
                    if (result.isNotEmpty()) needZero = true
                    continue
                }
                if (needZero) { result.append(digits[0]); needZero = false }
                result.append(digits[value]).append(units[3 - i])
            }
            result.append(section)
            needZero = padded.last() == 0
        }
        // 「一十二」读作「十二」（只在开头、小写时）。
        if (!upper && result.startsWith("一十")) result.deleteCharAt(0)
        return result.toString()
    }

    // MARK: 算式

    /** 输入框里光标前以「=」结尾的算式（1+2=、3×4.5=、(1+2)÷3=），算出结果；不是算式或算不出时为 null。 */
    fun calculate(before: String): String? {
        if (!before.endsWith("=") && !before.endsWith("＝")) return null
        val allowed = "0123456789.+-*/×÷()（）＋－＊／".toSet()
        val body = before.dropLast(1)
        val expression = body.takeLastWhile { it in allowed }
        if (expression.none { it.isDigit() } || expression.none { it in "+-*/×÷＋－＊／" }) return null
        val parser = Parser(expression.map(::normalized))
        val value = parser.expression() ?: return null
        if (!parser.atEnd || !value.isFinite()) return null
        return format(value)
    }

    private fun normalized(c: Char): Char = when (c) {
        '×', '＊' -> '*'
        '÷', '／' -> '/'
        '＋' -> '+'
        '－' -> '-'
        '（' -> '('
        '）' -> ')'
        else -> c
    }

    /** 最多 10 位有效数字，去掉末尾的 0（照 C 的 %.10g）。 */
    fun format(value: Double): String {
        if (value == Math.rint(value) && abs(value) < 1e15) return value.toLong().toString()
        var text = formatG(value, 10)
        if (text.contains('.') && !text.contains('e')) {
            text = text.trimEnd('0').trimEnd('.')
        }
        return text
    }

    /** C 的 %.<p>g：有效数字 p 位，指数在 [-4, p) 时写小数，否则写科学计数法；去掉末尾的 0。 */
    private fun formatG(value: Double, precision: Int): String {
        if (value == 0.0) return "0"
        val rounded = BigDecimal(value).round(MathContext(precision, RoundingMode.HALF_EVEN))
        val exponent = rounded.precision() - rounded.scale() - 1
        if (exponent < -4 || exponent >= precision) {
            val mantissa = rounded.movePointLeft(exponent).setScale(precision - 1, RoundingMode.HALF_EVEN)
                .stripTrailingZeros().toPlainString()
            val sign = if (exponent < 0) "-" else "+"
            return "${mantissa}e$sign${String.format(Locale.ROOT, "%02d", abs(exponent))}"
        }
        return rounded.setScale(maxOf(precision - 1 - exponent, 0), RoundingMode.HALF_EVEN).stripTrailingZeros().toPlainString()
    }

    /** 加减乘除和括号，先乘除后加减。 */
    private class Parser(private val chars: List<Char>) {
        private var index = 0
        val atEnd: Boolean get() = index == chars.size

        fun expression(): Double? {
            var value = term() ?: return null
            while (index < chars.size && (chars[index] == '+' || chars[index] == '-')) {
                val op = chars[index++]
                val rhs = term() ?: return null
                value = if (op == '+') value + rhs else value - rhs
            }
            return value
        }

        private fun term(): Double? {
            var value = factor() ?: return null
            while (index < chars.size && (chars[index] == '*' || chars[index] == '/')) {
                val op = chars[index++]
                val rhs = factor() ?: return null
                if (op == '/' && rhs == 0.0) return null
                value = if (op == '*') value * rhs else value / rhs
            }
            return value
        }

        private fun factor(): Double? {
            if (index >= chars.size) return null
            if (chars[index] == '-') { index++; return factor()?.let { -it } }
            if (chars[index] == '(') {
                index++
                val value = expression() ?: return null
                if (index >= chars.size || chars[index] != ')') return null
                index++
                return value
            }
            val start = index
            while (index < chars.size && (chars[index].isDigit() || chars[index] == '.')) index++
            if (index == start) return null
            return chars.subList(start, index).joinToString("").toDoubleOrNull()
        }
    }
}

/** 长按弹出的一排：main 正对按键、默认选中，left 从近到远往左排，right 往右排。对应 iOS 的 AlternatesRow。 */
data class AlternatesRow(val main: String, val left: List<String>, val right: List<String>)

/**
 * 26 键空格旁的「，。」键，对应 iOS 的 Shared/QuickPunct.swift：点一下逗号，往上划句号，长按弹一排标点。
 * 中文出全角，英文出半角。
 */
object QuickPunct {
    fun tap(chinese: Boolean) = if (chinese) "，" else ","
    fun up(chinese: Boolean) = if (chinese) "。" else "."
    fun row(chinese: Boolean): AlternatesRow =
        if (chinese) AlternatesRow("，", listOf("？", "！", "、"), listOf("。", "；"))
        else AlternatesRow(",", listOf("?", "!", "'"), listOf(".", ";"))

    /** 「，。」键放在空格哪边，默认右边。 */
    enum class Side(val id: String) { LEFT("left"), RIGHT("right") }
}

/**
 * 「常用 / 剪贴板」面板左右两栏的比例，对应 iOS 的 Shared/QuickSplit.swift。split 是左栏占的比例：
 * 默认各 1/2；松手在 1/3、1/2、2/3 附近（±4%）轻吸附；任一栏小于 1/6 收成竖条（split 记成 0 或 1）。
 */
object QuickSplit {
    const val STANDARD = 0.5
    val snaps = listOf(1.0 / 3, 0.5, 2.0 / 3)
    const val SNAP_RANGE = 0.04
    const val COLLAPSE_BELOW = 1.0 / 6
    /** 收起那一栏的竖条宽（dp）。 */
    const val STRIP_WIDTH = 34.0

    enum class Side { PHRASES, CLIPBOARD }

    /** 存着的比例；没存过、坏了都当 1/2。 */
    fun stored(value: Double?): Double = if (value == null || !value.isFinite() || value < 0 || value > 1) STANDARD else value

    /** 松手后定下来的比例和这次有没有吸附。 */
    fun settle(raw: Double): kotlin.Pair<Double, Boolean> {
        val value = raw.coerceIn(0.0, 1.0)
        if (value < COLLAPSE_BELOW) return 0.0 to true
        if (value > 1 - COLLAPSE_BELOW) return 1.0 to true
        snaps.firstOrNull { abs(it - value) <= SNAP_RANGE }?.let { return it to true }
        return value to false
    }

    fun collapsedSide(split: Double): Side? = when {
        split <= 0 -> Side.PHRASES
        split >= 1 -> Side.CLIPBOARD
        else -> null
    }

    /** 两栏的宽：available 是去掉中间分割线后剩下的宽。 */
    fun widths(split: Double, available: Double): kotlin.Pair<Double, Double> {
        val width = maxOf(available, STRIP_WIDTH * 2)
        return when (collapsedSide(split)) {
            Side.PHRASES -> STRIP_WIDTH to width - STRIP_WIDTH
            Side.CLIPBOARD -> width - STRIP_WIDTH to STRIP_WIDTH
            null -> {
                val left = (width * split).coerceIn(STRIP_WIDTH, width - STRIP_WIDTH)
                left to width - left
            }
        }
    }

    /** 拖动时上方小气泡里的比例：在吸附点附近写分数，否则写百分比。 */
    fun fraction(value: Double): String {
        val names = listOf(1.0 / 3 to "1/3", 0.5 to "1/2", 2.0 / 3 to "2/3")
        names.firstOrNull { abs(it.first - value) <= SNAP_RANGE }?.let { return it.second }
        return "${Math.round(value * 100)}%"
    }
}
