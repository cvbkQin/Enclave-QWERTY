package cn.enclavekb.enclave.logic.predict

import cn.enclavekb.enclave.logic.store.KeyValueStore
import cn.enclavekb.enclave.logic.store.Lines
import kotlin.math.ln

/**
 * 英文打字时的单词补全和下一个词联想，对应 iOS 的 Keyboard/EnglishPredictor.swift。数据和 iOS 同一份（Keyboard/English/）：
 * en_words.tsv「去掉撇号的小写拼写 \t 写法 \t 词频」（按拼写排序，前缀二分查找），en_next.tsv「词 \t 后面常跟的几个词」，
 * en_names*、en_osm* 合进去（没有这些文件时照常）。用户自己选过、打过的词记在本机，下次排得更前。
 * 可以在任何线程调用（加锁）。
 */
class EnglishPredictor(private val store: KeyValueStore) {
    private class Entry(val key: String, val word: String, val logWeight: Double)

    private var entries: List<Entry> = emptyList()
    private var next: Map<String, List<String>> = emptyMap()
    private var learned = HashMap<String, Int>()
    private var learnedDirty = false
    @Volatile var isLoaded = false
        private set

    /**
     * 读词表。read(name) 返回 name.tsv 的内容，没有这个文件时 null（安卓上从 assets/logic/english/ 读）。在后台线程调用。
     */
    fun load(read: (String) -> ByteArray?) {
        if (isLoaded) return
        var words = read("en_words")?.let(::parseWords) ?: emptyList()
        val table = HashMap<String, List<String>>(read("en_next")?.let { Predictor.parseTable(it, 15_000) } ?: emptyMap())
        for (extra in listOf("en_names", "en_osm")) {
            words = merged(words, read(extra)?.let(::parseWords) ?: emptyList())
            read(extra + "_next")?.let { Predictor.parseTable(it, 20_000) }?.forEach { (word, more) ->
                val base = table[word]
                table[word] = if (base == null) more else (base + more.filter { it !in base }).take(6)
            }
        }
        val saved = Lines.decodeMap(store.getString(LEARNED_KEY)).mapNotNull { (k, v) -> v.toIntOrNull()?.let { k to it } }.toMap()
        synchronized(this) {
            entries = words
            next = table
            learned = HashMap(saved)
            isLoaded = true
        }
    }

    /** 内存紧张、又在打中文用不上时放掉词表（自己打过的词留着），切回英文时再读。 */
    @Synchronized
    fun unload() {
        entries = emptyList()
        next = emptyMap()
        isLoaded = false
    }

    /** 以 prefix 开头的词，最多 limit 个，常用的在前；不含和 prefix 一样的词。写法跟着 prefix 的大小写走。 */
    @Synchronized
    fun complete(prefix: String, limit: Int = 6): List<String> {
        val key = prefix.lowercase().filter { it != '\'' }
        if (key.isEmpty()) return emptyList()
        // 只留分数最高的 limit 个。同分的排在先来的后面。
        val top = ArrayList<kotlin.Pair<String, Double>>(limit + 1)
        fun offer(word: String, score: Double) {
            if (top.size >= limit && score <= top[top.size - 1].second) return
            val at = top.indexOfFirst { it.second < score }.let { if (it < 0) top.size else it }
            top.add(at, word to score)
            if (top.size > limit) top.removeAt(top.size - 1)
        }
        val seen = HashSet<String>()
        val typed = prefix.lowercase()
        val range = matches(key)
        for (index in range) {
            val entry = entries[index]
            val lower = if (entry.word == entry.key) entry.key else entry.word.lowercase()
            if (lower == typed || !seen.add(lower)) continue
            offer(entry.word, entry.logWeight + boost(learned[lower] ?: 0))
        }
        // 词表里没有、但自己打过至少两次的词。
        val firstChar = key[0]
        for ((word, count) in learned) {
            if (count < 2 || word in seen) continue
            if (word.firstOrNull { it != '\'' } != firstChar) continue
            val wordKey = word.filter { it != '\'' }
            if (!wordKey.startsWith(key) || word == typed) continue
            offer(word, boost(count))
        }
        return top.map { cased(it.first, prefix) }
    }

    /** 刚打完的词后面常跟什么。 */
    @Synchronized
    fun next(after: String): List<String> = next[after.lowercase()] ?: emptyList()

    /** 打完一个词（后面跟了空格或标点）、或者点了补全：记一次。 */
    @Synchronized
    fun learn(word: String) {
        val lower = word.lowercase()
        if (lower.length !in 2..30 || !lower.all { it in 'a'..'z' || it == '\'' }) return
        learned[lower] = (learned[lower] ?: 0) + 1
        learnedDirty = true
        if (learned.size > MAX_LEARNED) learned = HashMap(learned.filterValues { it > 1 })
    }

    /** 键盘收起时写回存储。 */
    fun flush() {
        val snapshot = synchronized(this) {
            if (!learnedDirty) return
            learnedDirty = false
            HashMap(learned)
        }
        store.putString(LEARNED_KEY, Lines.encodeMap(snapshot.mapValues { it.value.toString() }))
    }

    /** 自己用过的词每次加一截。 */
    private fun boost(count: Int): Double = minOf(count, 20) * 1.5

    /** 二分找出 key 开头的那一段。 */
    private fun matches(key: String): IntRange {
        var low = 0
        var high = entries.size
        while (low < high) {
            val mid = (low + high) / 2
            if (entries[mid].key < key) low = mid + 1 else high = mid
        }
        var end = low
        while (end < entries.size && entries[end].key.startsWith(key)) end++
        return low until end
    }

    companion object {
        const val LEARNED_KEY = "english.learned"
        private const val MAX_LEARNED = 3000

        /** 首字母大写打的就首字母大写，两个字母以上全大写就全大写；词表里本来就大写的不动。 */
        fun cased(word: String, prefix: String): String {
            val first = prefix.firstOrNull() ?: return word
            if (!first.isUpperCase()) return word
            if (prefix.length >= 2 && prefix.all { !it.isLetter() || it.isUpperCase() }) return word.uppercase()
            return word.take(1).uppercase() + word.drop(1)
        }

        /** 两份都按 key 排好序，合成一份仍按 key 排序；key 一样时常用词表的在前。 */
        private fun merged(a: List<Entry>, b: List<Entry>): List<Entry> {
            if (b.isEmpty()) return a
            val result = ArrayList<Entry>(a.size + b.size)
            var i = 0
            var j = 0
            while (i < a.size || j < b.size) {
                if (j == b.size || (i < a.size && a[i].key <= b[j].key)) result.add(a[i++]) else result.add(b[j++])
            }
            return result
        }

        private fun parseWords(data: ByteArray): List<Entry> {
            val result = ArrayList<Entry>(62_000)
            var lineStart = 0
            val n = data.size
            while (lineStart < n) {
                var lineEnd = lineStart
                while (lineEnd < n && data[lineEnd] != '\n'.code.toByte()) lineEnd++
                val tab1 = indexOf(data, '\t'.code.toByte(), lineStart, lineEnd)
                val tab2 = if (tab1 < 0) -1 else indexOf(data, '\t'.code.toByte(), tab1 + 1, lineEnd)
                if (tab2 > 0 && tab2 + 1 < lineEnd && indexOf(data, '\t'.code.toByte(), tab2 + 1, lineEnd) < 0) {
                    var weight = 0L
                    var ok = true
                    for (i in tab2 + 1 until lineEnd) {
                        val b = data[i]
                        if (b < '0'.code.toByte() || b > '9'.code.toByte()) { ok = false; break }
                        weight = weight * 10 + (b - '0'.code.toByte())
                    }
                    if (ok) {
                        result.add(Entry(
                            String(data, lineStart, tab1 - lineStart, Charsets.UTF_8),
                            String(data, tab1 + 1, tab2 - tab1 - 1, Charsets.UTF_8),
                            ln(weight.toDouble() + 1),
                        ))
                    }
                }
                lineStart = lineEnd + 1
            }
            return result
        }

        private fun indexOf(data: ByteArray, value: Byte, from: Int, to: Int): Int {
            for (i in from until to) if (data[i] == value) return i
            return -1
        }
    }
}
