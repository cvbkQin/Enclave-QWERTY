package cn.enclavekb.enclave.dicts

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 词库自动更新什么时候查（07-10：没同意隐私政策前不联网，05 审核意见第九节）。 */
class DictUpdatePolicyTest {
    private val now = 100 * 86_400_000L

    @Test fun neverCheckedAndAgreedIsDue() {
        assertTrue(DictUpdatePolicy.isDue(now, lastCheck = null, lastFailure = null, enabled = true, privacyAgreed = true))
    }

    @Test fun notAgreedNeverDue() {
        // 第一次打开、还没同意：不查。
        assertFalse(DictUpdatePolicy.isDue(now, lastCheck = null, lastFailure = null, enabled = true, privacyAgreed = false))
        // 撤回同意以后：过了 7 天也不查。
        assertFalse(DictUpdatePolicy.isDue(now, lastCheck = now - 30 * 86_400_000L, lastFailure = null, enabled = true, privacyAgreed = false))
    }

    @Test fun sevenDayIntervalAfterAgreeing() {
        assertFalse(DictUpdatePolicy.isDue(now, lastCheck = now - 86_400_000L, lastFailure = null, enabled = true, privacyAgreed = true))
        assertTrue(DictUpdatePolicy.isDue(now, lastCheck = now - DictUpdatePolicy.INTERVAL, lastFailure = null, enabled = true, privacyAgreed = true))
    }

    @Test fun switchedOffNeverDue() {
        assertFalse(DictUpdatePolicy.isDue(now, lastCheck = null, lastFailure = null, enabled = false, privacyAgreed = true))
    }
}
