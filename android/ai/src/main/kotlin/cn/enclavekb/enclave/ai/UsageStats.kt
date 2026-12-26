package cn.enclavekb.enclave.ai

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/**
 * 接口页「最近 20 次」（iOS Shared/UsageStats.swift）：润色、问答各留最近 20 次请求；键盘里执行的按天计数见 [DailyStats]。
 * 只记耗时、成败、模型、风格名、联网用时，不记打的字和回答。只在手机上，不上传。
 * 键名照 iOS（stats.polishRecent / stats.answerRecent）；时间照 iOS JSONEncoder 默认，存 2001-01-01 起的秒。
 */
object UsageStats {
    const val RECENT_KEY = "stats.polishRecent"
    const val ANSWER_RECENT_KEY = "stats.answerRecent"
    const val RECENT_LIMIT = 20
    /** 1970 → 2001 的秒数（iOS Date 的参考时间）。 */
    const val REFERENCE_OFFSET = 978_307_200.0

    @Serializable
    data class Request(
        val ms: Int,
        val ok: Boolean,
        val at: Double = nowSeconds() - REFERENCE_OFFSET,
        val error: String? = null,
        val styleName: String? = null,
        val model: String? = null,
        val webSearchMs: Int? = null,
        val test: Boolean? = null,
    ) {
        /** 超过 3 秒算慢（柱子橙色）。 */
        val slow: Boolean get() = ok && ms > 3000
        val atMillis: Long get() = ((at + REFERENCE_OFFSET) * 1000).toLong()

        val failureText: String
            get() = when (error) {
                Failure.TIMEOUT -> L("超时：太久没有回应", "Timed out: no response", "タイムアウト：応答なし")
                Failure.NETWORK -> L("没有网络", "No network", "ネットワークなし")
                Failure.UNAUTHORIZED -> L("Key 无效（401）", "Invalid key (401)", "キーが無効（401）")
                Failure.NO_BALANCE -> L("余额不足", "Not enough credit", "残高不足")
                Failure.RATE_LIMITED -> L("请求太频繁（429）", "Too many requests (429)", "リクエスト過多（429）")
                Failure.SERVER -> L("服务商出错（5xx）", "Provider error (5xx)", "サービス側のエラー（5xx）")
                Failure.EMPTY -> L("模型没有返回内容", "The model returned nothing", "モデルから応答なし")
                Failure.SEARCH -> L("联网搜索失败", "Web search failed", "ウェブ検索に失敗")
                else -> L("出错了", "Something went wrong", "エラー")
            }
    }

    object Failure {
        const val TIMEOUT = "timeout"
        const val NETWORK = "network"
        const val UNAUTHORIZED = "unauthorized"
        const val NO_BALANCE = "noBalance"
        const val RATE_LIMITED = "rateLimited"
        const val SERVER = "server"
        const val EMPTY = "empty"
        const val SEARCH = "search"
        const val OTHER = "other"

        fun of(error: Throwable): String = when (LLMFailure.of(error)) {
            is LLMFailure.TimedOut -> TIMEOUT
            is LLMFailure.Network -> NETWORK
            is LLMFailure.Unauthorized -> UNAUTHORIZED
            is LLMFailure.NoBalance -> NO_BALANCE
            is LLMFailure.RateLimited -> RATE_LIMITED
            is LLMFailure.Server -> SERVER
            else -> OTHER
        }
    }

    private val listSerializer = ListSerializer(Request.serializer())

    fun recent(store: AiStore, answer: Boolean): List<Request> =
        store.getString(if (answer) ANSWER_RECENT_KEY else RECENT_KEY)
            ?.let { runCatching { AiJson.decodeFromString(listSerializer, it) }.getOrNull() }.orEmpty()

    @Synchronized
    fun record(store: AiStore, request: Request, answer: Boolean) {
        val list = (recent(store, answer) + request).takeLast(RECENT_LIMIT)
        store.putString(if (answer) ANSWER_RECENT_KEY else RECENT_KEY, AiJson.encodeToString(listSerializer, list))
    }

    fun clear(store: AiStore, answer: Boolean) = store.putString(if (answer) ANSWER_RECENT_KEY else RECENT_KEY, null)

    /**
     * 键盘里一次执行结束（iOS recordPolish）：成功记 polish.done、耗时和这条提示词，失败记 polish.failed（按天，首页 AI 卡用）；
     * 都进最近 20 次（mainApi：发到润色接口的；走单独问答接口的进问答那份）。点停止不算，不要调。
     */
    fun recordRun(store: AiStore, request: Request, mainApi: Boolean, styleId: String? = null, today: java.time.LocalDate = java.time.LocalDate.now()) {
        if (request.ok) {
            DailyStats.add(
                store,
                buildMap {
                    put(DailyStats.POLISH_DONE, 1)
                    put(DailyStats.POLISH_MS, request.ms)
                    styleId?.let { put(DailyStats.polishStyle(it), 1) }
                },
                today,
            )
        } else {
            DailyStats.add(store, DailyStats.POLISH_FAILED, 1, today)
        }
        record(store, request, answer = !mainApi)
    }

    /** 隐私页「清除使用统计」（iOS clearStats）：按天的计数和润色、问答的最近 20 次。 */
    fun clearStats(store: AiStore) {
        DailyStats.clear(store)
        clear(store, false)
        clear(store, true)
    }
}
