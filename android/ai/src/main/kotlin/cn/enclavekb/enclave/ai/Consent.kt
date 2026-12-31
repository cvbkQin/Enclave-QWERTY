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
    fun consentedAt(store: AiStore): Double? = store.getString(DATE_KEY)?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }

    private const val DATES = "consent.dates"
    val keys = listOf(ENDPOINT_KEY, DATE_KEY, ENDPOINTS_KEY, DATES)
    enum class Use { POLISH, BOTH, ANSWER, UNUSED }
    data class Record(val endpoint: String, val date: Double?, val use: Use = Use.UNUSED)

    /** 旧版只记最后一次许可的日期，另一条保持未知。地址只接受域名和端口。 */
    @Synchronized
    private fun records(store: AiStore): List<Record> {
        val latest = consented(store)
        val dates = store.getString(DATES).orEmpty().lines().mapNotNull { line ->
            val value = line.substringAfter('\t', "").toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 } ?: return@mapNotNull null
            line.substringBefore('\t') to value
        }.toMap()
        return (store.getString(ENDPOINTS_KEY).orEmpty().lines() + listOfNotNull(latest))
            .filter { it.isNotBlank() && endpoint(it) == it }.distinct().takeLast(2)
            .map { host -> Record(host, dates[host] ?: if (latest == host) consentedAt(store) else null) }
    }

    fun rows(store: AiStore, settings: AiSettings): List<Record> {
        val polish = endpoint(settings.baseURL)
        val answer = if (settings.separateAnswer && !settings.usesAnswerEndpoint) null else endpoint(settings.answer.baseURL)
        return records(store).map { record ->
            record.copy(use = when (record.endpoint) {
                polish -> if (polish == answer) Use.BOTH else Use.POLISH
                answer -> Use.ANSWER
                else -> Use.UNUSED
            })
        }.sortedBy { it.use.ordinal }
    }

    fun isConsented(store: AiStore, endpoint: String) = records(store).any { it.endpoint == endpoint }

    fun paired(settings: AiSettings, target: String): String? {
        if (!settings.usesAnswerEndpoint) return null
        val polish = endpoint(settings.baseURL)
        val answer = endpoint(settings.answer.baseURL)
        return when (target) {
            polish -> answer
            answer -> polish
            else -> null
        }?.takeUnless { it == target }
    }

    fun previous(store: AiStore, paired: String?): String? {
        if (consented(store) == null) return null
        return records(store).lastOrNull { it.endpoint != paired }?.endpoint
    }

    private fun save(store: AiStore, rows: List<Record>, latest: Record?) {
        val dates = rows.mapNotNull { r -> r.date?.let { "${r.endpoint}\t$it" } }
        store.putConsent(mapOf(
            ENDPOINT_KEY to latest?.endpoint,
            DATE_KEY to latest?.date?.toString(),
            ENDPOINTS_KEY to rows.takeIf { it.isNotEmpty() }?.joinToString("\n") { it.endpoint },
            DATES to dates.takeIf { it.isNotEmpty() }?.joinToString("\n"),
        ), grant = latest != null)
    }

    @Synchronized
    fun grant(store: AiStore, endpoint: String, paired: String? = null) {
        if (endpoint.isBlank() || ConsentStore.endpoint(endpoint) != endpoint) return
        val old = records(store).filter { it.endpoint != endpoint }
        val keep = old.find { it.endpoint == paired } ?: old.lastOrNull()
        val latest = Record(endpoint, nowSeconds())
        save(store, listOfNotNull(keep, latest), latest)
    }

    @Synchronized
    fun revoke(store: AiStore, endpoint: String) {
        save(store, records(store).filterNot { it.endpoint == endpoint }, null)
    }

    @Synchronized
    fun revoke(store: AiStore) = save(store, emptyList(), null)
}
