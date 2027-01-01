package cn.enclavekb.enclave.ai

/** 一次操作允许触达的模型。重试不能把旧文本转给另一份配置，即使新地址过去已同意过。 */
data class RequestRoute(val polish: AiConfig?, val answer: AiConfig?, val searchMode: WebSearchMode?) {
    /** 旧的联网请求不能在该模型已测出不能联网后继续或重试。 */
    fun matches(current: AiSettings, ask: AskRequest?, store: AiStore): Boolean =
        this == of(current, ask) && (ask?.search == null || ask.search == current.availableAnswerSearch(store))

    fun authorized(current: AiSettings, ask: AskRequest?, store: AiStore, needAnswer: Boolean = true): Boolean =
        matches(current, ask, store) && listOfNotNull(polish, answer.takeIf { needAnswer }).all {
            val endpoint = ConsentStore.endpoint(it.baseURL)
            it.isConfigured && endpoint != null && ConsentStore.isConsented(store, endpoint)
        }

    companion object {
        fun of(settings: AiSettings, ask: AskRequest?) = RequestRoute(
            polish = settings.polish.takeUnless { ask?.forced == AskMode.ANSWER },
            answer = settings.answer.takeIf { ask != null && ask.forced != AskMode.REWRITE && !ask.polishOnly },
            searchMode = settings.webSearchMode.takeIf { ask?.search != null && !ask.polishOnly },
        )
    }
}
