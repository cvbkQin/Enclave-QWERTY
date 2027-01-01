package cn.enclavekb.enclave.dicts

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** 只包裹传输，不重试存储、摘要、安装或部署。seconds == 0 代表已重新发起。 */
internal object GrammarRetry {
    class Network(cause: IOException) : IOException(cause)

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
