package cn.enclavekb.enclave.ai

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** 现在的时间，秒（和 iOS JSON 里 secondsSince1970 一样）。 */
fun nowSeconds(): Double = System.currentTimeMillis() / 1000.0

/**
 * 一次编辑会话（iOS EditSession）：从一段原话或一句「帮我写」开始，之后每一轮生成一个新版本。
 * 存在本机，键盘进程被系统回收后还能接着用。字段名照 iOS；时间按 1970 年起的秒存。
 */
@Serializable
data class EditSession(
    val mode: Mode,
    /** 润色模式：用户最初的原话。帮我写模式：第一句要求。 */
    val original: String,
    val versions: List<String> = emptyList(),
    val currentIndex: Int = 0,
    /** 帮我写模式的多轮对话（不含 system）。 */
    val conversation: List<ChatMessage> = emptyList(),
    val editedVersions: List<Int>? = null,
    val askVersions: List<Int>? = null,
    val answerVersions: List<Int>? = null,
    val askSources: Map<String, AskSource>? = null,
    val replySources: Map<String, ReplySource>? = null,
    val searchedVersions: Map<String, String>? = null,
    val historyID: String? = newId(),
    val startedAt: Double? = nowSeconds(),
    val versionInfo: Map<String, VersionInfo>? = null,
    val usedVersions: Map<String, String>? = null,
    val usedTimes: Map<String, Double>? = null,
    val copiedVersions: List<String>? = null,
) {
    @Serializable
    enum class Mode { @SerialName("polish") POLISH, @SerialName("write") WRITE }

    @Serializable
    data class VersionInfo(
        val style: String? = null,
        val provider: String? = null,
        val at: Double? = null,
        val source: String? = null,
        val ms: Int? = null,
        val editedFrom: Int? = null,
        val searchAt: Double? = null,
        val searchAuto: Boolean? = null,
    )

    /** VersionInfo.source 的取值。 */
    object Source {
        const val POLISH = "polish"
        const val WRITE = "write"
        const val ASK = "ask"
        const val REDO = "redo"
        const val EDIT = "edit"
        const val REPLY = "reply"
    }

    /** 帮回的一版回的是哪句话。request：识意框里的要求；meaning：输入框里自己打的字。 */
    @Serializable
    data class ReplySource(val message: String, val request: String? = null, val meaning: String? = null)

    @Serializable
    data class AskSource(val question: String, val context: String)

    private val key: String get() = currentIndex.toString()

    val current: String? get() = versions.getOrNull(currentIndex)
    val currentReplySource: ReplySource? get() = replySources?.get(key)
    val currentUsed get() = usedVersions?.containsKey(key) == true || key in copiedVersions.orEmpty()
    fun markCopied() = if (key in copiedVersions.orEmpty()) this
        else copy(copiedVersions = copiedVersions.orEmpty() + key)

    val currentIsReply: Boolean get() = currentReplySource != null
    val currentIsEdited: Boolean get() = editedVersions?.contains(currentIndex) == true
    val currentIsAnswer: Boolean get() = answerVersions?.contains(currentIndex) == true
    val currentIsAsk: Boolean get() = askVersions?.contains(currentIndex) == true
    val currentAskSource: AskSource? get() = askSources?.get(key)
    val currentSearchedBy: String? get() = searchedVersions?.get(key)

    fun markReply(source: ReplySource) = copy(replySources = (replySources.orEmpty() + (key to source)))

    fun noteCurrent(
        style: String?,
        provider: String?,
        source: String? = null,
        ms: Int? = null,
        searchAt: Double? = null,
        searchAuto: Boolean? = null,
        at: Double = nowSeconds(),
    ) = copy(versionInfo = versionInfo.orEmpty() + (key to VersionInfo(style, provider, at, source, ms, null, searchAt, searchAuto)))

    fun noteEdit(from: Int, at: Double = nowSeconds()) =
        copy(versionInfo = versionInfo.orEmpty() + (key to VersionInfo(at = at, source = Source.EDIT, editedFrom = from)))

    /** 正在显示的这版替换或插入进了输入框；撤销时 use 传 null。 */
    fun markCurrentUsed(use: String?, at: Double = nowSeconds()): EditSession {
        val used = usedVersions.orEmpty().toMutableMap()
        val times = usedTimes.orEmpty().toMutableMap()
        if (use == null) {
            used.remove(key)
            times.remove(key)
        } else {
            used[key] = use
            times[key] = at
        }
        return copy(usedVersions = used, usedTimes = times)
    }

    /** 「使用联网查询」的结果替换正在显示的这条回答，不另开一页。 */
    fun replaceCurrentAnswer(version: String, searchedBy: String): EditSession {
        if (currentIndex !in versions.indices) return this
        return copy(
            versions = versions.toMutableList().also { it[currentIndex] = version },
            editedVersions = editedVersions?.filter { it != currentIndex },
            searchedVersions = searchedVersions.orEmpty() + (key to searchedBy),
            replySources = replySources?.minus(key),
            copiedVersions = copiedVersions?.minus(key),
        )
    }

    fun markSearched(by: String) = copy(searchedVersions = searchedVersions.orEmpty() + (key to by))

    fun append(version: String, edited: Boolean = false): EditSession {
        val list = versions + version
        val index = list.size - 1
        return copy(versions = list, currentIndex = index, editedVersions = if (edited) editedVersions.orEmpty() + index else editedVersions)
    }

    /** 「识意」的结果：replacingLast 时顶掉最后一版（同一句换了方式重做），否则接在后面。 */
    fun appendAsk(version: String, answer: Boolean, replacingLast: Boolean, source: AskSource? = null): EditSession {
        var s = this
        if (replacingLast && versions.isNotEmpty()) {
            val last = versions.size - 1
            val lastKey = last.toString()
            s = s.copy(
                versions = versions.toMutableList().also { it[last] = version },
                editedVersions = editedVersions?.filter { it != last },
                answerVersions = answerVersions?.filter { it != last },
                searchedVersions = searchedVersions?.minus(lastKey),
                replySources = replySources?.minus(lastKey),
                copiedVersions = copiedVersions?.minus(lastKey),
                currentIndex = last,
            )
        } else {
            s = s.copy(versions = versions + version, currentIndex = versions.size)
        }
        val index = s.currentIndex
        if (s.askVersions.orEmpty().none { it == index }) s = s.copy(askVersions = s.askVersions.orEmpty() + index)
        if (answer) s = s.copy(answerVersions = s.answerVersions.orEmpty() + index)
        if (source != null) s = s.copy(askSources = s.askSources.orEmpty() + (index.toString() to source))
        return s
    }

    fun select(index: Int): EditSession = if (index in versions.indices) copy(currentIndex = index) else this

    /** 输入框里的文字是否还是这次会话的内容：包含原话或任一版本。 */
    fun belongs(fieldText: String): Boolean {
        val text = fieldText.trim()
        if (text.isEmpty()) return true
        return (listOf(original) + versions).any { piece -> piece.trim().let { it.isNotEmpty() && it in text } }
    }

    /** 再润色、再问的时候，输入框里的字还算不算这次会话（比 belongs 宽：轻改过的也算）。 */
    fun continues(fieldText: String): Boolean {
        if (belongs(fieldText)) return true
        val text = letters(fieldText)
        if (text.codePointCount(0, text.length) < FUZZY_MIN_LENGTH) return false
        return (listOf(original) + versions).any { raw ->
            val piece = letters(raw)
            piece.codePointCount(0, piece.length) >= FUZZY_MIN_LENGTH && (piece in text || text in piece || nearlySame(text, piece))
        }
    }

    companion object {
        const val FUZZY_MIN_LENGTH = 8

        /** 只有重写或回最近那一句才沿用原会话。空输入框本身不能决定两次帮回是否属于同一条历史。 */
        fun forReply(message: String, original: String, current: EditSession?, again: Boolean): EditSession {
            if (current != null) {
                val last = current.replySources?.maxByOrNull { it.key.toIntOrNull() ?: -1 }?.value
                if (again || last?.message == message) return current
            }
            return EditSession(Mode.POLISH, original)
        }

        /** 只留字母、汉字和数字，英文转小写。 */
        fun letters(text: String): String {
            val sb = StringBuilder()
            text.lowercase().codePoints().forEach { if (Character.isLetterOrDigit(it)) sb.appendCodePoint(it) }
            return sb.toString()
        }

        /** 两段（已经 letters 过的）字只差几个字：编辑距离不超过较长那段的 1/5。 */
        fun nearlySame(a: String, b: String): Boolean {
            val x = a.codePoints().toArray()
            val y = b.codePoints().toArray()
            val limit = maxOf(x.size, y.size) / 5
            if (limit <= 0 || kotlin.math.abs(x.size - y.size) > limit || x.size.toLong() * y.size > 1_000_000) return false
            var previous = IntArray(y.size + 1) { it }
            var current = IntArray(y.size + 1)
            for (i in 1..x.size) {
                current[0] = i
                var rowMin = i
                for (j in 1..y.size) {
                    val cost = if (x[i - 1] == y[j - 1]) 0 else 1
                    current[j] = minOf(previous[j] + 1, current[j - 1] + 1, previous[j - 1] + cost)
                    rowMin = minOf(rowMin, current[j])
                }
                if (rowMin > limit) return false
                val t = previous; previous = current; current = t
            }
            return previous[y.size] <= limit
        }

        fun decode(text: String?): EditSession? =
            text?.let { runCatching { AiJson.decodeFromString(serializer(), it) }.getOrNull() }

        fun encode(session: EditSession): String = AiJson.encodeToString(serializer(), session)
    }
}

/** 解析输入框里的「内容 // 要求」：取最后一个不属于网址（前面不是 ":"）的 "//"。 */
object CommandParser {
    data class Command(val content: String, val instruction: String)

    fun parse(text: String): Command {
        var end = text.length
        while (true) {
            val at = text.lastIndexOf("//", end - 2)
            if (at < 0 || end < 2) break
            val isURL = at > 0 && text[at - 1] == ':'
            if (!isURL) return Command(text.substring(0, at).trim(), text.substring(at + 2).trim())
            end = at
        }
        return Command(text.trim(), "")
    }
}
