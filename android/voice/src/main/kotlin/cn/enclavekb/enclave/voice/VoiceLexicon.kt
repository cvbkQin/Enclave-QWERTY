package cn.enclavekb.enclave.voice

import java.io.DataInputStream
import java.io.InputStream
import java.nio.ByteBuffer

/**
 * 只读索引，格式见 build_voice_lexicon.py。定稿时查询，绝不把替换结果作为下一次查询的输入。
 * 只接受 3–6 字词中一个字的等音替换。音节少了、候选冲突或会拆开原词时不猜。
 */
internal class VoiceLexicon private constructor(private val data: ByteBuffer) {
    private val words = buildList {
        var offset = SYLLABLE_BYTES + FILTER_BYTES
        for (length in 3..6) {
            val table = Table(offset, 8 + length * 2)
            add(table)
            offset = table.end
        }
        require(offset == data.limit())
    }

    // 原文中已命中的词和横跨候选边界的词都要保护，包括未启用纠错的词。
    fun correct(text: String): String {
        if (text.length !in 3..1024) return text
        val locked = BooleanArray(text.length)
        val choices = CharArray(text.length)
        for (start in 0..text.length - 3) {
            var key = 0L
            for (i in start until minOf(start + 6, text.length)) {
                val code = text[i].code
                if (code !in FIRST..LAST) break
                val syllable = data.getShort((code - FIRST) * 2).toInt()
                if (syllable == 0) break
                key = (key shl 9) or syllable.toLong()
                val length = i - start + 1
                if (length < 3) continue
                val at = words[length - 3].find(key)
                if (at >= 0) consider(text, start, length, at, locked, choices)
            }
        }
        var result: StringBuilder? = null
        for (i in choices.indices) {
            if (locked[i] || choices[i] == '\u0000' || insideWord(text, i)) continue
            if (result == null) result = StringBuilder(text)
            result[i] = choices[i]
        }
        return result?.toString() ?: text
    }

    private fun insideWord(text: String, index: Int): Boolean {
        for (start in maxOf(0, index - 5)..index) {
            for (end in maxOf(start + 2, index + 1)..minOf(text.length, start + 6)) {
                if (protectedWord(text, start, end)) return true
            }
        }
        return false
    }

    // 覆盖原词以及跨过候选边界的原词。布隆过滤器仅用于阻止替换，绝不生成候选。
    private fun protectedWord(text: String, start: Int, end: Int): Boolean {
        var a = 0
        var b = 0
        for (i in start until end) {
            val c = text[i].code
            if (c !in FIRST..LAST) return false
            a = a * 65599 + c
            b = b * 1000003 + c
        }
        repeat(5) {
            val bit = a and 0xffffff
            val flags = data.get(SYLLABLE_BYTES + (bit ushr 3)).toInt()
            if (flags and (1 shl (bit and 7)) == 0) return false
            a += b or 1
        }
        return true
    }

    private fun consider(text: String, start: Int, length: Int, at: Int, locked: BooleanArray, choices: CharArray) {
        var index = -1
        var replacement = '\u0000'
        for (j in 0 until length) {
            val candidate = data.getChar(at + 8 + 2 * j)
            if (candidate == text[start + j]) continue
            if (index >= 0) return
            index = start + j
            replacement = candidate
        }
        if (index < 0) {
            locked.fill(true, start, start + length)
            return
        }
        if (locked[index] || text[index] in PROTECTED || replacement in PROTECTED) return
        // 已有词 + 介词或连词（例如「生态区 / 为…」）不能当作一个长词改写。
        if (text[index] in CONNECTORS) {
            if (index == start && protectedWord(text, start + 1, start + length)) return
            if (index == start + length - 1 && protectedWord(text, start, index)) return
        }
        val mask = data.getLong(at)
        if (mask and (1L shl (index - start)) == 0L) return
        if (choices[index] != '\u0000' && choices[index] != replacement) locked[index] = true
        choices[index] = replacement
    }

    /** 每音节 9 位，低 6 位标明允许纠错的位置。 */
    private inner class Table(offset: Int, val stride: Int) {
        private val base = offset + 4
        private val size = data.getInt(offset)
        val end = base + size * stride

        init {
            require(size in 0..(data.limit() - base) / stride)
        }

        fun find(key: Long): Int {
            var lo = 0
            var hi = size
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                val at = base + mid * stride
                val current = data.getLong(at) ushr 6
                when {
                    current < key -> lo = mid + 1
                    current > key -> hi = mid
                    else -> return at
                }
            }
            return -1
        }
    }

    companion object {
        const val ASSET = "voice.lex"
        private const val FIRST = 0x4e00
        private const val LAST = 0x9fff
        private const val SYLLABLE_BYTES = (LAST - FIRST + 1) * 2
        private const val FILTER_BYTES = 1 shl 21
        private const val CONNECTORS = "为于向从到往用由给让把被因以而且或跟将"
        private const val PROTECTED = "零〇一二两三四五六七八九十百千万亿兆点分元角块毛号年月日的地得了着过和是在有我你他她它们这那吗呢啊也都很就而对与"

        /** 加载失败不阻断听写；不记录用户文本。 */
        fun load(open: () -> InputStream): VoiceLexicon? = try {
            DataInputStream(open()).use { input ->
                require(input.readInt() == 0x46564c31) // FVL1
                val size = input.readInt()
                require(size in (SYLLABLE_BYTES + FILTER_BYTES + 16)..(12 * 1024 * 1024))
                val payload = ByteArray(size)
                input.readFully(payload)
                require(input.read() == -1)
                VoiceLexicon(ByteBuffer.wrap(payload))
            }
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null
        }
    }
}
