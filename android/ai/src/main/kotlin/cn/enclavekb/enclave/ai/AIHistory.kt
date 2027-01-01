package cn.enclavekb.enclave.ai

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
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

    /** 同一条里，这份比另一份新：版本更多，或最后一步更晚。 */
    fun isLater(than: AIHistoryEntry): Boolean {
        if (versions.size != than.versions.size) return versions.size > than.versions.size
        return (endDate ?: return false) > (than.endDate ?: return false)
    }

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
        set(value) {
            store.putBoolean(ENABLED_KEY, value)
            // 关掉以后再打开，也不补关掉之前漏的。
            if (!value) store.putString(UNRECORDED_KEY, null)
        }

    var retention: Retention
        get() = store.getString(RETENTION_KEY)?.toIntOrNull()?.let { d -> Retention.entries.firstOrNull { it.days == d } } ?: Retention.MONTH
        set(value) = store.putString(RETENTION_KEY, value.days.toString())

    /** 新的在前。读不出来时只给列表空值，要写的地方不能拿它覆盖原文件（见 [read]）。 */
    @Synchronized
    fun load(): List<AIHistoryEntry> = read().orEmpty()

    // 清空前交给后台的写入，即使在清空后才拿到锁也不能落盘。
    private val generation = AtomicLong()

    /** 单删过的编号：排着队的写入、键盘里还留着的那张卡都不能再把它写回来。 */
    private val revoked = ConcurrentHashMap.newKeySet<String>()

    fun isRevoked(id: String?): Boolean = id != null && id in revoked

    /** 单删时原文件读不出或写不进，只记编号，下次写成时一起去掉（iOS history.pendingDeleteIDs）。 */
    private var pendingDeletes: Set<String>
        get() = store.getString(PENDING_DELETES_KEY)?.split('\n')?.toSet().orEmpty()
        set(value) {
            if (value != pendingDeletes) store.putString(PENDING_DELETES_KEY, value.takeIf { it.isNotEmpty() }?.joinToString("\n"))
        }

    /**
     * 排队写历史要用的一次凭证，不等文件锁（主线程调）。补写时先拿凭证、再读存着的会话，中间清空过就不写。
     * 返回的函数在后台跑，返回 true 表示这一次有结果了、不用再补（写成了，或已经关掉记录、清空、删掉）。
     */
    fun ticket(allowed: () -> Boolean = { true }): (EditSession, Boolean) -> Boolean {
        val queuedAt = generation.get()
        val enabled = isEnabled
        return { session, recovering ->
            synchronized(this) {
                if (!enabled || queuedAt != generation.get() || !allowed()) true
                else AIHistoryEntry.of(session)?.let { record(it, recovering, allowed) } ?: true
            }
        }
    }

    fun pendingWrite(session: EditSession): () -> Boolean = ticket().let { write -> { write(session, false) } }

    /** 键盘每存一次会话调一次：同一轮更新原来那条，新的一轮加在最前。关着记录时不写。 */
    fun record(session: EditSession) {
        AIHistoryEntry.of(session)?.let { record(it) }
    }

    /** 返回 false 只有一种情况：这次没写成，之后要补。[recovering]：补写，历史里已经有更新的一份就不动。 */
    @Synchronized
    fun record(entry: AIHistoryEntry, recovering: Boolean = false, allowed: () -> Boolean = { true }): Boolean {
        if (!isEnabled || isRevoked(entry.id)) return true
        val entries = read()?.toMutableList() ?: return false
        val index = entries.indexOfFirst { it.id == entry.id }
        if (index >= 0) {
            if (recovering && (entries[index] == entry || entries[index].isLater(entry))) return true
            entries[index] = entry
        } else {
            entries.add(0, entry)
        }
        return write(pruned(entries), allowed)
    }

    enum class Deletion { DONE, REMAINS, UNKNOWN }

    @Synchronized
    fun delete(id: String): Deletion {
        val entries = read()
        if (entries == null) {
            // 仍按 #347 留待处理，不能把隐藏的记录当作已经落盘删除。
            revoked.add(id)
            pendingDeletes = pendingDeletes + id
            return Deletion.UNKNOWN
        }
        if (write(entries.filterNot { it.id == id })) {
            revoked.add(id)
            return Deletion.DONE
        }
        return if (read()?.any { it.id == id } == true) Deletion.REMAINS else Deletion.UNKNOWN
    }

    /** 恢复备份后整份写回。现在的历史读不出来时不动它，返回 false。 */
    @Synchronized
    fun replaceAll(entries: List<AIHistoryEntry>): Boolean {
        if (read() == null) return false
        if (!write(entries.sortedByDescending { it.date }.take(MAX_ENTRIES))) return false
        revoked.removeAll(entries.map { it.id }.toSet())
        return true
    }

    @Synchronized
    fun clear(): Deletion {
        generation.incrementAndGet()
        temporary.delete()
        // 路径不可读不能当作文件不存在。删除失败仍尝试原子写空历史。
        if (file.delete() || Files.notExists(file.toPath()) || write(emptyList())) {
            pendingDeletes = emptySet()
            return Deletion.DONE
        }
        return if (read()?.isNotEmpty() == true) Deletion.REMAINS else Deletion.UNKNOWN
    }

    @Synchronized
    fun prune() {
        val entries = read() ?: return
        val kept = pruned(entries)
        if (kept.size != entries.size || pendingDeletes.isNotEmpty()) write(kept)
    }

    fun pruned(entries: List<AIHistoryEntry>, now: Double = nowSeconds(), retention: Retention = this.retention): List<AIHistoryEntry> =
        Companion.pruned(entries, now, retention)

    private val temporary get() = File(file.parentFile, file.name + ".tmp")

    /**
     * 只有文件不存在（或是空的，里面本来就没有记录）才从空库开始。读不出、解析不了返回 null：
     * 原文件留着，这时谁都不能写，不然一条新记录就把以前的全盖掉了。
     */
    private fun read(): List<AIHistoryEntry>? {
        if (Files.notExists(file.toPath())) return emptyList()
        return runCatching {
            val text = file.readText()
            val entries = if (text.isEmpty()) emptyList() else AiJson.decodeFromString(AIHistoryEntry.listSerializer, text)
            val deleted = pendingDeletes
            if (deleted.isEmpty()) entries else entries.filter { it.id !in deleted }
        }.getOrNull()
    }

    /** 先写临时文件、落盘，再一步换过去：中途断掉时原来那份还是完整的。 */
    private fun write(entries: List<AIHistoryEntry>, allowed: () -> Boolean = { true }): Boolean = runCatching {
        file.parentFile?.mkdirs()
        FileOutputStream(temporary).use {
            it.write(AiJson.encodeToString(AIHistoryEntry.listSerializer, entries).toByteArray())
            it.fd.sync()
        }
        if (!allowed()) {
            temporary.delete()
            return true
        }
        Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        pendingDeletes = emptySet()
    }.onFailure { temporary.delete() }.isSuccess

    companion object {
        const val MAX_ENTRIES = 1000
        const val ENABLED_KEY = "history.enabled"
        const val RETENTION_KEY = "history.retentionDays"
        const val FILE_NAME = "ai-history.json"
        private const val PENDING_DELETES_KEY = "history.pendingDeleteIDs"
        /** 已存下、还没写进历史的那一次会话（[SessionStore]）。 */
        internal const val UNRECORDED_KEY = "ai.session.unrecorded"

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
