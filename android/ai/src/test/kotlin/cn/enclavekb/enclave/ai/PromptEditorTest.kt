package cn.enclavekb.enclave.ai

import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class PromptEditorTest {
    private val server = TestServer()
    private val store = MemoryAiStore()
    private val usage = mutableListOf<UsageStats.Request>()
    private val main = "polish.example.test:8443"
    private val other = "answer.example.test"
    private val original = StylePreset("id", "正式", "先说结论。")
    private var url = "https://$main/v1"
    private var model = "primary"
    private var key: String? = "example"
    private var agreement: Long? = 123
    private val ready = CountDownLatch(1)
    private val release = CountDownLatch(1)

    @After fun close() {
        release.countDown()
        server.close()
    }

    private fun settings() = AiSettings(buildJsonObject {
        put("baseURL", url)
        put("model", model)
        put("separateAnswer", true)
        put("answerBaseURL", "https://$other/v1")
        put("answerModel", "secondary")
        put("webSearchMode", "on")
    })

    private fun editor(scope: CoroutineScope, answer: Boolean = false, blockFirst: Boolean = false,
                       source: StylePreset = original): PromptEditor {
        val http = if (!blockFirst) server.http else server.http.newBuilder().addInterceptor { chain ->
            // 模拟已送达、响应尚未交付。发前阻断另有零请求断言。
            val first = server.count == 0
            val response = chain.proceed(chain.request())
            if (first) {
                ready.countDown()
                if (!release.await(5, TimeUnit.SECONDS)) throw IOException("test timeout")
            }
            response
        }.build()
        return PromptEditor(source, answer, scope,
            access = { PromptAccess.read(settings(), store, agreement, key, keyRequired = true) },
            grant = { endpoint, valid -> if (valid()) ConsentStore.grant(store, endpoint, ConsentStore.paired(settings(), endpoint)) },
            record = { usage.add(it) },
            client = { LLMClient(it.config, "example", false, http, LLMClient.Limits(5000, 5000, 30)) },
        )
    }

    private fun response(text: String) {
        val value = JsonPrimitive(text)
        server.enqueue(json("""{"choices":[{"message":{"content":$value}}]}"""))
    }

    private suspend fun PromptEditor.finished() =
        withTimeout(8_000) { state.first { !it.running } }

    private suspend fun waitForReply() {
        withTimeout(5_000) { while (ready.count > 0) delay(10) }
    }

    @Test fun fixedTagsHaveExactNamesAndOriginalToggleRules() {
        val names = listOf("润色", "正式", "口语", "简短", "结构", "自建")
        val all = names.map { StyleSuggestions.tags(it) }
        assertEquals(listOf("修改错别字", "语气礼貌客观", "语气轻松自然", "只留关键信息", "分点列出", "语气委婉一点"),
            all.map { it.first() })
        assertTrue(all.all { it.size == 20 })
        assertEquals(105, all.flatten().toSet().size)
        assertEquals(all.last(), StyleSuggestions.tags("正式 "))
        assertEquals(all.last(), StyleSuggestions.tags("Formal"))
        assertEquals("保持原意。", StyleSuggestions.toggle("", "保持原意"))
        assertEquals("", StyleSuggestions.toggle("保持原意。", "保持原意"))
        assertEquals("先说结论，补全标点。", StyleSuggestions.toggle(" 先说结论。，,；;.\n", "补全标点"))
        assertEquals("先说结论。", StyleSuggestions.toggle("先说结论，补全标点。", "补全标点"))
        assertEquals("先说结论。", StyleSuggestions.toggle("先说结论，先说结论。", "先说结论"))
        assertEquals("保留。", StyleSuggestions.toggle("简短、保留。", "简短"))
    }

    @Test fun parseOnlyCompleteResponse() {
        val answer = PromptOptimization.parse("""
            <think>【优化后】丢弃</think>
            【优化后】
            先给结论，再简短说明理由。
            【建议】
            1. 附上出处。
            - 附上出处
            • 举个例子
            3、用中文回答
            * 避免术语
            - 提示不确定性
        """.trimIndent())!!
        assertEquals("先给结论，再简短说明理由。", answer.prompt)
        assertEquals(listOf("附上出处", "举个例子", "用中文回答", "避免术语"), answer.suggestions)
        assertEquals(emptyList<String>(), PromptOptimization.parse("【优化后】A")!!.suggestions)
        val long = "长".repeat(165)
        assertEquals(long, PromptOptimization.parse("【优化后】$long")!!.prompt)
        for (raw in listOf("", "【建议】无", "普通回复", "<think>【优化后】未结束", "【优化后】 \n【建议】 x")) {
            assertNull(PromptOptimization.parse(raw))
        }
    }

    @Test fun onlyPrimaryIsAuthorizedAndReceivesTheExactInstruction() = runBlocking {
        ConsentStore.grant(store, other)
        for (answer in listOf(true, false)) {
            val e = editor(this, answer)
            response("【优化后】具体。")
            e.optimize()
            if (answer) {
                val prompt = e.state.value.confirmation!!
                assertEquals(main, prompt.endpoint)
                e.resolve(prompt, false)
                assertEquals(0, server.count)
                assertFalse(ConsentStore.isConsented(store, main))
                e.optimize()
                e.resolve(prompt, true)
                assertFalse(ConsentStore.isConsented(store, main))
                val newer = e.state.value.confirmation!!
                e.resolve(newer, true)
                e.resolve(newer, true)
            } else assertNull(e.state.value.confirmation)
            assertEquals("具体。", e.finished().draft!!.prompt)
            assertEquals(original, e.state.value.edited)
            val req = server.take()
            assertEquals("/v1/chat/completions", req.url.encodedPath)
            val data = AiJson.parseToJsonElement(req.body!!.utf8()).jsonObject
            assertEquals("primary", data["model"]!!.jsonPrimitive.content)
            assertFalse("tools" in data || "enable_search" in data)
            val messages = data["messages"]!!.jsonArray
            assertEquals(2, messages.size)
            val kind = if (answer) "问答风格要求" else "提示词"
            assertEquals("名称：${original.displayName}\n$kind：先说结论。", messages.last().jsonObject["content"]!!.jsonPrimitive.content)
            assertTrue(messages.first().jsonObject["content"]!!.jsonPrimitive.content.contains(if (answer) "AI 问答" else "AI 润色"))
            assertTrue(ConsentStore.isConsented(store, main))
            assertTrue(ConsentStore.isConsented(store, other))
            e.close()
        }
        assertEquals(2, server.count)
        assertEquals(listOf("primary", "primary"), usage.map { it.model })
    }

    @Test fun noRequestWithoutPrivacyMainModelOrValidConfirmation() = runBlocking {
        ConsentStore.grant(store, other)
        val e = editor(this, answer = true)
        e.toggleSuggestion("保持原意")
        assertEquals(original, e.state.value.edited)
        e.edit("  \n")
        e.optimize()
        assertFalse(e.state.value.canOptimize)
        e.edit(original.prompt)
        agreement = null
        e.optimize()
        assertNull(e.state.value.confirmation)
        agreement = 123
        url = ""
        e.optimize()
        assertEquals(PromptEditor.Error.NoConfiguration, e.state.value.error)
        url = "https://$main/v1"
        key = null
        e.optimize()
        assertEquals(PromptEditor.Error.NoConfiguration, e.state.value.error)
        key = "example"
        e.optimize()
        val first = e.state.value.confirmation!!
        url = "https://polish.example.test:9443/v1"
        e.resolve(first, true)
        assertFalse(ConsentStore.isConsented(store, main))
        e.optimize()
        val second = e.state.value.confirmation!!
        e.rename("改名")
        e.resolve(second, true)
        assertFalse(ConsentStore.isConsented(store, second.endpoint))
        assertEquals(0, server.count)
        assertTrue(usage.isEmpty())
    }

    @Test fun candidateTagsAreIndependentAndOnlyExplicitAdoptionReplacesText() = runBlocking {
        ConsentStore.grant(store, main)
        val e = editor(this)
        repeat(2) { response("【优化后】简短说明理由。【建议】\n- 附上出处\n- 先说结论") }
        e.optimize()
        val first = e.finished().draft!!
        e.toggleDraft(first, "附上出处")
        assertEquals("简短说明理由，附上出处。", e.state.value.draft!!.prompt)
        assertEquals(original, e.state.value.edited)
        e.toggleDraft(e.state.value.draft!!, "附上出处")
        e.toggleSuggestion("先说结论")
        assertEquals("", e.state.value.edited.prompt)
        assertEquals(first.prompt, e.state.value.draft!!.prompt)
        e.edit("手动改过。")
        e.dismiss(e.state.value.draft!!)
        assertEquals("手动改过。", e.state.value.edited.prompt)
        e.optimize()
        val next = e.finished().draft!!
        e.adopt(first)
        assertSame(next, e.state.value.draft)
        e.toggleDraft(next, "附上出处")
        e.rename("保留这个名字")
        e.edit("手改后仍可明确采用。")
        e.adopt(e.state.value.draft!!)
        assertEquals(original.copy(name = "保留这个名字", prompt = "简短说明理由，附上出处。"), e.state.value.edited)
        assertNull(e.state.value.draft)
        e.close()
    }

    @Test fun unusableResponsesNeverOverwriteOrExposeContent() = runBlocking {
        ConsentStore.grant(store, main)
        val e = editor(this)
        server.enqueue(json("service-private-detail", 401))
        response("")
        response("【建议】缺正文")
        response("【优化后】新候选")
        e.optimize()
        assertEquals(PromptEditor.Error.Request(LLMFailure.Unauthorized), e.finished().error)
        repeat(2) {
            e.optimize()
            assertEquals(PromptEditor.Error.Format, e.finished().error)
            assertEquals(original, e.state.value.edited)
            assertNull(e.state.value.draft)
        }
        e.optimize()
        assertNull(e.finished().error)
        assertEquals("新候选", e.state.value.draft?.prompt)
        assertEquals(4, usage.size)
    }

    @Test fun editingClosingOrSavingDuringGrantNeverSendsNewerContent() = runBlocking {
        for (event in listOf("edit", "close", "save", "continue")) {
            val started = kotlinx.coroutines.CompletableDeferred<Unit>()
            val resume = kotlinx.coroutines.CompletableDeferred<Unit>()
            val e = PromptEditor(original, false, this,
                access = { PromptAccess.read(settings(), store, agreement, key, true) },
                grant = { endpoint, valid ->
                    started.complete(Unit)
                    kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { resume.await() }
                    if (valid()) ConsentStore.grant(store, endpoint)
                },
                record = { usage.add(it) },
                client = { LLMClient(it.config, null, http = server.http) })
            e.optimize()
            e.resolve(e.state.value.confirmation!!, true)
            started.await()
            when (event) {
                "edit" -> e.edit("later draft")
                "close" -> e.close()
                "save" -> e.finish(false, { true }) { assertTrue(it) }
                else -> response("【优化后】new")
            }
            resume.complete(Unit)
            kotlinx.coroutines.yield()
            if (event == "continue") {
                assertEquals("new", e.finished().draft!!.prompt)
                assertEquals(1, server.count)
                val sent = server.take().body!!.utf8()
                assertTrue(sent.contains(original.prompt))
                assertFalse(sent.contains("later draft"))
            } else {
                assertFalse(ConsentStore.isConsented(store, main))
                assertEquals(0, server.count)
                if (event == "edit") assertEquals("later draft", e.state.value.edited.prompt)
            }
        }
    }

    @Test fun editingWhileBusyKeepsLatestOriginal() = runBlocking {
        ConsentStore.grant(store, main)
        val e = editor(this, blockFirst = true)
        response("【优化后】候选")
        e.optimize()
        waitForReply()
        e.rename("手改")
        e.edit("手改过的原稿")
        e.optimize()
        release.countDown()
        val result = e.finished()
        assertEquals(1, server.count)
        assertEquals(original.copy(name = "手改", prompt = "手改过的原稿"), result.edited)
        assertEquals("候选", result.draft?.prompt)
    }

    @Test fun cancelAfterClearingAndReopenCannotAcceptLateResponse() = runBlocking {
        ConsentStore.grant(store, main)
        val old = editor(this, blockFirst = true)
        response("【优化后】迟到的内容")
        old.optimize()
        waitForReply()
        old.edit("")
        assertTrue(old.state.value.canOptimize)
        assertFalse(old.state.value.showEmptyHint)
        old.cancel()
        old.close()
        val second = editor(this, source = original.copy(id = "other"))
        val reopened = editor(this)
        release.countDown()
        assertNull(old.state.value.draft)
        assertNull(second.state.value.draft)
        assertNull(reopened.state.value.draft)
        assertTrue(usage.isEmpty())
    }

    @Test fun staleResponsesAfterKeyOrPermissionChangeAreDiscarded() = runBlocking {
        ConsentStore.grant(store, main)
        val e = editor(this, blockFirst = true)
        response("【优化后】旧地址")
        e.optimize()
        waitForReply()
        key = "different"
        release.countDown()
        assertNull(e.finished().draft)
        assertTrue(usage.isEmpty())
        response("【优化后】新地址")
        e.optimize()
        val draft = e.finished().draft!!
        ConsentStore.revoke(store, main)
        e.adopt(draft)
        assertNull(e.state.value.draft)
        assertEquals(original, e.state.value.edited)
        e.optimize()
        val check = e.state.value.confirmation!!
        agreement = 456
        e.resolve(check, true)
        assertFalse(ConsentStore.isConsented(store, main))
        assertEquals(2, server.count)
    }

    @Test fun savingWaitsForStorageAndOnlyUsesEditedOriginal() = runBlocking {
        ConsentStore.grant(store, main)
        val e = editor(this)
        e.edit("只保存原稿")
        response("【优化后】未采用")
        e.optimize()
        assertNotNull(e.finished().draft)
        var done = false
        val write = CompletableDeferred<Boolean>()
        e.finish(false, { value ->
            assertEquals("只保存原稿", value.prompt)
            write.await()
        }) { done = it }
        assertTrue(e.state.value.saving)
        assertFalse(done)
        e.finish(false, { error("重复保存") }) { error("重复通知") }
        write.complete(true)
        withTimeout(3000) { while (!done) delay(5) }
        assertFalse(e.state.value.saving)
    }

    @Test fun writeFailureKeepsManualInputAndRetryCanSucceed() = runBlocking {
        val editor = editor(this)
        editor.edit("合成草稿")
        editor.finish(false, { throw IOException("test") }) { assertFalse(it) }
        withTimeout(3000) { editor.state.first { it.error == PromptEditor.Error.Storage } }
        assertEquals("合成草稿", editor.state.value.edited.prompt)
        assertFalse(editor.state.value.saving)
        val result = CompletableDeferred<Boolean>()
        editor.finish(false, { true }) { result.complete(it) }
        assertTrue(result.await())
    }

    @Test fun activityExitDoesNotCancelAnAcceptedWrite() = runBlocking {
        val host = CoroutineScope(coroutineContext + Job())
        val e = editor(host)
        val pending = CompletableDeferred<Unit>()
        val written = CompletableDeferred<String>()
        e.edit("保留")
        e.finish(false, {
            pending.await()
            written.complete(it.prompt)
            true
        }) { error("退出后不能导航") }
        e.close()
        host.cancel()
        pending.complete(Unit)
        assertEquals("保留", withTimeout(3000) { written.await() })
    }

    @Test fun connectionFailureAndRevokedRetryNeverLeakOrReplay() = runBlocking {
        ConsentStore.grant(store, main)
        val offline = server.http.newBuilder().addInterceptor {
            throw IOException("test-only detail")
        }.build()
        val e = PromptEditor(original, false, this,
            access = { PromptAccess.read(settings(), store, agreement, key, true) },
            grant = { _, _ -> error("already granted") }, record = { usage.add(it) },
            client = { LLMClient(it.config, null, http = offline) })
        e.optimize()
        assertEquals(PromptEditor.Error.Request(LLMFailure.Network), e.finished().error)
        assertEquals(original, e.state.value.edited)
        assertEquals(UsageStats.Failure.NETWORK, usage.single().error)

        val http = server.http.newBuilder().addInterceptor { chain ->
            chain.proceed(chain.request()).also { ConsentStore.revoke(store, main) }
        }.build()
        val retry = PromptEditor(original, true, this,
            access = { PromptAccess.read(settings(), store, agreement, key, true) },
            grant = { _, _ -> error("already granted") }, record = { usage.add(it) },
            client = { LLMClient(it.config, null, http = http, limits = LLMClient.Limits(5000, 5000, 20)) })
        server.enqueue(json("{}", 503))
        response("【优化后】不应重发")
        retry.optimize()
        assertNull(retry.finished().draft)
        assertEquals(1, server.count)
        assertEquals(1, usage.size)
    }

    @Test fun changedModelCancelsPendingApprovalAndUnrelatedConfigDoesNotChangeTarget() = runBlocking {
        val e = editor(this)
        e.optimize()
        val first = e.state.value.confirmation!!
        model = "new-primary"
        e.recheck()
        assertNull(e.state.value.confirmation)
        e.resolve(first, true)
        assertFalse(ConsentStore.isConsented(store, main))
        assertEquals(0, server.count)
        ConsentStore.grant(store, main)
        val before = PromptAccess.read(settings(), store, agreement, key, true)!!
        val changed = AiSettings(kotlinx.serialization.json.JsonObject(settings().json +
            ("answerModel" to JsonPrimitive("another-secondary"))))
        assertTrue(before.stillApproved(PromptAccess.read(changed, store, agreement, key, true)))
    }

    @Test fun blankHelpDoesNotHideOptimizerOrStorageErrors() = runBlocking {
        val e = editor(this)
        model = ""
        e.optimize()
        e.edit("  \n  ")
        assertTrue(e.state.value.showEmptyHint)
        assertFalse(e.state.value.canOptimize)
        assertEquals(PromptEditor.Error.NoConfiguration, e.state.value.error)
        model = "primary"
        ConsentStore.grant(store, main)
        e.toggleSuggestion("先说结论")
        assertFalse(e.state.value.showEmptyHint)
        response("【建议】缺少优化正文")
        e.optimize()
        assertEquals(PromptEditor.Error.Format, e.finished().error)
        e.toggleSuggestion("先说结论")
        assertEquals("", e.state.value.edited.prompt)
        assertTrue(e.state.value.showEmptyHint)
        assertEquals(PromptEditor.Error.Format, e.state.value.error)
        e.finish(false, { throw IOException() }) { assertFalse(it) }
        assertTrue(e.state.value.showEmptyHint)
        assertEquals(PromptEditor.Error.Storage, e.state.value.error)
        assertEquals(1, server.count)
    }
}
