package cn.enclavekb.enclave.ime

import cn.enclavekb.enclave.engine.RimeSession
import cn.enclavekb.enclave.logic.correction.CorrectionMemory
import cn.enclavekb.enclave.logic.engine.CommittedCorrection
import cn.enclavekb.enclave.logic.engine.ComposingEngine
import cn.enclavekb.enclave.logic.engine.InputSelection
import cn.enclavekb.enclave.logic.engine.WholeWord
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
    data class Candidate(val index: Int, val batch: Long? = null, val displayed: String? = null, val prediction: Boolean = false) : KeyAction
    /** 切到英文前，把正在拼的原样上屏。 */
    data object CommitRaw : KeyAction
    data class CommitPart(val word: String, val batch: Long?, val raw: String, val revision: java.util.UUID) : KeyAction
    data class ConfirmSpelling(val batch: Long, val raw: String) : KeyAction
    /** 换输入框、收起键盘：丢掉正在拼的。 */
    data object Reset : KeyAction
    /** 数字页的数字和小数点（07-5）：全键盘打了 v 之后接上去出大写金额，别的时候先上屏首选再出这个字符。 */
    data class Number(val key: String) : KeyAction
    /** 候选栏滑到头、展开整页（07-5）：往后多取候选。 */
    data object LoadMoreCandidates : KeyAction
    /**
     * 候选长按「删除」（07-5；07-4 接上长按菜单，iOS performCandidateMenu）：删掉用户词库里学到的这个词。
     * word 是候选栏上显示的样子（繁体输出时是繁体），按它核对第 index 个，对不上就按它找。
     */
    data class DeleteCandidate(val index: Int, val word: String, val batch: Long? = null) : KeyAction
    /**
     * 删除后 3 秒内点「撤销」（iOS undoCandidateDelete）：librime 没有「加回用户词」的接口，拼写还是删的时候那串、
     * 这个词还打得出来时，在引擎里选它一次让它重新学到（不上屏），再把拼写原样输回去。
     */
    data class RestoreCandidate(val word: String, val raw: String) : KeyAction
    /**
     * 常用词变了（07-4：候选长按「置顶」「从常用词移除」，iOS refreshCandidatesAfterPhraseChange）：
     * 记下正在拼的，在引擎线程上跑 [before]（重写短语表、需要时重建会话），再把拼写和分段选过的词原样输回去。
     */
    class Rebuild(val before: () -> Unit) : KeyAction
    /**
     * 九宫格在拼音栏里选了拼音（07-5）：整段换掉原始输入，分段选过的词保留。
     * choice：算一步选择（选拼音、换切法），紧接着按删除先撤回这一步（07-4，iOS recordChoice）；退回分段选的词不算。
     */
    data class ReplaceInput(val raw: String, val keep: Int = -1, val choice: Boolean = true) : KeyAction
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
    /**
     * 光标被挪走了（07-4，iOS moveCursor、refreshHostState）：刚上屏的纠正词、刚点的候选不再「马上删就撤回 / 当点错」，
     * 联想也不带过去（不然新位置上第一下删除只是收起联想，看着像删不动）。正在拼的不动。
     */
    data object CaretMoved : KeyAction
    /** 候选栏换成这几个联想词（07-4：打完「1+2=」给出算式的结果，iOS typeSymbol 的 QuickInput.calculate）。正在拼时不换。 */
    data class ShowPredictions(val words: List<String>) : KeyAction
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
    /** 候选长按「删除」删掉了（07-4）：候选栏换成 3 秒的撤销条。 */
    val deleted: DeletedCandidate? = null,
    val batch: Long = 0,
    val english: Set<Int> = emptySet(),
    val choice: WholeWord.Choice? = null,
    val partPrefix: Boolean = false,
) {
    val isComposing: Boolean get() = preedit.isNotEmpty() || (candidates.isNotEmpty() && !isPrediction)
}

/**
 * 长按删掉的候选（iOS CandidateUndo）。word 是引擎里的词，shown 是候选栏上的样子；raw 是删的时候的拼写，撤销时按它恢复；
 * restored：删完词还在，是词库自带的词，只是降回了默认位置（CL4 改提示）。
 */
data class DeletedCandidate(val word: String, val shown: String, val raw: String, val restored: Boolean)

/** 输入逻辑里键盘要的那几样（:logic），没有时（单元测试、数据没打进 APK）对应的功能不开。 */
class LogicHooks(
    val config: () -> ComposingEngine.Config = { ComposingEngine.Config() },
    val predictor: () -> Predictor? = { null },
    val traditional: () -> TraditionalChinese? = { null },
    val memory: () -> CorrectionMemory? = { null },
    /** 选了候选、要上屏之前（07-11）：记常用词上屏次数，带换行的常用语换回原文。返回真正上屏的文字。 */
    val chosen: (String) -> String = { it },
    /** 是常用词或填了简码的常用语（iOS commonWordTexts）：点错删掉后不去动它（07-4）。 */
    val isCommon: (String) -> Boolean = { false },
    val privateInput: () -> Boolean = { false },
    val english: ((String) -> RimeSession?)? = null,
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
        /** 点了候选多久之内删完算点错（iOS 20 秒）。 */
        const val PICK_UNDO_MS = 20_000L
        /** 点错的词多久之内又排到首选就忘掉（iOS 两分钟）。 */
        const val REJECT_FORGET_MS = 120_000L
    }

    /** 现在是九宫格方案（07-4）。纠错试打的会话也按这个选方案。 */
    @Volatile var nineKey = false
        private set
    /** 方案切到了哪个会话上：引擎重启、会话重建后要再切一次。 */
    private var schemaSession: RimeSession? = null

    /** 每次按键只取候选栏第一屏，和 iOS 一样，取得越多引擎查得越深（ComposingEngine 里也按这个数取）。 */
    var candidateLimit = ComposingEngine.FIRST_PAGE

    private var adapted: RimeSessionAdapter? = null
    private val lookup = hooks.english?.let(::WholeWordLookup)
    val preferences = WholeWord.Memory()
    private var mixed: WholeWord.Menu? = null
    private var shown = emptyList<String>()
    private var batch = 0L
    private var personalized = false
    private var sourceRaw = ""
    private var paging = false
    private var lowerU = false

    private fun mix(source: List<String>): WholeWord.Menu? {
        val index = lookup ?: return null
        if (!engine.permitsWholeWord || source.firstOrNull()?.let(hooks.isCommon) == true) return null
        val raw = engine.rawInput
        val scheme = engine.config.doublePinyin
        val query = WholeWord.Query.parse(raw, nineKey, scheme) ?: return null
        val protected = query.lookup.length <= 3 || engine.pendingCorrection != null ||
            '\'' in raw || nineKey && raw.any { it.isLetter() } ||
            WholeWord.protectChinese(raw, engine.composition, nineKey, scheme, source.firstOrNull().orEmpty())
        return WholeWord.mix(query, source, index.words(query), if (personalized) preferences[query.code] else null,
            protected, engine.attachedIndices)
    }

    private fun invalidateMenu() {
        mixed = null
        shown = emptyList()
        sourceRaw = ""
        batch++
    }

    fun closeWords() {
        invalidateMenu()
        lookup?.close()
        preferences.clear()
    }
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
    val hasReversibleCommit: Boolean get() = recentCorrection != null || recentPick != null
    private var privateMode = false

    /** 组字时的一个状态：原始输入和分段选过的词（iOS ChoiceState）。 */
    private data class ChoiceState(val raw: String, val selections: List<InputSelection>)
    private class ChoiceStep(val before: ChoiceState, val after: ChoiceState)

    /**
     * 组字中选过的几步（选拼音、换切法、分段选词）：删除先撤回最后一步，按选之前的原始输入重打（07-4，iOS choiceSteps）。
     * Rime 自己的退格在分段选词后又打过键时会直接删掉前面的键、不取消选词；全键盘会把拼写退成「ni haoshijie」。
     */
    private val choiceSteps = ArrayList<ChoiceStep>()

    /** 刚点的、不是首选的词（iOS RecentPick）：紧接着把它删完，就当是点错了。left：还剩几个字没删。 */
    private class Pick(val word: String, var left: Int, val at: Long)
    private var recentPick: Pick? = null
    /** 点错删掉的词（iOS RejectedPick）：两分钟内它又排到首选，就把学到的记录删掉，回到原来的位置。 */
    private var rejectedPick: Pair<String, Long>? = null

    /** 毫秒时钟，测试里换成假的。 */
    var clock: () -> Long = { System.currentTimeMillis() }

    /** 键盘弹出时（引擎线程上）按设置刷新纠错、emoji 这些。 */
    fun reloadConfig() {
        engine.config = hooks.config().copy(nineKey = nineKey)
    }

    /** 新会话默认是全键盘方案；要九宫格、或从九宫格切回来时换方案（07-4）。 */
    private fun syncSchema(wantNine: Boolean) {
        val s = session() ?: run { nineKey = wantNine; return }
        val incognito = hooks.privateInput()
        if (schemaSession === s && wantNine == nineKey) {
            if (privateMode != incognito) {
                s.setOption("incognito", incognito)
                privateMode = incognito
            }
            return
        }
        if (wantNine || (schemaSession === s && nineKey)) {
            engine.reset()
            s.selectSchema(if (wantNine) NINE_KEY_SCHEMA else QWERTY_SCHEMA)
            s.setOption("ascii_mode", false)
        }
        s.setOption("incognito", incognito)
        privateMode = incognito
        schemaSession = s
        if (wantNine != nineKey) {
            nineKey = wantNine
            engine.config = engine.config.copy(nineKey = wantNine)
        }
    }

    /** toHost：打进对方输入框（不是识意框、回答卡）；点错候选马上删只在对方输入框里算（iOS target == .host）。 */
    fun handle(action: KeyAction, toHost: Boolean = true, learn: Boolean = false): InputOutput {
        personalized = toHost && learn && !hooks.privateInput()
        if (!personalized) preferences.clear()
        if (action == KeyAction.Reset) closeWords()
        if (!engine.isComposing) lowerU = action is KeyAction.Letter && action.char == 'u'
        paging = action == KeyAction.LoadMoreCandidates
        val out = process(action, toHost)
        if (!engine.isComposing) choiceSteps.clear()
        if (!out.isComposing) {
            invalidateMenu()
            if (out.isPrediction) return out.copy(batch = batch)
        }
        return out
    }

    private fun process(action: KeyAction, toHost: Boolean): InputOutput {
        syncSchema(if (action is KeyAction.Schema) action.nineKey else nineKey)
        if (action is KeyAction.Schema) return output()
        if (action is KeyAction.ConfirmSpelling && (action.batch != batch || action.raw != engine.rawInput ||
                !engine.isComposing || nineKey)) return output()
        if (action is KeyAction.Candidate && action.prediction) {
            val text = predictions.getOrNull(action.index)?.let(::convert)
            if (action.batch != batch || engine.isComposing || text == null || action.displayed != text) return output()
        } else if (action is KeyAction.Candidate && action.batch != null &&
            (action.batch != batch || action.displayed != shown.getOrNull(action.index) ||
                !engine.isComposing || engine.rawInput != sourceRaw)) return output()
        if (action is KeyAction.DeleteCandidate && action.batch != null && action.batch != batch) return output()
        val undo = recentCorrection
        recentCorrection = null
        val pick = recentPick
        recentPick = null
        when (action) {
            KeyAction.LoadMoreCandidates -> { engine.loadMoreCandidates(); return output() }
            KeyAction.DismissPredictions -> { predictions = emptyList(); return output() }
            KeyAction.CaretMoved -> { predictions = emptyList(); return output() }
            is KeyAction.ShowPredictions -> {
                if (!engine.isComposing) predictions = action.words
                return output()
            }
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
                action == KeyAction.Backspace -> {
                    predictions = emptyList()
                    // 只是收起联想、没删字：刚点的候选还算「马上删」（iOS 这一下不经过 commit）。
                    recentPick = pick
                    return output()
                }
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
            KeyAction.Backspace -> when {
                // 刚选了拼音、换了切法、分段选了词：先撤回这一步（iOS undoLastChoice）。
                undoLastChoice() -> output()
                engine.backspace() -> output()
                else -> {
                    if (toHost) pick?.let(::notePickDeleted)
                    InputOutput(passthrough = Passthrough.DELETE)
                }
            }
            KeyAction.Space ->
                if (engine.isComposing) {
                    val before = choiceState()
                    choose(0, toHost).also { recordChoice(before) }
                } else InputOutput(commit = " ")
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
            is KeyAction.Candidate -> if (engine.isComposing) {
                val before = choiceState()
                choose(action.index, toHost, explicit = action.batch != null).also { recordChoice(before) }
            } else InputOutput()
            is KeyAction.DeleteCandidate -> deleteCandidate(action)
            is KeyAction.RestoreCandidate -> { restoreCandidate(action); output() }
            is KeyAction.Rebuild -> { rebuild(action.before); output() }
            is KeyAction.ReplaceInput -> {
                // keep：保留前几个分段选过的词（07-4 全键盘换切法是 0，退回一个词是少一个）；-1 是都留着。
                val kept = if (action.keep < 0) engine.selections else engine.selections.take(action.keep)
                val before = if (action.choice) choiceState() else null
                if (nineKey && action.choice && action.keep < 0) engine.choosePinyin(action.raw, kept)
                else engine.replaceInput(action.raw, kept)
                recordChoice(before)
                output()
            }
            is KeyAction.CommitPart -> {
                val valid = if (action.batch == null) !engine.isComposing && action.raw.isEmpty()
                    else lowerU && action.batch == batch && action.raw == engine.rawInput
                if (!valid || action.word.codePointCount(0, action.word.length) != 1) return output()
                engine.reset()
                InputOutput(commit = action.word)
            }
            KeyAction.CommitRaw, is KeyAction.ConfirmSpelling -> output(if (engine.isComposing) engine.commitComposition() else null)
            KeyAction.Reset -> { rejectedPick = null; engine.endSession(); InputOutput() }
            KeyAction.LoadMoreCandidates, KeyAction.DismissPredictions, KeyAction.CaretMoved, is KeyAction.ShowPredictions,
            is KeyAction.Schema -> output()
            is KeyAction.Raw -> output(engine.input(action.char.toString()))
            KeyAction.ClearComposition -> { engine.reset(); output() }
            is KeyAction.Paste -> output(selectFirstIfComposing()).let { it.copy(commit = it.commit.orEmpty() + action.text) }
        }
    }

    /** 选候选：上屏后整段打完了就接着联想；选的是纠正词就记下，紧接着按删除可以撤回。 */
    private fun choose(displayIndex: Int, toHost: Boolean = true, explicit: Boolean = false): InputOutput {
        val menu = mixed
        val choice = if (explicit && personalized) menu?.choice(displayIndex, engine.attachedIndices) else null
        if (menu != null && displayIndex !in menu.words.indices) return output()
        val original = menu?.original?.get(displayIndex)
        if (menu != null && original == null) {
            engine.reset()
            return InputOutput(commit = menu.words[displayIndex], choice = choice)
        }
        val index = original ?: displayIndex
        val segmented = engine.selections.isNotEmpty()
        val supplementary = engine.isSupplementaryEmoji(index)
        val text = engine.select(index)
        val committed = if (supplementary) text else text?.let(hooks.chosen)
        if (text != null && !engine.isComposing) {
            val correction = engine.lastCorrection?.takeIf { it.text == text }
            if (!hooks.privateInput()) correction?.let { recentCorrection = it }
            // 一次点完、不是首选的词才记（iOS selectCandidate）：首选本来就排第一，分段选的上屏的是几段拼起来的字。
            if (!supplementary && !hooks.privateInput() && index > 0 && !segmented && correction == null && toHost && committed != null) {
                recentPick = Pick(text, graphemes(convert(committed)), clock())
            }
            predictions = hooks.predictor()?.next(text) ?: emptyList()
        }
        val result = output(committed)
        return if (!engine.isComposing && choice != null && result.commit == choice.text) result.copy(choice = choice) else result
    }

    // MARK: 退格撤回上一步（iOS KeyboardModel+Typing「退格撤回上一步」）

    private fun choiceState(): ChoiceState? =
        if (engine.isComposing) ChoiceState(engine.rawInput, engine.selections) else null

    /** 选完还在组字（选的是拼音或词的一段）就记一步。 */
    private fun recordChoice(before: ChoiceState?) {
        val after = choiceState() ?: return
        if (before == null || after == before) return
        choiceSteps += ChoiceStep(before, after)
    }

    /**
     * 状态正好停在最后一步选完的样子才撤回；之后打了键，先照常删键，删回那个样子再撤回。
     * 已经删到这一步之前（或者 Rime 自己取消了选词）的步子不用再撤。
     */
    private fun undoLastChoice(): Boolean {
        if (choiceSteps.isEmpty()) return false
        val current = choiceState() ?: run {
            choiceSteps.clear()
            return false
        }
        while (choiceSteps.isNotEmpty()) {
            val after = choiceSteps.last().after
            val within = current.raw.startsWith(after.raw) &&
                current.selections.size >= after.selections.size &&
                current.selections.subList(0, after.selections.size) == after.selections
            if (within) break
            choiceSteps.removeAt(choiceSteps.lastIndex)
        }
        val last = choiceSteps.lastOrNull() ?: return false
        if (last.after != current) return false
        choiceSteps.removeAt(choiceSteps.lastIndex)
        engine.replaceInput(last.before.raw, last.before.selections)
        return true
    }

    // MARK: 点错的候选（iOS notePickDeleted、forgetRejectedPick）

    /** 对方输入框里删了一个字：刚点的词删完了（中间没打别的），20 秒内的就当是点错了。 */
    private fun notePickDeleted(pick: Pick) {
        pick.left -= 1
        if (pick.left > 0) {
            recentPick = pick
            return
        }
        if (clock() - pick.at < PICK_UNDO_MS) rejectedPick = pick.word to clock()
    }

    /**
     * 点错删掉的词又排到了首选：librime 选一次就把它提到第一，删掉学到的记录，词库自带的词回到原来的位置（和长按候选「删除」一样）。
     * 两分钟内没再打出来就算了；常用词不动。
     */
    private fun forgetRejectedPick() {
        val (word, at) = rejectedPick ?: return
        if (clock() - at >= REJECT_FORGET_MS) {
            rejectedPick = null
            return
        }
        if (engine.candidates.firstOrNull() != word || hooks.isCommon(word)) return
        rejectedPick = null
        engine.deleteCandidate(0)
    }

    /** 删几下才删完：一个字（含 emoji、组合字符）删一下。 */
    private fun graphemes(text: String): Int {
        val it = java.text.BreakIterator.getCharacterInstance()
        it.setText(text)
        var count = 0
        while (it.next() != java.text.BreakIterator.DONE) count++
        return count
    }

    private fun choosePrediction(index: Int): InputOutput {
        val word = predictions.getOrNull(index) ?: return output()
        predictions = hooks.predictor()?.next(word) ?: emptyList()
        return output(word)
    }

    /** 标点、数字等：正在拼的先上屏首选；选了首选还剩没拼完的（分段选词），剩下的原样上屏。 */
    // MARK: 候选长按（iOS KeyboardModel+Typing「候选长按（CL1–CL4）」）

    private fun deleteCandidate(action: KeyAction.DeleteCandidate): InputOutput {
        if (!engine.isComposing) return output()
        val shown = engine.candidates.map(::convert)
        val menu = mixed
        val index = if (menu != null) {
            if (menu.words.getOrNull(action.index) != action.word) return output()
            menu.original[action.index] ?: return output()
        } else if (shown.getOrNull(action.index) == action.word) action.index else shown.indexOf(action.word)
        if (index < 0) return output()
        val word = engine.candidates[index]
        val raw = engine.rawInput
        if (!engine.deleteCandidate(index)) return output()
        // 马上再取一遍候选：词还在，说明是词库自带的，只是降回了原位。
        return output().copy(deleted = DeletedCandidate(word, action.word, raw, restored = word in engine.candidates))
    }

    private fun restoreCandidate(action: KeyAction.RestoreCandidate) {
        if (!engine.isComposing || engine.rawInput != action.raw) return
        val index = engine.candidates.indexOf(action.word)
        if (index < 0) return
        val kept = engine.selections
        engine.select(index)
        engine.replaceInput(action.raw, kept)
    }

    private fun rebuild(before: () -> Unit) {
        val raw = if (engine.isComposing) engine.rawInput else ""
        val kept = engine.selections
        before()
        // 会话换了的话，九宫格要给新会话换上九宫格方案。
        syncSchema(nineKey)
        if (raw.isNotEmpty()) engine.replaceInput(raw, kept)
    }

    private fun selectFirstIfComposing(): String? {
        if (!engine.isComposing) return null
        val menu = mixed
        if (menu != null && menu.original.first() == null) {
            engine.reset()
            return menu.words.first()
        }
        var commit = engine.select(menu?.original?.first() ?: 0).orEmpty()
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
            forgetRejectedPick()
            val source = engine.candidates.map(::c)
            val menu = mix(source)
            val next = menu?.words ?: source
            val samePrefix = paging && sourceRaw == engine.rawInput && next.take(shown.size) == shown &&
                menu?.original?.take(shown.size) == mixed?.original
            if (!samePrefix) batch++
            sourceRaw = engine.rawInput
            mixed = menu
            shown = next
            return InputOutput(
                commit = commit?.let(::c),
                preedit = if (menu != null && menu.original.first() == null) WholeWord.Query.spelling(next.first()) else engine.composition,
                candidates = next,
                batch = batch,
                partPrefix = lowerU && !nineKey && engine.config.doublePinyin == null && engine.selections.isEmpty(),
                english = menu?.original?.indices?.filterTo(mutableSetOf()) { menu.original[it] == null }.orEmpty(),
                correction = engine.pendingCorrection,
                raw = engine.rawInput,
                selected = engine.selections.joinToString("\n") { "${it.end}\t${it.text}" },
            )
        }
        return InputOutput(commit = commit?.let(::c), candidates = predictions.map(::c), isPrediction = predictions.isNotEmpty())
    }
}
