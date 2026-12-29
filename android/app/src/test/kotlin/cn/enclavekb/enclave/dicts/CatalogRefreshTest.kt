package cn.enclavekb.enclave.dicts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogRefreshTest {
    @Test
    fun openingPagesRequiresBothConsentAndAutoUpdate() {
        for (agreed in listOf(false, true)) for (enabled in listOf(false, true)) {
            assertEquals(agreed && enabled, DictUpdatePolicy.allowsCatalogRefresh(agreed, enabled, onPageOpen = true))
        }
    }

    @Test
    fun explicitChecksAndDownloadsStillRequireConsentButNotAutoUpdate() {
        for (enabled in listOf(false, true)) {
            assertTrue(DictUpdatePolicy.allowsCatalogRefresh(true, enabled, onPageOpen = false))
            assertFalse(DictUpdatePolicy.allowsCatalogRefresh(false, enabled, onPageOpen = false))
        }
    }

    @Test
    fun pageRefreshDoesNotChangeTheSevenDayForegroundSchedule() {
        assertTrue(DictUpdatePolicy.allowsCatalogRefresh(true, true, onPageOpen = true))
        assertFalse(DictUpdatePolicy.isDue(1000, 999, null, enabled = true, privacyAgreed = true))
        assertFalse(DictUpdatePolicy.isDue(1000, null, null, enabled = false, privacyAgreed = true))
    }
}
