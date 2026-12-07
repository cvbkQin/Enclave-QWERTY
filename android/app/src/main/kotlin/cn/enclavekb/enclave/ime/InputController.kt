package cn.enclavekb.enclave.ime

import cn.enclavekb.enclave.engine.RimeSession

/** 键盘上的一次操作。 */
sealed interface KeyAction {
    data class Letter(val char: Char) : KeyAction
    data object Backspace : KeyAction
    data object Space : KeyAction
    data object Enter : KeyAction
    /** 逗号、句号：中文模式下是「，」「。」，英文模式下是「,」「.」。 */
    data class Punct(val chinese: String, val english: String) : KeyAction
    data class Candidate(val index: Int) : KeyAction
    /** 切到英文前，把正在拼的原样上屏。 */
    data object CommitRaw : KeyAction
    /** 换输入框、收起键盘：丢掉正在拼的。 */
    data object Reset : KeyAction
    /** 九宫格：数字、分词符、选定的拼音字母原样交给引擎（07-4）。 */
    data class Raw(val char: Char) : KeyAction
    /** 换方案：九宫格（enclave_t9）或全键盘（enclave），正在拼的丢掉（07-4）。 */
    data class Schema(val nineKey: Boolean) : KeyAction
    /** 按新的原始输入重打一遍，再把分段选过的词按顺序选回来（九宫格选拼音、全键盘换切法，07-4）。 */
    data class Replace(val raw: String, val keep: List<String> = emptyList()) : KeyAction
    /** 「重输」：清掉正在拼的，不上屏（07-4）。 */
    data object ClearComposition : KeyAction
    /** 展开整页候选：多取一些候选（07-4）。 */
    data object MoreCandidates : KeyAction
}

/** 编辑框要做、但引擎不管的事。 */
enum class Passthrough { NONE, DELETE, ENTER }

/** 一次操作的结果：要上屏的文字、引擎不管要交给编辑框的键、拼音串和候选。 */
data class InputOutput(
    val commit: String? = null,
    val passthrough: Passthrough = Passthrough.NONE,
    val preedit: String = "",
    val candidates: List<String> = emptyList(),
    /** 原始按键串（九宫格是数字和选过的拼音字母，07-4 的拼音栏用）。 */
    val raw: String = "",
    /** 九宫格分段选过的词：enclave_t9_state.lua 写的「结束位置<Tab>文字」，一行一个（07-4）。 */
    val selected: String = "",
) {
    val isComposing: Boolean get() = preedit.isNotEmpty() || candidates.isNotEmpty()
}

/**
 * 中文模式下的输入逻辑：把键盘操作翻成 librime 的调用。不碰界面和 InputConnection，
 * 只在引擎线程上调用（librime 不是线程安全的）。英文模式不经过这里。
 *
 * session 返回 null 表示引擎没准备好（词库没部署等），这时字母原样上屏。
 */
class InputController(private val session: () -> RimeSession?) {
    private companion object {
        const val NINE_KEY_SCHEMA = "enclave_t9"
        const val QWERTY_SCHEMA = "enclave"
    }

    /** 每次按键只取候选栏第一屏，和 iOS 一样，取得越多引擎查得越深。 */
    var candidateLimit = 30

    /** 整页候选最多取这么多（和 iOS 的 candidateLimit 一样）。 */
    var expandedLimit = 200

    private var composing = false

    /** 现在是九宫格方案（07-4）：回车上屏拼写栏的拼音，不是数字。 */
    private var nineKey = false
    /** 方案切到了哪个会话上：引擎重启、会话重建后要再切一次。 */
    private var schemaSession: RimeSession? = null

    fun handle(action: KeyAction): InputOutput {
        val wantNine = if (action is KeyAction.Schema) action.nineKey else nineKey
        val s = session()
        if (s == null) {
            composing = false
            nineKey = wantNine
            return passthroughOnly(action)
        }
        if (schemaSession !== s || wantNine != nineKey) {
            // 新会话默认是全键盘方案；只有要九宫格、或从九宫格切回来时才换。
            if (wantNine || (schemaSession === s && nineKey)) {
                s.clear()
                s.selectSchema(if (wantNine) NINE_KEY_SCHEMA else QWERTY_SCHEMA)
                s.setOption("ascii_mode", false)
                composing = false
            }
            schemaSession = s
            nineKey = wantNine
        }
        return when (action) {
            is KeyAction.Letter -> {
                val code = X11Keys.letter(action.char)
                val handled = code != null && s.processKey(code)
                val out = refresh(s)
                // 引擎不接的键（比如没在拼的时候的大写字母）原样上屏。
                if (!handled && !out.isComposing) out.copy(commit = (out.commit ?: "") + action.char) else out
            }
            KeyAction.Backspace ->
                if (composing) { s.processKey(X11Keys.BACKSPACE); refresh(s) }
                else InputOutput(passthrough = Passthrough.DELETE)
            KeyAction.Space ->
                if (composing) selectFirst(s) else InputOutput(commit = " ")
            KeyAction.Enter ->
                // 拼着的时候回车：拼音字母原样上屏（和系统拼音一样）。
                if (composing) commitRaw(s) else InputOutput(passthrough = Passthrough.ENTER)
            is KeyAction.Punct -> {
                var commit = ""
                if (composing) {
                    val first = selectFirst(s)
                    commit += first.commit.orEmpty()
                    // 选第一个候选后还剩没拼完的（分段选词），剩下的原样上屏。
                    if (first.isComposing) commit += commitRaw(s).commit.orEmpty()
                }
                InputOutput(commit = commit + action.chinese)
            }
            is KeyAction.Candidate -> {
                if (!composing) return InputOutput()
                s.selectCandidate(action.index)
                refresh(s)
            }
            KeyAction.CommitRaw -> if (composing) commitRaw(s) else InputOutput()
            KeyAction.Reset -> { s.clear(); composing = false; InputOutput() }
            is KeyAction.Raw -> {
                s.processKey(action.char.code)
                refresh(s)
            }
            is KeyAction.Schema -> InputOutput()
            is KeyAction.Replace -> replace(s, action)
            KeyAction.ClearComposition -> { s.clear(); composing = false; InputOutput() }
            KeyAction.MoreCandidates -> if (composing) refresh(s, expandedLimit) else InputOutput()
        }
    }

    private fun replace(s: RimeSession, action: KeyAction.Replace): InputOutput {
        s.clear()
        for (c in action.raw) s.processKey(c.code)
        var out = refresh(s)
        for (word in action.keep) {
            val index = s.candidates(0, expandedLimit).indexOf(word)
            if (index < 0) break
            s.selectCandidate(index)
            out = refresh(s)
        }
        return out
    }

    private fun selectFirst(s: RimeSession): InputOutput {
        if (!s.processKey(X11Keys.SPACE)) s.selectCandidate(0)
        return refresh(s)
    }

    private fun commitRaw(s: RimeSession): InputOutput {
        // 九宫格的原始输入是数字：上屏拼写栏里的拼音（和 iOS 一样）。
        val raw = if (nineKey) s.preedit().orEmpty().filter { it != ' ' && it != '\'' } else s.input().orEmpty()
        s.clear()
        composing = false
        return InputOutput(commit = raw.ifEmpty { null })
    }

    private fun refresh(s: RimeSession, limit: Int = candidateLimit): InputOutput {
        val commit = s.commit()
        val preedit = s.preedit().orEmpty()
        val raw = s.input().orEmpty()
        val candidates = if (preedit.isEmpty() && raw.isEmpty()) emptyList() else s.candidates(0, limit)
        val selected = if (nineKey && raw.isNotEmpty()) s.property("enclave_selected").orEmpty() else ""
        val out = InputOutput(commit = commit, preedit = preedit, candidates = candidates, raw = raw, selected = selected)
        composing = out.isComposing
        return out
    }

    private fun passthroughOnly(action: KeyAction): InputOutput = when (action) {
        is KeyAction.Letter -> InputOutput(commit = action.char.toString())
        KeyAction.Backspace -> InputOutput(passthrough = Passthrough.DELETE)
        KeyAction.Space -> InputOutput(commit = " ")
        KeyAction.Enter -> InputOutput(passthrough = Passthrough.ENTER)
        is KeyAction.Punct -> InputOutput(commit = action.chinese)
        is KeyAction.Raw -> InputOutput(commit = action.char.toString())
        else -> InputOutput()
    }
}
