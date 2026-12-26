package cn.enclavekb.enclave.ai

import java.net.URI

/**
 * 发送前的同意记录（iOS ConsentStore）：按接口地址（域名加端口）记。只改模型名或 Key 不用重新同意，换了地址要再问。
 * 润色和问答可以是两个接口：最近同意的两个地址都记着。
 */
object ConsentStore {
    private const val ENDPOINT_KEY = "consent.endpoint"
    private const val DATE_KEY = "consent.date"
    private const val ENDPOINTS_KEY = "consent.endpoints"

    /** 接口地址里的域名和端口，比如 api.deepseek.com、192.168.1.20:11434。 */
    fun endpoint(baseURL: String): String? {
        val trimmed = baseURL.trim()
        val uri = runCatching { URI(if ("://" in trimmed) trimmed else "https://$trimmed") }.getOrNull() ?: return null
        val host = uri.host?.takeIf { it.isNotEmpty() } ?: return null
        return if (uri.port > 0) "$host:${uri.port}" else host
    }

    fun consented(store: AiStore): String? = store.getString(ENDPOINT_KEY)

    /** 最近一次同意的时间（Unix 秒），隐私页「AI 发送」那行写日期用。 */
    fun consentedAt(store: AiStore): Double? = store.getString(DATE_KEY)?.toDoubleOrNull()

    private fun endpoints(store: AiStore): List<String> = store.getString(ENDPOINTS_KEY)?.split('\n')?.filter { it.isNotEmpty() }.orEmpty()

    fun isConsented(store: AiStore, endpoint: String) = consented(store) == endpoint || endpoint in endpoints(store)

    fun grant(store: AiStore, endpoint: String) {
        store.putString(ENDPOINT_KEY, endpoint)
        store.putString(DATE_KEY, nowSeconds().toString())
        val kept = (endpoints(store).filter { it != endpoint } + endpoint).takeLast(2)
        store.putString(ENDPOINTS_KEY, kept.joinToString("\n"))
    }

    fun revoke(store: AiStore) {
        store.putString(ENDPOINT_KEY, null)
        store.putString(DATE_KEY, null)
        store.putString(ENDPOINTS_KEY, null)
    }
}
