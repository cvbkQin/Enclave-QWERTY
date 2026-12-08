package cn.enclavekb.enclave.ime

import cn.enclavekb.enclave.engine.RimeSession
import cn.enclavekb.enclave.logic.correction.CorrectionMemory
import cn.enclavekb.enclave.logic.engine.CommittedCorrection
import cn.enclavekb.enclave.logic.engine.ComposingEngine
import cn.enclavekb.enclave.logic.engine.PendingCorrection
import cn.enclavekb.enclave.logic.predict.Predictor
import cn.enclavekb.enclave.logic.text.TraditionalChinese

/** 键盘上的一次操作。 */
sealed interface KeyAction {
    data class Letter(val char: Char) : KeyAction
    data object Backspace : KeyAction
    data object Space : KeyAction
    data object Enter : KeyAction
    /** 逗号、句号：中文模式下是「，」「。」，英文模式下是「,」「.」。 */
    data class Punct(val chinese: String, val english: String) : KeyAction
    /** 点候选栏第 index 个（在打拼音时是候选，没在打时是联想词）。 */
    data class Candidate(val index: Int) : KeyAction
    /** 切到英文前，把正在拼的原样上屏。 */
    data object CommitRaw : KeyAction
    /** 换输入框、收起键盘：丢掉正在拼的。 */
    data object Reset : KeyAction
    /** 数字页的数字和小数点（07-5）：全键盘打了 v 之后接上去出大写金额，别的时候先上屏首选再出这个字符。 */
    data class Number(val key: String) : KeyAction
    /** 候选栏滑到头、展开整页（07-5）：往后多取候选。 */
    data object LoadMoreCandidates : KeyAction
    /** 候选长按「删除」（07-5）：删掉用户词库里学到的这个词。 */
    data class DeleteCandidate(val index: Int) : KeyAction
    /** 九宫格在拼音栏里选了拼音（07-5）：整段换掉原始输入，分段选过的词保留。 */
    data class ReplaceInput(val raw: String, val keep: Int = -1) : KeyAction
    /** 收起联想（07-5）。 */
    data object DismissPredictions : KeyAction
    /** 九宫格：数字、分词符、选定的拼音字母原样交给引擎（07-4）。 */
    data class Raw(val char: Char) : KeyAction
    /** 换方案：九宫格（enclave_t9）或全键盘（enclave），正在拼的丢掉（07-4）。 */
    data class Schema(val nineKey: Boolean) : KeyAction
    /** 「重输」：清掉正在拼的，不上屏（07-4）。 */
    data object ClearComposition : KeyAction
    /** 粘贴剪贴板、点常用语（07-9）：正在拼的先上屏首选，再原样上屏这段文字（不转繁体）。 */
    data class Paste(val text: String) : KeyAction
}

/** 编辑框要做、但引擎不管的事。 */
enum class Passthrough { NONE, DELETE, ENTER }

/**
 * 一次操作的结果：要上屏的文字、引擎不管要交给编辑框的键、拼音串和候选。
 * deleteBefore：上屏前先删掉光标前这么多个字符（撤回纠错时删掉刚上屏的字）。
 * isPrediction：candidates 是联想词（没在打拼音）。correction：候选里插了纠正的词时，拼音行要列出它的读法。
 */
data class InputOutput(
    val commit: String? = null,
    val passthrough: Passthrough = Passthrough.NONE,
    val preedit: String = "",
    val candidates: List<String> = emptyList(),
    val deleteBefore: Int = 0,
    val isPrediction: Boolean = false,
    val correction: PendingCorrection? = null,
    /** 原始按键串（九宫格是数字和选过的拼音字母，07-4 的拼音栏用）。 */
    val raw: String = "",
    /** 九宫格分段选过的词：「结束位置<Tab>文字」，一行一个（07-4）。 */
    val selected: String = "",
) {
    val isComposing: Boolean get() = preedit.isNotEmpty() || (candidates.isNotEmpty() && !isPrediction)
}

/** 输入逻辑里键盘要的那几样（:logic），没有时（单元测试、数据没打进 APK）对应的功能不开。 */
class LogicHooks(
    val config: () -> ComposingEngine.Config = { ComposingEngine.Config() },
    val predictor: () -> Predictor? = { null },
    val traditional: () -> TraditionalChinese? = { null },
    val memory: () -> CorrectionMemory? = { null },
    /** 选了候选、要上屏之前（07-11）：记常用词上屏次数，带换行的常用语换回原文。返回真正上屏的文字。 */
    val chosen: (String) -> String = { it },
)

/**
 * 中文模式下的输入逻辑：把键盘操作翻成引擎调用。引擎外层（整句剩余排首位、纠错插候选、九宫格分段选词、emoji、
 * 日期、v + 数字）在 :logic 的 [ComposingEngine] 里，这里管联想、繁体、撤回纠错这些键盘层面的事。
 * 不碰界面和 InputConnection，只在引擎线程上调用（librime 不是线程安全的）。英文模式不经过这里。
 *
 * session 返回 null 表示引擎没准备好（词库没部署等），这时字母原样上屏（放在最后，可以写成 InputController { … }）。
 * probe 建纠错试打用的第二个会话。
 */
class InputController(
    probe: () -> RimeSession? = { null },
    private val hooks: LogicHooks = LogicHooks(),
    private val session: () -> RimeSession?,
) {
    companion object {
        const val NINE_KEY_SCHEMA = "enclave_t9"
        const val QWERTY_SCHEMA = "enclave"
    }

    /** 现在是九宫格方案（07-4）。纠错试打的会话也按这个选方案。 */
    @Volatile var nineKey = false
        private set
    /** 方案切到了哪个会话上：引擎重启、会话重建后要再切一次。 */
    private var schemaSession: RimeSession? = null

    /** 每次按键只取候选栏第一屏，和 iOS 一样，取得越多引擎查得越深（ComposingEngine 里也按这个数取）。 */
    var candidateLimit = ComposingEngine.FIRST_PAGE

    private var adapted: RimeSessionAdapter? = null
    val engine = ComposingEngine(
        session = {
            val s = session()
            if (s == null) null else adapted?.takeIf { it.session === s } ?: RimeSessionAdapter(s).also { adapted = it }
        },
        probeFactory = { probe()?.let(::RimeSessionAdapter) },
    )

    /** 联想词（没在打拼音时候选栏显示的）。 */
    private var predictions: List<String> = emptyList()
    /** 刚上屏的纠正词：紧接着按删除就撤回成原样的拼音。 */
    private var recentCorrection: CommittedCorrection? = null

    /** 键盘弹出时（引擎线程上）按设置刷新纠错、emoji 这些。 */
    fun reloadConfig() {
        engine.config = hooks.config().copy(nineKey = nineKey)
    }

    /** 新会话默认是全键盘方案；要九宫格、或从九宫格切回来时换方案（07-4）。 */
    private fun syncSchema(wantNine: Boolean) {
        val s = session() ?: run { nineKey = wantNine; return }
        if (schemaSession === s && wantNine == nineKey) return
        if (wantNine || (schemaSession === s && nineKey)) {
            engine.reset()
            s.selectSchema(if (wantNine) NINE_KEY_SCHEMA else QWERTY_SCHEMA)
            s.setOption("ascii_mode", false)
        }
        schemaSession = s
        if (wantNine != nineKey) {
            nineKey = wantNine
            engine.config = engine.config.copy(nineKey = wantNine)
        }
    }

    fun handle(action: KeyAction): InputOutput {
        syncSchema(if (action is KeyAction.Schema) action.nineKey else nineKey)
        if (action is KeyAction.Schema) return output()
        val undo = recentCorrection
        recentCorrection = null
        when (action) {
            KeyAction.LoadMoreCandidates -> { engine.loadMoreCandidates(); return output() }
            KeyAction.DismissPredictions -> { predictions = emptyList(); return output() }
            else -> {}
        }
        // 纠正的词刚上屏、紧接着按删除：撤回（在收起联想之前）。
        if (action == KeyAction.Backspace && undo != null && !engine.isComposing) {
            predictions = emptyList()
            return undoCorrection(undo)
        }
        // 有联想时：删除只收起联想；空格（开了「空格连续联想」）上屏第一个联想词；点候选是点联想词。
        if (predictions.isNotEmpty() && !engine.isComposing) {
            when {
                action == KeyAction.Backspace -> { predictions = emptyList(); return output() }
                action == KeyAction.Space && hooks.predictor()?.spaceChains == true -> return choosePrediction(0)
                action is KeyAction.Candidate -> return choosePrediction(action.index)
            }
        }
        predictions = emptyList()
        return when (action) {
            is KeyAction.Letter -> {
                val code = X11Keys.letter(action.char)
                val commit = if (code == null) {
                    // 引擎不接的字符：先把正在拼的首选上屏，再原样上屏。
                    selectFirstIfComposing().orEmpty() + action.char
                } else {
                    engine.input(action.char.toString())
                }
                output(commit)
            }
            KeyAction.Backspace -> if (engine.backspace()) output() else InputOutput(passthrough = Passthrough.DELETE)
            KeyAction.Space ->
                if (engine.isComposing) choose(0) else InputOutput(commit = " ")
            KeyAction.Enter ->
                // 拼着的时候回车：拼音字母原样上屏（和系统拼音一样）。
                if (engine.isComposing) output(engine.commitComposition()) else InputOutput(passthrough = Passthrough.ENTER)
            is KeyAction.Punct -> output(selectFirstIfComposing().orEmpty() + action.chinese)
            is KeyAction.Number ->
                if (engine.acceptsNumberKey(action.key)) {
                    engine.inputNumberKey(action.key)
                    output()
                } else {
                    output(selectFirstIfComposing().orEmpty() + action.key)
                }
            is KeyAction.Candidate -> if (engine.isComposing) choose(action.index) else InputOutput()
            is KeyAction.DeleteCandidate -> { engine.deleteCandidate(action.index); output() }
            is KeyAction.ReplaceInput -> {
                // keep：保留前几个分段选过的词（07-4 全键盘换切法是 0，退回一个词是少一个）；-1 是都留着。
                val kept = if (action.keep < 0) engine.selections else engine.selections.take(action.keep)
                engine.replaceInput(action.raw, kept)
                output()
            }
            KeyAction.CommitRaw -> output(if (engine.isComposing) engine.commitComposition() else null)
            KeyAction.Reset -> { engine.reset(); InputOutput() }
            KeyAction.LoadMoreCandidates, KeyAction.DismissPredictions, is KeyAction.Schema -> output()
            is KeyAction.Raw -> output(engine.input(action.char.toString()))
            KeyAction.ClearComposition -> { engine.reset(); output() }
            is KeyAction.Paste -> output(selectFirstIfComposing()).let { it.copy(commit = it.commit.orEmpty() + action.text) }
        }
    }

    /** 选候选：上屏后整段打完了就接着联想；选的是纠正词就记下，紧接着按删除可以撤回。 */
    private fun choose(index: Int): InputOutput {
        val text = engine.select(index)
        if (text != null && !engine.isComposing) {
            engine.lastCorrection?.takeIf { it.text == text }?.let { recentCorrection = it }
            predictions = hooks.predictor()?.next(text) ?: emptyList()
        }
        return output(text?.let(hooks.chosen))
    }

    private fun choosePrediction(index: Int): InputOutput {
        val word = predictions.getOrNull(index) ?: return output()
        predictions = hooks.predictor()?.next(word) ?: emptyList()
        return output(word)
    }

    /** 标点、数字等：正在拼的先上屏首选；选了首选还剩没拼完的（分段选词），剩下的原样上屏。 */
    private fun selectFirstIfComposing(): String? {
        if (!engine.isComposing) return null
        var commit = engine.select(0).orEmpty()
        if (engine.isComposing) commit += engine.commitComposition().orEmpty()
        return commit.ifEmpty { null }
    }

    /** 纠正的词上屏后马上按删除：删掉这几个字，恢复成原样按的拼音；同样的输入以后不再纠。 */
    private fun undoCorrection(undo: CommittedCorrection): InputOutput {
        hooks.memory()?.reject(undo.typed)
        engine.replaceInput(undo.typed)
        return output().copy(deleteBefore = convert(undo.text).length)
    }

    private fun convert(text: String): String = hooks.traditional()?.convert(text) ?: text

    private fun output(commit: String? = null): InputOutput {
        val t = hooks.traditional()
        fun c(s: String) = t?.convert(s) ?: s
        if (engine.isComposing) {
            return InputOutput(
                commit = commit?.let(::c),
                preedit = engine.composition,
                candidates = engine.candidates.map(::c),
                correction = engine.pendingCorrection,
                raw = engine.rawInput,
                selected = engine.selections.joinToString("\n") { "${it.end}\t${it.text}" },
            )
        }
        return InputOutput(commit = commit?.let(::c), candidates = predictions.map(::c), isPrediction = predictions.isNotEmpty())
    }
}
