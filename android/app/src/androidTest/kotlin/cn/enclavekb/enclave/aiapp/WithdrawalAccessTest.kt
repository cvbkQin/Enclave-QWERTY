package cn.enclavekb.enclave.aiapp

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.datastore.preferences.core.stringPreferencesKey
import cn.enclavekb.enclave.ai.AiConfig
import cn.enclavekb.enclave.ai.ConsentStore
import cn.enclavekb.enclave.ai.Withdrawal
import cn.enclavekb.enclave.settings.Prefs
import cn.enclavekb.enclave.settings.PrivacyConsent
import cn.enclavekb.enclave.settings.SendAccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** 在隔离的 CI 安装中驱动实际授权存储。发送端只执行计数回调。 */
@RunWith(AndroidJUnit4::class)
class WithdrawalAccessTest {
    private val ai = SendAccess.ai
    private val policy = SendAccess.policy
    private val a = "service.example.test:8443"
    private val b = "service.example.test:9443"
    private val before = ConsentStore.keys.associateWith { AiServices.store.getString(it) }
    private val agreed = PrivacyConsent.isAgreed()
    private val after = PrivacyConsent.afterAgree

    private suspend fun Withdrawal.await(step: Withdrawal.Step) =
        withTimeout(8_000) { state.first { it.step == step } }

    private suspend fun finish(gate: Withdrawal, withdraw: Boolean) {
        val choice = gate.await(Withdrawal.Step.CHOOSE)
        gate.choose(choice, withdraw)
        val done = gate.await(Withdrawal.Step.IDLE)
        assertEquals(if (withdraw) Withdrawal.Phase.WITHDRAWN else Withdrawal.Phase.RESTORED, done.record.phase)
    }

    @Before fun setup() = runBlocking {
        PrivacyConsent.afterAgree = null
        PrivacyConsent.agree().join()
        withTimeout(5_000) { Prefs.data.first { PrivacyConsent.isAgreed(it) && PrivacyConsent.agreedAt(it) != null } }
        ai.pause()
        finish(ai, true)
    }

    @After fun restore() = runBlocking {
        try {
            for (gate in listOf(policy, ai)) {
                val current = withTimeout(8_000) { gate.state.first { it.step != Withdrawal.Step.SAVING } }
                if (current.step == Withdrawal.Step.CHOOSE) finish(gate, false)
            }
            if (!agreed) PrivacyConsent.revoke().join() else if (!PrivacyConsent.isAgreed()) PrivacyConsent.agree().join()
            before.forEach { (key, value) -> AiServices.store.putString(key, value) }
        } finally {
            PrivacyConsent.afterAgree = after
        }
    }

    @Test fun legacyGrantWithNoDateIsRespectedThenRemovedTogetherWithUnusedAddress() = runBlocking {
        val latest = stringPreferencesKey("consent.endpoint")
        val addresses = stringPreferencesKey("consent.endpoints")
        Prefs.edit {
            it[latest] = a
            it[addresses] = "$b\n$a"
        }
        withTimeout(5_000) { Prefs.data.first { it[latest] == a && it[addresses] == "$b\n$a" } }
        val store = AiServices.store
        val rows = ConsentStore.rows(store, AiServices.settings)
        assertEquals(setOf(a, b), rows.map { it.endpoint }.toSet())
        assertTrue(rows.all { it.date == null })
        val previous = SendAccess.Ticket()
        assertTrue(previous.approved(a))
        ai.pause()
        finish(ai, false)
        assertFalse(previous.approved(a))
        assertTrue(SendAccess.Ticket().approved(a))
        ai.pause()
        finish(ai, true)
        assertFalse(SendAccess.Ticket().approved(a))
        assertFalse(SendAccess.Ticket().approved(b))
        ConsentStore.keys.forEach { assertNull(store.getString(it)) }
    }

    @Test fun addressesAreIndependentAndAllIncludesIdleGrants() = runBlocking {
        assertTrue(SendAccess.Ticket().grant(a) { true })
        assertTrue(SendAccess.Ticket().grant(b) { true })
        val first = SendAccess.Ticket()
        val aHistory = SendAccess.historyStamp(listOf(a))
        val bHistory = SendAccess.historyStamp(listOf(b))
        assertTrue(first.approved(a) && first.approved(b))
        ai.pause(a)
        assertFalse(first.approved(a))
        assertTrue(first.approved(b))
        finish(ai, false)
        assertFalse(first.approved(a))
        assertTrue(first.approved(b))
        assertFalse(SendAccess.permitsHistory(aHistory))
        assertTrue(SendAccess.permitsHistory(bHistory))
        assertTrue(SendAccess.Ticket().approved(a))
        ai.pause(a)
        finish(ai, true)
        assertFalse(SendAccess.Ticket().approved(a))
        assertTrue(first.approved(b))
        assertTrue(SendAccess.Ticket().grant(a) { true })
        assertFalse(first.approved(a))
        val privacy = PrivacyConsent.agreedAt()
        ai.pause()
        assertFalse(first.approved(b))
        finish(ai, true)
        assertEquals(privacy, PrivacyConsent.agreedAt())
        assertTrue(PrivacyConsent.isAgreed())
        assertFalse(SendAccess.permitsHistory(bHistory))
        ConsentStore.keys.forEach { assertNull(AiServices.store.getString(it)) }
    }

    @Test fun oldAgreementCannotResumeAndNoPolicyActionRestoresDeletedEndpoints() = runBlocking {
        val stamp = policy.stamp()
        val old = SendAccess.Ticket()
        var checks = 0
        PrivacyConsent.afterAgree = { checks++ }
        policy.pause()
        assertFalse(old.current(a))
        policy.await(Withdrawal.Step.CHOOSE)
        PrivacyConsent.agree(stamp).join()
        assertEquals(0, checks)
        finish(policy, true)
        assertFalse(PrivacyConsent.isAgreed())
        PrivacyConsent.agree(stamp).join()
        assertFalse(PrivacyConsent.isAgreed())
        assertEquals(0, checks)
        PrivacyConsent.agree().join()
        withTimeout(5_000) { Prefs.data.first { PrivacyConsent.isAgreed(it) } }
        assertFalse(old.current(a))
        assertFalse(SendAccess.Ticket().approved(a))
    }

    @Test fun everyMainAppActionRequiresItsOwnCurrentClick() = runBlocking {
        var calls = 0
        withContext(Dispatchers.Main) {
            val sender = AppSend(this)
            var model = "demo"
            val config = AiConfig("https://$a/v1", model, 0.3, 256)
            fun request(use: AppSend.Use) = sender.request(config, use, { config.model == model }) {
                assertTrue(it())
                calls++
            }
            for (use in AppSend.Use.values()) {
                request(use)
                val pending = checkNotNull(sender.pending)
                assertEquals(a, pending.endpoint)
                sender.resolve(pending, false)
                sender.resolve(pending, true)
                assertEquals(0, calls)
                assertFalse(SendAccess.Ticket().approved(a))
            }
            request(AppSend.Use.SAMPLE)
            val old = checkNotNull(sender.pending)
            model = "changed"
            sender.resolve(old, true)
            assertEquals(0, calls)
            model = config.model
            request(AppSend.Use.MODELS)
            val stale = checkNotNull(sender.pending)
            ai.pause()
            finish(ai, false)
            sender.resolve(stale, true)
            assertEquals(0, calls)
            request(AppSend.Use.CONNECTION)
            sender.resolve(checkNotNull(sender.pending), true)
        }
        assertEquals(1, calls)
        assertTrue(SendAccess.Ticket().approved(a))
        assertFalse(SendAccess.Ticket().approved(b))
    }
}
