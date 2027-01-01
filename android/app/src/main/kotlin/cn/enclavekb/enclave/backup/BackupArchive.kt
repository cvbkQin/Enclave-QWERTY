package cn.enclavekb.enclave.backup

import java.io.ByteArrayOutputStream
import java.util.Calendar
import java.util.zip.CRC32
import java.util.zip.Inflater

/**
 * 备份文件（.enclave）的 zip 包，和 iOS 的 `App/Backup/BackupArchive.swift` 逐字节同一种写法：
 * 写：每个文件原样存（不压缩），文件名 UTF-8（通用标志 0x0800）；读：认原样存和 deflate，校验 CRC。
 * 不支持 zip64、加密、分卷。纯 Kotlin。
 */
object BackupArchive {
    class Error(val reason: String) : Exception(reason)

    fun write(files: List<Pair<String, ByteArray>>, now: Calendar = Calendar.getInstance()): ByteArray {
        val out = ByteArrayOutputStream()
        val central = ByteArrayOutputStream()
        val (time, date) = dosTimestamp(now)
        for ((fileName, data) in files) {
            val name = fileName.toByteArray(Charsets.UTF_8)
            val crc = crc32(data)
            val offset = out.size()
            out.le32(0x04034B50); out.le16(20); out.le16(0x0800); out.le16(0)
            out.le16(time); out.le16(date); out.le32(crc)
            out.le32(data.size.toLong()); out.le32(data.size.toLong())
            out.le16(name.size); out.le16(0)
            out.write(name); out.write(data)

            central.le32(0x02014B50); central.le16(20); central.le16(20); central.le16(0x0800); central.le16(0)
            central.le16(time); central.le16(date); central.le32(crc)
            central.le32(data.size.toLong()); central.le32(data.size.toLong())
            central.le16(name.size); central.le16(0); central.le16(0); central.le16(0); central.le16(0)
            central.le32(0); central.le32(offset.toLong())
            central.write(name)
        }
        val centralOffset = out.size()
        val centralBytes = central.toByteArray()
        out.write(centralBytes)
        out.le32(0x06054B50); out.le16(0); out.le16(0)
        out.le16(files.size); out.le16(files.size)
        out.le32(centralBytes.size.toLong()); out.le32(centralOffset.toLong())
        out.le16(0)
        return out.toByteArray()
    }

    /** 读出全部文件：文件名 → 内容。不是 zip、内容坏了抛 [Error]。 */
    fun read(bytes: ByteArray): Map<String, ByteArray> {
        if (bytes.size < 22) throw Error("too short")
        var end = -1
        var index = bytes.size - 22
        val lowest = maxOf(0, bytes.size - 22 - 65_535)
        while (index >= lowest) {
            if (u32(bytes, index) == 0x06054B50L) { end = index; break }
            index--
        }
        if (end < 0) throw Error("not a zip")
        val count = u16(bytes, end + 10)
        var cursor = u32(bytes, end + 16).toInt()
        val files = LinkedHashMap<String, ByteArray>()
        repeat(count) {
            if (cursor < 0 || cursor + 46 > bytes.size || u32(bytes, cursor) != 0x02014B50L) throw Error("bad directory")
            val method = u16(bytes, cursor + 10)
            val crc = u32(bytes, cursor + 16)
            val compressedSize = u32(bytes, cursor + 20).toInt()
            val size = u32(bytes, cursor + 24).toInt()
            val nameLength = u16(bytes, cursor + 28)
            val extraLength = u16(bytes, cursor + 30)
            val commentLength = u16(bytes, cursor + 32)
            val localOffset = u32(bytes, cursor + 42).toInt()
            if (cursor + 46 + nameLength > bytes.size) throw Error("bad name")
            val name = String(bytes, cursor + 46, nameLength, Charsets.UTF_8)
            cursor += 46 + nameLength + extraLength + commentLength

            if (localOffset < 0 || localOffset + 30 > bytes.size || u32(bytes, localOffset) != 0x04034B50L) throw Error("bad entry")
            val start = localOffset + 30 + u16(bytes, localOffset + 26) + u16(bytes, localOffset + 28)
            if (compressedSize < 0 || start + compressedSize > bytes.size) throw Error("truncated")
            val stored = bytes.copyOfRange(start, start + compressedSize)
            if (name.endsWith("/")) return@repeat
            val content = when (method) {
                0 -> stored
                8 -> inflate(stored, size)
                else -> throw Error("unsupported method $method")
            }
            if (content.size != size || crc32(content) != crc) throw Error("checksum")
            files[name] = content
        }
        return files
    }

    fun crc32(data: ByteArray): Long = CRC32().apply { update(data) }.value

    private fun inflate(data: ByteArray, size: Int): ByteArray {
        if (size == 0) return ByteArray(0)
        val inflater = Inflater(true)
        try {
            // nowrap 模式要在末尾多给一个字节才能读完最后一块。
            inflater.setInput(data + byteArrayOf(0))
            val out = ByteArray(size)
            var written = 0
            while (written < size && !inflater.finished()) {
                val n = inflater.inflate(out, written, size - written)
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
                written += n
            }
            if (written != size) throw Error("inflate")
            return out
        } catch (e: java.util.zip.DataFormatException) {
            throw Error("inflate")
        } finally {
            inflater.end()
        }
    }

    private fun dosTimestamp(c: Calendar): Pair<Int, Int> {
        val time = (c.get(Calendar.HOUR_OF_DAY) shl 11) + (c.get(Calendar.MINUTE) shl 5) + c.get(Calendar.SECOND) / 2
        val date = (maxOf(0, c.get(Calendar.YEAR) - 1980) shl 9) + ((c.get(Calendar.MONTH) + 1) shl 5) + c.get(Calendar.DAY_OF_MONTH)
        return (time and 0xFFFF) to (date and 0xFFFF)
    }

    private fun ByteArrayOutputStream.le16(v: Int) { write(v and 0xFF); write((v shr 8) and 0xFF) }

    private fun ByteArrayOutputStream.le32(v: Long) {
        write((v and 0xFF).toInt()); write(((v shr 8) and 0xFF).toInt())
        write(((v shr 16) and 0xFF).toInt()); write(((v shr 24) and 0xFF).toInt())
    }

    private fun u16(b: ByteArray, i: Int): Int {
        if (i < 0 || i + 2 > b.size) throw Error("truncated")
        return (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8)
    }

    private fun u32(b: ByteArray, i: Int): Long {
        if (i < 0 || i + 4 > b.size) throw Error("truncated")
        return (b[i].toLong() and 0xFF) or ((b[i + 1].toLong() and 0xFF) shl 8) or
            ((b[i + 2].toLong() and 0xFF) shl 16) or ((b[i + 3].toLong() and 0xFF) shl 24)
    }
}
