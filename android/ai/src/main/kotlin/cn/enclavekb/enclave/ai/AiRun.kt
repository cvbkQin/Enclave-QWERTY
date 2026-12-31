package cn.enclavekb.enclave.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch

/** 「识意」的两种方式：改写（产出能直接发的文字）、问答（回答问题）。 */
enum class AskMode { REWRITE, ANSWER }

/**
 * 一次识意请求（iOS AskRequest）。forced：手动选的方式，null 让模型判断。fallbackAnswer：模型没写类型时当问答。
 * search：问答接口能联网的话是哪一家。forceSearch：点「使用联网查询」，不问模型直接去搜。
 */
data class AskRequest(
    val question: String,
    val forced: AskMode?,
    val fallbackAnswer: Boolean,
    val context: String,
    val search: SearchProvider?,
    val forceSearch: Boolean = false,
    /** 只有在当前帮回卡上自动识意时才有，判断为改写后再发给润色接口。 */
    val followUp: ReplyFollowUp? = null,
    /** 单独的问答接口还未获准时，识意只用当前润色接口，也不搜索。 */
    val polishOnly: Boolean = false,
)

/** 帮回：回的是哪句话。 */
data class ReplyRequest(val source: EditSession.ReplySource)

data class ReplyFollowUp(val messages: List<ChatMessage>, val reply: ReplyRequest)

/** 一次生成拿到的结果。 */
data class RunResult(
    val text: String,
    /** 识意判断的方式；不是识意是 null。 */
    val kind: AskMode?,
    val searchedBy: String?,
    val searchAt: Double?,
    val searchAuto: Boolean?,
    /** 最后回答的那一路接口（服务商名写进历史）。 */
    val config: AiConfig,
    val answeredByAnswerApi: Boolean,
    val webSearchMs: Int?,
)

/** 生成失败：带上已经出了的半截（出错卡上「没写完，连接断了」）。 */
class RunFailed(val error: Throwable, val partial: String?, val partialAnswer: Boolean?, val config: AiConfig, val answerApi: Boolean) :
    Exception(error.message, error)

/** 「使用联网查询」搜不到东西：原来的回答保留，卡片提示「联网搜索失败」。 */
class ForcedSearchFailed : Exception(L("联网搜索失败", "Web search failed", "ウェブ検索に失敗しました"))

/** 点「使用联网查询」后又拒绝了：什么都不改。 */
class SearchDeclined : Exception()

/**
 * 一次 AI 生成的流程（iOS KeyboardModel.run 里 Task 的那一段），和界面分开、可以单元测试：
 * 流式出字；识意先看第一行「改写 / 问答 / 联网」；单独设了问答接口时，快模型判断是问答就交给问答模型重问；
 * 模型说要联网时按三档问一次（[Listener.allowSearch]），Kimi 键盘自己去搜、千问智谱混元打开服务商自带的联网再问一次。
 */
class AiRun(
    private val settings: AiSettings,
    private val polishKey: String?,
    private val answerKey: String?,
    private val store: AiStore,
    private val listener: Listener,
    /** 测试里换成连本机假服务器的客户端。 */
    private val clientFactory: (AiConfig, String?, Boolean) -> LLMClient = { c, k, w -> LLMClient(c, k, w) },
    private val searchFactory: (AiConfig, String?) -> WebSearch = { c, k -> WebSearch(c, k) },
    private val slowAfterMs: Long = 8_000,
) {
    interface Listener {
        /** 发送前重新检查。覆盖切换模型、首次出字前的重试和独立搜索。 */
        fun canSend(): Boolean = true
        /** 分类确实要转交时才请求第二地址，拒绝不回退或重发。 */
        suspend fun allowAnswer(): Boolean = true
        /** 卡片上显示的正文（识意时是去掉第一行类型的部分）。 */
        fun onText(text: String) {}
        /** 识意判断出了方式。 */
        fun onDecided(kind: AskMode) {}
        fun onReply(followUp: ReplyFollowUp) {}
        /** 正在联网搜索（Kimi 键盘自己搜；千问等出字前）。 */
        fun onSearching(searching: Boolean) {}
        /** 8 秒还没出字：卡上写「模型响应较慢」。 */
        fun onSlow(slow: Boolean) {}
        /** 模型说要联网：三档里是开、并且这一家同意过就直接 true；否则问用户。 */
        suspend fun allowSearch(provider: SearchProvider, forced: Boolean): Boolean = false
    }

    suspend fun execute(
        initial: List<ChatMessage>,
        ask: AskRequest? = null,
        reply: ReplyRequest? = null,
    ): RunResult {
        val answerStyle = settings.selectedAnswerStyle
        return execute(initial, ask, reply, answerStyle)
    }

    suspend fun execute(
        initial: List<ChatMessage>,
        ask: AskRequest?,
        reply: ReplyRequest?,
        answerStyle: StylePreset?,
    ): RunResult {
        val separate = settings.usesAnswerEndpoint && ask?.polishOnly != true
        val answerClient = if (separate) clientFactory(settings.answer, answerKey, false) else null
        var client = if (ask?.forced == AskMode.ANSWER) answerClient ?: clientFactory(settings.polish, polishKey, false)
        else clientFactory(settings.polish, polishKey, false)
        var mayHandOff = answerClient != null && ask != null && ask.forced == null
        var answeredByAnswerApi = ask?.forced == AskMode.ANSWER && separate
        var messages = initial
        var maySearch = ask?.search != null && ask.forced != AskMode.REWRITE && !ask.polishOnly
        val followUp = ask?.followUp?.takeIf { ask.forced == null && !ask.forceSearch }
        var forceNow = ask?.forceSearch == true && maySearch
        var searchedBy: String? = null
        var searchAt: Double? = null
        var searchAuto: Boolean? = null
        var automaticProvider: SearchProvider? = null
        fun canSend() = listener.canSend() && automaticProvider?.let { WebSearch.isConsented(store, it) } != false
        suspend fun checkHandOff() {
            if (mayHandOff && (!canSend() || !listener.allowAnswer() || !canSend())) {
                throw CancellationException("Answer hand-off declined")
            }
        }
        var webSearchMs: Int? = null
        var answerLocked = ask?.forced == AskMode.ANSWER
        var decided: AskMode? = null
        var raw = ""

        fun decide(split: Prompts.AskSplit) = if (answerLocked || split.answer) AskMode.ANSWER else AskMode.REWRITE
        fun noteDecided(kind: AskMode) {
            if (decided != kind) {
                decided = kind
                listener.onDecided(kind)
            }
        }

        try {
            while (true) {
                raw = ""
                var wantsSearch = false
                var handOff = false
                var toReply = false
                if (forceNow) {
                    forceNow = false
                    wantsSearch = true
                } else {
                    coroutineScope {
                        val slow = launch {
                            delay(slowAfterMs)
                            listener.onSlow(true)
                        }
                        try {
                            var stop = false
                            client.stream(messages, canSend = ::canSend).takeWhile { !stop }.collect { piece ->
                                raw += piece
                                if (slow.isActive) {
                                    slow.cancel()
                                    listener.onSlow(false)
                                }
                                val text = ModelOutput.clean(raw)
                                if (text.isNotEmpty()) listener.onSearching(false)
                                if (maySearch) {
                                    when (Prompts.searchProbe(text, final = false)) {
                                        Prompts.SearchProbe.PENDING -> return@collect
                                        Prompts.SearchProbe.SEARCH -> {
                                            wantsSearch = true
                                            stop = true
                                            return@collect
                                        }
                                        Prompts.SearchProbe.NO -> {}
                                    }
                                }
                                if (ask != null) {
                                    val split = Prompts.splitAsk(text, final = false, fallback = ask.fallbackAnswer || answerLocked) ?: return@collect
                                    val kind = decide(split)
                                    if (kind == AskMode.REWRITE && followUp != null) {
                                        toReply = true
                                        stop = true
                                        return@collect
                                    }
                                    noteDecided(kind)
                                    // 快模型判断是问答：停下，交给问答模型重新回答。
                                    if (kind == AskMode.ANSWER && mayHandOff) {
                                        handOff = true
                                        stop = true
                                        return@collect
                                    }
                                    listener.onText(split.body)
                                } else {
                                    listener.onText(if (reply == null) text else HelpReply.single(text))
                                }
                            }
                        } finally {
                            slow.cancel()
                        }
                    }
                }
                if (maySearch && !wantsSearch && Prompts.searchProbe(ModelOutput.clean(raw), final = true) == Prompts.SearchProbe.SEARCH) {
                    wantsSearch = true
                }
                // 没有换行的短结果到流结束才能判断。联网、问答接管后不再二次分流。
                if (!wantsSearch && !handOff && !answerLocked && followUp != null) {
                    val clean = ModelOutput.clean(raw)
                    val rewrite = toReply || (clean.isNotEmpty() &&
                        Prompts.splitAsk(clean, final = true, fallback = false)?.answer == false)
                    if (rewrite) {
                        if (!canSend()) throw CancellationException("Reply no longer active")
                        listener.onReply(followUp)
                        return execute(followUp.messages, null, followUp.reply, null)
                    }
                }
                if (handOff && ask != null && answerClient != null) {
                    checkHandOff()
                    mayHandOff = false
                    answerLocked = true
                    client = answerClient
                    answeredByAnswerApi = separate
                    messages = Prompts.ask(ask.question, ask.context, forceAnswer = true, search = maySearch,
                        answerStyle = answerStyle, tendency = settings.tendency)
                    continue
                }
                if (!wantsSearch || ask == null) break
                val provider = ask.search ?: break
                checkHandOff()
                // 等模型决定是否联网期间可能已经换配置或撤权，先核对再询问。
                if (!canSend()) throw CancellationException("Search no longer authorized")
                maySearch = false
                answerLocked = true
                if (answerClient != null) {
                    client = answerClient
                    mayHandOff = false
                    answeredByAnswerApi = separate
                }
                noteDecided(AskMode.ANSWER)
                val mode = settings.webSearchMode ?: WebSearchMode.OFF
                val auto = WebSearch.isConsented(store, provider) && (mode == WebSearchMode.ON || (ask.forceSearch && mode != WebSearchMode.OFF))
                val allowed = if (auto) true else listener.allowSearch(provider, ask.forceSearch)
                if (!allowed) {
                    if (ask.forceSearch) throw SearchDeclined()
                    messages = Prompts.ask(ask.question, ask.context, forceAnswer = true, offline = true, answerStyle = answerStyle)
                    continue
                }
                searchedBy = provider.title
                searchAt = nowSeconds()
                searchAuto = auto
                automaticProvider = provider.takeIf { auto }
                if (provider.builtin) {
                    // 千问、智谱、混元：打开服务商自带的联网，只带问题原文再问一次。
                    listener.onSearching(true)
                    client = clientFactory(settings.answer, answerKey, true)
                    messages = Prompts.ask(ask.question, "", forceAnswer = true, builtinSearch = true, answerStyle = answerStyle)
                    continue
                }
                // Kimi：键盘拿问题原文去搜。
                listener.onSearching(true)
                val started = System.currentTimeMillis()
                val results = try {
                    if (!canSend()) throw CancellationException("Search no longer authorized")
                    WebSearch.digest(searchFactory(settings.answer, answerKey).search(WebSearch.query(ask.question), ::canSend))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    ""
                }
                webSearchMs = (System.currentTimeMillis() - started).toInt()
                listener.onSearching(false)
                if (results.isEmpty() && ask.forceSearch) throw ForcedSearchFailed()
                if (results.isEmpty()) searchedBy = null
                messages = Prompts.ask(ask.question, ask.context, forceAnswer = true,
                    results = results.ifEmpty { Prompts.searchFailedNote }, answerStyle = answerStyle)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: RunFailed) {
            throw e
        } catch (e: ForcedSearchFailed) {
            throw e
        } catch (e: SearchDeclined) {
            throw e
        } catch (e: Exception) {
            val shown = ModelOutput.clean(raw)
            val split = ask?.let { Prompts.splitAsk(shown, final = true, fallback = it.fallbackAnswer || answerLocked) }
            val partial = (split?.body ?: shown).takeIf { it.isNotEmpty() && !it.startsWith("联网") }
            throw RunFailed(e, partial, split?.let { decide(it) == AskMode.ANSWER }, client.config, answeredByAnswerApi)
        }
        if (!canSend()) throw CancellationException("Result no longer authorized")
        val cleaned = ModelOutput.clean(raw)
        val split = ask?.let { Prompts.splitAsk(cleaned, final = true, fallback = it.fallbackAnswer || answerLocked) }
        val result = if (reply == null) split?.body ?: cleaned else HelpReply.single(cleaned)
        split?.let { noteDecided(decide(it)) }
        return RunResult(result, decided, searchedBy, if (searchedBy == null) null else searchAt,
            if (searchedBy == null) null else searchAuto, client.config, answeredByAnswerApi, webSearchMs)
    }
}
