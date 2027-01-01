package cn.enclavekb.enclave.ai

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class AiRunTest {
    private val server = TestServer()
    private val store = MemoryAiStore()

    @After fun tearDown() = server.close()

    private fun settings(base: String, model: String, extra: Map<String, Any> = emptyMap()) = AiSettings(buildJsonObject {
        put("baseURL", base)
        put("model", model)
        for ((k, v) in extra) when (v) {
            is String -> put(k, v)
            is Boolean -> put(k, v)
        }
    })

    private class Recorder(val allow: Boolean = true) : AiRun.Listener {
        val texts = ArrayList<String>()
        val decided = ArrayList<AskMode>()
        var asked = 0
        override fun onText(text: String) { texts.add(text) }
        override fun onDecided(kind: AskMode) { decided.add(kind) }
        override suspend fun allowSearch(provider: SearchProvider, forced: Boolean): Boolean {
            asked++
            return allow
        }
    }

    private fun run(s: AiSettings, listener: AiRun.Listener) = AiRun(
        s, "sk-polish", "sk-answer", store, listener,
        clientFactory = { c, k, w -> LLMClient(c, k, w, server.http, LLMClient.Limits(5_000, 5_000, 10)) },
        searchFactory = { c, k -> WebSearch(c, k, server.http) },
    )

    private fun sentBody(): JsonObject = AiJson.parseToJsonElement(server.take().body!!.utf8()).jsonObject

    @Test fun manualRetryDoesNotChangeTargetsAndStandaloneAnswerNeedsOnlyItsOwnConsent() {
        fun config(base: String, answer: String) = settings(base, "test", mapOf(
            "separateAnswer" to true, "answerBaseURL" to answer, "answerModel" to "answer",
        ))
        val initial = config("https://a.test", "https://b.test")
        val question = AskRequest("test", AskMode.ANSWER, true, "", null)
        val auto = question.copy(forced = null)
        val answer = RequestRoute.of(initial, question)
        val both = RequestRoute.of(initial, auto)
        ConsentStore.grant(store, "b.test")
        assertTrue(answer.authorized(initial, question, store))
        assertFalse(both.authorized(initial, auto, store))
        ConsentStore.grant(store, "a.test")
        assertTrue(both.authorized(initial, auto, store))
        assertFalse(answer.authorized(config("https://a.test", "https://a.test"), question, store))
        assertFalse(both.authorized(config("https://b.test", "https://b.test"), auto, store))
        ConsentStore.revoke(store)
        assertFalse(answer.authorized(initial, question, store))
    }

    @Test fun explicitRewriteCannotHandOffToAnswerModel() = runBlocking {
        val config = settings("https://a.test", "test", mapOf(
            "separateAnswer" to true, "answerBaseURL" to "https://b.test", "answerModel" to "answer",
        ))
        server.enqueue(sse("kimi-reasoning-answer.txt"))
        server.enqueue(sse("ask-answer-sources.txt"))
        val request = AskRequest("abc", AskMode.REWRITE, false, "xyz", null)
        run(config, Recorder()).execute(Prompts.ask("abc", "xyz", false), request)
        assertEquals(1, server.count)
    }

    @Test fun offlineProbeAppliesToHomeAndRequestsForThisEndpointAndModelOnly() {
        fun config(model: String, url: String = "https://api.moonshot.cn/v1") = settings("https://a.test", "fast", mapOf(
            "separateAnswer" to true, "answerBaseURL" to url, "answerModel" to model,
        ))
        val s = config("m")
        fun home() = HomeApiCard.of(s, store, null, null) { it.model }.answer!!.detail
        val request = AskRequest("天气", AskMode.ANSWER, true, "", s.availableAnswerSearch(store), forceSearch = true)
        val route = RequestRoute.of(s, request)
        ConsentStore.grant(store, "api.moonshot.cn")
        assertEquals(SearchProvider.KIMI, request.search)
        assertTrue(route.authorized(s, request, store))
        val before = home()
        WebSearchProbe.store(store, WebSearchProbe.Verdict.OFFLINE, "https://API.MOONSHOT.CN/v1/", "m")
        assertNull(s.availableAnswerSearch(store))
        assertEquals(L("不联网", "No web search", "検索なし"), home())
        assertFalse(route.authorized(s, request, store))
        assertEquals(SearchProvider.KIMI, config("m2").availableAnswerSearch(store))
        assertEquals(SearchProvider.QWEN, config("m", "https://dashscope.aliyuncs.com/compatible-mode/v1").availableAnswerSearch(store))
        WebSearchProbe.store(store, WebSearchProbe.Verdict.ONLINE, s.answer.baseURL, "m")
        assertTrue(route.authorized(s, request, store))
        assertEquals(before, home())
        WebSearchProbe.store(store, WebSearchProbe.Verdict.ONLINE, "https://unknown.test", "m")
        assertNull(config("m", "https://unknown.test").availableAnswerSearch(store))
    }

    @Test fun offlineProbeNeverStartsWebSearchOrAsksForPermission() = runBlocking {
        val s = settings("https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus")
        WebSearchProbe.store(store, WebSearchProbe.Verdict.OFFLINE, s.baseURL, s.model)
        val request = AskRequest("天气", AskMode.ANSWER, true, "", s.availableAnswerSearch(store))
        server.enqueue(sse("ask-search.txt"))
        server.enqueue(sse("ask-answer-sources.txt"))
        val rec = Recorder()
        val result = run(s, rec).execute(Prompts.ask(request.question, "", true, search = request.search != null), request)
        assertNull(result.searchedBy)
        assertEquals(0, rec.asked)
        assertEquals(1, server.count)
        assertFalse("enable_search" in sentBody())
    }

    private fun onReply(polishOnly: Boolean = false): AskRequest {
        val source = EditSession.ReplySource("周末聚餐吗", "短一点")
        val followUp = ReplyFollowUp(HelpReply.messages(source.message, null, request = "短一点"), ReplyRequest(source))
        return AskRequest("短一点", null, false, "周末有约", null, followUp = followUp, polishOnly = polishOnly)
    }

    @Test fun rewriteRoutesToReplyOnceWithoutDisplayingClassifierText() = runBlocking {
        val config = settings("https://a.test", "fast")
        server.enqueue(sse("ask-rewrite.txt"))
        server.enqueue(sse("deepseek-polish.txt"))
        val request = onReply()
        val rec = Recorder()
        val result = run(config, rec).execute(Prompts.ask(request.question, request.context, null), request)
        assertEquals(2, server.count)
        assertFalse(sentBody().toString().contains("周末聚餐吗"))
        assertTrue(sentBody().toString().contains("周末聚餐吗"))
        assertEquals("不好意思，明天的会我可能参加不了。", result.text)
        assertNull(result.kind)
        assertTrue(rec.decided.isEmpty())
        assertTrue(rec.texts.all { result.text.startsWith(it) })
    }

    @Test fun independentQuestionNeverSendsOriginalMessageOrUsesUnapprovedEndpoint() = runBlocking {
        val config = settings("https://a.test", "fast", mapOf(
            "separateAnswer" to true, "answerBaseURL" to "https://b.test", "answerModel" to "other",
        ))
        val request = onReply(polishOnly = true).copy(question = "周末几点关门？")
        ConsentStore.grant(store, "a.test")
        assertTrue(RequestRoute.of(config, request).authorized(config, request, store))
        server.enqueue(sse("kimi-reasoning-answer.txt"))
        val result = run(config, Recorder()).execute(Prompts.ask(request.question, request.context, null), request)
        assertEquals(AskMode.ANSWER, result.kind)
        assertFalse(result.answeredByAnswerApi)
        assertEquals(1, server.count)
        assertFalse(sentBody().toString().contains("周末聚餐吗"))
    }

    @Test fun originalCannotBeSentAfterReplyBecameInvalid() = runBlocking {
        val request = onReply()
        server.enqueue(sse("ask-rewrite.txt"))
        val listener = object : AiRun.Listener {
            override fun canSend() = server.count == 0
        }
        val result = runCatching {
            run(settings("https://a.test", "test"), listener).execute(Prompts.ask(request.question, request.context, null), request)
        }
        assertTrue(result.exceptionOrNull() is kotlinx.coroutines.CancellationException)
        assertEquals(1, server.count)
    }

    @Test fun noConsentMeansZeroRequests() = runBlocking {
        val config = settings("https://example.org/v1", "test")
        val listener = object : AiRun.Listener {
            override fun canSend() = false
        }
        server.enqueue(sse("deepseek-polish.txt"))
        val result = runCatching { run(config, listener).execute(Prompts.polish("abc", null)) }
        assertEquals(0, server.count)
        assertTrue(result.exceptionOrNull() is kotlinx.coroutines.CancellationException)
    }

    @Test fun retryRechecksConsentAfterFirstFailure() = runBlocking {
        val config = settings("https://example.org/v1", "test")
        ConsentStore.grant(store, "example.org")
        server.enqueue(json("{}", 503))
        server.enqueue(sse("deepseek-polish.txt"))
        val listener = object : AiRun.Listener {
            override fun canSend() = ConsentStore.isConsented(store, "example.org")
        }
        val http = server.http.newBuilder().addInterceptor { chain ->
            chain.proceed(chain.request()).also { ConsentStore.revoke(store) }
        }.build()
        val runner = AiRun(config, "test", null, store, listener, clientFactory = { c, k, w ->
            LLMClient(c, k, w, http, LLMClient.Limits(5_000, 5_000, 10))
        })
        val result = runCatching { runner.execute(Prompts.polish("abc", null)) }
        assertEquals(1, server.count)
        assertTrue(result.exceptionOrNull() is kotlinx.coroutines.CancellationException)
    }

    @Test fun polishReturnsWholeText() = runBlocking {
        server.enqueue(sse("deepseek-polish.txt"))
        val rec = Recorder()
        val result = run(settings("https://api.deepseek.com/v1", "deepseek-flash"), rec)
            .execute(Prompts.polish("那个明天的会我去不了", null))
        assertEquals("不好意思，明天的会我可能参加不了。", result.text)
        assertNull(result.kind)
        assertEquals("不好意思，明天的会我可能参加不了。", rec.texts.last())
    }

    @Test fun askDecidesRewriteAndStripsMarker() = runBlocking {
        server.enqueue(sse("ask-rewrite.txt"))
        val rec = Recorder()
        val ask = AskRequest("翻成英文", null, fallbackAnswer = false, context = "会改到下午三点", search = null)
        val result = run(settings("https://api.deepseek.com/v1", "deepseek-flash"), rec)
            .execute(Prompts.ask(ask.question, ask.context, null), ask)
        assertEquals(AskMode.REWRITE, result.kind)
        assertEquals("The meeting is moved to 3 pm.", result.text)
        assertEquals(listOf(AskMode.REWRITE), rec.decided)
    }

    @Test fun kimiSearchFlow() = runBlocking {
        // 第一轮模型说「联网」→ 键盘调 Kimi 搜索 → 带上资料再问一次。
        server.enqueue(sse("ask-search.txt"))
        server.enqueue(json(resource("sse/kimi-search.json")))
        server.enqueue(sse("ask-answer-sources.txt"))
        WebSearch.grantConsent(store, SearchProvider.KIMI)
        val s = settings("https://api.moonshot.cn/v1", "kimi-k3.1-pro", mapOf("webSearchMode" to "on"))
        val ask = AskRequest("上海今天天气怎么样", null, fallbackAnswer = true, context = "", search = SearchProvider.KIMI)
        val rec = Recorder()
        val result = run(s, rec).execute(Prompts.ask(ask.question, "", null, search = true), ask)
        assertEquals(AskMode.ANSWER, result.kind)
        assertEquals("上海今天多云，12 到 18 度。\n来源：中国天气网", result.text)
        assertEquals("Kimi", result.searchedBy)
        assertEquals(true, result.searchAuto)
        assertEquals(0, rec.asked)
        server.take()
        val search = server.take()
        assertEquals("/v1/tools/search", search.url.encodedPath)
        assertTrue(search.body!!.utf8().contains("上海今天天气怎么样"))
        // 第三次请求带着搜到的资料（写了日期的排前面）。
        val third = sentBody().toString()
        assertTrue(third.contains("<搜索资料>"))
        assertTrue(third.indexOf("中国天气网") < third.indexOf("某论坛"))
    }

    @Test fun qwenBuiltinSearchAsksUserFirst() = runBlocking {
        server.enqueue(sse("ask-search.txt"))
        server.enqueue(sse("ask-answer-sources.txt"))
        val s = settings("https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus", mapOf("webSearchMode" to "ask"))
        val ask = AskRequest("今天上海天气", null, fallbackAnswer = true, context = "随便写的", search = SearchProvider.QWEN)
        val rec = Recorder(allow = true)
        val result = run(s, rec).execute(Prompts.ask(ask.question, ask.context, null, search = true), ask)
        assertEquals(1, rec.asked)
        assertEquals(false, result.searchAuto)
        assertEquals(L("通义千问", "Qwen", "Qwen"), result.searchedBy)
        assertFalse("enable_search" in sentBody())
        val second = sentBody()
        assertEquals(JsonPrimitive(true), second["enable_search"])
        // 联网时只带问题，不带输入框里的字。
        assertFalse(second.toString().contains("随便写的"))
    }

    @Test fun staleSearchCannotPromptOrContinueAfterApproval() = runBlocking {
        val s = settings("https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus", mapOf("webSearchMode" to "ask"))
        val ask = AskRequest("天气", AskMode.ANSWER, true, "", SearchProvider.QWEN, forceSearch = true)
        var valid = false
        var prompts = 0
        val listener = object : AiRun.Listener {
            override fun canSend() = valid
            override suspend fun allowSearch(provider: SearchProvider, forced: Boolean): Boolean {
                prompts++
                valid = false
                return true
            }
        }
        server.enqueue(sse("ask-answer-sources.txt"))
        val stale = runCatching { run(s, listener).execute(emptyList(), ask) }
        assertTrue(stale.exceptionOrNull() is kotlinx.coroutines.CancellationException)
        assertEquals(0, prompts)
        valid = true
        val changed = runCatching { run(s, listener).execute(emptyList(), ask) }
        assertTrue(changed.exceptionOrNull() is kotlinx.coroutines.CancellationException)
        assertEquals(1, prompts)
        assertEquals(0, server.count)
    }

    @Test fun declinedSearchAnswersOffline() = runBlocking {
        server.enqueue(sse("ask-search.txt"))
        server.enqueue(sse("ask-answer-sources.txt"))
        val s = settings("https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus", mapOf("webSearchMode" to "ask"))
        val ask = AskRequest("今天上海天气", null, fallbackAnswer = true, context = "", search = SearchProvider.QWEN)
        val result = run(s, Recorder(allow = false)).execute(Prompts.ask(ask.question, "", null, search = true), ask)
        assertNull(result.searchedBy)
        server.take()
        assertTrue(sentBody().toString().contains("这次不能联网"))
    }

    @Test fun rewriteNeverPromptsAndDeclinedTransferNeverFallsBackOrReplays() = runBlocking {
        val s = settings("https://a.test", "fast", mapOf(
            "separateAnswer" to true, "answerBaseURL" to "https://b.test", "answerModel" to "answer",
        ))
        val ask = AskRequest("abc", null, false, "xyz", null)
        ConsentStore.grant(store, "a.test")
        var prompts = 0
        val listener = object : AiRun.Listener {
            override fun canSend() = RequestRoute.of(s, ask).authorized(s, ask, store, needAnswer = false)
            override suspend fun allowAnswer(): Boolean {
                prompts++
                assertEquals(2, server.count)
                return false
            }
        }
        server.enqueue(sse("ask-rewrite.txt"))
        server.enqueue(sse("kimi-reasoning-answer.txt"))
        server.enqueue(sse("ask-answer-sources.txt"))
        val messages = Prompts.ask("abc", "xyz", null)
        run(s, listener).execute(messages, ask)
        assertEquals(1, server.count)
        assertEquals(0, prompts)
        val failed = runCatching { run(s, listener).execute(messages, ask) }
        assertTrue(failed.exceptionOrNull() is kotlinx.coroutines.CancellationException)
        assertEquals(1, prompts)
        assertEquals(2, server.count)
        assertTrue(ConsentStore.isConsented(store, "a.test"))
        assertFalse(ConsentStore.isConsented(store, "b.test"))
    }

    @Test fun withdrawnAfterEnqueueBeforeNetworkSendsNothing() = runBlocking {
        var active = true
        val http = server.http.newBuilder().addInterceptor { chain ->
            active = false
            chain.proceed(chain.request())
        }.build()
        val config = settings("https://a.test", "fast").polish
        server.enqueue(json("{}"))
        val raw = runCatching { LLMClient(config, "example", false, http).completeRaw(listOf(ChatMessage.user("OK"))) { active } }
        assertTrue(raw.exceptionOrNull() is kotlinx.coroutines.CancellationException)
        active = true
        val models = runCatching { ModelList.fetch(config.baseURL, "example", store, http) { active } }
        assertTrue(models.exceptionOrNull() is kotlinx.coroutines.CancellationException)
        assertEquals(0, server.count)
    }

    @Test fun separateAnswerEndpointTakesOver() = runBlocking {
        // 快模型判断是问答：停下，交给问答模型重问。
        server.enqueue(sse("kimi-reasoning-answer.txt"))
        server.enqueue(sse("ask-answer-sources.txt"))
        val s = settings("https://api.deepseek.com/v1", "deepseek-flash", mapOf(
            "separateAnswer" to true, "answerBaseURL" to "https://api.moonshot.cn/v1", "answerModel" to "kimi-k3.1-pro",
        ))
        val ask = AskRequest("复利是什么", null, fallbackAnswer = true, context = "", search = null)
        val result = run(s, Recorder()).execute(Prompts.ask(ask.question, "", null), ask)
        assertTrue(result.answeredByAnswerApi)
        assertEquals("kimi-k3.1-pro", result.config.model)
        assertEquals(2, server.count)
        assertEquals("Bearer sk-polish", server.take().headers["Authorization"])
        assertEquals("Bearer sk-answer", server.take().headers["Authorization"])
    }

    @Test fun failureKeepsPartialText() = runBlocking {
        server.enqueue(json("{}", 401))
        try {
            run(settings("https://api.deepseek.com/v1", "deepseek-flash"), Recorder()).execute(Prompts.polish("x", null))
            fail()
        } catch (e: RunFailed) {
            assertEquals(LLMFailure.Unauthorized, LLMFailure.of(e.error))
            assertNull(e.partial)
        }
    }

    @Test fun helpReplyCleansNumbering() = runBlocking {
        server.enqueue(json("""{"choices":[{"message":{"content":"【1】“好的，明天见！”"}}]}"""))
        val result = run(settings("https://api.deepseek.com/v1", "deepseek-flash"), Recorder())
            .execute(HelpReply.messages("明天下午三点见？", null), reply = ReplyRequest(EditSession.ReplySource("明天下午三点见？")))
        assertEquals("好的，明天见！", result.text)
    }
}
