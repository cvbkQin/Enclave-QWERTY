package cn.enclavekb.enclave.dicts

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** 只包裹传输，不重试存储、摘要、安装或部署。seconds == 0 代表已重新发起。 */
internal object GrammarRetry {
    class Network(cause: IOException) : IOException(cause)

    private val partialRange = Regex("""bytes ([0-9]+)-([0-9]+)/([0-9]+|\*)""", RegexOption.IGNORE_CASE)

    /** 仅接上请求的区间。服务端遵守 If-Range 时可以省略验证头，有回传则不能与原片段冲突。 */
    fun canAppend(start: GrammarStart, offset: Long, range: String?, length: Long,
                  etag: String?, modified: String?): Boolean {
        if (offset <= 0 || range == null || !GrammarStart.sameFile(start.total, range)) return false
        val (from, to, total) = partialRange.matchEntire(range.trim())?.destructured ?: return false
        val end = to.toLongOrNull() ?: return false
        if (from.toLongOrNull() != offset || end < offset || end == Long.MAX_VALUE) return false
        if (length >= 0 && length != end - offset + 1) return false
        val size = if (total == "*") start.total else total.toLongOrNull() ?: return false
        if (size != null && end >= size) return false
        val saved = start.validator?.takeIf { it.isNotEmpty() } ?: return true
        val actual = if (saved.startsWith('"')) etag else modified
        return actual == null || actual == saved
    }

    inline fun <T> network(block: () -> T): T {
        try {
            return block()
        } catch (error: IOException) {
            if (error is javax.net.ssl.SSLException || error is java.io.FileNotFoundException ||
                error is java.net.MalformedURLException) throw error
            throw Network(error)
        }
    }

    suspend fun run(
        valid: () -> Boolean,
        status: (attempt: Int, seconds: Int) -> Unit,
        waitSecond: suspend () -> Unit = { delay(1_000) },
        transfer: suspend () -> Unit,
    ) {
        fun check() { if (!valid()) throw CancellationException("transfer expired") }
        var retry = 0
        while (true) {
            check()
            try {
                transfer()
                check()
                return
            } catch (error: Network) {
                check()
                if (retry == 3) throw error
                retry++
                for (seconds in (1 shl retry) downTo 1) {
                    status(retry, seconds)
                    waitSecond()
                    check()
                }
                status(retry, 0)
            }
        }
    }
}
