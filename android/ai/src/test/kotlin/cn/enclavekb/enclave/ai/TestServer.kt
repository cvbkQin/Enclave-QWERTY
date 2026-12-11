package cn.enclavekb.enclave.ai

import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient

/** 读测试资源里录好的响应。 */
fun resource(name: String): String =
    TestServer::class.java.getResourceAsStream("/$name")!!.bufferedReader(Charsets.UTF_8).use { it.readText() }

fun sse(name: String): MockResponse = MockResponse.Builder()
    .addHeader("Content-Type", "text/event-stream; charset=utf-8")
    .body(resource("sse/$name"))
    .build()

fun json(body: String, code: Int = 200): MockResponse = MockResponse.Builder()
    .code(code)
    .addHeader("Content-Type", "application/json")
    .body(body)
    .build()

/**
 * 本机假服务器：所有请求（不管写的是哪家服务商的地址）都改发到这里，这样按地址认服务商的逻辑照常走。
 */
class TestServer : AutoCloseable {
    val server = MockWebServer().apply { start() }

    val http: OkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val url = request.url.newBuilder().scheme("http").host(server.hostName).port(server.port).build()
        chain.proceed(request.newBuilder().url(url).build())
    }.build()

    fun enqueue(response: MockResponse) = server.enqueue(response)

    fun take() = server.takeRequest()

    val count: Int get() = server.requestCount

    override fun close() = server.close()
}
