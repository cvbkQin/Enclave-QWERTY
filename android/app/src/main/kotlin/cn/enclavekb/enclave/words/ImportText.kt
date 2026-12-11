package cn.enclavekb.enclave.words

import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * 导入的词库文件转成文字（iOS ImportPreview.load）：搜狗、百度导出的有时是 UTF-16 或 GB18030。
 * 先看 BOM，再看像不像没有 BOM 的 UTF-16LE，再按 UTF-8 严格解，不行再试 GB18030；都不行返回 null（「文件不是文本，或者编码认不出来」）。
 */
object ImportText {
    private const val BOM = '﻿'

    fun decode(bytes: ByteArray): String? {
        if (bytes.size >= 2) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            if ((b0 == 0xFF && b1 == 0xFE) || (b0 == 0xFE && b1 == 0xFF)) return String(bytes, Charsets.UTF_16).trimStart(BOM)
        }
        // 没有 BOM 的 UTF-16LE：拼音、换行这些 ASCII 字符的高字节是 0（UTF-8 里 0 也算合法，所以要先看）。
        if (bytes.size >= 4 && bytes.size % 2 == 0 && (bytes.indices step 2).count { bytes[it + 1].toInt() == 0 } * 4 > bytes.size) {
            strict(bytes, Charsets.UTF_16LE)?.let { return it }
        }
        strict(bytes, Charsets.UTF_8)?.let { return it.trimStart(BOM) }
        return strict(bytes, Charset.forName("GB18030"))
    }

    private fun strict(bytes: ByteArray, charset: Charset): String? = runCatching {
        charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
    }.getOrNull()
}
