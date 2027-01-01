package cn.enclavekb.enclave.dicts

import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class GrammarRetryTest {
    @Test fun changedResponseCannotAppendAnUnrelatedFragment() {
        val start = GrammarStart(total = 1000, validator = "\"v1\"")
        fun accepts(range: String?, response: String? = start.validator, length: Long = 600) =
            GrammarRetry.canAppend(start, 400, range, length, response, null)
        assertTrue(accepts("bytes 400-999/1000"))
        assertTrue(accepts("bytes 400-999/1000", null))
        assertFalse(accepts("bytes 400-999/1000", "\"v2\""))
        assertFalse(accepts("bytes 400-999/1000", "W/\"v1\""))
        assertFalse(accepts("bytes 300-899/1000"))
        assertFalse(accepts("bytes 400-999/1100"))
        assertFalse(accepts("bytes 400-999/1000", length = 300))
        assertFalse(accepts(null))
        assertFalse(accepts("bytes 400-299/*"))
        assertFalse(accepts("bytes 400-1000/*", length = 601))
        assertTrue(accepts("bytes 400-999/*", length = -1))
        val date = start.copy(validator = "Mon, 01 Jun 2026 00:00:00 GMT")
        assertTrue(GrammarRetry.canAppend(date, 400, "bytes 400-999/1000", -1, null, date.validator))
        assertFalse(GrammarRetry.canAppend(date, 400, "bytes 400-999/1000", -1, null, "Tue, 02 Jun 2026 00:00:00 GMT"))
    }

    @Test fun manualLineChangeStartsFreshAndOldWaitCannotRestartEvenIfLineChangesBack() = runBlocking {
        var epoch = 1
        var line = "A"
        val attempts = mutableListOf<String>()
        val ticks = mutableListOf<Int>()
        val old = runCatching {
            GrammarRetry.run({ epoch == 1 && line == "A" }, { _, seconds -> ticks += seconds }, {
                epoch++
                line = "B"
                GrammarRetry.run({ epoch == 2 && line == "B" }, { _, _ -> fail() }, { fail() }) {
                    attempts += line
                }
                line = "A"
                epoch++
            }) {
                attempts += line
                throw GrammarRetry.Network(IOException())
            }
        }
        assertTrue(old.exceptionOrNull() is CancellationException)
        assertEquals(listOf("A", "B"), attempts)
        assertEquals(listOf(2), ticks)
    }

    @Test fun fourAttemptsMaximumAndExactCountdown() = runBlocking {
        var elapsed = 0
        val calls = mutableListOf<Int>()
        val displayed = mutableListOf<Pair<Int,Int>>()
        val result = runCatching {
            GrammarRetry.run({ true }, { n,s -> displayed.add(n to s) }, { elapsed++ }) {
                calls += elapsed
                GrammarRetry.network { throw SocketTimeoutException() }
            }
        }
        assertTrue(result.exceptionOrNull() is GrammarRetry.Network)
        assertEquals(listOf(0,2,6,14), calls)
        assertEquals(listOf(1 to 2, 1 to 1, 1 to 0, 2 to 4), displayed.take(4))
        assertEquals(3 to 0, displayed.last())
    }

    @Test fun recoveredOnSecondAttemptAndLocalFailuresAreNotRetried() = runBlocking {
        var elapsed = 0
        var calls = 0
        GrammarRetry.run({ true }, { _,_ -> }, { elapsed++ }) {
            if (++calls == 1) throw GrammarRetry.Network(IOException())
        }
        assertEquals(2, calls)
        assertEquals(2, elapsed)
        for (error in listOf(IOException("disk"), java.io.FileNotFoundException("404"), javax.net.ssl.SSLException("mock"))) {
            val caught = runCatching {
                GrammarRetry.run({ true }, { _,_ -> fail() }, { fail() }) { throw error }
            }
            assertSame(error, caught.exceptionOrNull())
        }
    }

    @Test fun pauseDeleteLineAndReauthorizationInvalidateWaitAndLateSuccess() = runBlocking {
        for (event in listOf("pause", "delete", "line", "policy", "late")) {
            var active = true
            var policy = 1
            var line = 1
            var calls = 0
            var ticks = 0
            val caught = runCatching {
                GrammarRetry.run({ active && policy == 1 && line == 1 }, { _,_ -> }, {
                    ticks++
                    when (event) {
                        "line" -> line++
                        "policy" -> policy++
                        else -> active = false
                    }
                }) {
                    calls++
                    if (event == "late") active = false else throw GrammarRetry.Network(IOException())
                }
            }
            assertTrue(caught.exceptionOrNull() is CancellationException)
            assertEquals(1, calls)
            assertEquals(if (event == "late") 0 else 1, ticks)
        }
    }
}
