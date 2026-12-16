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
}

/** 编辑框要做、但引擎不管的事。 */
enum class Passthrough { NONE, DELETE, ENTER }

/** 一次操作的结果：要上屏的文字、引擎不管要交给编辑框的键、拼音串和候选。 */
data class InputOutput(
    val commit: String? = null,
    val passthrough: Passthrough = Passthrough.NONE,
    val preedit: String = "",
    val candidates: List<String> = emptyList(),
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
    /** 每次按键只取候选栏第一屏，和 iOS 一样，取得越多引擎查得越深。 */
    var candidateLimit = 30

    private var composing = false

    fun handle(action: KeyAction): InputOutput {
        val s = session()
        if (s == null) {
            composing = false
            return passthroughOnly(action)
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
        }
    }

    private fun selectFirst(s: RimeSession): InputOutput {
        if (!s.processKey(X11Keys.SPACE)) s.selectCandidate(0)
        return refresh(s)
    }

    private fun commitRaw(s: RimeSession): InputOutput {
        val raw = s.input().orEmpty()
        s.clear()
        composing = false
        return InputOutput(commit = raw.ifEmpty { null })
    }

    private fun refresh(s: RimeSession): InputOutput {
        val commit = s.commit()
        val preedit = s.preedit().orEmpty()
        val candidates = if (preedit.isEmpty() && s.input().isNullOrEmpty()) emptyList() else s.candidates(0, candidateLimit)
        val out = InputOutput(commit = commit, preedit = preedit, candidates = candidates)
        composing = out.isComposing
        return out
    }

    private fun passthroughOnly(action: KeyAction): InputOutput = when (action) {
        is KeyAction.Letter -> InputOutput(commit = action.char.toString())
        KeyAction.Backspace -> InputOutput(passthrough = Passthrough.DELETE)
        KeyAction.Space -> InputOutput(commit = " ")
        KeyAction.Enter -> InputOutput(passthrough = Passthrough.ENTER)
        is KeyAction.Punct -> InputOutput(commit = action.chinese)
        else -> InputOutput()
    }
}
