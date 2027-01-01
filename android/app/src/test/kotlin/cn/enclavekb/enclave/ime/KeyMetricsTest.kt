package cn.enclavekb.enclave.ime

import org.junit.Assert.assertEquals
import org.junit.Test

class KeyMetricsTest {
    @Test
    fun percentileUsesNearestRank() {
        val values = (1L..100L).toList().shuffled()
        assertEquals(50.0, KeyMetrics.percentile(values, 50.0), 0.0)
        assertEquals(95.0, KeyMetrics.percentile(values, 95.0), 0.0)
        assertEquals(0.0, KeyMetrics.percentile(emptyList(), 50.0), 0.0)
        assertEquals(7.0, KeyMetrics.percentile(listOf(7L), 95.0), 0.0)
    }

    @Test
    fun summaryInMilliseconds() {
        val m = KeyMetrics(capacity = 3)
        listOf(1_000_000L, 2_000_000L, 3_000_000L, 4_000_000L).forEach { m.record(it, it * 2) }
        val s = m.summary()
        assertEquals(3, s.count) // 超过容量丢掉最早的
        assertEquals(3.0, s.engineMedianMs, 1e-9)
        assertEquals(6.0, s.totalMedianMs, 1e-9)
    }

    @Test
    fun p90MaxAndFileRoundTrip() {
        val m = KeyMetrics()
        (1L..100L).shuffled().forEach { m.record(it * 100_000L, it * 1_000_000L) }
        m.engineReadyNs = 250_000_000L
        val s = m.summary()
        assertEquals(90.0, s.totalP90Ms, 1e-9)
        assertEquals(100.0, s.totalMaxMs, 1e-9)
        val back = KeyMetrics.Summary.decode(s.encode())
        assertEquals(s, back)
        assertEquals(null, back!!.firstCandidatesMs)
        // 老版本存的是一行文字：读不懂就当没有数据。
        assertEquals(null, KeyMetrics.Summary.decode(s.format()))
        m.clear()
        assertEquals(0, m.count)
        assertEquals(null, m.engineReadyNs)
    }

    @Test
    fun x11Keys() {
        assertEquals(0x61, X11Keys.letter('a'))
        assertEquals(0x7a, X11Keys.letter('z'))
        assertEquals(0x41, X11Keys.letter('A'))
        assertEquals(null, X11Keys.letter('，'))
    }
}
