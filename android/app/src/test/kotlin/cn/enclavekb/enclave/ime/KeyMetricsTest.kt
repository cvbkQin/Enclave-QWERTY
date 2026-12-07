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
    fun x11Keys() {
        assertEquals(0x61, X11Keys.letter('a'))
        assertEquals(0x7a, X11Keys.letter('z'))
        assertEquals(0x41, X11Keys.letter('A'))
        assertEquals(null, X11Keys.letter('，'))
    }
}
