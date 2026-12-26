package cn.enclavekb.enclave.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 首次设置几步、做到哪一步、首页什么时候换回摘要（iOS WelcomeSetup.Progress，07-10 行为对齐）。 */
class SetupProgressTest {
    /** 同意了隐私政策：三步，第一个没做完的是当前那步。 */
    @Test fun agreedHasThreeSteps() {
        val p = SetupProgress(enabled = true, switched = false, ai = false, privacyAgreed = true)
        assertEquals(3, p.stepCount)
        assertEquals(1, p.current)
        assertEquals(SetupProgress.State.DONE, p.state(0))
        assertEquals(SetupProgress.State.CURRENT, p.state(1))
        assertEquals(SetupProgress.State.TODO, p.state(2))
        assertFalse(p.allDone)
    }

    /** 只用基础打字（没同意）：只看前两步，两步好了首页就换回摘要（iOS allDone(privacyAgreed: false)）。 */
    @Test fun basicOnlyNeedsTwoSteps() {
        val p = SetupProgress(enabled = true, switched = true, ai = false, privacyAgreed = false)
        assertEquals(2, p.stepCount)
        assertNull(p.current)
        assertTrue(p.allDone)
    }

    /** 同意了但 AI 没连上：前两步好了还停在第 3 步。 */
    @Test fun agreedWaitsForAi() {
        val p = SetupProgress(enabled = true, switched = true, ai = false, privacyAgreed = true)
        assertEquals(2, p.current)
        assertFalse(p.allDone)
        assertTrue(p.copy(ai = true).allDone)
    }

    /** 第 1 步没做时，第 2 步做没做都不算当前（iOS current：第一个没做完的）。 */
    @Test fun currentIsFirstUndone() {
        val p = SetupProgress(enabled = false, switched = true, ai = true, privacyAgreed = true)
        assertEquals(0, p.current)
        assertEquals(SetupProgress.State.DONE, p.state(1))
    }

    /** 自动进首次设置（iOS showSetupGuideIfNeeded）：同意了、没看过、AI 没配才进；选了基础功能的不进。 */
    @Test fun opensGuideOnlyWhenAgreedUnseenAndUnconfigured() {
        assertTrue(SetupProgress.opensGuide(agreed = true, seen = false, aiConfigured = false))
        assertFalse(SetupProgress.opensGuide(agreed = false, seen = false, aiConfigured = false))
        assertFalse(SetupProgress.opensGuide(agreed = true, seen = true, aiConfigured = false))
        assertFalse(SetupProgress.opensGuide(agreed = true, seen = false, aiConfigured = true))
    }
}
