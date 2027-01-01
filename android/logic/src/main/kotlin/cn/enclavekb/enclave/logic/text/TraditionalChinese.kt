package cn.enclavekb.enclave.logic.text

import java.nio.ByteBuffer

/**
 * 简体转繁体（B5 繁体输出），对应 iOS 的 Shared/TraditionalChinese.swift。词表是 OpenCC 的 s2t（Apache-2.0），
 * 和 iOS 同一份 Shared/Traditional/s2t-phrases.tsv、s2t-chars.tsv，不联网。转法和 OpenCC 默认的 s2t 一样：
 * 从左往右，每个位置先找词表里最长的词，找不到再按单字转。词表按简体的 UTF-8 字节排好序，二分查找，不整张建字典。
 * 词库和学习数据仍然按简体存，只在显示候选、联想和上屏时转换。可以在任何线程调用。
 */
class TraditionalChinese(charsText: String, private val phrases: ByteBuffer) {
    private val chars = HashMap<Int, String>(8000)
    private val lineStarts: IntArray
    private val maxLength: Int
    private val cache = HashMap<String, String>()

    init {
        for (line in charsText.split('\n')) {
            val tab = line.indexOf('\t')
            if (tab <= 0) continue
            val key = line.substring(0, tab)
            if (key.codePointCount(0, key.length) != 1) continue
            chars[key.codePointAt(0)] = line.substring(tab + 1)
        }
        val starts = ArrayList<Int>(50_000)
        var max = 1
        var lineStart = 0
        var keyChars = 0
        var inKey = true
        val n = phrases.limit()
        for (index in 0 until n) {
            val byte = phrases.get(index).toInt() and 0xFF
            if (byte == 0x0A) {
                if (index > lineStart) starts.add(lineStart)
                lineStart = index + 1
                keyChars = 0
                inKey = true
            } else if (inKey) {
                if (byte == 0x09) {
                    inKey = false
                    max = maxOf(max, keyChars)
                } else if (byte and 0xC0 != 0x80) {
                    keyChars++
                }
            }
        }
        if (n > lineStart) starts.add(lineStart)
        lineStarts = starts.toIntArray()
        maxLength = max
    }

    /** 转成繁体；没有汉字的原样返回（英文、数字、符号不查表）。 */
    @Synchronized
    fun convert(text: String): String {
        if (text.codePoints().noneMatch(::isHan)) return text
        cache[text]?.let { return it }
        val result = convertUncached(text)
        if (cache.size > 4000) cache.clear()
        cache[text] = result
        return result
    }

    private fun convertUncached(text: String): String {
        val points = text.codePoints().toArray()
        val output = StringBuilder(text.length)
        var i = 0
        while (i < points.size) {
            var matched = false
            val longest = minOf(maxLength, points.size - i)
            if (longest >= 2) {
                for (length in longest downTo 2) {
                    val value = lookup(String(points, i, length))
                    if (value != null) {
                        output.append(value)
                        i += length
                        matched = true
                        break
                    }
                }
            }
            if (!matched) {
                val point = points[i]
                output.append(chars[point] ?: String(Character.toChars(point)))
                i++
            }
        }
        return output.toString()
    }

    /** 二分查找词表：按简体的 UTF-8 字节比较。 */
    private fun lookup(key: String): String? {
        val target = key.toByteArray(Charsets.UTF_8)
        val n = phrases.limit()
        var low = 0
        var high = lineStarts.size - 1
        while (low <= high) {
            val mid = (low + high) / 2
            var position = lineStarts[mid]
            var k = 0
            var order: Int
            while (true) {
                val lineEnded = position >= n || phrases.get(position) == 0x09.toByte()
                if (k == target.size) { order = if (lineEnded) 0 else 1; break }
                if (lineEnded) { order = -1; break }
                val a = phrases.get(position).toInt() and 0xFF
                val b = target[k].toInt() and 0xFF
                if (a != b) { order = if (a < b) -1 else 1; break }
                position++
                k++
            }
            if (order == 0) {
                var end = position + 1
                while (end < n && phrases.get(end) != 0x0A.toByte()) end++
                val bytes = ByteArray(end - position - 1)
                for (j in bytes.indices) bytes[j] = phrases.get(position + 1 + j)
                return String(bytes, Charsets.UTF_8)
            }
            if (order < 0) low = mid + 1 else high = mid - 1
        }
        return null
    }

    companion object {
        const val CHARS_FILE = "s2t-chars.tsv"
        const val PHRASES_FILE = "s2t-phrases.tsv"

        fun isHan(point: Int): Boolean =
            point in 0x3400..0x4DBF || point in 0x4E00..0x9FFF || point in 0xF900..0xFAFF || point in 0x20000..0x323AF
    }
}
