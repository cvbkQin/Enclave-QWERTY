package cn.enclavekb.enclave.ai

import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * 提示词（iOS Shared/Prompts.swift）。文字在资源文件 `prompts.txt` 里（从 iOS 原样拷来，文件头注明了来源），这里只负责拼。
 */
object Prompts {
    /** prompts.txt 的各段。 */
    val sections: Map<String, String> by lazy {
        val text = Prompts::class.java.getResourceAsStream("prompts.txt")!!.bufferedReader(Charsets.UTF_8).use { it.readText() }
        parse(text)
    }

    internal fun parse(text: String): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        var name: String? = null
        val lines = ArrayList<String>()
        fun flush() {
            val key = name ?: return
            var body = lines.joinToString("\n")
            // 段末紧挨下一段的那一个空行是分隔。
            if (body.endsWith("\n")) body = body.dropLast(1)
            result[key] = body
        }
        val header = Regex("^=== (.+) ===$")
        for (line in text.split("\n")) {
            val match = header.matchEntire(line)
            if (match != null) {
                flush()
                name = match.groupValues[1]
                lines.clear()
            } else if (name != null) {
                lines.add(line)
            }
        }
        flush()
        return result
    }

    fun text(name: String, vararg values: Pair<String, String>): String {
        var text = sections[name] ?: error("prompts.txt 里没有「$name」")
        for ((key, value) in values) text = text.replace("{{$key}}", value)
        return text
    }

    fun system(style: StylePreset?): String {
        var text = text("system")
        if (style != null && style.prompt.isNotEmpty()) text += "\n${style.prompt}"
        return text
    }

    fun polish(content: String, style: StylePreset?): List<ChatMessage> {
        // 风格只放在系统提示末尾时常被下面的整理规则盖过，所以在原文前面再单独强调一次。
        val styleBlock = if (style != null && style.prompt.isNotEmpty()) text("polish.style", "style" to style.prompt) else ""
        return listOf(
            ChatMessage.system(system(style)),
            ChatMessage.user(text("polish", "styleBlock" to styleBlock, "content" to content)),
        )
    }

    fun revise(original: String, current: String, instruction: String, style: StylePreset?): List<ChatMessage> {
        var prompt = ""
        if (original != current) prompt += text("revise.original", "original" to original)
        prompt += text("revise", "current" to current, "instruction" to instruction)
        requestStyleBlock(style)?.let { prompt += "\n" + it }
        return listOf(ChatMessage.system(system(style)), ChatMessage.user(prompt))
    }

    fun writeSystem(style: StylePreset?): ChatMessage = ChatMessage.system(system(style) + "\n" + text("write.system"))

    /** 帮我写：最后一条要求后面附上本次风格。会话里存的仍是用户的原话。 */
    fun write(conversation: List<ChatMessage>, style: StylePreset?): List<ChatMessage> {
        val messages = (listOf(writeSystem(style)) + conversation).toMutableList()
        val block = requestStyleBlock(style)
        if (block != null && messages.last().role == "user") {
            messages[messages.lastIndex] = messages.last().copy(content = messages.last().content + "\n\n" + block)
        }
        return messages
    }

    private fun requestStyleBlock(style: StylePreset?): String? {
        if (style == null || style.prompt.isEmpty()) return null
        return text("request.style", "name" to style.name, "prompt" to style.prompt)
    }

    /**
     * 「识意」：一句话，可能是修改要求，也可能是问题。让模型第一行先写「改写」或「问答」。参数同 iOS Prompts.ask。
     */
    fun ask(
        question: String,
        context: String,
        forceAnswer: Boolean?,
        search: Boolean = false,
        builtinSearch: Boolean = false,
        offline: Boolean = false,
        results: String? = null,
        answerStyle: StylePreset? = null,
        tendency: Int = 2,
        today: String = today(),
    ): List<ChatMessage> {
        val answerRule = answerStyle?.prompt?.trim()?.takeIf { it.isNotEmpty() } ?: text("ask.answerRule.default")
        var system = text("ask.system", "answerRule" to answerRule)
        system += when {
            results != null -> text("ask.results", "today" to today)
            search && tendency > 0 -> text("ask.search", "today" to today, "rules" to searchRules(tendency))
            builtinSearch -> text("ask.builtinSearch", "today" to today)
            offline -> text("ask.offline", "today" to today)
            else -> text("ask.today", "today" to today)
        }
        var prompt = ""
        if (context.isNotEmpty()) prompt += text("ask.context", "context" to context)
        prompt += text("ask.question", "question" to question)
        if (answerStyle != null && answerStyle.prompt.isNotBlank()) {
            prompt += text("ask.answerStyle", "name" to answerStyle.name, "prompt" to answerStyle.prompt)
        }
        if (results != null) {
            prompt += text("ask.resultsBlock", "results" to results)
            return listOf(ChatMessage.system(system), ChatMessage.user(prompt))
        }
        if (forceAnswer != null) prompt += text(if (forceAnswer) "ask.forceAnswer" else "ask.forceRewrite")
        return listOf(ChatMessage.system(system), ChatMessage.user(prompt))
    }

    /** 联网倾向第 1–4 档的规则：「联网的情况」逐档多一条。 */
    fun searchRules(tendency: Int): String {
        val cases = text("search.cases").split("\n").filter { it.isNotBlank() }
        val count = tendency.coerceIn(1, 4) + 1
        val list = cases.take(count).mapIndexed { i, c -> "${i + 1}. $c" }.joinToString("；")
        val ending = text(if (tendency >= 4) "search.endingAll" else "search.endingSome")
        return text("search.rules", "list" to list, "ending" to ending)
    }

    enum class SearchProbe { PENDING, SEARCH, NO }

    /** 识意输出开头是不是「联网」。还没写够两个字、看不出来时 PENDING。 */
    fun searchProbe(text: String, final: Boolean): SearchProbe {
        val trimmed = text.trim()
        val marker = "联网"
        if (trimmed.startsWith(marker)) return SearchProbe.SEARCH
        return if (marker.startsWith(trimmed) && !final) SearchProbe.PENDING else SearchProbe.NO
    }

    fun today(): String = LocalDate.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd"))

    data class AskSplit(val answer: Boolean, val body: String)

    /** 拆出「识意」输出第一行的类型。还没写完第一行时返回 null；final 时没写类型就当 fallback。 */
    fun splitAsk(text: String, final: Boolean, fallback: Boolean): AskSplit? {
        val trimmed = text.trim()
        val markers = listOf("改写" to false, "问答" to true, "回答" to true)
        val head = trimmed.take(8).trim { it in "【】[]「」:：*# " }
        for ((marker, answer) in markers) {
            if (!head.startsWith(marker)) continue
            val at = trimmed.indexOf(marker)
            if (at < 0) break
            val rest = trimmed.substring(at + marker.length).dropWhile { it in "】]」:：*# \n" }
            return AskSplit(answer, rest)
        }
        // 第一行已经写完（或够长）还不是类型：模型没按格式来，整段当正文。
        if (final || '\n' in trimmed || trimmed.length > 8) return AskSplit(fallback, trimmed)
        return null
    }

    /** 搜不到时交给模型的那句话。 */
    val searchFailedNote: String
        get() = L(text("search.failed.zh"), "(The web search failed or found nothing. Answer from what you know and say it may be out of date.)", "（検索に失敗したか結果がありません。手持ちの知識で答え、最新でない可能性を伝えてください。）")
}
