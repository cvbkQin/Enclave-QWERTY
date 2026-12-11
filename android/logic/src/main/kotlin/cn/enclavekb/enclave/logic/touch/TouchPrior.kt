package cn.enclavekb.enclave.logic.touch

import cn.enclavekb.enclave.logic.correction.TouchTrail
import cn.enclavekb.enclave.logic.pinyin.DoublePinyin
import cn.enclavekb.enclave.logic.pinyin.PinyinSyllables
import kotlin.math.abs
import kotlin.math.exp

/**
 * 键盘界面（07-4）交给输入逻辑的一个键：在哪、多大、是什么键。坐标用像素或 dp 都行，只要同一套。
 * kind：LETTER 是全键盘字母键（symbol 是字母），NINE 是九宫格数字键（symbol 是 2–9），OTHER 不参与动态热区和纠错。
 */
data class KeyRect(
    val kind: Kind,
    val symbol: String,
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
) {
    enum class Kind { LETTER, NINE, OTHER }

    val centerX: Float get() = left + width / 2
    val centerY: Float get() = top + height / 2
}

/**
 * 动态热区，对应 iOS 的 Keyboard/TouchPrior.swift：打拼音时手指落在两个键交界附近，判给按拼音规律更可能的那个。
 * 全键盘按字母算，九宫格按数字串算。键的样子不变，只是判定悄悄偏向可能的字母；按在键中间时永远是那个键。
 */
class TouchPrior(private val calibration: TouchCalibration? = null) {
    private enum class Mode {
        LETTERS, DIGITS;

        val syllables: Set<String> get() = if (this == LETTERS) TouchPrior.syllables else digitSyllables
        val prefixes: Set<String> get() = if (this == LETTERS) TouchPrior.prefixes else digitPrefixes

        fun belongs(c: Char): Boolean = if (this == LETTERS) c in 'a'..'z' || c in 'A'..'Z' else c in '2'..'9'
    }

    private fun mode(key: KeyRect): Mode? = when (key.kind) {
        KeyRect.Kind.LETTER -> Mode.LETTERS
        KeyRect.Kind.NINE -> Mode.DIGITS
        KeyRect.Kind.OTHER -> null
    }

    private fun symbol(key: KeyRect, mode: Mode): Char? {
        val text = when {
            key.kind == KeyRect.Kind.LETTER && mode == Mode.LETTERS -> key.symbol.lowercase()
            key.kind == KeyRect.Kind.NINE && mode == Mode.DIGITS -> key.symbol
            else -> return null
        }
        if (text.length != 1 || !mode.belongs(text[0])) return null
        return text[0]
    }

    private fun shift(char: Char, mode: Mode): TouchCalibration.Shift =
        calibration?.shift(calibrationKey(char, mode)) ?: TouchCalibration.Shift.ZERO

    /**
     * 落点 (x, y)、原本命中的键 hit；只在字母键之间换。raw：已经打了、还没上屏的拼音，不在打拼音时为 null（只按手指习惯校准）。
     * doublePinyin：全键盘是双拼时按键对算。
     */
    fun resolve(x: Float, y: Float, hit: KeyRect, keys: List<KeyRect>, raw: String?, doublePinyin: DoublePinyin? = null): KeyRect {
        val mode = mode(hit) ?: return hit
        val hitChar = symbol(hit, mode) ?: return hit
        val hitShift = shift(hitChar, mode)
        if (abs((x - hit.centerX) / hit.width - hitShift.dx) < CENTER_X && abs((y - hit.centerY) / hit.height - hitShift.dy) < CENTER_Y) {
            return hit
        }
        val neighbors = keys.filter { key ->
            if (symbol(key, mode) == null) return@filter false
            val dx = abs(x - key.centerX) / key.width
            val dy = abs(y - key.centerY) / key.height
            dx < 1.1 && dy < 0.9
        }
        if (neighbors.size <= 1) return hit
        val context = if (doublePinyin == null) raw?.let { Context(it, mode) } else null
        val phase = if (doublePinyin != null && mode == Mode.LETTERS) raw?.let { DoublePinyin.hintPhase(it.lowercase()) } else null
        var best = hit
        var bestScore = -1.0
        for (key in neighbors) {
            val char = symbol(key, mode) ?: continue
            // 键的中心按手指习惯挪过（没学到时不挪）。
            val s = shift(char, mode)
            val dx = (x - key.centerX).toDouble() / key.width - s.dx
            val dy = (y - key.centerY).toDouble() / key.height - s.dy
            val spatial = exp(-(dx * dx + dy * dy) / (2 * SIGMA * SIGMA))
            var weight = context?.weight(char) ?: 1.0
            if (doublePinyin != null && phase != null && !doublePinyin.keyFits(char, phase)) weight = DOUBLE_PINYIN_MISFIT
            val score = spatial * weight
            if (score > bestScore) {
                bestScore = score
                best = key
            }
        }
        return best
    }

    /** 纠错的触点解码（TouchTrail）：这个键打出的字母（小写）或数字，和落点相对（按手指习惯挪过的）键中心的偏移。别的键为 null。 */
    fun trailEntry(key: KeyRect, x: Float, y: Float): kotlin.Pair<Char, TouchTrail.Offset>? {
        val mode = mode(key) ?: return null
        val char = symbol(key, mode) ?: return null
        val s = shift(char, mode)
        return char to TouchTrail.Offset(
            (x - key.centerX).toDouble() / key.width - s.dx,
            (y - key.centerY).toDouble() / key.height - s.dy,
        )
    }

    /** 校准用的键名：全键盘和九宫格分开记。别的键不校准。 */
    fun calibrationKey(key: KeyRect): String? {
        val mode = mode(key) ?: return null
        val char = symbol(key, mode) ?: return null
        return calibrationKey(char, mode)
    }

    private fun calibrationKey(char: Char, mode: Mode) = (if (mode == Mode.LETTERS) "q:" else "9:") + char

    /** 已打的拼音能怎么切：哪些位置之前恰好切成完整音节，以及从这些位置起剩下的那截（正在拼的音节）。 */
    private class Context(raw: String, mode: Mode) {
        val partial: List<String>
        val complete: Boolean
        val prefixes: Set<String> = mode.prefixes

        init {
            val syllables = mode.syllables
            // 只看最后一个分隔符（九宫格还有选拼音后留下的字母）之后的部分，最多 16 个。
            val lower = raw.lowercase()
            var end = lower.length
            while (end > 0 && !mode.belongs(lower[end - 1])) end--
            var start = end
            while (start > 0 && mode.belongs(lower[start - 1])) start--
            val tail = lower.substring(start, end)
            val s = tail.takeLast(16)
            val reachable = BooleanArray(s.length + 1)
            reachable[0] = true
            for (i in s.indices) {
                if (!reachable[i]) continue
                for (length in 1..minOf(6, s.length - i)) {
                    if (s.substring(i, i + length) in syllables) reachable[i + length] = true
                }
            }
            partial = s.indices.filter { reachable[it] }.map { s.substring(it) }.filter { it in prefixes }
            complete = reachable[s.length]
        }

        fun weight(char: Char): Double {
            // 已打的字母本来就拼不成拼音（比如混着打的英文）：没法判断，不偏。
            if (partial.isEmpty() && !complete) return 1.0
            if (partial.any { (it + char) in prefixes }) return EXTENDS
            if (complete && char.toString() in prefixes) return if (partial.isEmpty()) EXTENDS else STARTS
            return IMPOSSIBLE
        }
    }

    companion object {
        /** 每个键的「手指偏差」，按键宽高算的标准差。越小越相信落点。 */
        private const val SIGMA = 0.45
        /** 下一个字母接着拼成当前音节、开始新音节、哪种都不行。 */
        private const val EXTENDS = 1.0
        private const val STARTS = 0.55
        private const val IMPOSSIBLE = 0.08
        /** 落在命中键中间这一块就不换。 */
        private const val CENTER_X = 0.25
        private const val CENTER_Y = 0.3
        /** 双拼该按第二个键时，和前一个键拼不上的字母的权重。 */
        private const val DOUBLE_PINYIN_MISFIT = 0.3

        /** 完整音节，加上方案里认的写法：单独的声母（简拼）、ü 写成 v、ong 少个 g、ng 打成 gn。 */
        val syllables: Set<String> by lazy {
            val result = PinyinSyllables.all.toHashSet()
            for (initial in listOf("b", "p", "m", "f", "d", "t", "n", "l", "g", "k", "h", "j", "q", "x", "r", "z", "c", "s", "y", "w")) {
                result.add(initial)
            }
            for (syllable in PinyinSyllables.all) {
                val first = syllable.first()
                if (first in "jqxy" && syllable.drop(1).startsWith("u")) result.add("${first}v" + syllable.drop(2))
                if (syllable.endsWith("ong")) result.add(syllable.dropLast(1))
                if (syllable.endsWith("ng")) {
                    val vowel = syllable.dropLast(2).lastOrNull()
                    if (vowel != null && vowel in "aeio") result.add(syllable.dropLast(2) + "gn")
                }
            }
            result
        }

        /** 所有音节的前缀（含完整音节）。 */
        val prefixes: Set<String> by lazy {
            val result = HashSet<String>()
            for (syllable in syllables) for (length in 1..syllable.length) result.add(syllable.take(length))
            result
        }

        val digitSyllables: Set<String> by lazy { syllables.map(PinyinSyllables::digits).toHashSet() }
        val digitPrefixes: Set<String> by lazy { prefixes.map(PinyinSyllables::digits).toHashSet() }
    }
}
