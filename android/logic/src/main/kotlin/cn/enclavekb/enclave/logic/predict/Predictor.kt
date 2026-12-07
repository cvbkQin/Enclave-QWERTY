package cn.enclavekb.enclave.logic.predict

import cn.enclavekb.enclave.logic.store.KeyValueStore
import java.io.File

/**
 * 中文联想，对应 iOS 的 Shared/Predictor.swift：上屏一个词后，候选栏接着给出常跟在它后面的词。
 * 数据是部署好的词库目录里的 predict.tsv（scripts/build-dict.py 从万象基础词库拆出来的「词 → 后面常跟的几个词」）。
 * 表在后台读（[load]），没读完之前不联想。可以在任何线程调用。
 */
class Predictor(private val store: KeyValueStore) {
    @Volatile private var table: Map<String, List<String>> = emptyMap()
    @Volatile private var loadedFrom: String? = null

    /** 中文联想开关，默认开。 */
    var isEnabled: Boolean
        get() = store.getBoolean(ENABLED_KEY) ?: true
        set(value) = store.putBoolean(ENABLED_KEY, value)

    /** 有联想时按空格上屏第一个联想词（一直按空格就一直往下接）；关掉时空格收起联想、打一个空格。 */
    var spaceChains: Boolean
        get() = store.getBoolean(SPACE_CHAIN_KEY) ?: true
        set(value) = store.putBoolean(SPACE_CHAIN_KEY, value)

    /** 英文单词补全和下一个词联想（数据随 APK 内置）。 */
    var englishEnabled: Boolean
        get() = store.getBoolean(ENGLISH_KEY) ?: true
        set(value) = store.putBoolean(ENGLISH_KEY, value)

    val isLoaded: Boolean get() = loadedFrom != null

    /** 读 predict.tsv；同一个文件读过就不再读。在后台线程调用。 */
    fun load(file: File) {
        if (!isEnabled || loadedFrom == file.path || !file.isFile) return
        val parsed = parseTable(file.readBytes(), 20_000)
        table = parsed
        loadedFrom = file.path
    }

    /** 内存紧张时放掉表，下次弹出键盘再读。 */
    fun unload() {
        table = emptyMap()
        loadedFrom = null
    }

    /** 刚上屏的字后面常跟什么。整段对不上就看它最后几个字（「我们今天」按「今天」联想）。 */
    fun next(after: String): List<String> {
        if (!isEnabled) return emptyList()
        val points = after.codePoints().toArray()
        if (points.size < 2) return emptyList()
        val current = table
        for (length in minOf(points.size, 6) downTo 2) {
            val key = String(points, points.size - length, length)
            current[key]?.let { return it }
        }
        return emptyList()
    }

    companion object {
        const val ENABLED_KEY = "prediction.enabled"
        const val SPACE_CHAIN_KEY = "prediction.spaceChain"
        const val ENGLISH_KEY = "prediction.english"
        const val FILE_NAME = "predict.tsv"

        /** 读「词 \t 后面的词（空格隔开）」一行一条的表。按字节切，不逐字建字符串。 */
        fun parseTable(data: ByteArray, capacity: Int): HashMap<String, List<String>> {
            val result = HashMap<String, List<String>>(capacity * 2)
            var lineStart = 0
            val n = data.size
            while (lineStart < n) {
                var lineEnd = lineStart
                while (lineEnd < n && data[lineEnd] != '\n'.code.toByte()) lineEnd++
                var tab = lineStart
                while (tab < lineEnd && data[tab] != '\t'.code.toByte()) tab++
                if (tab < lineEnd) {
                    val words = ArrayList<String>(6)
                    var start = tab + 1
                    var i = start
                    while (i <= lineEnd) {
                        if (i == lineEnd || data[i] == ' '.code.toByte()) {
                            if (i > start) words.add(String(data, start, i - start, Charsets.UTF_8))
                            start = i + 1
                        }
                        i++
                    }
                    result[String(data, lineStart, tab - lineStart, Charsets.UTF_8)] = words
                }
                lineStart = lineEnd + 1
            }
            return result
        }
    }
}
