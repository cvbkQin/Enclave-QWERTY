package cn.enclavekb.enclave.aiapp

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.datastore.preferences.core.stringPreferencesKey
import cn.enclavekb.enclave.ai.AiConfig
import cn.enclavekb.enclave.ai.SavedApi
import cn.enclavekb.enclave.ai.LLMClient
import cn.enclavekb.enclave.ai.MemoryAiStore
import cn.enclavekb.enclave.ai.SessionStore
import cn.enclavekb.enclave.ai.AIHistory
import cn.enclavekb.enclave.ai.EditSession
import cn.enclavekb.enclave.ime.ai.AiController
import cn.enclavekb.enclave.ime.ai.AiHost
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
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

    @Test fun switchAwayAndBackDropsQueuedAndRecoveredHistoryButKeepsDeliveredCard() = runBlocking {
        val saved = AiServices.settings.json
        val keys = listOf("baseURL", "model")
        val fixture = MemoryAiStore()
        val directory = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val file = java.io.File.createTempFile("t149-", ".json", directory)
        val queue = ArrayDeque<Runnable>()
        val history = AIHistory(file, fixture)
        fun reopen() = SessionStore(fixture, AIHistory(file, fixture), java.util.concurrent.Executor { queue.add(it) },
            SendAccess::permitsHistory)
        fun drain() { while (queue.isNotEmpty()) queue.removeFirst().run() }
        val first = SavedApi(name = "one", baseURL = "https://$a", model = "one")
        val second = SavedApi(name = "two", baseURL = "https://$b", model = "two")
        try {
            EndpointChange.switch(first, false) { true }.join()
            assertTrue(SendAccess.Ticket().grant(a) { true })
            val previous = EditSession(EditSession.Mode.POLISH, "older").append("committed")
            val card = EditSession(EditSession.Mode.POLISH, "sample").append("accepted")
            val sessions = reopen()
            sessions.save(previous)
            drain()
            val stamp = SendAccess.historyStamp(listOf(a))
            assertTrue(sessions.accept(card, sessions.revision(), stamp, { true }) { })
            val used = card.markCurrentUsed("replaced")
            assertTrue(sessions.markAutomatic(used, sessions.revision(), stamp))
            EndpointChange.switch(second, false) { true }.join()
            EndpointChange.switch(first, false) { true }.join()
            assertFalse(SendAccess.permitsHistory(stamp))
            val restarted = reopen()
            restarted.recover()
            drain()
            assertEquals(used, restarted.load())
            assertEquals(listOf(previous.historyID), history.load().map { it.id })
            val current = SendAccess.historyStamp(listOf(a))
            assertTrue(restarted.accept(card, restarted.revision(), current, { true }) { })
            drain()
            assertEquals(setOf(previous.historyID, card.historyID), history.load().map { it.id }.toSet())
        } finally {
            file.delete()
            Prefs.updateSettings { original -> keys.fold(original) { next, key -> next.with(key, saved[key]) } }
        }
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

    private class Selection : AiHost {
        var value: String? = "SCOPE_ONE"
        var from = 12
        var endIndex = 21
        var before = "LEFT_PRIVATE"
        var after = "RIGHT_PRIVATE"
        var commitComposition: () -> Unit = {}
        override fun textBefore(n: Int) = before.takeLast(n)
        override fun textAfter(n: Int) = after.take(n)
        override fun selectedText() = value
        override fun selection() = from to endIndex
        override fun commit(text: String) = false
        override fun replaceAround(before: Int, after: Int, text: String) = false
        override fun toast(text: String, detail: String?) {}
        override fun finishComposition() {
            if (!isComposing) return
            isComposing = false
            commitComposition()
        }
        override var isComposing = false
        override fun feedback() {}
        override fun openApp(route: String?, tab: String?) {}
        override fun copy(text: String) = false
        override fun canPaste() = false
        override fun openUrl(url: String) {}
    }

    private suspend fun until(check: () -> Boolean) {
        withTimeout(8_000) { while (!check()) delay(15) }
    }

    @Test fun selectionMustStayTheSameBeforeDuringAndAfterGrant() = runBlocking {
        val saved = AiServices.settings.json
        val oldSession = AiServices.sessions.load()
        val keys = listOf("baseURL", "model", "separateAnswer", "answerBaseURL", "answerModel")
        val calls = AtomicInteger()
        val validBodies = AtomicInteger()
        val http = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val bytes = okio.Buffer()
            checkNotNull(request.body).writeTo(bytes)
            val body = bytes.readUtf8()
            if ("SCOPE_ONE" in body && "LEFT_PRIVATE" !in body && "RIGHT_PRIVATE" !in body &&
                "SCOPE_TWO" !in body) validBodies.incrementAndGet()
            calls.incrementAndGet()
            val sse = "data: {\"choices\":[{\"delta\":{\"content\":\"问答：示例\"}}]}\n\ndata: [DONE]\n\n"
            okhttp3.Response.Builder().request(request).protocol(okhttp3.Protocol.HTTP_1_1)
                .code(200).message("OK").header("Content-Type", "text/event-stream")
                .body(sse.toResponseBody("text/event-stream".toMediaType())).build()
        }.build()
        try {
            Prefs.updateSettings {
                it.with("baseURL", "https://localhost:11434/v1").with("model", "main-example")
                    .with("separateAnswer", true).with("answerBaseURL", "https://localhost:11435/v1")
                    .with("answerModel", "answer-example")
            }
            until { AiServices.settings.answer.model == "answer-example" && AiServices.settings.model == "main-example" }
            for (case in listOf("collapse", "move", "content", "unreadable", "field", "quick", "stable", "handoff")) {
                ai.pause()
                finish(ai, true)
                AiServices.sessions.save(null)
                val scope = CoroutineScope(Dispatchers.Main.immediate)
                try {
                    withContext(Dispatchers.Main) {
                        val host = Selection()
                        val keyboard = AiController(host, scope)
                        keyboard.clientFactoryForTest = { c, _, web -> LLMClient(c, null, web, http) }
                        val start = calls.get()
                        val ask = case in listOf("collapse", "move", "field", "handoff")
                        if (case != "quick") keyboard.updateExpanded(true)
                        if (ask) {
                            keyboard.updateInstruction("synthetic question")
                            keyboard.askTapped(null)
                        } else keyboard.polishKeyTapped()
                        val first = keyboard.gate as AiController.Gate.Consent
                        if (ask) assertTrue(first.classify && first.selected)
                        if (case == "handoff") {
                            keyboard.acceptConsent(first)
                            until { (keyboard.gate as? AiController.Gate.Consent)?.transfer == true }
                            val transfer = keyboard.gate as AiController.Gate.Consent
                            assertTrue(transfer.selected)
                            host.value = "SCOPE_TWO"
                            keyboard.acceptConsent(transfer)
                            until { !keyboard.isRunning }
                        } else {
                            val entered = CompletableDeferred<Unit>()
                            val resume = CountDownLatch(1)
                            val writer = launch(Dispatchers.IO) {
                                Prefs.edit {
                                    entered.complete(Unit)
                                    check(resume.await(8, TimeUnit.SECONDS))
                                }
                            }
                            try {
                                withTimeout(5_000) { entered.await() }
                                keyboard.acceptConsent(first)
                                when (case) {
                                    "collapse", "quick" -> { host.endIndex = host.from; host.value = null }
                                    "move" -> { host.from++; host.endIndex++ }
                                    "content" -> host.value = "SCOPE_TWO"
                                    "unreadable" -> host.value = null
                                    "field" -> keyboard.onNewField()
                                }
                            } finally { resume.countDown() }
                            writer.join()
                            until { keyboard.gate == null && !keyboard.isRunning }
                        }
                        assertEquals(case, start + if (case == "stable" || case == "handoff") 1 else 0, calls.get())
                        assertEquals(case, calls.get(), validBodies.get())
                    }
                } finally { scope.cancel() }
            }
        } finally {
            AiServices.sessions.save(oldSession)
            Prefs.updateSettings { original -> keys.fold(original) { next, key -> next.with(key, saved[key]) } }
        }
    }

    @Test fun compositionEmptySelectionAndAutomaticQuestionStayBoundToTheirSource() = runBlocking {
        val saved = AiServices.settings.json
        val oldSession = AiServices.sessions.load()
        val keys = listOf("baseURL", "model", "separateAnswer")
        try {
            Prefs.updateSettings {
                it.with("baseURL", "https://localhost:11434/v1").with("model", "scope-test")
                    .with("separateAnswer", false)
            }
            until { !AiServices.settings.separateAnswer && AiServices.settings.model == "scope-test" }
            for (case in listOf("quick", "auto", "blank", "directive", "field", "manual")) {
                ai.pause()
                finish(ai, true)
                val empty = case == "blank" || case == "directive"
                val composing = case == "quick" || case == "auto"
                val stored = EditSession(EditSession.Mode.POLISH, "earlier").append("PREVIOUS_CARD")
                AiServices.sessions.save(stored.takeIf { empty })
                val scope = CoroutineScope(Dispatchers.Main.immediate)
                val calls = AtomicInteger()
                val matched = AtomicInteger()
                val http = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
                    val request = chain.request()
                    val bytes = okio.Buffer()
                    checkNotNull(request.body).writeTo(bytes)
                    val body = bytes.readUtf8()
                    val expected = if (composing) "DRAFT-PINYIN" else "SCOPE_TWO"
                    if (expected in body && "PREVIOUS_CARD" !in body && "SCOPE_ONE" !in body &&
                        "LEFT_PRIVATE" !in body && "RIGHT_PRIVATE" !in body) matched.incrementAndGet()
                    calls.incrementAndGet()
                    val text = "data: {\"choices\":[{\"delta\":{\"content\":\"改写：完成\"}}]}\n\ndata: [DONE]\n\n"
                    okhttp3.Response.Builder().request(request).protocol(okhttp3.Protocol.HTTP_1_1)
                        .code(200).message("OK").header("Content-Type", "text/event-stream")
                        .body(text.toResponseBody("text/event-stream".toMediaType())).build()
                }.build()
                try {
                    withContext(Dispatchers.Main) {
                        val host = Selection()
                        val keyboard = AiController(host, scope)
                        keyboard.clientFactoryForTest = { c, _, web -> LLMClient(c, null, web, http) }
                        when {
                            empty -> {
                                host.value = if (case == "blank") "   " else "// synthetic"
                                host.endIndex = host.from + checkNotNull(host.value).length
                                keyboard.updateExpanded(true)
                                keyboard.updateInstruction("question")
                                assertEquals("PREVIOUS_CARD", keyboard.session?.current)
                                keyboard.askTapped(null)
                                assertNull(keyboard.gate)
                                assertFalse(keyboard.isRunning)
                            }
                            composing -> {
                                if (case == "auto") {
                                    keyboard.updateExpanded(true)
                                    keyboard.updateInstruction("question")
                                }
                                host.before = "DRAFT-"
                                host.after = ""
                                host.from = host.before.length
                                host.endIndex = host.from
                                host.value = null
                                host.isComposing = true
                                host.commitComposition = {
                                    host.before += "PINYIN"
                                    host.from = host.before.length
                                    host.endIndex = host.from
                                    keyboard.noteHostTyped(6, "PINYIN")
                                }
                                if (case == "auto") keyboard.askTapped(null) else keyboard.polishKeyTapped()
                                assertFalse(host.isComposing)
                                assertTrue(keyboard.gate is AiController.Gate.Consent)
                                keyboard.acceptConsent()
                            }
                            case == "field" -> {
                                keyboard.askKeyTapped()
                                val pending = keyboard.gate as AiController.Gate.Consent
                                assertTrue(keyboard.instruction == "SCOPE_ONE")
                                keyboard.onShown(restarting = true)
                                assertTrue(keyboard.instruction == "SCOPE_ONE")
                                keyboard.onHidden()
                                host.value = "SCOPE_TWO"
                                keyboard.onNewField()
                                keyboard.onShown(false)
                                keyboard.acceptConsent(pending)
                                assertTrue(keyboard.instruction.isBlank())
                                assertEquals(0, calls.get())
                                keyboard.askKeyTapped()
                                assertTrue(keyboard.instruction == "SCOPE_TWO")
                                keyboard.acceptConsent()
                            }
                            else -> {
                                keyboard.updateInstruction("manual")
                                keyboard.onHidden()
                                keyboard.onNewField()
                                keyboard.onShown(false)
                                assertTrue(keyboard.instruction == "manual")
                            }
                        }
                        until { keyboard.gate == null && !keyboard.isRunning }
                        assertEquals(case, if (composing || case == "field") 1 else 0, calls.get())
                        assertEquals(case, calls.get(), matched.get())
                    }
                } finally { scope.cancel() }
            }
        } finally {
            AiServices.sessions.save(oldSession)
            Prefs.updateSettings { original -> keys.fold(original) { next, key -> next.with(key, saved[key]) } }
        }
    }

    @Test fun selectedSubstringNeverIncludesThePreviousOriginalEditOrSurroundings() = runBlocking {
        val saved = AiServices.settings.json
        val oldSession = AiServices.sessions.load()
        val keys = listOf("baseURL", "model", "separateAnswer")
        try {
            Prefs.updateSettings {
                it.with("baseURL", "https://localhost:11434/v1").with("model", "selection-test")
                    .with("separateAnswer", false)
            }
            until { !AiServices.settings.separateAnswer && AiServices.settings.model == "selection-test" }
            for (case in listOf("selected", "edited", "ask-edited", "auto-edited", "quick-edited", "continuous")) {
                ai.pause()
                finish(ai, true)
                val continuous = case == "continuous"
                val edited = case.endsWith("edited")
                val quick = case == "quick-edited"
                val old = EditSession(EditSession.Mode.POLISH, "LEFT_PRIVATESCOPE_ONERIGHT_PRIVATE")
                    .append("PREVIOUS_CARD", edited = edited)
                assertTrue(old.continues("SCOPE_ONE"))
                AiServices.sessions.save(old)
                val scope = CoroutineScope(Dispatchers.Main.immediate)
                val calls = AtomicInteger()
                val correct = AtomicInteger()
                val http = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
                    val request = chain.request()
                    val bytes = okio.Buffer()
                    checkNotNull(request.body).writeTo(bytes)
                    val body = bytes.readUtf8()
                    val left = "LEFT_PRIVATE" in body
                    val right = "RIGHT_PRIVATE" in body
                    val hasRequirement = "SYNTHETIC_INSTRUCTION" in body
                    if ("SCOPE_ONE" in body && "PREVIOUS_CARD" !in body &&
                        hasRequirement == !quick && left == continuous && right == continuous) correct.incrementAndGet()
                    calls.incrementAndGet()
                    val text = "data: {\"choices\":[{\"delta\":{\"content\":\"改写：完成\"}}]}\n\ndata: [DONE]\n\n"
                    okhttp3.Response.Builder().request(request).protocol(okhttp3.Protocol.HTTP_1_1)
                        .code(200).message("OK").header("Content-Type", "text/event-stream")
                        .body(text.toResponseBody("text/event-stream".toMediaType())).build()
                }.build()
                try {
                    withContext(Dispatchers.Main) {
                        val host = Selection()
                        if (continuous) {
                            host.value = null
                            host.before = "SCOPE_ONE"
                            host.after = ""
                            host.from = host.before.length
                            host.endIndex = host.from
                        }
                        val keyboard = AiController(host, scope)
                        keyboard.clientFactoryForTest = { c, _, web -> LLMClient(c, null, web, http) }
                        assertEquals(old.historyID, keyboard.session?.historyID)
                        if (!quick) {
                            keyboard.updateExpanded(true)
                            keyboard.updateInstruction("SYNTHETIC_INSTRUCTION")
                        }
                        when (case) {
                            "ask-edited" -> keyboard.askTapped(cn.enclavekb.enclave.ai.AskMode.ANSWER)
                            "auto-edited" -> keyboard.askTapped(null)
                            else -> keyboard.polishKeyTapped()
                        }
                        val gate = keyboard.gate as AiController.Gate.Consent
                        if (case == "auto-edited") assertTrue(gate.selected)
                        keyboard.acceptConsent(gate)
                        until { keyboard.gate == null && !keyboard.isRunning }
                        assertEquals(case, 1, calls.get())
                        assertEquals(case, 1, correct.get())
                        assertNotNull(keyboard.session)
                        assertEquals(case, continuous, keyboard.session?.historyID == old.historyID)
                    }
                } finally { scope.cancel() }
            }
        } finally {
            AiServices.sessions.save(oldSession)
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
