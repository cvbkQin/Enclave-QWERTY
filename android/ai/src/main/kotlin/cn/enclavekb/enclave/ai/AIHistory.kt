package cn.enclavekb.enclave.ai

import java.io.File
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/**
 * 润色和问答的历史（iOS AIHistoryEntry）：键盘每一轮 EditSession 记一条，App 的「历史」页读。
 * 文件格式和 iOS 的 History/ai-history.json 一样（JSON 数组，时间是 1970 年起的秒），以后备份能互通。
 */
@Serializable
data class AIHistoryEntry(
    val id: String,
    val kind: Kind,
    /** 开始时间（秒）。 */
    val date: Double,
    /** 润色：原文；问答：问题（帮我写：第一句要求）；帮回：对方的话。 */
    val original: String,
    /** 问答一起发送的上下文，没有就是空。 */
    val context: String,
    val versions: List<Version>,
) {
    @Serializable
    enum class Kind { @SerialName("polish") POLISH, @SerialName("answer") ANSWER, @SerialName("reply") REPLY }

    @Serializable
    enum class Use { @SerialName("replaced") REPLACED, @SerialName("inserted") INSERTED }

    @Serializable
    data class Version(
        val text: String,
        val edited: Boolean = false,
        val style: String? = null,
        val provider: String? = null,
        val searchedBy: String? = null,
        val use: Use? = null,
        val at: Double? = null,
        val source: String? = null,
        val ms: Int? = null,
        val editedFrom: Int? = null,
        val searchAt: Double? = null,
        val searchAuto: Boolean? = null,
        val usedAt: Double? = null,
        val round: Int? = null,
        val direction: String? = null,
        val styleID: String? = null,
        val polish: String? = null,
        val message: String? = null,
        val meaning: String? = null,
        val answer: Boolean? = null,
    ) {
        /** 帮回写的一版（新旧记录都算）。 */
        val isReply: Boolean get() = source == EditSession.Source.REPLY || message != null
    }

    val usedIndex: Int? get() = versions.indexOfLast { it.use != null }.takeIf { it >= 0 }
    val shownIndex: Int get() = usedIndex ?: maxOf(versions.size - 1, 0)
    val shown: String get() = versions.getOrNull(shownIndex)?.text.orEmpty()
    val searched: Boolean get() = versions.any { it.searchedBy != null }
    val isLegacy: Boolean get() = versions.none { it.at != null }
    val endDate: Double? get() = (versions.mapNotNull { it.usedAt } + versions.mapNotNull { it.at }).maxOrNull()
    val hasReply: Boolean get() = kind == Kind.REPLY || versions.any { it.isReply }

    fun matches(query: String): Boolean {
        val q = query.trim()
        if (q.isEmpty()) return true
        return (listOf(original, context) + versions.map { it.text }).any { it.contains(q, ignoreCase = true) }
    }

    /** 这一版是润色、问答还是帮回（历史页每版标「润 / 问 / 回」）。 */
    fun versionKind(index: Int): Kind {
        val version = versions.getOrNull(index) ?: return kind
        if (version.isReply) return Kind.REPLY
        version.answer?.let { return if (it) Kind.ANSWER else Kind.POLISH }
        return kind
    }

    /** 这一版换了润色风格：和前面最近一版用润色风格写的比，历史页写「换成『X』」。 */
    fun switchedStyle(index: Int): String? {
        val styled = setOf(EditSession.Source.POLISH, EditSession.Source.REPLY)
        val style = versions.getOrNull(index)?.style ?: return null
        val previous = versions.take(index).lastOrNull { (it.source ?: "") in styled } ?: return null
        return if (previous.style == style) null else style
    }

    companion object {
        val listSerializer = ListSerializer(serializer())

        /** 这一版是不是回答：识意的回答按记的；帮我写会话里写出来的也算，接着 ✨ 润色出来的不算。 */
        fun isAnswer(index: Int, session: EditSession): Boolean {
            if (session.answerVersions?.contains(index) == true) return true
            if (session.mode != EditSession.Mode.WRITE) return false
            val info = session.versionInfo?.get(index.toString())
            return when (info?.source ?: "") {
                EditSession.Source.POLISH -> false
                EditSession.Source.EDIT -> {
                    val from = info?.editedFrom
                    if (from == null || from >= index) true else isAnswer(from, session)
                }
                else -> true
            }
        }

        /** 由一轮会话生成。没出任何结果的不记（返回 null）。 */
        fun of(session: EditSession): AIHistoryEntry? {
            val id = session.historyID ?: return null
            if (session.versions.isEmpty()) return null
            val firstAnswer = session.answerVersions?.minOrNull()
            val firstReply = session.replySources?.get("0")
            val kind = when {
                firstReply != null -> Kind.REPLY
                session.mode == EditSession.Mode.WRITE || firstAnswer != null -> Kind.ANSWER
                else -> Kind.POLISH
            }
            val source = firstAnswer?.let { session.askSources?.get(it.toString()) }
            val versions = session.versions.mapIndexed { index, text ->
                val key = index.toString()
                val info = session.versionInfo?.get(key)
                val reply = session.replySources?.get(key)
                Version(
                    text = text,
                    edited = session.editedVersions?.contains(index) == true,
                    style = info?.style,
                    provider = info?.provider,
                    searchedBy = session.searchedVersions?.get(key),
                    use = session.usedVersions?.get(key)?.let { raw -> Use.entries.firstOrNull { it.name.lowercase() == raw } },
                    at = info?.at,
                    source = info?.source,
                    ms = info?.ms,
                    editedFrom = info?.editedFrom,
                    searchAt = info?.searchAt,
                    searchAuto = info?.searchAuto,
                    usedAt = session.usedTimes?.get(key),
                    direction = reply?.request,
                    message = reply?.message,
                    meaning = reply?.meaning,
                    answer = isAnswer(index, session),
                )
            }
            return AIHistoryEntry(
                id = id,
                kind = kind,
                date = session.startedAt ?: nowSeconds(),
                original = firstReply?.message ?: source?.question ?: session.original,
                context = if (firstReply == null) source?.context.orEmpty() else "",
                versions = versions,
            )
        }
    }
}

/**
 * 历史的读写（iOS AIHistory）：一个 JSON 文件，App 和键盘在同一个进程里，按顺序一个个来（加锁），不在主线程读写。
 */
class AIHistory(private val file: File, private val store: AiStore) {
    /** 保留时间：天数，0 是一直保留。 */
    enum class Retention(val days: Int) {
        WEEK(7), MONTH(30), YEAR(365), FOREVER(0);

        val title: String
            get() = when (this) {
                WEEK -> L("7 天", "7 days", "7 日")
                MONTH -> L("30 天", "30 days", "30 日")
                YEAR -> L("1 年", "1 year", "1 年")
                FOREVER -> L("一直保留", "Forever", "ずっと保存")
            }
    }

    /** 「记录润色和问答」，默认开。 */
    var isEnabled: Boolean
        get() = store.getBoolean(ENABLED_KEY) ?: true
        set(value) = store.putBoolean(ENABLED_KEY, value)

    var retention: Retention
        get() = store.getString(RETENTION_KEY)?.toIntOrNull()?.let { d -> Retention.entries.firstOrNull { it.days == d } } ?: Retention.MONTH
        set(value) = store.putString(RETENTION_KEY, value.days.toString())

    @Synchronized
    fun load(): List<AIHistoryEntry> = read()

    // 清空前交给后台的写入，即使在清空后才拿到锁也不能落盘。
    private var generation = 0L

    @Synchronized
    fun pendingWrite(session: EditSession): () -> Unit {
        val queuedAt = generation
        val enabled = isEnabled
        return {
            synchronized(this) {
                if (enabled && queuedAt == generation) record(session)
            }
        }
    }

    /** 键盘每存一次会话调一次：同一轮更新原来那条，新的一轮加在最前。关着记录时不写。 */
    fun record(session: EditSession) {
        AIHistoryEntry.of(session)?.let { record(it) }
    }

    @Synchronized
    fun record(entry: AIHistoryEntry) {
        if (!isEnabled) return
        val entries = read().toMutableList()
        val index = entries.indexOfFirst { it.id == entry.id }
        if (index >= 0) entries[index] = entry else entries.add(0, entry)
        write(pruned(entries))
    }

    @Synchronized
    fun delete(id: String) = write(read().filter { it.id != id })

    @Synchronized
    fun replaceAll(entries: List<AIHistoryEntry>): Boolean { write(entries.sortedByDescending { it.date }.take(MAX_ENTRIES)); return true }

    @Synchronized
    fun clear() {
        generation++
        file.delete()
    }

    @Synchronized
    fun prune() {
        val entries = read()
        val kept = pruned(entries)
        if (kept.size != entries.size) write(kept)
    }

    fun pruned(entries: List<AIHistoryEntry>, now: Double = nowSeconds(), retention: Retention = this.retention): List<AIHistoryEntry> =
        Companion.pruned(entries, now, retention)

    private fun read(): List<AIHistoryEntry> {
        if (!file.exists()) return emptyList()
        return runCatching { AiJson.decodeFromString(AIHistoryEntry.listSerializer, file.readText()) }.getOrDefault(emptyList())
    }

    private fun write(entries: List<AIHistoryEntry>) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(AiJson.encodeToString(AIHistoryEntry.listSerializer, entries))
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }

    companion object {
        const val MAX_ENTRIES = 1000
        const val ENABLED_KEY = "history.enabled"
        const val RETENTION_KEY = "history.retentionDays"
        const val FILE_NAME = "ai-history.json"

        /** 超过保留时间的删掉，最多留 1,000 条（满了先删最早的）。 */
        fun pruned(entries: List<AIHistoryEntry>, now: Double, retention: Retention): List<AIHistoryEntry> {
            var kept = entries
            if (retention != Retention.FOREVER) {
                val cutoff = now - retention.days * 86_400.0
                kept = kept.filter { it.date >= cutoff }
            }
            return kept.sortedByDescending { it.date }.take(MAX_ENTRIES)
        }
    }
}
