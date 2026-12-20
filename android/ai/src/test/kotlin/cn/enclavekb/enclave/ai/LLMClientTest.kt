package cn.enclavekb.enclave.ai

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockResponseBody
import okio.BufferedSink
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class LLMClientTest {
    private val server = TestServer()
    private val fast = LLMClient.Limits(firstDataMs = 400, stallMs = 400, retryDelayMs = 10)

    @After fun tearDown() = server.close()

    private fun client(base: String = "https://api.deepseek.com/v1", model: String = "deepseek-flash", web: Boolean = false, limits: LLMClient.Limits? = fast) =
        LLMClient(AiConfig(base, model), "sk-test", web, server.http, limits)

    private fun body(): JsonObject = AiJson.parseToJsonElement(server.take().body!!.utf8()).jsonObject

    @Test fun streamsRecordedDeepSeekResponse() = runBlocking {
        server.enqueue(sse("deepseek-polish.txt"))
        val pieces = client().stream(listOf(ChatMessage.user("hi"))).toList()
        assertEquals("不好意思，明天的会我可能参加不了。", pieces.joinToString(""))
        val request = server.take()
        assertEquals("/v1/chat/completions", request.url.encodedPath)
        assertEquals("Bearer sk-test", request.headers["Authorization"])
    }

    @Test fun reasoningContentIsSkippedButCountsAsData() = runBlocking {
        server.enqueue(sse("kimi-reasoning-answer.txt"))
        val text = client("https://api.moonshot.cn/v1", "kimi-k3.1-pro").stream(listOf(ChatMessage.user("复利是什么"))).toList().joinToString("")
        assertEquals("问答\n复利就是利滚利。", text)
        // Kimi K3：不发温度，发 reasoning_effort: low。
        val sent = body()
        assertFalse("temperature" in sent)
        assertEquals("low", sent["reasoning_effort"]!!.jsonPrimitive.content)
    }

    @Test fun jsonResponseWhenServerIgnoresStream() = runBlocking {
        server.enqueue(json("""{"choices":[{"message":{"role":"assistant","content":"整段返回"}}]}"""))
        assertEquals(listOf("整段返回"), client().stream(listOf(ChatMessage.user("x"))).toList())
    }

    @Test fun thinkTagsAreCleaned() = runBlocking {
        server.enqueue(sse("think-tags.txt"))
        val raw = client().stream(listOf(ChatMessage.user("x"))).toList().joinToString("")
        assertEquals("好的，收到。", ModelOutput.clean(raw))
        assertEquals("", ModelOutput.clean("<think>还在想"))
    }

    @Test fun redirectCannotForwardTextToAnotherEndpoint() = runBlocking {
        TestServer().use { second ->
            server.enqueue(MockResponse.Builder().code(307).addHeader("Location", second.server.url("/other").toString()).build())
            second.enqueue(sse("deepseek-polish.txt"))
            val result = runCatching { client().stream(listOf(ChatMessage.user("abc"))).toList() }
            assertEquals(0, second.count)
            assertEquals(1, server.count)
            assertEquals(307, (result.exceptionOrNull() as? LLMError.Http)?.code)
        }
    }

    @Test fun transportRetryCannotBypassConsentCheck() = runBlocking {
        server.enqueue(MockResponse.Builder().code(503).addHeader("Retry-After", "0").build())
        server.enqueue(sse("deepseek-polish.txt"))
        val result = runCatching {
            client().stream(listOf(ChatMessage.user("abc")), canSend = { server.count == 0 }).toList()
        }
        assertEquals(1, server.count)
        assertTrue(result.exceptionOrNull() is kotlinx.coroutines.CancellationException)
    }

    @Test fun unauthorizedIsNotRetried() = runBlocking {
        server.enqueue(json("""{"error":{"message":"Authentication Fails"}}""", 401))
        try {
            client().stream(listOf(ChatMessage.user("x"))).toList()
            fail()
        } catch (e: LLMError.Http) {
            assertEquals(401, e.code)
            assertEquals(LLMFailure.Unauthorized, LLMFailure.of(e))
            assertTrue(LLMFailure.of(e).needsSettings)
        }
        assertEquals(1, server.count)
    }

    @Test fun serverErrorIsRetriedOnce() = runBlocking {
        server.enqueue(json("""{"error":"busy"}""", 503))
        server.enqueue(sse("deepseek-polish.txt"))
        val text = client().stream(listOf(ChatMessage.user("x"))).toList().joinToString("")
        assertEquals("不好意思，明天的会我可能参加不了。", text)
        assertEquals(2, server.count)
    }

    @Test fun rateLimitTwiceFails() = runBlocking {
        server.enqueue(json("{}", 429))
        server.enqueue(json("{}", 429))
        try {
            client().stream(listOf(ChatMessage.user("x"))).toList()
            fail()
        } catch (e: LLMError.Http) {
            assertEquals(LLMFailure.RateLimited, LLMFailure.of(e))
        }
        assertEquals(2, server.count)
    }

    @Test fun kimiQuotaIsNoBalance() {
        assertEquals(LLMFailure.NoBalance, LLMFailure.of(LLMError.Http(429, """{"error":{"type":"exceeded_current_quota_error"}}""")))
        assertEquals(LLMFailure.Server(502), LLMFailure.of(LLMError.Http(502, "")))
    }

    @Test fun watchdogFiresWhenNothingArrives() = runBlocking {
        server.enqueue(MockResponse.Builder().headersDelay(3, TimeUnit.SECONDS).body("data: [DONE]\n").build())
        server.enqueue(MockResponse.Builder().headersDelay(3, TimeUnit.SECONDS).body("data: [DONE]\n").build())
        val started = System.currentTimeMillis()
        try {
            client().stream(listOf(ChatMessage.user("x"))).toList()
            fail()
        } catch (e: LLMError.Timeout) {
            assertTrue(e.firstData)
        }
        // 超时会自动重发一次，两次都在 0.4 秒左右放弃，不等服务器的 3 秒。
        assertTrue(System.currentTimeMillis() - started < 2_500)
    }

    @Test fun watchdogFiresWhenStreamStalls() = runBlocking {
        // 先出一段字，然后 3 秒没有新内容（看门狗 0.4 秒就断开）。
        val stalled = object : MockResponseBody {
            override val contentLength = -1L
            override fun writeTo(sink: BufferedSink) {
                sink.writeUtf8("data: {\"choices\":[{\"delta\":{\"content\":\"半截\"}}]}\n\n")
                sink.flush()
                Thread.sleep(3_000)
                sink.writeUtf8("data: [DONE]\n\n")
            }
        }
        server.enqueue(MockResponse.Builder().addHeader("Content-Type", "text/event-stream").body(stalled).build())
        val got = ArrayList<String>()
        try {
            client().stream(listOf(ChatMessage.user("x"))).collect { got.add(it) }
            fail()
        } catch (e: LLMError.Timeout) {
            assertFalse(e.firstData)
        }
        assertEquals(listOf("半截"), got)
        // 出了字以后断流不重发。
        assertEquals(1, server.count)
    }

    @Test fun webSearchFieldsPerProvider() {
        fun sent(base: String, model: String) = LLMClient(AiConfig(base, model), null, webSearch = true).body(listOf(ChatMessage.user("q")), true)
        val qwen = sent("https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus")
        assertEquals("true", qwen["enable_search"]!!.jsonPrimitive.content)
        assertEquals("true", qwen["search_options"]!!.jsonObject["forced_search"]!!.jsonPrimitive.content)
        val glm = sent("https://open.bigmodel.cn/api/paas/v4", "glm-5.3")
        assertTrue(glm["tools"].toString().contains("search_std"))
        val hy = sent("https://tokenhub.tencentmaas.com/v1", "hy3")
        assertEquals("no_think", hy["reasoning_effort"]!!.jsonPrimitive.content)
        assertTrue("web_search_options" in hy)
        val kimi = sent("https://api.moonshot.cn/v1", "kimi-k3.1-pro")
        assertFalse("enable_search" in kimi || "tools" in kimi)
        // 没开联网时一个都不发。
        val plain = LLMClient(AiConfig("https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus"), null).body(emptyList(), true)
        assertFalse("enable_search" in plain)
    }

    @Test fun endpointAndLimits() {
        assertEquals("https://x.com/v1/chat/completions", LLMClient(AiConfig("https://x.com/v1/", "m"), null).endpoint())
        assertEquals("https://x.com/v1/chat/completions", LLMClient(AiConfig("https://x.com/v1/chat/completions", "m"), null).endpoint())
        assertEquals(45_000L, LLMClient(AiConfig("http://192.168.1.2:11434/v1", "m"), null).firstDataLimitMs)
        assertEquals(30_000L, LLMClient(AiConfig("https://api.moonshot.cn/v1", "kimi-k3.1-pro"), null).firstDataLimitMs)
        assertEquals(20_000L, LLMClient(AiConfig("https://api.deepseek.com/v1", "deepseek-flash"), null).firstDataLimitMs)
        try {
            LLMClient(AiConfig("not a url", "m"), null).endpoint()
            fail()
        } catch (_: LLMError.BadURL) {}
    }
}
