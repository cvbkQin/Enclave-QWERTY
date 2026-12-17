package cn.enclavekb.enclave.dicts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 整句模型下载开始时记下的清单（iOS Tests/DictUpdatePolicyTests.swift 的 testGrammarChecksAgainstTheCatalogFromWhenItStarted、
 * testOldSavedGrammarProgressStillLoads 照搬，iOS bug #52），加上安卓自己做的续传请求头（iOS 是 URLSession 的 resumeData 管的）。
 */
class GrammarStartTest {
    private val cn = GrammarModel.Line.CN.verifiesSha
    private val global = GrammarModel.Line.GLOBAL.verifiesSha

    @Test
    fun checksAgainstTheCatalogFromWhenItStarted() {
        val started = GrammarStart(sha256 = "aaa", version = "2026-11-01", url = "https://enclavekb.cn/grammar/x.gram")
        assertTrue(started.recorded)
        assertTrue(started.needsFileSha(cn, currentSha = "bbb"))
        // 下完时清单已经换成新版，文件是开始时那份：收下，记开始时的版本。
        assertEquals(GrammarStart.Verdict(true, "2026-11-01"), started.verdict(cn, fileSha = "AAA", currentSha = "bbb", currentVersion = "2026-12-01"))
        // 文件是现在清单那份（暂停期间服务器换了，继续时给的整个新文件）：也收下，记现在的版本。
        assertEquals(GrammarStart.Verdict(true, "2026-12-01"), started.verdict(cn, fileSha = "bbb", currentSha = "bbb", currentVersion = "2026-12-01"))
        // 两份都对不上、算不出来：不收。
        assertFalse(started.verdict(cn, fileSha = "ccc", currentSha = "bbb", currentVersion = "2026-12-01").ok)
        assertFalse(started.verdict(cn, fileSha = null, currentSha = "bbb", currentVersion = "2026-12-01").ok)
        // 非中国大陆线路不校验 sha256，记开始时的版本。
        val g = GrammarStart(sha256 = "aaa", version = "v1")
        assertFalse(g.needsFileSha(global, currentSha = "bbb"))
        assertEquals(GrammarStart.Verdict(true, "v1"), g.verdict(global, fileSha = null, currentSha = "bbb", currentVersion = "v2"))
    }

    /** 这版以前下了一半的没记过：下完退回用那时的清单；继续时补记（成对记），已经记过的不改。 */
    @Test
    fun oldPartialWithoutRecord() {
        val old = GrammarStart()
        assertFalse(old.recorded)
        assertEquals(GrammarStart.Verdict(true, "v2"), old.verdict(cn, fileSha = "bbb", currentSha = "bbb", currentVersion = "v2"))
        assertFalse(old.verdict(cn, fileSha = "aaa", currentSha = "bbb", currentVersion = "v2").ok)
        // 清单里什么都没有：不校验（和以前一样）。
        assertFalse(old.needsFileSha(cn, currentSha = null))
        assertTrue(old.verdict(cn, fileSha = null, currentSha = null, currentVersion = null).ok)
        val resumed = old.recordingIfMissing("bbb", "v2")
        assertEquals("bbb", resumed.sha256)
        assertEquals("v2", resumed.version)
        assertEquals(resumed, resumed.recordingIfMissing("ccc", "v3"))
    }

    /** 续传：Range 接着下，记着 ETag / Last-Modified 就带 If-Range（文件换了服务器回 200 给整个新文件）。 */
    @Test
    fun resumeHeaders() {
        assertEquals(mapOf("Range" to "bytes=1000-", "If-Range" to "\"abc\""), GrammarStart.resumeHeaders(1000, "\"abc\""))
        assertEquals(mapOf("Range" to "bytes=5-"), GrammarStart.resumeHeaders(5, null))
        assertEquals(mapOf("Range" to "bytes=5-"), GrammarStart.resumeHeaders(5, ""))
    }

    /** If-Range 只认强 ETag，弱的（W/）换成 Last-Modified，都没有就不带。 */
    @Test
    fun validator() {
        val date = "Tue, 01 Dec 2026 08:00:00 GMT"
        assertEquals("\"abc\"", GrammarStart.validatorOf("\"abc\"", date))
        assertEquals(date, GrammarStart.validatorOf("W/\"abc\"", date))
        assertEquals(date, GrammarStart.validatorOf(null, date))
        assertNull(GrammarStart.validatorOf("W/\"abc\"", null))
        assertNull(GrammarStart.validatorOf("", ""))
    }

    /** 回 206 时总长和第一次的一样才接着写；没记、读不出来当一样（和以前一样）。 */
    @Test
    fun sameFile() {
        assertTrue(GrammarStart.sameFile(1000, "bytes 400-999/1000"))
        assertFalse(GrammarStart.sameFile(1000, "bytes 400-1199/1200"))
        assertTrue(GrammarStart.sameFile(null, "bytes 400-1199/1200"))
        assertTrue(GrammarStart.sameFile(1000, null))
        assertTrue(GrammarStart.sameFile(1000, "bytes 400-999/*"))
    }
}
