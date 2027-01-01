package cn.enclavekb.enclave.logic.correction

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/**
 * 纠错用的「按键串 → 可能性」表，对应 iOS 的 Shared/Correction/KeyLM.swift：词库最常用的 30 万词，
 * 按拼音连写（全键盘，qw.eklm）或九宫格数字（t9.eklm）做键。由 scripts/correction/build_keylm.py 生成，格式见那里。
 *
 * 整份文件只读映射（FileChannel.map），不读进 Java 堆。不是线程安全的（查过的结果记在 memo 里），只在引擎线程上用。
 */
class KeyLM private constructor(private val buf: ByteBuffer) {
    private val count: Int
    private val blockSize: Int
    private val blockCount: Int
    private val dataStart: Int

    /** 这个串本身是一个词的键时的 cost（不是时为 null）；以它开头的词里最小的 cost（没有哪个词以它开头时为 null）。 */
    data class Entry(val exact: Double? = null, val prefix: Double? = null)

    /** 查过的串（≤ 12 个键时压成一个 Long 做键），满了清空重来；上限和 iOS 一样（bug #38）。 */
    private val memo = HashMap<Long, Entry>(1 shl 16)
    val memoCount: Int get() = memo.size

    init {
        buf.order(ByteOrder.LITTLE_ENDIAN)
        count = buf.getInt(4)
        blockSize = buf.getInt(8)
        blockCount = buf.getInt(12)
        dataStart = 16 + 4 * blockCount
    }

    companion object {
        const val MEMO_LIMIT = 49_000
        const val QWERTY_FILE = "qw.eklm"
        const val NINE_KEY_FILE = "t9.eklm"

        fun fileName(nineKey: Boolean) = if (nineKey) NINE_KEY_FILE else QWERTY_FILE

        /** 打开文件；不在、不是 EKL1 格式时返回 null。 */
        fun open(file: File): KeyLM? {
            if (!file.isFile) return null
            return try {
                RandomAccessFile(file, "r").use { raf -> map(raf.channel, 0, raf.length()) }
            } catch (_: Exception) {
                null
            }
        }

        /** 映射 channel 里 [offset, offset+length) 这一段（安卓上不压缩的 asset 用 AssetFileDescriptor 的偏移）。 */
        fun map(channel: FileChannel, offset: Long, length: Long): KeyLM? {
            if (length < 16) return null
            return of(channel.map(FileChannel.MapMode.READ_ONLY, offset, length))
        }

        /** 直接用一块内存（测试用，或读进来的字节）。 */
        fun of(buffer: ByteBuffer): KeyLM? {
            val b = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
            if (b.limit() < 16) return null
            if (b.get(0) != 0x45.toByte() || b.get(1) != 0x4B.toByte() || b.get(2) != 0x4C.toByte() || b.get(3) != 0x31.toByte()) return null
            val blocks = b.getInt(12)
            if (blocks <= 0 || 16 + 4L * blocks > b.limit()) return null
            return KeyLM(b)
        }

        private fun cost(value: Int): Double? = if (value == 255) null else 2.0 + value.toDouble() * 0.05

        private fun pack(key: ByteArray, from: Int, to: Int): Long {
            var v = 0L
            for (i in from until to) v = (v shl 5) or (key[i].toLong() and 31)
            return v
        }
    }

    private fun u32(offset: Int): Int = buf.getInt(offset)

    private fun byte(offset: Int): Int = buf.get(offset).toInt() and 0xFF

    /** 和一段内存比大小（字节序）：<0 内存里的小，0 相等，>0 内存里的大。 */
    private fun compare(offset: Int, length: Int, key: ByteArray, from: Int, to: Int): Int {
        var index = 0
        var position = from
        while (index < length && position < to) {
            val a = byte(offset + index)
            val b = key[position].toInt() and 0xFF
            if (a != b) return if (a < b) -1 else 1
            index++
            position++
        }
        return length - (to - from)
    }

    fun lookup(key: ByteArray, from: Int = 0, to: Int = key.size): Entry {
        val packed = if (to - from <= 12) pack(key, from, to) else null
        if (packed != null) memo[packed]?.let { return it }
        val found = find(key, from, to)
        if (packed != null) {
            if (memo.size >= MEMO_LIMIT) memo.clear()
            memo[packed] = found
        }
        return found
    }

    private fun find(key: ByteArray, from: Int, to: Int): Entry {
        // 先在每块的第一条上二分，找到最后一个 ≤ key 的块。
        var low = 0
        var high = blockCount - 1
        while (low < high) {
            val mid = (low + high + 1) / 2
            val offset = dataStart + u32(16 + 4 * mid)
            if (compare(offset + 2, byte(offset + 1), key, from, to) <= 0) low = mid else high = mid - 1
        }
        var offset = dataStart + u32(16 + 4 * low)
        val current = ByteArray(512)
        var currentLength = 0
        val keyLength = to - from
        for (index in 0 until blockSize) {
            if (low * blockSize + index >= count) break
            val shared = byte(offset)
            val suffix = byte(offset + 1)
            currentLength = minOf(shared, currentLength)
            for (position in 0 until suffix) current[currentLength++] = buf.get(offset + 2 + position)
            val exact = byte(offset + 2 + suffix)
            val prefix = byte(offset + 3 + suffix)
            offset += 4 + suffix
            // 逐字节比 current 和 key。
            var order = 0
            var i = 0
            while (i < currentLength && i < keyLength) {
                val a = current[i].toInt() and 0xFF
                val b = key[from + i].toInt() and 0xFF
                if (a != b) { order = if (a < b) -1 else 1; break }
                i++
            }
            if (order == 0) order = currentLength.compareTo(keyLength)
            if (order == 0) return Entry(cost(exact), cost(prefix))
            if (order < 0) continue
            break
        }
        return Entry()
    }

    /** 整串拆成词的最小 cost（词级 Viterbi）；partial 时最后一个词可以没打完（最多 8 个键），用前缀 cost。拼不出时为 +∞。 */
    fun score(keys: ByteArray, partial: Boolean = true): Double {
        val n = keys.size
        val best = DoubleArray(n + 1) { Double.POSITIVE_INFINITY }
        best[0] = 0.0
        for (i in 0 until n) {
            if (best[i] == Double.POSITIVE_INFINITY) continue
            for (j in (i + 1)..n) {
                val entry = lookup(keys, i, j)
                if (entry.prefix == null) break
                val exact = entry.exact
                if (exact != null && best[i] + exact < best[j]) best[j] = best[i] + exact
            }
        }
        var result = best[n]
        if (partial) {
            for (i in maxOf(0, n - 8) until n) {
                if (best[i] == Double.POSITIVE_INFINITY) continue
                val prefix = lookup(keys, i, n).prefix
                if (prefix != null && best[i] + prefix < result) result = best[i] + prefix
            }
        }
        return result
    }
}
