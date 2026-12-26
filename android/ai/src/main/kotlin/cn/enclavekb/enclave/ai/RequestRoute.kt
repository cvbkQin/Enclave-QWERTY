package cn.enclavekb.enclave.ai

/** 一次操作允许触达的模型。重试不能把旧文本转给另一份配置，即使新地址过去已同意过。 */
data class RequestRoute(val polish: AiConfig?, val answer: AiConfig?, val searchMode: WebSearchMode?) {
    fun authorized(current: AiSettings, ask: AskRequest?, store: AiStore): Boolean =
        this == of(current, ask) && listOfNotNull(polish, answer).all {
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
