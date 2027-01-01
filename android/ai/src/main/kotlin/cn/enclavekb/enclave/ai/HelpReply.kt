package cn.enclavekb.enclave.ai

/**
 * AI 帮回（iOS HelpReply）：复制了对方的话，用当前的润色风格写一条回复，走润色接口（主接口）。
 * 不联网；只发对方的话、润色风格的要求、识意框里的要求和输入框里自己打的字。
 */
object HelpReply {
    fun messages(message: String, style: StylePreset?, meaning: String = "", request: String = ""): List<ChatMessage> {
        val m = meaning.trim()
        val r = request.trim()
        val rule = style?.prompt?.trim().orEmpty()
        var prompt = Prompts.text("reply.message", "message" to message)
        prompt += if (rule.isEmpty()) Prompts.text("reply.noStyle") else Prompts.text("reply.style", "rule" to rule)
        if (m.isNotEmpty()) prompt += Prompts.text("reply.meaning", "meaning" to m)
        if (r.isNotEmpty()) prompt += Prompts.text("reply.request", "request" to r)
        return listOf(ChatMessage.system(Prompts.text("reply.system")), ChatMessage.user(prompt))
    }

    private val numbering = Regex("""^(【\s*\d*\s*】?|\d+[.、．)）]\s)""")
    private val stylePrefix = Regex("""^(风格)?「[^」]{1,8}」[：:]\s*""")

    /** 去掉模型偶尔加的「【1】」、引号、「风格「x」：」前缀。写到一半也能用。 */
    fun single(raw: String): String {
        var text = raw.replace("\r\n", "\n").trim()
        numbering.find(text)?.let { text = text.removeRange(it.range) }
        return clean(text)
    }

    private fun clean(part: String): String {
        var text = part.trim()
        stylePrefix.find(text)?.let { text = text.removeRange(it.range) }
        val pairs = listOf('“' to '”', '"' to '"', '「' to '」', '『' to '』')
        for ((open, close) in pairs) {
            if (text.length > 2 && text.first() == open && text.last() == close) text = text.substring(1, text.length - 1)
        }
        return text.trim()
    }

    private val email = Regex("""^[A-Za-z0-9_.+-]+@[A-Za-z0-9-]+(\.[A-Za-z0-9-]+)+$""")
    private val code = Regex("""^[A-Za-z0-9\-_ /#]+$""")

    /** 剪贴板里这段适不适合帮回：单号、链接、纯数字、邮箱这类不出。 */
    fun suits(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.length < 2 || trimmed.length > 1000) return false
        val lower = trimmed.lowercase()
        if (lower.startsWith("http://") || lower.startsWith("https://") || lower.startsWith("www.")) return false
        if (email.matches(trimmed)) return false
        if (code.matches(trimmed) && trimmed.any { it.isDigit() }) return false
        if (trimmed.all { it.isDigit() || it.isWhitespace() || !it.isLetter() }) return false
        return true
    }
}

/**
 * 「待回的复制」（iOS HelpCopy）：键盘看到剪贴板换了新内容。复制后 1 分钟内、还没帮回过、适合帮回，润色键就亮成帮回。
 * 安卓上键盘能收到复制事件（OnPrimaryClipChangedListener），复制时间就是那一刻。
 */
data class HelpCopy(
    /** 第几次复制（键盘自己数）。 */
    val count: Int,
    /** 复制时间（毫秒）。 */
    val seen: Long,
    /**
     * 复制的内容。安卓上复制时不读内容（合规：只记时间和次数），是 null；点帮回时才读剪贴板。
     * 没读过内容时按「适合帮回」算（帮回键照样弹出）。
     */
    val text: String? = null,
    /** 帮回过、键盘自己复制的：不再算待回。 */
    val used: Boolean = false,
    /** 有了这份复制以后输入框里打过字。 */
    val typed: Boolean = false,
) {
    val suits: Boolean get() = text?.let(HelpReply::suits) ?: true

    fun pending(now: Long = System.currentTimeMillis()): Boolean = !used && suits && now - seen in 0 until WINDOW_MS

    val expires: Long get() = seen + WINDOW_MS

    companion object {
        const val WINDOW_MS = 60_000L
    }
}

/**
 * 帮回开始前的等待（iOS HelpWait）：开新的一句、识意框空着时先等 1.5 秒，绿色笔刷从左往右扫开，到头开始帮回；
 * 中途点识意框就停下，等用户写要求。
 */
data class HelpWait(
    val message: String,
    val startedAt: Long,
    val interruptedAt: Long? = null,
) {
    val interrupted: Boolean get() = interruptedAt != null

    val interruptProgress: Double? get() = interruptedAt?.let { progress((it - startedAt) / 1000.0) }

    companion object {
        const val DURATION_MS = 1500L

        /** 要不要先等：开新的一句、识意框空着才等。 */
        fun waitsBeforeReply(again: Boolean, request: String) = !again && request.isBlank()

        /** 再点帮回回哪句：回答卡展开、卡上是帮回写的一版、又没有新的待回复制时，用这一版记下的原话。 */
        fun againSource(expanded: Boolean, pending: Boolean, current: EditSession.ReplySource?): EditSession.ReplySource? =
            if (expanded && !pending) current else null

        /** 笔刷前沿走到哪儿（0…1），cubic-bezier(.3,.45,.6,.92)。 */
        fun progress(elapsedSeconds: Double): Double {
            val x = (elapsedSeconds / (DURATION_MS / 1000.0)).coerceIn(0.0, 1.0)
            return CubicBezier.BRUSH.value(x)
        }
    }
}

/** CSS 那种 cubic-bezier(x1, y1, x2, y2)：给时间比例（0…1）求进度。 */
data class CubicBezier(val x1: Double, val y1: Double, val x2: Double, val y2: Double) {
    fun value(at: Double): Double {
        val x = at.coerceIn(0.0, 1.0)
        if (x == 0.0 || x == 1.0) return x
        var lo = 0.0
        var hi = 1.0
        repeat(40) {
            val t = (lo + hi) / 2
            if (point(t, x1, x2) < x) lo = t else hi = t
        }
        return point((lo + hi) / 2, y1, y2)
    }

    private fun point(t: Double, a: Double, b: Double): Double {
        val u = 1 - t
        return 3 * u * u * t * a + 3 * u * t * t * b + t * t * t
    }

    companion object {
        val BRUSH = CubicBezier(0.3, 0.45, 0.6, 0.92)
        /** 打断后往回收 70。 */
        val RETRACT = CubicBezier(0.3, 0.0, 0.2, 1.0)
        /** 到位时整卡闪光退下去。 */
        val FLASH_OUT = CubicBezier(0.2, 0.7, 0.3, 1.0)
        val EASE_IN_OUT = CubicBezier(0.42, 0.0, 0.58, 1.0)
    }
}
