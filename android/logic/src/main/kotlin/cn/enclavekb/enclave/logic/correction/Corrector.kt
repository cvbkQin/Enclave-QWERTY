package cn.enclavekb.enclave.logic.correction

import cn.enclavekb.enclave.logic.pinyin.DoublePinyin
import cn.enclavekb.enclave.logic.pinyin.PinyinTable
import java.io.File
import kotlin.math.abs

/**
 * 纠错层（iOS 0.94），对应 Shared/Correction/Corrector.swift：输入像打错了时，试着改一处（按反、多打、按到邻键、漏打），
 * 用 KeyLM 挑最像话的改法。只决定「改成哪个串、放第几位」；改后的串打出什么字，由引擎外层去问引擎（见 [CorrectionMerge]）。
 * 参考实现 scripts/correction/corrector_ref.py，单元测试拿 Tests/Correction/golden.json 对拍。
 */
class Corrector(private val lm: KeyLM, val nineKey: Boolean, doublePinyin: DoublePinyin? = null) {
    /** corrected：改过的按键串；place：放第几位（1 首选：拼不成完整拼音时；2 第二位：拼得成，但改一处后像话得多）。 */
    data class Guess(val corrected: String, val place: Int)

    enum class Edit { SWAP, DELETE, SUBSTITUTE, INSERT }

    /** 双拼：按的是键对，拼不拼得成按键对查，像不像话把键对换成全拼再用全拼那份表打分。九宫格没有双拼。 */
    val doublePinyin: DoublePinyin? = if (nineKey) null else doublePinyin

    /** 改法的罚分（nats）：九宫格一个数字对应几个字母，手误后的串常常还拼得成，罚得轻一些。 */
    private val penalty: DoubleArray = if (nineKey) doubleArrayOf(1.0, 2.0, 1.0, 1.0) else doubleArrayOf(1.5, 2.5, 1.5, 1.5)

    companion object {
        /** 改过的串要比原样的可能性高约 400 倍（e^6）才动。 */
        const val MARGIN = 6.0
        /** 改一处不够、改两处时多罚的。 */
        const val SECOND_EDIT = 1.0
        /** 拼不成时只改拼不下去那个位置往前 5 个键以内。 */
        const val WINDOW = 5
        /** 触点解码：手指落点的偏差（按键宽高算的标准差）；换成邻键时罚分最多加 2、最多减 1。 */
        const val TOUCH_SIGMA = 0.45
        const val TOUCH_MAX_EXTRA = 2.0
        const val TOUCH_MAX_RELIEF = 1.0

        /** KeyLM 表在 dir 下（qw.eklm / t9.eklm）；不在就是 null，不纠。 */
        fun load(dir: File, nineKey: Boolean, doublePinyin: DoublePinyin? = null): Corrector? =
            KeyLM.open(File(dir, KeyLM.fileName(nineKey)))?.let { Corrector(it, nineKey, doublePinyin) }

        private val LETTERS = "abcdefghijklmnopqrstuvwxyz".toByteArray()
        private val DIGITS = "23456789".toByteArray()
        private val VOWELS = "aeiouv".toByteArray().toSet()

        // 全键盘按 iPhone 的错位排：键宽为单位，第二、三排右移半个、一个半键；邻键是上下左右和斜对角（横向一个键以内）。
        private val ROWS = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
        private val keyPosition: Map<Byte, kotlin.Pair<Double, Int>> = buildMap {
            ROWS.forEachIndexed { row, keys ->
                keys.forEachIndexed { index, key -> put(key.code.toByte(), (index + doubleArrayOf(0.0, 0.5, 1.5)[row]) to row) }
            }
        }
        private val letterNeighbors: Map<Byte, ByteArray> = keyPosition.mapValues { (key, position) ->
            keyPosition.keys.sorted().filter { other ->
                val p = keyPosition.getValue(other)
                other != key && abs(p.second - position.second) <= 1 && abs(p.first - position.first) <= 1.0
            }.toByteArray()
        }

        // 九宫格：上下左右。
        private val gridPosition: Map<Byte, kotlin.Pair<Int, Int>> = mapOf(
            '2' to (1 to 0), '3' to (2 to 0), '4' to (0 to 1), '5' to (1 to 1), '6' to (2 to 1), '7' to (0 to 2), '8' to (1 to 2), '9' to (2 to 2),
        ).mapKeys { it.key.code.toByte() }
        private val digitNeighbors: Map<Byte, ByteArray> = gridPosition.mapValues { (_, position) ->
            gridPosition.keys.sorted().filter { other ->
                val p = gridPosition.getValue(other)
                abs(p.first - position.first) + abs(p.second - position.second) == 1
            }.toByteArray()
        }

        /** 音节和音节前缀，压成整数（每个键 5 位）放进集合，查得快。 */
        private fun pack(keys: ByteArray, from: Int, to: Int): Long {
            var v = 0L
            for (i in from until to) v = (v shl 5) or (keys[i].toLong() and 31)
            return v
        }

        private class Tables(val syllables: HashSet<Long>, val prefixes: HashSet<Long>)

        private fun tables(digits: Boolean): Tables {
            val syllables = HashSet<Long>()
            val prefixes = HashSet<Long>()
            for (syllable in PinyinTable.syllables) {
                val text = if (digits) syllable.map { PinyinTable.digitOfLetter[it] ?: it }.joinToString("") else syllable
                val keys = text.toByteArray()
                syllables.add(pack(keys, 0, keys.size))
                for (length in 1..keys.size) prefixes.add(pack(keys, 0, length))
            }
            return Tables(syllables, prefixes)
        }

        private val letterTables by lazy { tables(false) }
        private val digitTables by lazy { tables(true) }

        private val readingTables: Map<DoublePinyin, Map<String, String>> by lazy { DoublePinyin.entries.associateWith { it.readings } }

        /** 键对的第一下能按哪些键。 */
        private val firstKeys: Map<DoublePinyin, Set<Byte>> by lazy {
            DoublePinyin.entries.associateWith { scheme -> scheme.readings.keys.map { it[0].code.toByte() }.toSet() }
        }

        /** 双拼按键 → 全拼字母（nihc → nihao，xlu → xiangsh）。有拼不成的键对时为 null。 */
        fun spell(keys: ByteArray, scheme: DoublePinyin): ByteArray? {
            val readings = readingTables[scheme] ?: emptyMap()
            val out = StringBuilder()
            var index = 0
            while (index + 1 < keys.size) {
                val syllable = readings[String(keys, index, 2, Charsets.US_ASCII)] ?: return null
                out.append(syllable)
                index += 2
            }
            if (index < keys.size) {
                val key = keys[index]
                if (firstKeys[scheme]?.contains(key) != true) return null
                val char = key.toInt().toChar()
                val initial = DoublePinyin.retroflexKeys.entries.firstOrNull { it.value == char }?.key
                out.append(initial ?: char.toString())
            }
            return out.toString().toByteArray(Charsets.US_ASCII)
        }

        /** 双拼：从头两两配对，都是音节、最后单下一个键能当第一下时整串都算拼得成；卡在某一对时返回到这一对为止。 */
        fun pairPrefix(keys: ByteArray, scheme: DoublePinyin): Int {
            val readings = readingTables[scheme] ?: emptyMap()
            val first = firstKeys[scheme] ?: emptySet()
            var index = 0
            while (index + 1 < keys.size && readings[String(keys, index, 2, Charsets.US_ASCII)] != null) index += 2
            if (index < keys.size && keys[index] in first) index += 1
            return index
        }
    }

    /**
     * 这个输入要不要纠、纠成什么。带分词符的、全是声母的（简拼）不纠。
     * extraMargin：这个输入学到的门槛调整（CorrectionMemory.bias），正的更难纠。
     * touches：每个键的落点（TouchTrail），没有时照固定罚分（和参考实现一致）。
     */
    fun guess(input: String, extraMargin: Double = 0.0, touches: List<TouchTrail.Offset>? = null): Guess? {
        val keys = input.toByteArray(Charsets.UTF_8)
        if (keys.isEmpty() || !keys.all(::isKey)) return null
        val aligned = touches?.takeIf { it.size == keys.size }
        if (!nineKey && doublePinyin == null && keys.none { it in VOWELS }) return null
        val original = score(keys)
        val reach = strictPrefix(keys)
        val found = HashMap<Key, Double>()
        val place: Int
        if (reach < keys.size) {
            // 拼不成：改一处够了就不试两处。
            val first = edits(keys, reach - WINDOW, reach + 1, aligned)
            for ((variant, cost) in first) if (strictPrefix(variant) == variant.size) found[Key(variant)] = cost
            if (found.isEmpty()) {
                // 第二处改在改过的串上，位置对不上落点了，按固定罚分。
                for ((variant, firstCost) in first) {
                    val reach2 = strictPrefix(variant)
                    for ((variant2, secondCost) in edits(variant, reach2 - WINDOW, reach2 + 1, null)) {
                        if (strictPrefix(variant2) != variant2.size) continue
                        val cost = firstCost + secondCost + SECOND_EDIT
                        val k = Key(variant2)
                        val existing = found[k]
                        if (existing == null || cost < existing) found[k] = cost
                    }
                }
            }
            place = 1
        } else {
            for ((variant, cost) in edits(keys, 0, keys.size, aligned)) {
                if (strictPrefix(variant) == variant.size) found[Key(variant)] = cost
            }
            place = 2
        }
        // 按字节序挨个比，分数一样时取先遇到的，和参考实现一致。
        var best: ByteArray? = null
        var bestScore = 0.0
        for (variant in found.keys.sorted()) {
            val total = score(variant.bytes) + found.getValue(variant)
            if (best == null || total < bestScore) {
                best = variant.bytes
                bestScore = total
            }
        }
        if (best == null || !(bestScore < original - MARGIN - extraMargin)) return null
        return Guess(String(best, Charsets.US_ASCII), place)
    }

    /** ByteArray 做 HashMap 的键，按字节序比大小。 */
    private class Key(val bytes: ByteArray) : Comparable<Key> {
        override fun equals(other: Any?) = other is Key && bytes.contentEquals(other.bytes)
        override fun hashCode() = bytes.contentHashCode()
        override fun compareTo(other: Key): Int {
            val n = minOf(bytes.size, other.bytes.size)
            for (i in 0 until n) {
                val a = bytes[i].toInt() and 0xFF
                val b = other.bytes[i].toInt() and 0xFF
                if (a != b) return a - b
            }
            return bytes.size - other.bytes.size
        }
    }

    private fun isKey(key: Byte): Boolean = if (nineKey) key in DIGITS else key in LETTERS

    /**
     * 改一处，只改 [from, to) 这一段，返回改过的串和罚分。同一个结果有几种改法时记第一种（顺序和参考实现相同）。
     * touches 和 keys 对齐时，换成邻键的罚分按落点调（touchAdjustment）。
     */
    private fun edits(keys: ByteArray, from: Int, to: Int, touches: List<TouchTrail.Offset>?): List<kotlin.Pair<ByteArray, Double>> {
        val seen = HashSet<Key>()
        seen.add(Key(keys))
        val out = ArrayList<kotlin.Pair<ByteArray, Double>>()
        fun add(variant: ByteArray, edit: Edit, adjust: Double = 0.0) {
            if (seen.add(Key(variant))) out.add(variant to (penalty[edit.ordinal] + adjust))
        }
        val n = keys.size
        val low = maxOf(0, from)
        val high = minOf(n, to)
        for (i in low until high) {
            if (i + 1 < n && keys[i] != keys[i + 1]) {
                val swapped = keys.copyOf()
                swapped[i] = keys[i + 1]
                swapped[i + 1] = keys[i]
                add(swapped, Edit.SWAP)
            }
            val removed = ByteArray(n - 1)
            System.arraycopy(keys, 0, removed, 0, i)
            System.arraycopy(keys, i + 1, removed, i, n - i - 1)
            add(removed, Edit.DELETE)
            for (neighbor in neighbors(keys[i])) {
                val replaced = keys.copyOf()
                replaced[i] = neighbor
                add(replaced, Edit.SUBSTITUTE, touches?.let { touchAdjustment(keys[i], neighbor, it[i]) } ?: 0.0)
            }
        }
        if (low <= high) {
            for (i in low..high) {
                for (key in if (nineKey) DIGITS else LETTERS) {
                    val inserted = ByteArray(n + 1)
                    System.arraycopy(keys, 0, inserted, 0, i)
                    inserted[i] = key
                    System.arraycopy(keys, i, inserted, i + 1, n - i)
                    add(inserted, Edit.INSERT)
                }
            }
        }
        return out
    }

    private fun neighbors(key: Byte): ByteArray = (if (nineKey) digitNeighbors else letterNeighbors)[key] ?: ByteArray(0)

    /** 邻键相对按下的键在哪（键宽、键高为单位）。 */
    private fun relative(neighbor: Byte, key: Byte): kotlin.Pair<Double, Double>? {
        if (nineKey) {
            val a = gridPosition[key] ?: return null
            val b = gridPosition[neighbor] ?: return null
            return (b.first - a.first).toDouble() to (b.second - a.second).toDouble()
        }
        val a = keyPosition[key] ?: return null
        val b = keyPosition[neighbor] ?: return null
        return (b.first - a.first) to (b.second - a.second).toDouble()
    }

    /**
     * 换成邻键的罚分调整（nats）：落点离邻键中心比离本键中心近多少，按高斯落点算对数似然比，取反后夹在范围里。
     * 按在正中间 ≈ +2（更难改成邻键），在两键正中线上 ≈ 0，明显偏向邻键 ≈ −1。
     */
    fun touchAdjustment(key: Byte, neighbor: Byte, touch: TouchTrail.Offset): Double {
        val n = relative(neighbor, key) ?: return 0.0
        val own = touch.dx * touch.dx + touch.dy * touch.dy
        val other = (touch.dx - n.first) * (touch.dx - n.first) + (touch.dy - n.second) * (touch.dy - n.second)
        val llr = (own - other) / (2 * TOUCH_SIGMA * TOUCH_SIGMA)
        return -minOf(maxOf(llr, -TOUCH_MAX_EXTRA), TOUCH_MAX_RELIEF)
    }

    fun touchAdjustment(key: Char, neighbor: Char, touch: TouchTrail.Offset): Double =
        touchAdjustment(key.code.toByte(), neighbor.code.toByte(), touch)

    /** 像不像话：全拼、九宫格直接查表；双拼先把键对换成全拼，换不成的是 +∞。 */
    private fun score(keys: ByteArray): Double {
        val scheme = doublePinyin ?: return lm.score(keys)
        val spelled = spell(keys, scheme) ?: return Double.POSITIVE_INFINITY
        return lm.score(spelled)
    }

    /** 能拼成「整音节 + 最后一个没打完的音节」的最长前缀。不认中间单独的声母；全键盘词中间不认零声母音节（a、o、e 开头）。 */
    fun strictPrefix(keys: ByteArray): Int {
        doublePinyin?.let { return pairPrefix(keys, it) }
        val tables = if (nineKey) digitTables else letterTables
        val n = keys.size
        val ok = BooleanArray(n + 1)
        ok[0] = true
        var best = 0
        for (i in 0 until n) {
            if (!ok[i]) continue
            if (!nineKey && i > 0 && (keys[i] == 0x61.toByte() || keys[i] == 0x6F.toByte() || keys[i] == 0x65.toByte())) continue
            for (length in 1..6) {
                if (i + length > n) break
                val piece = pack(keys, i, i + length)
                if (piece in tables.syllables) ok[i + length] = true
                if (piece in tables.prefixes) best = maxOf(best, i + length)
            }
        }
        val last = ok.lastIndexOf(true).coerceAtLeast(0)
        return maxOf(best, last)
    }

    fun strictPrefix(input: String): Int = strictPrefix(input.toByteArray(Charsets.UTF_8))
}

/**
 * 把纠正的词并进候选，对应 iOS 的 CorrectionMerge：拼不成时放首选、原样的首选排第二；拼得成时放第二位。
 * 改过的串打出来的首选和原样的首选一样、或原样首选是整串英文词（wifi、iPhone），就不动。
 */
object CorrectionMerge {
    /** index：纠正的词在第几个（从 0 数）；removed：原来候选里和它重复、被拿掉的那个的位置。 */
    data class Result(val candidates: List<String>, val index: Int, val removed: Int?)

    fun merge(candidates: List<String>, input: String, guess: Corrector.Guess, correctedTop: String?): Result? {
        val text = correctedTop?.takeIf { it.isNotEmpty() } ?: return null
        val top = candidates.firstOrNull() ?: return null
        if (text == top) return null
        // 引擎首选就是整串英文（WiFi、iPhone、OK）：不纠。
        if (top.lowercase().filter { it != '-' && it != ' ' } == input.lowercase()) return null
        val list = candidates.toMutableList()
        val removed = list.indexOf(text).takeIf { it >= 0 }
        if (removed != null) list.removeAt(removed)
        val index = minOf(guess.place - 1, list.size)
        list.add(index, text)
        return Result(list, index, removed)
    }
}
