package cn.enclavekb.enclave.ai

/** 只读投影。每次查询传入最新记录，不复制、留存或补写已删除的内容。 */
object HistoryBrowser {
    data class Filter(val query: String = "", val kind: AIHistoryEntry.Kind? = null, val used: Boolean = false) {
        fun accepts(entry: AIHistoryEntry): Boolean {
            val matches = when (kind) {
                AIHistoryEntry.Kind.POLISH -> entry.kind == kind && !entry.hasReply
                AIHistoryEntry.Kind.REPLY -> entry.hasReply
                AIHistoryEntry.Kind.ANSWER -> entry.kind == kind
                null -> true
            }
            return matches && (!used || entry.usedIndex != null) && entry.matches(query)
        }
    }

    const val PAGE_SIZE = 200
    data class Page(val rows: List<AIHistoryEntry>, val count: Int) {
        val hasMore get() = rows.size < count
        fun days(zone: java.time.ZoneId = java.time.ZoneId.systemDefault()) = rows.groupBy {
            java.time.Instant.ofEpochMilli((it.date * 1000).toLong()).atZone(zone).toLocalDate()
        }
    }

    fun page(entries: List<AIHistoryEntry>, filter: Filter, limit: Int = PAGE_SIZE): Page {
        val filtered = entries.filter(filter::accepts).sortedByDescending { it.date }
        return Page(filtered.take(limit.coerceAtLeast(0)), filtered.size)
    }

    data class Event(
        val index: Int, val kind: AIHistoryEntry.Kind, val at: Double?, val elapsedMs: Int?,
        val provider: String?, val style: String?, val editedFrom: Int?,
        val searchedBy: String?, val searchAt: Double?, val automatic: Boolean?,
        val use: AIHistoryEntry.Use?, val usedAt: Double?,
    )

    /** 一个版本一行，缺少时间的旧数据保留 null，不从会话起始时间推算。 */
    fun timeline(entry: AIHistoryEntry): List<Event> = entry.versions.mapIndexed { i, v ->
        Event(i, entry.versionKind(i), v.at, v.ms, v.provider, v.style,
            v.editedFrom?.takeIf { it in 0 until i }, v.searchedBy, v.searchAt, v.searchAuto, v.use, v.usedAt)
    }
}
