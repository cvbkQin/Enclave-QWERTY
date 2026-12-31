package cn.enclavekb.enclave.aiapp

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.datastore.preferences.core.stringPreferencesKey
import cn.enclavekb.enclave.ai.AiConfig
import cn.enclavekb.enclave.ai.SavedApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.yield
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
            AiServices.store.putConsent(before, grant = before.values.any { it != null })
            assertTrue(AiServices.store.consentSettled())
        } finally {
            PrivacyConsent.afterAgree = after
        }
    }

    @Test fun legacyGrantWithNoDateIsRespectedThenRemovedTogetherWithUnusedAddress() = runBlocking {
        val latest = stringPreferencesKey("consent.endpoint")
        val addresses = stringPreferencesKey("consent.endpoints")
        // 通过旧接口写入明确同意的旧结构，与已全撤后意外残留字段的反例分开。
        AiServices.store.putConsent(mapOf(latest.name to a, addresses.name to "$b\n$a"), grant = true)
        assertTrue(AiServices.store.consentSettled())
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

    @Test fun immediateAnswerApprovalWaitsForOlderClearWithoutDroppingTheNewGrant() = runBlocking {
        val store = AiServices.store
        repeat(3) {
            ConsentStore.grant(store, a)
            ConsentStore.revoke(store)
            val permit = SendAccess.Ticket()
            assertFalse(permit.approved(b))
            assertTrue(permit.grant(b) { true })
            assertTrue(store.consentSettled())
            assertTrue(permit.approved(b))
            assertFalse(permit.approved(a))
            assertEquals(b, Prefs.persisted()[stringPreferencesKey("consent.endpoint")])
        }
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

    @Test fun unknownTerminalRequiresActualRemovalAndMissingPausedJournalStaysBlocked() = runBlocking {
        val key = stringPreferencesKey("consent.withdrawal")
        val address = stringPreferencesKey("consent.endpoint")
        // setup 已执行全撤。仅有终态而地址残留时不能按终态放开。
        val ticket = SendAccess.Ticket()
        Prefs.edit { it[address] = a }
        ai.await(Withdrawal.Step.CHECK)
        assertFalse(ticket.approved(a))
        assertFalse(SendAccess.Ticket().approved(a))
        assertFalse(SendAccess.permitsHistory(SendAccess.historyStamp(listOf(a))))
        ai.retry(ai.state.value)
        ai.await(Withdrawal.Step.CHECK)
        assertFalse(SendAccess.Ticket().current(a))
        Prefs.edit { it.remove(address) }
        ai.retry(ai.state.value)
        ai.await(Withdrawal.Step.IDLE)
        ai.pause()
        ai.await(Withdrawal.Step.CHOOSE)
        val paused = checkNotNull(Prefs.snapshot[key])
        Prefs.edit { it.remove(key) }
        ai.await(Withdrawal.Step.CHECK)
        ai.retry(ai.state.value)
        ai.await(Withdrawal.Step.CHECK)
        assertFalse(SendAccess.Ticket().current(a))
        Prefs.edit { it[key] = paused }
        ai.retry(ai.state.value)
        ai.await(Withdrawal.Step.CHOOSE)
        finish(ai, false)
    }

    @Test fun damagedPolicyOrInterfaceBlocksBothNewSendsAndHistoryUntilVerified() = runBlocking {
        policy.pause()
        finish(policy, false)
        assertTrue(SendAccess.Ticket().grant(a) { true })
        for ((name, flow) in listOf("privacy.withdrawal" to policy, "consent.withdrawal" to ai)) {
            val key = stringPreferencesKey(name)
            val raw = checkNotNull(Prefs.snapshot[key])
            val old = SendAccess.Ticket()
            val stamp = SendAccess.historyStamp(listOf(a))
            assertTrue(old.approved(a))
            assertTrue(SendAccess.permitsHistory(stamp))
            try {
                Prefs.edit { it[key] = "invalid" }
                flow.await(Withdrawal.Step.CHECK)
                assertFalse(SendAccess.Ticket().approved(a))
                assertFalse(old.approved(a))
                assertFalse(SendAccess.permitsHistory(stamp))
                flow.retry(flow.state.value)
                flow.await(Withdrawal.Step.CHECK)
            } finally {
                Prefs.edit { it[key] = raw }
                withTimeout(5_000) { Prefs.data.first { it[key] == raw } }
                flow.retry(flow.state.value)
                flow.await(Withdrawal.Step.IDLE)
            }
            assertFalse(old.approved(a))
            assertTrue(SendAccess.Ticket().approved(a))
        }
    }

    @Test fun policyTerminalWithUnexpectedApprovalRequiresRealRecheck() = runBlocking {
        policy.pause()
        finish(policy, true)
        val key = androidx.datastore.preferences.core.intPreferencesKey("privacy.agreedVersion")
        try {
            Prefs.edit { it[key] = PrivacyConsent.CURRENT_VERSION }
            policy.await(Withdrawal.Step.CHECK)
            assertFalse(SendAccess.Ticket().current(a))
            policy.retry(policy.state.value)
            policy.await(Withdrawal.Step.CHECK)
        } finally {
            Prefs.edit { it.remove(key) }
            policy.retry(policy.state.value)
            policy.await(Withdrawal.Step.IDLE)
            PrivacyConsent.agree().join()
            withTimeout(5_000) { Prefs.data.first { PrivacyConsent.isAgreed(it) } }
        }
        assertTrue(SendAccess.Ticket().current(a))
    }

    @Test fun switchCannotMixOldDestinationAndNewCredentialOrRetryAgainstNewPair() = runBlocking {
        val saved = AiServices.settings.json
        val keys = listOf("baseURL", "model", "separateAnswer", "answerBaseURL", "answerModel")
        val first = SavedApi(name = "one", baseURL = "https://$a", model = "one")
        val second = SavedApi(name = "two", baseURL = "https://$b", model = "two")
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var credential = 1
        try {
            EndpointChange.switch(first, false) { true }.join()
            assertTrue(SendAccess.Ticket().grant(a) { true })
            val previous = SendAccess.Ticket()
            val prior = Prefs.snapshot
            val stamp = SendAccess.historyStamp(listOf(a))
            assertTrue(SendAccess.permitsHistory(stamp))
            assertTrue(previous.approved(a))
            val job = EndpointChange.switch(second, false) {
                credential = 2
                entered.complete(Unit)
                release.await()
                true
            }
            withTimeout(5_000) { entered.await() }
            assertEquals(first.baseURL, AiServices.settings.baseURL)
            assertEquals(2, credential)
            assertFalse(previous.approved(a))
            val between = SendAccess.Ticket()
            assertFalse(between.current(a))
            release.complete(Unit)
            job.join()
            assertFalse(previous.approved(a))
            assertFalse(between.current(b))
            assertEquals(second.baseURL, AiServices.settings.baseURL)
            assertTrue(SendAccess.Ticket().current(b))
            assertFalse(EndpointChange.ready(EndpointChange.ticket(), prior))
            assertFalse(SendAccess.permitsHistory(stamp))
            assertTrue(ConsentStore.isConsented(AiServices.store, a))
            val secondStamp = SendAccess.historyStamp(listOf(a))
            assertTrue(SendAccess.permitsHistory(secondStamp))
            EndpointChange.switch(first, false) { false }.join()
            assertEquals(second.baseURL, AiServices.settings.baseURL)
            assertEquals(2, credential)
            val beforeFailure = Prefs.snapshot
            EndpointChange.switch(first, false) { throw java.io.IOException("simulated write") }.join()
            assertFalse(SendAccess.Ticket().current(a))
            assertFalse(EndpointChange.ready(EndpointChange.ticket(), beforeFailure))
            assertFalse(EndpointChange.ready(EndpointChange.ticket(), Prefs.persisted()))
            assertFalse(SendAccess.permitsHistory(secondStamp))
            EndpointChange.switch(first, false) { credential = 1; true }.join()
            assertFalse(SendAccess.permitsHistory(stamp))
            assertTrue(SendAccess.Ticket().approved(a))
            val renewed = SendAccess.historyStamp(listOf(a))
            assertTrue(SendAccess.permitsHistory(renewed))
            EndpointChange.switch(first, false) { credential = 3; true }.join()
            assertFalse(SendAccess.permitsHistory(renewed))
            assertTrue(SendAccess.permitsHistory(SendAccess.historyStamp(listOf(a))))
            Prefs.updateSettings {
                it.with("separateAnswer", true).with("answerBaseURL", "https://$a").with("answerModel", "")
            }
            withTimeout(5_000) {
                while (!AiServices.settings.separateAnswer || AiServices.settings.answerModel.isNotEmpty()) yield()
            }
            val (target, key) = ApiTest.current(AiServices.settings, true)
            assertFalse(target.isConfigured)
            assertNull(key)
        } finally {
            release.complete(Unit)
            Prefs.updateSettings { original -> keys.fold(original) { next, key -> next.with(key, saved[key]) } }
        }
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
