package cn.enclavekb.enclave.ime.keyboard

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import cn.enclavekb.enclave.R
import cn.enclavekb.enclave.ime.InputOutput
import cn.enclavekb.enclave.ime.KeyAction
import cn.enclavekb.enclave.ime.ShiftState
import cn.enclavekb.enclave.logic.engine.NineKeySpelling
import cn.enclavekb.enclave.logic.engine.CharacterParts
import cn.enclavekb.enclave.logic.engine.CharacterPartsTable
import cn.enclavekb.enclave.logic.pinyin.DoublePinyin
import cn.enclavekb.enclave.logic.pinyin.DoublePinyinHintMode

/** 按键反馈的种类，按键音分字符、删除、空格、回车、功能键（和系统一样）。 */
enum class FeedbackKind { CHARACTER, DELETE, SPACE, RETURN, FUNCTION }

/**
 * 拼音行上纠错层给出的读法（iOS CorrectedReading，0.94 纠错显示规格）：text 是「jin'tian」，
 * marked 是改过的字母在 text 里的位置（浅紫底），place 和候选里一样（1 首选、2 第二）。
 */
data class CorrectedReading(val text: String, val marked: Set<Int>, val place: Int)

/** 纠正读法右边的灰字说的是哪种改法（iOS correctionNote、doublePinyinCorrectionNote），文字由界面按语言给。 */
sealed interface CorrectionNote {
    /** 换了一个键：按错 u → o（双拼写「v 改成 c」）。 */
    data class Typo(val typed: Char, val fixed: Char) : CorrectionNote
    data object Swapped : CorrectionNote
    data object Missed : CorrectionNote
    data object Extra : CorrectionNote
    data object Other : CorrectionNote
}

/** 候选长按小气泡里的项（iOS CandidateMenu.Action）。 */
enum class CandidateMenuAction { DELETE, PIN, REMOVE_COMMON }

/**
 * 长按候选弹出的小气泡（iOS CandidateMenu，CL1–CL3）。word 是候选栏上显示的词；
 * midX：被按的词的中心在根布局里的横坐标（px），气泡的尖角对准它。
 */
data class CandidateMenu(val index: Int, val word: String, val midX: Float, val actions: List<CandidateMenuAction>)

/** 盖在按键区上的面板。 */
enum class KeysPanel { EMOJI, KAOMOJI, QUICK }

/** 长按 / 划出来的弹出层。 */
sealed interface KeyPopup {
    data class Alternates(val popup: AlternatesPopup) : KeyPopup
    data class Cross(val popup: CrossPopup) : KeyPopup
    data class Menu(val popup: LayoutMenuPopup) : KeyPopup
}

/** 回车键的样子（iOS ReturnLook）：title 为 null 时画换行图标；solid 实心紫，否则浅紫底。 */
data class ReturnLook(val title: String?, val solid: Boolean, val bold: Boolean = false)

/** 对方输入框的回车键（imeOptions 里的动作）。 */
enum class HostReturn { DEFAULT, GO, SEARCH, SEND, NEXT, DONE, PREVIOUS }

/** 对方输入框是什么类型：决定开哪一页、要不要切英文。 */
enum class HostField { TEXT, NUMBER, PHONE, EMAIL, URL, PASSWORD }

/** 键盘要的系统能力（震动、按键音、设置、定时器、量字宽），在安卓上由输入法服务提供，测试里可以换成假的。 */
interface KeyboardPlatform {
    val keyPopup: Boolean get() = true
    val scheduler: Scheduler
    fun feedback(kind: FeedbackKind)
    fun getString(key: String): String?
    fun putString(key: String, value: String)
    /** 量一段文字的宽（dp），整页候选排格子用。 */
    fun textWidth(text: String, fontSize: Float): Float
    /** 表情面板的全部表情（读 assets、去掉这台手机画不出来的）。在后台线程调用。 */
    fun emojiCatalog(): List<EmojiData.Section>
    /** 「常用 / 剪贴板」面板的数据和系统剪贴板（07-9）。 */
    val quick: QuickSource get() = QuickSource.None
    /** 界面文字（三语，跟 App 的语言走）：R.string 的 id。 */
    fun text(id: Int): String = id.toString()
    /**
     * 以这个全拼音节开头的最常用词有多常用（纠错用的可能性表 qw.eklm 的 prefix cost，越小越常用；查不到为 null）。
     * 九宫格拼音栏一样长的读法按它排（iOS rankedByLikelihood）。主线程调用。
     */
    fun syllableCost(syllable: String): Double? = null
}

/** 键盘发出去的事：都交给输入法服务。 */
interface KeyboardOutput {
    /** 交给引擎（中文）或直接上屏（英文）的键。 */
    fun send(action: KeyAction)
    /** 不进引擎、直接上屏（表情、颜文字、运算符号；正在拼的先按首选上屏）。 */
    fun commitText(text: String)
    /** 粘贴剪贴板、点常用语（07-9）：原样上屏，不转繁体（正在拼的先按首选上屏）。 */
    fun paste(text: String) = commitText(text)
    fun moveCursor(steps: Int)
    fun switchInputMethod()
    fun hideKeyboard()
    /** 候选长按「置顶」（07-4，iOS performCandidateMenu .pin）：加进常用词，排到候选最前，候选马上重排。 */
    fun pinCommonWord(word: String) {}
    /** 候选长按「从常用词移除」（iOS .removeCommon）。 */
    fun removeCommonWord(word: String) {}
    /** 拖空格挪光标松手了（07-4）：光标挪走了，联想、撤回纠错不带过去，英文补全按新位置重算。 */
    fun trackpadEnded() {}
    /** 切了中英（07-4）：切到英文时句首自动按下 Shift（iOS toggleChinese 的 updateAutoShift）。 */
    fun languageToggled() {}
    fun mic(down: Boolean)
    /** 按着麦克风时手指滑进（true）或滑出（false）取消区（07-7）。 */
    fun micSlide(cancel: Boolean) {}
    /** 识别中点了语音面板上的「✕ 取消」（07-7）。 */
    fun voiceCancel() {}
    /** 键盘没准备好时（词库没部署）打开主 App。 */
    fun openApp()
}

/**
 * 键盘的界面状态和按键逻辑（iOS KeyboardModel 里和按键、面板有关的部分）。只在主线程上用。
 * 引擎的结果（拼音、候选）由服务调 [apply] 送进来。
 */
class KeyboardModel(private val platform: KeyboardPlatform, private val output: KeyboardOutput) : TouchHost {
    // MARK: 设置（和设置页共用 settings.v1，见 AndroidKeyboardPlatform；键名和 iOS Shared/Settings.swift 一样）

    private var keyPopup by mutableStateOf(platform.keyPopup)
    val showsKeyBubbles: Boolean get() = keyPopup && !nineGrid

    var layoutSetting by mutableStateOf(storedLayout())
        private set
    var pinyinDisplay by mutableStateOf(storedDisplay())
        private set
    var quickPunctSide by mutableStateOf(storedQuickPunct())
    /** 主要语言（iOS settings.inputLanguage）：弹出时按它定中英，只用英文时不切中文。 */
    var inputLanguage by mutableStateOf(storedInputLanguage())
        private set
    /** 双拼键上的提示（iOS doublePinyinHintMode）：固定、跟着按键变、关。 */
    var doublePinyinHintMode by mutableStateOf(storedHintMode())
        private set

    private fun storedLayout() =
        KeyboardLayoutSetting.entries.firstOrNull { it.key == platform.getString(PREF_LAYOUT) } ?: KeyboardLayoutSetting.QWERTY

    private fun storedDisplay() =
        PinyinDisplay.entries.firstOrNull { it.key == platform.getString(PREF_DISPLAY) } ?: PinyinDisplay.ROW

    private fun storedQuickPunct() =
        QuickPunctSide.entries.firstOrNull { it.key == platform.getString(PREF_QUICK_PUNCT) } ?: QuickPunctSide.RIGHT

    private fun storedHintMode() =
        DoublePinyinHintMode.entries.firstOrNull { it.id == platform.getString(PREF_HINT_MODE) } ?: DoublePinyinHintMode.FIXED

    private fun storedInputLanguage() =
        InputLanguageSetting.entries.firstOrNull { it.key == platform.getString(PREF_INPUT_LANGUAGE) } ?: InputLanguageSetting.CHINESE

    /**
     * 重新读设置：App 里改了布局、九宫格拼音位置、「，。」键位，键盘下次弹出时跟上（服务一直活着，模型只建一次）。
     * 九宫格方案由服务随后的 [syncSchema] 换。
     */
    fun reloadSettings() {
        keyPopup = platform.keyPopup
        if (!keyPopup) bubbles = emptyList()
        layoutSetting = storedLayout()
        pinyinDisplay = storedDisplay()
        quickPunctSide = storedQuickPunct()
        inputLanguage = storedInputLanguage()
        doublePinyinHintMode = storedHintMode()
    }

    /** 上次弹出时按的主要语言（iOS appliedLanguage）。 */
    private var appliedLanguage: InputLanguageSetting? = null

    /**
     * 键盘弹出时按「主要语言」定中英（iOS applyInputLanguage）：英文为主、只用英文每次都从英文开始；
     * 中文保持上次的状态，只在刚从英文设置改回中文时切回中文。
     */
    fun applyInputLanguage() {
        val language = inputLanguage
        when (language) {
            InputLanguageSetting.ENGLISH_FIRST, InputLanguageSetting.ENGLISH_ONLY -> if (chinese) toggleChinese()
            InputLanguageSetting.CHINESE ->
                if (appliedLanguage != null && appliedLanguage != InputLanguageSetting.CHINESE && !chinese) toggleChinese()
        }
        appliedLanguage = language
    }

    /** 中/英键（iOS toggleChinese）：只用英文时不切到中文；正在拼的原样上屏。 */
    private fun toggleChinese() {
        if (!chinese && inputLanguage == InputLanguageSetting.ENGLISH_ONLY) return
        if (chinese && isComposing) output.send(KeyAction.CommitRaw)
        // 在邮箱框里自己切了中英：之后按用户的来，不再自动切回。
        autoEnglish = false
        changeChinese(!chinese)
        // 九宫格数字键盘上切中英：回到字母（iOS toggleChinese）。
        if (layer == KeyLayer.DIGITS) switchLayer(KeyLayer.LETTERS)
        output.languageToggled()
    }

    // MARK: 键盘状态

    var chinese by mutableStateOf(true)
        private set
    var shift by mutableStateOf(ShiftState.OFF)
    var layer by mutableStateOf(KeyLayer.LETTERS)
        private set
    var digitsMore by mutableStateOf(false)
        private set
    var landscape by mutableStateOf(false)
    var panel by mutableStateOf<KeysPanel?>(null)
        private set
    var candidatesExpanded by mutableStateOf(false)
        private set
    /** 这次展开、收起是点 ∨ 来的：整页候选拉开、卷回带动画（C1）；选了词、换了输入时自动收起不动画（iOS 同）。 */
    var candidatesAnimated by mutableStateOf(false)
        private set
    var trackpadActive by mutableStateOf(false)
        private set
    var popup by mutableStateOf<KeyPopup?>(null)
        private set
    /** 回答卡里按住回车弹出的识意十字（EA2）。 */
    var enterCross by mutableStateOf<EnterCrossPopup?>(null)
        private set
    /** 按键区宽（dp），布局和弹出层用。 */
    var keysWidth by mutableStateOf(0f)
    /** 按键区顶上的小提示。 */
    var toast by mutableStateOf<String?>(null)
        private set
    /** 提示条的第二行（07-7，02 定：两行提示条，下行写去哪里处理）；null 是一行的提示。 */
    var toastDetail by mutableStateOf<String?>(null)
        private set
    /** 语音面板上「✕ 取消」胶囊在根布局里的位置（07-7）：按住说话的手指滑到这里松开就取消。 */
    var voiceCancelBounds by mutableStateOf<androidx.compose.ui.geometry.Rect?>(null)

    // MARK: 输入框

    var hostReturn by mutableStateOf(HostReturn.DEFAULT)
    var hostHasText by mutableStateOf(false)
    var hostField by mutableStateOf(HostField.TEXT)
        private set
    /** 词库还没部署：中文只能直接打字母。 */
    var needsDeploy by mutableStateOf(false)
    /** 邮箱、网址框自动切成的英文；离开这类框时切回中文。 */
    private var autoEnglish = false

    // MARK: 引擎的结果

    var composition by mutableStateOf("")
        private set
    var candidateBatch by mutableStateOf(0L)
        private set
    private var englishIndices = emptySet<Int>()
    fun isWholeWord(index: Int) = index in englishIndices
    var predictionRevision by mutableStateOf(0L)
        private set
    var candidates by mutableStateOf<List<String>>(emptyList())
        private set
    var rawInput by mutableStateOf("")
        private set
    private var predictionWords by mutableStateOf<List<String>>(emptyList())
    /** 中文引擎和英文补全共用。联想在两帧之间出现又消失，也要取消按住的旧入口。 */
    var predictions: List<String>
        get() = predictionWords
        set(value) {
            if (predictionWords.isEmpty() && value.isNotEmpty()) {
                quickGeneration++
                quickFadeAt = null
            }
            predictionRevision++
            predictionWords = value
        }
    /** 横屏全键盘：候选栏最前面的切法键点开了切法列表（LN2 ⑥）。 */
    var segmentMenu by mutableStateOf(false)
    /** 九宫格分段选过的词：（结束位置，文字）。 */
    var selections by mutableStateOf<List<Pair<Int, String>>>(emptyList())
        private set
    /** 纠错层在候选里插了纠正的词时的拼写（iOS engine.pendingCorrection），拼音行列出它的读法。 */
    var correction by mutableStateOf<cn.enclavekb.enclave.logic.engine.PendingCorrection?>(null)
        private set

    // MARK: 候选长按（iOS KeyboardModel+Typing「候选长按（CL1–CL4）」）

    /** 长按候选弹出的小气泡；开着时被按的词一直是按下的样子，点别处只关气泡。 */
    var candidateMenu by mutableStateOf<CandidateMenu?>(null)
        private set
    /** 删了候选后 3 秒内候选栏换成撤销条（CL4）。 */
    var candidateUndo by mutableStateOf<cn.enclavekb.enclave.ime.DeletedCandidate?>(null)
        private set
    private var candidateUndoTask: Cancellable? = null
    /**
     * 常用词和填了简码的常用语在候选栏上的样子（iOS commonWordTexts，服务在键盘弹出、常用词变了时设）：
     * 候选右上角标橙色小圆点，长按只给「从常用词移除」。
     */
    var commonWordTexts by mutableStateOf<Set<String>>(emptySet())
    /** 其中键盘里能移除的常用词（iOS CommonWordStore 里有的；填了简码的常用语不在这里，长按不弹）。 */
    var removableWords by mutableStateOf<Set<String>>(emptySet())
    /** 候选栏在根布局里的位置（px），小气泡画在它下沿。 */
    var candidateBarBounds: androidx.compose.ui.geometry.Rect? = null

    /** 长按候选 0.45 秒：按词的来源给不同项。常用词只有「从常用词移除」；拼音候选「删除 | 置顶」，没有汉字的只有「删除」。 */
    fun showCandidateMenu(index: Int, midX: Float, batch: Long = candidateBatch) {
        if (batch != candidateBatch || pendingInput || index in englishIndices) return
        if (!isComposing || !chinese) return
        val word = candidates.getOrNull(index) ?: return
        val actions = when {
            word in commonWordTexts -> if (word in removableWords) listOf(CandidateMenuAction.REMOVE_COMMON) else return
            cn.enclavekb.enclave.logic.common.CommonWords.containsHanzi(word) -> listOf(CandidateMenuAction.DELETE, CandidateMenuAction.PIN)
            else -> listOf(CandidateMenuAction.DELETE)
        }
        platform.feedback(FeedbackKind.CHARACTER)
        candidateMenu = CandidateMenu(index, word, midX, actions)
    }

    fun performCandidateMenu(action: CandidateMenuAction) {
        val menu = candidateMenu ?: return
        candidateMenu = null
        platform.feedback(FeedbackKind.CHARACTER)
        when (action) {
            CandidateMenuAction.DELETE -> {
                closeCandidateUndo()
                output.send(KeyAction.DeleteCandidate(menu.index, menu.word, candidateBatch.takeIf { it != 0L }))
            }
            CandidateMenuAction.PIN -> output.pinCommonWord(menu.word)
            CandidateMenuAction.REMOVE_COMMON -> output.removeCommonWord(menu.word)
        }
    }

    fun dismissCandidateMenu() {
        if (candidateMenu != null) candidateMenu = null
    }

    /** 撤销条上的「撤销」。 */
    fun undoCandidateDelete() {
        val undo = candidateUndo ?: return
        closeCandidateUndo()
        platform.feedback(FeedbackKind.CHARACTER)
        output.send(KeyAction.RestoreCandidate(undo.word, undo.raw))
    }

    /** 撤销条到时间、继续打字时关掉。 */
    fun closeCandidateUndo() {
        candidateUndoTask?.cancel()
        candidateUndoTask = null
        if (candidateUndo != null) candidateUndo = null
    }

    internal var partsTable: CharacterPartsTable? by mutableStateOf(null)
    internal var partsTraditional by mutableStateOf(false)
    internal var parts by mutableStateOf<PartsSession?>(null)
        private set
    internal val inParts get() = parts?.inline == false
    internal val partsOnly get() = parts?.let { it.inline && it.hits.isNotEmpty() && candidates.isEmpty() } == true
    internal var deselectedPart by mutableStateOf<String?>(null)
        private set
    internal var partsPanel by mutableStateOf(false)
        private set
    internal var voiceVisible by mutableStateOf(false)
    private var deleteHeld: String? = null
    private var deletedDuringHold = false
    private var consumeDelete = false
    private var partsPopupBatch: Long? = null
    private var partsEpoch by mutableStateOf(0L)
    val partsGeneration get() = partsEpoch
    private val partsHostReady get() = partsTable != null && chinese && !practiceField && !pendingInput &&
        !holdingMic && !voiceVisible && layer == KeyLayer.LETTERS && panel == null &&
        ai?.gate == null && ai?.words == null && ai?.isRunning != true && ai?.helpWait == null &&
        (ai == null || ai?.target == cn.enclavekb.enclave.ime.ai.AiController.Target.HOST)
    internal val canStartParts get() = partsHostReady && !isComposing && predictions.isEmpty() &&
        !candidatesExpanded && !segmentMenu && candidateMenu == null && shift == ShiftState.OFF &&
        !trackpadActive && ai?.expanded != true && (showsNineKey || doublePinyin != null)

    internal fun enterParts(epoch: Long, from: PartsSession? = null): Boolean {
        val table = partsTable ?: return false
        if (epoch != partsEpoch || !partsHostReady) return false
        if (from == null) {
            if (!canStartParts) return false
        } else if (!from.inline || !partsCurrent(from)) return false
        touch.cancelAll()
        val value = CharacterParts(table, showsNineKey, touchDoublePinyin, partsTraditional)
        if (from != null) value.type(from.query.raw)
        partsEpoch++
        quickGeneration++
        parts = PartsSession(value, false, ai?.target, candidateBatch)
        partsPanel = false
        segmentMenu = false
        candidatesExpanded = false
        if (from != null) output.send(KeyAction.ClearComposition)
        return true
    }

    internal fun partsCurrent(snapshot: PartsSession): Boolean =
        parts === snapshot && snapshot.current && snapshot.target == ai?.target && partsHostReady &&
            (!snapshot.inline || snapshot.batch == candidateBatch && rawInput == "u" + snapshot.query.raw)

    internal fun leaveParts() {
        if (parts == null) return
        if (inParts) touch.cancelAll()
        parts = null
        deselectedPart = null
        partsPanel = false
        partsEpoch++
        candidatesExpanded = false
    }

    internal fun updateParts(snapshot: PartsSession, operation: CharacterParts.() -> Unit) {
        if (!inParts || !partsCurrent(snapshot)) return
        deselectedPart = null
        snapshot.query.operation()
        parts = snapshot.refresh()
        partsEpoch++
    }

    internal fun showPartsPanel(snapshot: PartsSession, index: Int?) {
        if (!inParts || !partsCurrent(snapshot)) return
        touch.cancelAll()
        updateParts(snapshot) { edit(index) }
        partsPanel = index != null && snapshot.query.editing != null
    }

    internal fun choosePart(snapshot: PartsSession, sound: String, form: String?) {
        if (!partsCurrent(snapshot) || !partsPanel) return
        updateParts(snapshot) { choose(sound, form) }
        if (snapshot.query.editing == null) partsPanel = false
    }

    internal fun commitPart(snapshot: PartsSession, hit: CharacterPartsTable.Hit): Boolean {
        if (!partsCurrent(snapshot)) return false
        val text = snapshot.query.selected(hit, snapshot.revision) ?: return false
        val batch = if (snapshot.inline) snapshot.batch else null
        output.send(KeyAction.CommitPart(text, batch, if (snapshot.inline) rawInput else "", snapshot.revision))
        return true
    }

    internal fun acceptsPart(action: KeyAction.CommitPart): Boolean {
        val frame = parts ?: return false
        return frame.revision == action.revision && partsCurrent(frame) &&
            frame.hits.any { it.word == action.word } &&
            (if (frame.inline) action.batch == candidateBatch && action.raw == rawInput else action.batch == null)
    }

    private fun offerParts(out: InputOutput) {
        if (inParts) return
        val table = partsTable
        val prior = parts
        var next: PartsSession? = null
        if (table != null && out.partPrefix && out.raw.startsWith("u") && out.raw.all { it in 'a'..'z' } &&
            !showsNineKey && doublePinyin == null && !practiceField && chinese && out.selected.isEmpty() &&
            (ai == null || ai?.target == cn.enclavekb.enclave.ime.ai.AiController.Target.HOST)) {
            val value = CharacterParts(table, false, null, partsTraditional)
            value.type(out.raw.drop(1))
            if (value.raw.length + 1 == out.raw.length) {
                // 引擎仅在翻页且已显示的候选及映射完全保留时复用 batch。
                // 这时点按中的部件和入口仍有效。换批、换目标或部件结果改变就发新凭证。
                if (prior != null && prior.inline && prior.current && prior.batch == out.batch &&
                    prior.target == ai?.target && prior.query.raw == value.raw &&
                    prior.query.traditional == value.traditional && prior.hits == value.visible) return
                next = PartsSession(value, true, ai?.target, out.batch)
            }
        }
        partsEpoch++
        parts = next
    }

    private fun performPartKey(kind: KeyKind): Boolean {
        if (kind == KeyKind.Delete && consumeDelete) return true
        val frame = parts ?: return false
        if (frame.inline) {
            if (kind == KeyKind.Space && candidates.isEmpty()) return true
            return false
        }
        if (!partsCurrent(frame)) { leaveParts(); return true }
        if (kind != KeyKind.Delete) touch.cancelDeletes()
        when (kind) {
            is KeyKind.Nine -> updateParts(frame) { if (kind.digit == "'") split() else type(kind.digit) }
            is KeyKind.Letter -> updateParts(frame) { type(kind.letter.lowercase()) }
            KeyKind.Space -> showPartsPanel(frame, 0)
            KeyKind.Return -> leaveParts()
            KeyKind.Emoticon -> {
                deselectedPart = null
                parts = PartsSession(CharacterParts(checkNotNull(partsTable), showsNineKey, touchDoublePinyin, partsTraditional),
                    false, ai?.target, candidateBatch)
                partsPanel = false
                partsEpoch++
            }
            KeyKind.Delete -> {
                if (frame.query.raw.isEmpty() && !frame.query.filtered) {
                    if (!deletedDuringHold) {
                        consumeDelete = deleteHeld != null
                        leaveParts()
                    }
                } else {
                    if (deleteHeld != null) deletedDuringHold = true
                    val undone = frame.query.undoChoice
                    updateParts(frame) { delete() }
                    deselectedPart = undone
                    partsPanel = false
                }
            }
            is KeyKind.Layer, KeyKind.ToggleChinese, KeyKind.Globe, KeyKind.Emoji, KeyKind.QuickWords -> {
                leaveParts()
                return false
            }
            else -> Unit
        }
        return true
    }

    override val isComposing: Boolean get() = inParts || composition.isNotEmpty() || candidates.isNotEmpty()

    /** 已部署词库的双拼方案（全拼时 null），服务在键盘弹出时按已部署的版本号设（iOS doublePinyin）。 */
    var doublePinyin by mutableStateOf<DoublePinyin?>(null)
    /** 双拼词库也认全拼（iOS doublePinyinMixFull）。 */
    var doublePinyinMixFull by mutableStateOf(false)
    /** 双拼练习里老按错的韵母（和 zh / ch / sh），服务在键盘弹出时读（iOS doublePinyinWeakUnits）：「跟着按键变」里排前、写深。 */
    var doublePinyinWeakUnits by mutableStateOf(emptySet<String>())

    /** 对方是 App 双拼练习页的练习框（07-4，iOS practiceActive 的输入框那几条）：服务在键盘弹出时按 EditorInfo 设。 */
    var practiceField by mutableStateOf(false)
    /** 练习框里光标前的字：练习页只放这个字已经按对的键（0 或 1 个）。服务在光标变了时读。 */
    var practiceTyped by mutableStateOf("")

    /**
     * 正在 App 的双拼练习页里打（iOS practiceActive）：双拼、全键盘中文、对方是练习框、里面最多两个字母、没在拼。
     * 这时字母不进拼音引擎，原样上屏，练习页看按的是哪个键；键上提示照常，「跟着按键变」看框里已经按对的键。
     */
    val practiceActive: Boolean
        get() = practiceField && doublePinyin != null && chinese && !showsNineKey && !isComposing && practiceTyped.length <= 2

    /** 键上写双拼提示的方案（iOS keyHintScheme）：只在全键盘中文、字母页、没按 Shift、提示没关时写（全拼、九宫格、英文都不写）。 */
    val keyHintScheme: DoublePinyin?
        get() = doublePinyin?.takeIf {
            doublePinyinHintMode != DoublePinyinHintMode.OFF && chinese && !showsNineKey && layer == KeyLayer.LETTERS && shift == ShiftState.OFF
        }

    /** 「跟着按键变」（iOS keyHintPhase）：分段选过的字后面的键两两配对，最后单下一个键就是该按韵母。 */
    val keyHintPhase: DoublePinyin.HintPhase
        get() {
            if (doublePinyinHintMode != DoublePinyinHintMode.DYNAMIC || keyHintScheme == null) return DoublePinyin.HintPhase.All
            // 练习时看练习框里已经按对的键：空着该按声母，有一个字母该按韵母（iOS practiceContextPhase）。
            if (practiceActive) return DoublePinyin.hintPhase(practiceTyped.lowercase().filter { it in 'a'..'z' })
            if (!isComposing) return DoublePinyin.HintPhase.Initial
            return DoublePinyin.hintPhase(rawInput, selections.lastOrNull()?.first ?: 0)
        }

    /** 键上提示里写深的韵母（iOS hintWeak）：固定档不分轻重，「跟着按键变」时老按错的排前、写深。 */
    val keyHintWeak: Set<String>
        get() = if (keyHintPhase == DoublePinyin.HintPhase.All) emptySet() else doublePinyinWeakUnits

    /** 双拼：点拼音行上的全拼，上屏全拼字母（ni hao → nihao），搜人名、填拼音时用（iOS canCommitFullPinyin，双拼调研 P1）。 */
    val canCommitFullPinyin: Boolean
        get() = doublePinyin != null && !showsNineKey && isComposing && composition.any { it.code < 128 && it.isLetter() }

    /** 点了上屏的全拼：拼写去掉空格和分隔符（分段选过的字原样带上）。 */
    val fullPinyinText: String get() = composition.filter { it != ' ' && it != '\'' }

    /**
     * 拼音行最左边的整串拼音：九宫格只写按了的键（按一下 4 是 g，不是 gao；划出 G 就是 g），回车、切中英、收起键盘时上屏的也是它，
     * 显示什么上屏什么（iOS bug #60，NineKeySpelling；上屏在 ComposingEngine.commitComposition）。全键盘就是引擎的拼写。
     */
    val shownPinyin: String
        get() = if (showsNineKey) NineKeySpelling.typed(composition, rawInput, selections.lastOrNull()?.first ?: 0) else composition

    /** 双拼下第一次组字时说一次全拼能点（iOS showsFullPinyinTip，SP6 ①）。 */
    var showsFullPinyinTip by mutableStateOf(false)

    fun commitFullPinyin() {
        if (!canCommitFullPinyin) return
        val text = fullPinyinText
        showsFullPinyinTip = false
        // 先清掉正在拼的（不上屏），再原样上屏全拼；按键队列保证顺序。
        output.send(KeyAction.ClearComposition)
        output.commitText(text)
    }

    private fun noteFullPinyinTip() {
        if (!canCommitFullPinyin || platform.getString(PREF_FULL_PINYIN_TIP) != null) return
        platform.putString(PREF_FULL_PINYIN_TIP, "1")
        showsFullPinyinTip = true
    }

    /** 动态热区按哪套双拼算：全键盘双拼时是方案，九宫格时不按双拼（iOS touchDoublePinyin）。 */
    val touchDoublePinyin: DoublePinyin? get() = if (showsNineKey) null else doublePinyin

    /**
     * 动态热区要不要看拼音上下文（iOS pinyinContextForTouch 的条件）：中文、字母页、没按 Shift 时才看；
     * 双拼也认全拼时按键不一定成对，只按手指习惯校准。
     */
    val touchUsesPinyin: Boolean
        get() = chinese && layer == KeyLayer.LETTERS && shift == ShiftState.OFF &&
            (showsNineKey || doublePinyin == null || !doublePinyinMixFull)

    /** 中文九宫格（英文、符号页都是全键盘那种）。 */
    val showsNineKey: Boolean get() = chinese && layoutSetting == KeyboardLayoutSetting.NINE_KEY
    /** 按键区现在是九宫格那种排法（九宫格字母页、数字键盘）。 */
    val nineGrid: Boolean get() = (showsNineKey && layer == KeyLayer.LETTERS) || layer == KeyLayer.DIGITS
    /** 侧边拼音：横屏固定用侧边（LN1 / LN2），不看「拼音显示」设置。 */
    val pinyinSide: Boolean get() = landscape || pinyinDisplay == PinyinDisplay.SIDE
    /** 横屏九宫格：拼音和候选在按键中间那块，没有拼音行和候选栏。 */
    val landscapeSplit: Boolean get() = landscape && nineGrid

    val metrics: KeyboardMetrics get() = KeyboardMetrics(landscape)

    val layoutState: KeyLayoutState
        get() = KeyLayoutState(
            layer = layer,
            nineKey = showsNineKey,
            chineseMode = chinese,
            composing = isComposing,
            digitsMore = digitsMore,
            pinyinSide = pinyinSide,
            landscape = landscape,
            quickPunct = quickPunctSide,
            englishOnly = inputLanguage == InputLanguageSetting.ENGLISH_ONLY,
        )

    private var cachedLayout: Triple<KeyLayoutState, Float, KeyLayoutResult>? = null

    override val layout: KeyLayoutResult
        get() {
            val state = layoutState
            val width = keysWidth
            cachedLayout?.let { (s, w, r) -> if (s == state && w == width) return r }
            return KeyLayout.build(state, width).also { cachedLayout = Triple(state, width, it) }
        }

    val spaceTitle: String
        get() = when {
            isComposing -> "选定"
            chinese && needsDeploy -> "空格（拼音未就绪）"
            chinese -> "空格"
            else -> "space"
        }

    val returnLook: ReturnLook
        get() {
            if (isComposing) return ReturnLook("确认", solid = false)
            val titles = when (hostReturn) {
                HostReturn.SEND -> "发送" to "send"
                HostReturn.SEARCH -> "搜索" to "search"
                HostReturn.GO -> "前往" to "go"
                HostReturn.NEXT -> "下一项" to "next"
                HostReturn.DONE -> "完成" to "done"
                HostReturn.PREVIOUS -> "上一项" to "prev"
                HostReturn.DEFAULT -> return ReturnLook(null, solid = false)
            }
            return ReturnLook(if (chinese) titles.first else titles.second, solid = hostHasText, bold = true)
        }

    // MARK: 按下的键（每个键一份状态，按下松开只重画那一个键）

    private val pressedStates = HashMap<String, MutableState<Boolean>>()

    fun pressedState(id: String): MutableState<Boolean> = pressedStates.getOrPut(id) { mutableStateOf(false) }

    /** 现在按着的、会打字的键（画放大气泡用）。 */
    var bubbles by mutableStateOf<List<String>>(emptyList())
        private set

    val touch = TouchTracker(this, platform.scheduler)

    /** 07-8：键盘里的 AI（回车键里的识意要看它）。没接上时（测试）回车照旧。 */
    var ai: cn.enclavekb.enclave.ime.ai.AiController? = null
    /** 「常用 / 剪贴板」面板（07-9）。 */
    val quick = QuickPanelState(platform.quick, platform.scheduler) { System.currentTimeMillis() }

    // MARK: 引擎结果

    fun apply(out: InputOutput) {
        if (out.isComposing && !isComposing) quickGeneration++
        if (candidateBatch != out.batch) candidateMenu = null
        candidateBatch = out.batch
        englishIndices = out.english
        composition = out.preedit
        candidates = if (out.isPrediction) emptyList() else out.candidates
        predictions = if (out.isPrediction) out.candidates else emptyList()
        rawInput = out.raw
        correction = out.correction
        offerParts(out)
        selections = out.selected.split('\n').mapNotNull { line ->
            val parts = line.split('\t', limit = 2)
            val end = parts.getOrNull(0)?.toIntOrNull() ?: return@mapNotNull null
            end to parts.getOrElse(1) { "" }
        }
        if (!isComposing) {
            candidatesAnimated = false
            candidatesExpanded = false
            showsFullPinyinTip = false
            candidateMenu = null
        }
        out.deleted?.let { deleted ->
            candidateUndo = deleted
            candidateUndoTask?.cancel()
            candidateUndoTask = platform.scheduler.schedule(CANDIDATE_UNDO_MS) {
                candidateUndo = null
                candidateUndoTask = null
            }
        }
        segmentMenu = false
        noteFullPinyinTip()
    }

    // MARK: 输入框变了

    /** 换了输入框：按类型切页、切中英（正在拼的不动）。 */
    /**
     * 换输入框（或同一个框重新开始输入）。restarting：宿主对同一个框 restartInput；这时框的类型没变就留着
     * 用户开着的常用语、剪贴板面板（同 iOS，宿主刷新输入框不收面板）。
     */
    fun startInput(field: HostField, returnKey: HostReturn, restarting: Boolean = false) {
        if (!restarting) {
            touch.cancelAll()
            leaveParts()
            partsEpoch++
            candidateBatch = -1L
            predictionRevision++
            candidateMenu = null
        }
        quickGeneration++
        quickFadeAt = null
        // 同一个输入框重启（restarting）时不重读：键盘里刚切的布局还在异步写，读回来可能是旧的。
        if (!restarting) {
            reloadSettings()
            applyInputLanguage()
        }
        hostReturn = returnKey
        val changed = field != hostField
        val keepQuick = restarting && !changed && panel == KeysPanel.QUICK
        hostField = field
        shift = ShiftState.OFF
        if (!keepQuick) {
            if (panel == KeysPanel.QUICK) quick.left()
            panel = null
            quick.showing = false
        }
        popup = null
        enterCross = null
        candidatesAnimated = false
        candidatesExpanded = false
        candidateMenu = null
        closeCandidateUndo()
        digitsMore = false
        if (!changed && layer != KeyLayer.DIGITS) return
        val englishField = field == HostField.EMAIL || field == HostField.URL || field == HostField.PASSWORD
        if (englishField && chinese) {
            changeChinese(false)
            autoEnglish = true
        } else if (!englishField && autoEnglish) {
            autoEnglish = false
            if (!chinese && inputLanguage == InputLanguageSetting.CHINESE) changeChinese(true)
        }
        layer = when (field) {
            HostField.NUMBER, HostField.PHONE -> KeyLayer.DIGITS
            else -> KeyLayer.LETTERS
        }
    }

    // MARK: TouchHost

    override fun keyPressed(key: KeySpec, feedback: Boolean) {
        if (inParts && key.kind != KeyKind.Delete) touch.cancelDeletes()
        if (key.kind == KeyKind.Delete) {
            deleteHeld = key.id
            deletedDuringHold = false
            consumeDelete = false
        }
        pressedState(key.id).value = true
        if (key.kind.typesCharacter && showsKeyBubbles) bubbles = bubbles + key.id
        if (feedback) platform.feedback(feedbackKind(key.kind))
    }

    override fun keyReleased(id: String) {
        if (id == deleteHeld) { deleteHeld = null; deletedDuringHold = false; consumeDelete = false }
        pressedStates[id]?.value = false
        if (id in bubbles) bubbles = bubbles - id
    }

    private fun feedbackKind(kind: KeyKind) = when {
        kind.typesCharacter -> FeedbackKind.CHARACTER
        kind == KeyKind.Delete -> FeedbackKind.DELETE
        kind == KeyKind.Space -> FeedbackKind.SPACE
        kind == KeyKind.Return -> FeedbackKind.RETURN
        else -> FeedbackKind.FUNCTION
    }

    override fun fire(key: KeySpec, x: Float, y: Float) = perform(key.kind)

    override fun fireImmediately(key: KeySpec): KeyLayoutResult {
        perform(key.kind)
        return layout
    }

    private var lastShiftAt = 0L
    private var punctCycle: Pair<Long, Int>? = null

    /** 一个键的作用（iOS KeyboardModel.perform）。 */
    fun perform(kind: KeyKind) {
        if (performPartKey(kind)) return
        // 按了键（打字、删除、切换都算）：气泡、撤销条都收掉（iOS perform、feedEngine）。
        dismissCandidateMenu()
        closeCandidateUndo()
        if (kind !is KeyKind.Nine) punctCycle = null
        when (kind) {
            is KeyKind.Letter -> {
                val letter = if (shift == ShiftState.OFF) kind.letter else kind.letter.uppercase()
                output.send(KeyAction.Letter(letter[0]))
                if (shift == ShiftState.ONCE) shift = ShiftState.OFF
            }
            is KeyKind.Symbol -> typeSymbol(kind.symbol)
            is KeyKind.Nine -> nineKey(kind.digit)
            KeyKind.Shift -> {
                val now = now()
                shift = when {
                    shift == ShiftState.ONCE && now - lastShiftAt < DOUBLE_TAP -> ShiftState.LOCKED
                    shift == ShiftState.OFF -> ShiftState.ONCE
                    else -> ShiftState.OFF
                }
                lastShiftAt = now
            }
            KeyKind.Delete -> output.send(KeyAction.Backspace)
            KeyKind.Space -> {
                output.send(KeyAction.Space)
                // 数字符号页打完空格回到字母；九宫格数字键盘和原生一样留着，方便接着打数字（iOS spaceKey）。
                if (!isComposing && (layer == KeyLayer.NUMBERS || layer == KeyLayer.SYMBOLS)) switchLayer(KeyLayer.LETTERS)
            }
            KeyKind.Return -> output.send(KeyAction.Enter)
            KeyKind.ToggleChinese -> {
                val fromNine = nineGrid && chinese
                toggleChinese()
                quickFadeAt = if (fromNine && !chinese && !isComposing) now() else null
            }
            KeyKind.Globe -> output.switchInputMethod()
            KeyKind.Emoticon -> if (isComposing) output.send(KeyAction.ClearComposition) else openPanel(KeysPanel.KAOMOJI)
            KeyKind.Emoji -> openPanel(KeysPanel.EMOJI)
            KeyKind.QuickWords -> openQuickPanel()
            is KeyKind.Layer -> switchLayer(kind.target)
            KeyKind.DigitPunct -> typeSymbol(".")
            KeyKind.DigitsMore -> digitsMore = !digitsMore
            is KeyKind.QuickPunct -> typeSymbol(QuickPunct.tap(kind.chinese))
        }
    }

    /** 九宫格的数字键：打拼音；「'」打拼音时是分词，平时打「，」，连按换成。？！（和 iOS 一样）。 */
    private fun nineKey(digit: String) {
        if (digit != "'") {
            output.send(KeyAction.Raw(digit[0]))
            return
        }
        if (isComposing) {
            output.send(KeyAction.Raw('\''))
            return
        }
        val marks = if (chinese) listOf("，", "。", "？", "！") else listOf(",", ".", "?", "!")
        val now = now()
        val last = punctCycle
        if (last != null && now - last.first < PUNCT_CYCLE) {
            val next = (last.second + 1) % marks.size
            output.send(KeyAction.Backspace)
            output.commitText(marks[next])
            punctCycle = now to next
        } else {
            output.commitText(marks[0])
            punctCycle = now to 0
        }
    }

    fun typeSymbol(symbol: String) {
        // 数字和小数点走 Number（07-5）：全键盘打了 v 之后接上去出大写金额。
        if (symbol.length == 1 && (symbol[0].isDigit() || symbol == ".")) output.send(KeyAction.Number(symbol))
        else output.send(KeyAction.Punct(symbol, symbol))
    }

    private fun changeChinese(value: Boolean) {
        chinese = value
        shift = ShiftState.OFF
        predictions = emptyList()
        syncSchema()
    }

    fun switchLayer(target: KeyLayer) {
        leaveParts()
        layer = target
        digitsMore = false
        shift = ShiftState.OFF
    }

    override fun returnToLetters() = switchLayer(KeyLayer.LETTERS)

    // MARK: 回车的识意十字（第 70 条，EA2）

    override fun showEnterCross(key: KeySpec, originX: Float, originY: Float): Boolean {
        if (inParts) return false
        val enter = ai?.enterAI ?: return false
        if (enter.running || enter.empty) return false
        val m = metrics
        enterCross = EnterCrossPopup(key, keysWidth, enter.polish, enter.ask, originX, originY, sidePadding = m.sidePadding, topLimit = -m.topRow)
        platform.feedback(FeedbackKind.SPACE)
        return true
    }

    override fun moveEnterCross(x: Float, y: Float) {
        val cross = enterCross ?: return
        val choice = cross.choice(x, y)
        if (choice == cross.selected) return
        enterCross = cross.copy(selected = choice)
        // 进格时轻震一下（同九宫格十字）。
        if (choice != null) platform.feedback(FeedbackKind.SPACE)
    }

    override fun commitEnterCross() {
        val cross = enterCross ?: return
        enterCross = null
        val ai = ai ?: return
        when (cross.selected) {
            EnterCrossPopup.Choice.POLISH -> ai.polishKeyTapped()
            EnterCrossPopup.Choice.ASK -> ai.askKeyTapped()
            EnterCrossPopup.Choice.AUTO -> ai.enterAskTapped()
            null -> {}
        }
    }

    override fun cancelEnterCross() {
        enterCross = null
    }

    /** 截图用：直接摆出十字，选中 [choice]。 */
    fun debugEnterCross(choice: EnterCrossPopup.Choice?) {
        val key = layout.keys.firstOrNull { it.kind == KeyKind.Return } ?: return
        if (showEnterCross(key, key.cap.midX, key.cap.midY)) enterCross = enterCross?.copy(selected = choice)
    }

    fun setLayout(setting: KeyboardLayoutSetting) {
        if (setting != layoutSetting) leaveParts()
        if (setting == layoutSetting) return
        if (isComposing) output.send(KeyAction.ClearComposition)
        layoutSetting = setting
        platform.putString(PREF_LAYOUT, setting.key)
        syncSchema()
    }

    fun setDisplay(display: PinyinDisplay) {
        pinyinDisplay = display
        platform.putString(PREF_DISPLAY, display.key)
    }

    /**
     * 中文九宫格用 enclave_t9 方案，别的用 enclave。英文不用拼音引擎，不换（bug #35：英文为主时每次弹出都切一次方案，
     * 九宫格的人再切回中文又换回来，白占引擎线程）。
     */
    fun syncSchema() {
        if (chinese) output.send(KeyAction.Schema(showsNineKey))
    }

    // MARK: 弹出层

    override fun showPopup(key: KeySpec, originX: Float, originY: Float, held: Boolean): Boolean {
        if (inParts) return false
        partsPopupBatch = if (canStartParts) partsEpoch else null
        val kind = key.kind
        val m = metrics
        val crossOptions = when {
            kind is KeyKind.QuickPunct && held -> null
            else -> KeyLayout.cross(kind, chinese)
        }
        if (crossOptions != null) {
            val options = if (partsPopupBatch != null && kind is KeyKind.Nine && kind.digit == "8" && showsNineKey)
                crossOptions + (CrossDirection.DOWN to "拆") else crossOptions
            popup = KeyPopup.Cross(CrossPopup(key, options, keysWidth, originX to originY, nineKeyHeight = m.nineKeyHeight,
                sidePadding = m.sidePadding, topLimit = -m.topRow))
            hideBubble(key.id)
            return true
        }
        var row = KeyLayout.alternates(key, keysWidth) ?: return false
        if (kind is KeyKind.Letter && shift != ShiftState.OFF) row = row.uppercased()
        val useParts = partsPopupBatch != null && !showsNineKey && doublePinyin != null &&
            kind is KeyKind.Letter && kind.letter == "u"
        popup = KeyPopup.Alternates(if (useParts) AlternatesPopup.parts(key, row, keysWidth)
            else AlternatesPopup.make(key, row, keysWidth))
        hideBubble(key.id)
        return true
    }

    private fun hideBubble(id: String) {
        if (id in bubbles) bubbles = bubbles - id
    }

    override fun showLayoutMenu(key: KeySpec): Boolean {
        popup = KeyPopup.Menu(LayoutMenuPopup(key, keysWidth, layoutSetting, pinyinDisplay, topLimit = -metrics.topRow))
        return true
    }

    override fun movePopup(x: Float, y: Float) {
        popup = when (val p = popup) {
            is KeyPopup.Alternates -> KeyPopup.Alternates(p.popup.copy(selected = p.popup.index(x)))
            is KeyPopup.Cross -> KeyPopup.Cross(p.popup.copy(selected = p.popup.direction(x, y)))
            is KeyPopup.Menu -> KeyPopup.Menu(p.popup.copy(hover = p.popup.option(x, y)))
            null -> null
        }
    }

    override fun commitPopup() {
        val p = popup
        popup = null
        when (p) {
            is KeyPopup.Alternates -> {
                val option = p.popup.options[p.popup.selected]
                if (option == "拆") { partsPopupBatch?.let { enterParts(it) }; return }
                val kind = p.popup.key.kind
                if (kind is KeyKind.Letter && option.equals(kind.letter, ignoreCase = true)) perform(kind) else {
                    typeSymbol(option)
                    if (shift == ShiftState.ONCE) shift = ShiftState.OFF
                }
            }
            is KeyPopup.Cross -> {
                val option = p.popup.selected?.let { p.popup.options[it] } ?: return
                if (option == "拆") { partsPopupBatch?.let { enterParts(it) }; return }
                val kind = p.popup.key.kind
                // 九宫格字母键划出的字母：中文时交给引擎当选定的拼音字母。
                if (kind is KeyKind.Nine && kind.digit != "'" && showsNineKey) output.send(KeyAction.Raw(option.lowercase()[0]))
                else typeSymbol(option)
            }
            is KeyPopup.Menu -> {
                when (val hover = p.popup.hover) {
                    0, 1 -> {
                        // 在英文里选了拼音布局：先切回中文（iOS commitAlternate）。
                        val target = LayoutMenuPopup.OPTIONS_LAYOUT[hover]
                        if (target != layoutSetting) {
                            if (!chinese) toggleChinese()
                            setLayout(target)
                        }
                    }
                    2, 3 -> setDisplay(LayoutMenuPopup.OPTIONS_DISPLAY[hover - 2])
                    // 松手时没停在菜单上：什么都不做（同 iOS，长按就是要菜单，不再当成点了一下「中/英」）。
                    null -> {}
                }
            }
            null -> {}
        }
    }

    override fun cancelPopup() {
        popup = null
    }

    override fun setTrackpad(active: Boolean) {
        val ended = trackpadActive && !active
        trackpadActive = active
        if (ended) output.trackpadEnded()
    }

    override fun moveCursor(steps: Int) {
        output.moveCursor(steps)
        platform.feedback(FeedbackKind.FUNCTION)
    }

    // MARK: 面板、候选

    fun openPanel(value: KeysPanel) {
        leaveParts()
        popup = null
        if (panel == KeysPanel.QUICK && value != KeysPanel.QUICK) quick.left()
        panel = value
        quick.showing = value == KeysPanel.QUICK
    }

    fun closePanel() {
        if (panel == KeysPanel.QUICK) quick.left()
        panel = null
        quick.showing = false
    }

    // MARK: 常用语和剪贴板（07-9，iOS KeyboardModel+Clipboard.swift）

    // 起手后切换宿主、开始组字或出现联想，旧点击都不能再开关双栏。
    var quickGeneration by mutableStateOf(0L)
        private set
    private var pendingInput by mutableStateOf(false)
    private var quickFadeAt: Long? = null
    var holdingMic by mutableStateOf(false)
        private set

    fun pendingKeys(pending: Boolean) {
        if (pending && !pendingInput) partsEpoch++
        if (pending && !pendingInput) quickGeneration++
        pendingInput = pending
    }

    val showsQuickEntry: Boolean get() = !nineGrid && hostField != HostField.NUMBER && hostField != HostField.PHONE &&
        !isComposing && predictions.isEmpty() && !pendingInput && !candidatesExpanded &&
        (panel == null || panel == KeysPanel.QUICK) &&
        ai?.target != cn.enclavekb.enclave.ime.ai.AiController.Target.CARD && ai?.gate == null && ai?.searchPrompt == null

    fun consumeQuickFade(): Boolean {
        val at = quickFadeAt ?: return false
        quickFadeAt = null
        return now() - at in 0L..120L
    }

    fun toggleQuickEntry(generation: Long, wasOpen: Boolean) {
        if (!showsQuickEntry || generation != quickGeneration || wasOpen != (panel == KeysPanel.QUICK) ||
            touch.isTracking || holdingMic || pressedStates.values.any { it.value }) return
        if (quick.menu != null) {
            quick.menu = null
            return
        }
        platform.feedback(FeedbackKind.FUNCTION)
        if (wasOpen) closePanel() else openQuickPanel()
    }

    /** 打开「常用 / 剪贴板」：左常用语、右剪贴板，比例照上次。 */
    fun openQuickPanel() {
        quick.load()
        openPanel(KeysPanel.QUICK)
    }

    /** 点一条常用语：上屏并回到键盘。 */
    fun pickPhrase(text: String) {
        platform.feedback(FeedbackKind.CHARACTER)
        output.paste(text)
        closePanel()
    }

    /** 点剪贴板的一条：插入到光标处，面板不关（方便连续粘贴）。 */
    fun pasteClip(item: cn.enclavekb.enclave.clipboard.ClipItem) {
        platform.feedback(FeedbackKind.CHARACTER)
        quick.menu = null
        output.paste(item.text)
    }

    fun clipAction(action: QuickPanelState.ClipAction, item: cn.enclavekb.enclave.clipboard.ClipItem) {
        // 复制一条记录是键盘自己写的剪贴板：不是待回的复制，帮回键不弹（iOS performClipAction .copy 里的 noteOwnCopy）。
        if (action == QuickPanelState.ClipAction.COPY) ai?.noteOwnCopy()
        quick.perform(action, item, ::showPhraseSaved, output::paste)?.let { showToast(platform.text(it)) }
    }

    internal fun showPhraseSaved(added: Boolean) {
        if (added) {
            showToast(platform.text(R.string.ime_added_to_phrases), platform.text(R.string.ime_added_to_phrases_detail), 2500L)
        } else {
            showToast(platform.text(R.string.ime_already_in_phrases))
        }
    }

    /** 长按菜单里出不出绿色的「帮回这条」（iOS ClipMenu.showsHelp）：润色接口能用，单号、链接、纯数字、邮箱这类不出。 */
    fun showsHelpFor(item: cn.enclavekb.enclave.clipboard.ClipItem): Boolean =
        ai?.helpReplyAvailable == true && cn.enclavekb.enclave.ai.HelpReply.suits(item.text)

    /**
     * 剪贴板长按「帮回这条」（iOS helpFromClip）：用本机存好的这一条，不读剪贴板。先过接口和同意卡（这时面板还开着），
     * 过了再把这条挪到最前、收起面板，用当前润色风格帮回。
     */
    fun helpFromClip(item: cn.enclavekb.enclave.clipboard.ClipItem) {
        quick.menu = null
        val ai = ai ?: return
        ai.helpFromText(item.text) {
            quick.bump(item)
            closePanel()
        }
    }

    /** 点「点一下粘贴」那一行。 */
    fun pasteNewClipboard() {
        platform.feedback(FeedbackKind.CHARACTER)
        quick.pasteNew(output::paste)
    }

    /** 表情、颜文字面板里点了一个：上屏，记进最近用过的。面板不关（和 iOS 一样）。 */
    fun pickFromPanel(text: String) {
        output.commitText(text)
        platform.feedback(FeedbackKind.CHARACTER)
        if (panel == KeysPanel.KAOMOJI) {
            platform.putString(PREF_RECENT_KAOMOJI, EmojiData.pushRecent(recentKaomoji(), text, 8).joinToString("\n"))
        } else {
            platform.putString(PREF_RECENT_EMOJI, EmojiData.pushRecent(recentEmoji(), text, 30).joinToString("\n"))
        }
    }

    fun recentEmoji(): List<String> = platform.getString(PREF_RECENT_EMOJI)?.split('\n')?.filter { it.isNotEmpty() } ?: emptyList()
    fun recentKaomoji(): List<String> = platform.getString(PREF_RECENT_KAOMOJI)?.split('\n')?.filter { it.isNotEmpty() } ?: emptyList()

    fun confirmSpelling(batch: Long, raw: String): Boolean {
        if (pendingInput || batch != candidateBatch || raw != rawInput || !isComposing || !chinese) return false
        output.send(KeyAction.ConfirmSpelling(batch, raw))
        return true
    }

    fun selectPrediction(index: Int, revision: Long = predictionRevision) {
        if (pendingInput || revision != predictionRevision || isComposing) return
        val word = predictions.getOrNull(index) ?: return
        platform.feedback(FeedbackKind.CHARACTER)
        output.send(if (chinese && candidateBatch != 0L) KeyAction.Candidate(index, candidateBatch, word, prediction = true)
            else KeyAction.Candidate(index))
    }

    fun dismissPredictions() {
        predictions = emptyList()
        output.send(KeyAction.DismissPredictions)
    }

    fun selectCandidate(index: Int, batch: Long = candidateBatch) {
        if (pendingInput || batch != candidateBatch) return
        val word = candidates.getOrNull(index) ?: return
        // 气泡开着时点候选只关气泡。
        if (candidateMenu != null) return dismissCandidateMenu()
        platform.feedback(FeedbackKind.CHARACTER)
        output.send(if (batch != 0L) KeyAction.Candidate(index, batch, word) else KeyAction.Candidate(index))
    }

    fun emojiCatalog(): List<EmojiData.Section> = platform.emojiCatalog()

    fun textWidth(text: String): Float = platform.textWidth(text, CandidateRows.FONT_SIZE)

    private var moreRequested: String? = null

    /** 候选栏滑到头、展开整页：多取一些候选（同一组只取一次）。 */
    fun loadMore() {
        val key = rawInput + "|" + composition + "|" + candidates.size
        if (moreRequested == key) return
        moreRequested = key
        output.send(KeyAction.LoadMoreCandidates)
    }

    fun toggleCandidates() {
        if (inParts) {
            candidatesAnimated = false
            candidatesExpanded = !candidatesExpanded
            return
        }
        candidatesAnimated = true
        candidatesExpanded = !candidatesExpanded
        if (candidatesExpanded) loadMore()
    }

    fun deleteKey() {
        if (performPartKey(KeyKind.Delete)) return
        closeCandidateUndo()
        platform.feedback(FeedbackKind.DELETE)
        output.send(KeyAction.Backspace)
    }

    fun clearComposition() {
        closeCandidateUndo()
        platform.feedback(FeedbackKind.FUNCTION)
        output.send(KeyAction.ClearComposition)
    }

    fun mic(down: Boolean) {
        holdingMic = down
        output.mic(down)
    }
    fun micSlide(cancel: Boolean) = output.micSlide(cancel)
    fun voiceCancel() = output.voiceCancel()
    fun hideKeyboard() = output.hideKeyboard()
    fun openApp() = output.openApp()

    // MARK: 拼音栏

    /** 九宫格原始输入拆成三段：分段选过的、已经选定的拼音、还没定的数字（iOS pinyinSplit）。 */
    private fun pinyinSplit(): Triple<String, String, String> {
        val raw = rawInput
        val end = minOf(selections.lastOrNull()?.first ?: 0, raw.length)
        val open = raw.drop(end).dropWhile { it == '\'' }
        val selected = raw.take(end)
        val lastLetter = open.indexOfLast { it.isLetter() }
        if (lastLetter < 0) return Triple(selected, "", open)
        val rest = open.substring(lastLetter + 1).dropWhile { it == '\'' }
        return Triple(selected, open.substring(0, lastLetter + 1), rest)
    }

    /**
     * 第一个还没定的字的读法，长的在前，最后是单个字母；首选候选的读法排第一（94664 的「中」：zhong 在 xiong 前面）。
     * 一样长的读法按它能打出的最常用词排（iOS rankedByLikelihood，0.94 方案第 6 步），查不到时按字母顺序。
     */
    val pinyinOptions: List<String>
        get() {
            if (!showsNineKey || !isComposing) return emptyList()
            val (_, fixed, rest) = pinyinSplit()
            val options = rankedByLikelihood(PinyinSyllables.options(rest.takeWhile { it.isDigit() })).toMutableList()
            val top = firstOpenSyllable(fixed)
            val index = top?.let(options::indexOf) ?: -1
            if (index > 0) options.add(0, options.removeAt(index))
            return options
        }

    /** 一样长的音节按「以它开头的最常用词」排，长的仍在前、单个字母仍在最后；分数一样时保持原来的字母顺序（稳定排序）。 */
    private fun rankedByLikelihood(options: List<String>): List<String> {
        val result = ArrayList<String>(options.size)
        var start = 0
        // 一段一段排：连着的一样长的读法为一段，段与段的先后不动。
        while (start < options.size) {
            var end = start
            while (end < options.size && options[end].length == options[start].length) end++
            result += options.subList(start, end).sortedBy { platform.syllableCost(it) ?: Double.POSITIVE_INFINITY }
            start = end
        }
        return result
    }

    private fun firstOpenSyllable(fixed: String): String? {
        val spelling = composition.dropWhile { it.code > 127 }
        val syllables = spelling.split(' ', '\'').filter { it.isNotEmpty() }
        val fixedCount = if (fixed.isEmpty()) 0 else fixed.split('\'').size
        val syllable = syllables.getOrNull(fixedCount) ?: return null
        return syllable.lowercase().takeIf { s -> s.all { it.isLetter() } }
    }

    /** 全键盘：正在拼的拼音有几种切法时并列（xi'an、xian），现在这种在前；只有一种时不列。双拼的按键串没有别的切法（同 iOS）。 */
    val pinyinSegmentations: List<String>
        get() {
            if (showsNineKey || doublePinyin != null || !isComposing || !composition.all { it.code < 128 }) return emptyList()
            val letters = rawInput.filter { it.isLetter() }.lowercase()
            if (letters.isEmpty() || letters.length > 16) return emptyList()
            val current = composition.split(' ', '\'').filter { it.isNotEmpty() }.joinToString("'").lowercase()
            val options = PinyinSyllables.segmentations(letters).toMutableList()
            val index = options.indexOf(current)
            if (index > 0) options.add(0, options.removeAt(index))
            return if (options.size > 1) options else emptyList()
        }

    /** 分段选过、还没上屏的词（九宫格）。 */
    val selectedWords: String get() = if (showsNineKey && isComposing) selections.joinToString("") { it.second } else ""

    /** 选定一个音节：把对应的数字换成字母交回引擎，后面的数字接着拼；分段选过的词重输后选回来。 */
    fun choosePinyin(syllable: String) {
        platform.feedback(FeedbackKind.CHARACTER)
        val (selected, fixed, rest) = pinyinSplit()
        var open = if (fixed.isEmpty()) syllable else "$fixed'$syllable"
        val remaining = rest.drop(syllable.length)
        if (remaining.isNotEmpty()) open += (if (remaining.startsWith("'")) "" else "'") + remaining
        val raw = if (selected.isEmpty() || selected.endsWith("'")) selected + open else "$selected'$open"
        output.send(KeyAction.ReplaceInput(raw))
    }

    /** 横屏全键盘候选栏最前面那颗切法键上的字：现在的切法（ni'hao）。 */
    val currentSegmentation: String
        get() = composition.split(' ', '\'').filter { it.isNotEmpty() }.joinToString("'")

    fun toggleSegmentMenu() {
        platform.feedback(FeedbackKind.CHARACTER)
        segmentMenu = !segmentMenu && (pinyinSegmentations.isNotEmpty() || correctedReading != null || parts?.inline == true)
    }

    // MARK: 纠错读法（iOS KeyboardModel+Typing correctedReading、SidePinyin correctionNote）

    /** 拼音行上的纠正读法。九宫格拿不到完整拼写、全键盘拼写对不上改过的键时不列。 */
    val correctedReading: CorrectedReading?
        get() {
            val correction = correction ?: return null
            if (!isComposing) return null
            val spelled = correction.reading.lowercase().split(' ', '\'').filter { it.isNotEmpty() }.joinToString("'")
            val letters = spelled.filter { it != '\'' }
            // 双拼按的是键对：读法是改过的键对拼出的全拼（ni'hui），改过的键所在的音节整个标出来（SP9）。
            val scheme = doublePinyin
            if (!showsNineKey && scheme != null) return doublePinyinCorrectedReading(correction, spelled, scheme)
            val text = when {
                showsNineKey -> {
                    if (letters.isEmpty() || !letters.all { it in 'a'..'z' } || PinyinSyllables.digits(letters) != correction.corrected) return null
                    spelled
                }
                letters == correction.corrected -> spelled
                else -> PinyinSyllables.segmentations(correction.corrected, limit = 1).firstOrNull() ?: correction.corrected
            }
            val changed = changedKeys(correction)
            val marked = HashSet<Int>()
            var key = 0
            text.forEachIndexed { offset, char ->
                if (char == '\'') return@forEachIndexed
                if (key in changed) marked += offset
                key++
            }
            return CorrectedReading(text, marked, correction.place)
        }

    private fun doublePinyinCorrectedReading(correction: cn.enclavekb.enclave.logic.engine.PendingCorrection, spelled: String, scheme: DoublePinyin): CorrectedReading {
        val groups = DoublePinyin.pairs(correction.corrected)
        var syllables = spelled.split('\'')
        if (syllables.size != groups.size) {
            syllables = groups.map { group ->
                scheme.readings[group.keys] ?: DoublePinyin.retroflexKeys.entries.firstOrNull { it.value.toString() == group.keys }?.key ?: group.keys
            }
        }
        val changed = changedKeys(correction)
        val marked = HashSet<Int>()
        var offset = 0
        syllables.forEachIndexed { index, syllable ->
            if (index > 0) offset += 1
            val group = groups.getOrNull(index)
            if (group != null && (maxOf(group.start, changed.first) < minOf(group.end, changed.last + 1) ||
                    (changed.isEmpty() && changed.first in group.start until group.end))
            ) {
                marked += offset until offset + syllable.length
            }
            offset += syllable.length
        }
        return CorrectedReading(syllables.joinToString("'"), marked, correction.place)
    }

    /** 全键盘拼音行、横屏切法列表的各项：原样的切法，加上纠正读法（拼不成时排第一，拼得成时排第二）。 */
    val pinyinRowSegmentations: List<String>
        get() {
            val options = pinyinSegmentations.toMutableList()
            val reading = correctedReading ?: return options
            options.remove(reading.text)
            options.add(if (reading.place == 1) 0 else minOf(1, options.size), reading.text)
            return options
        }

    /** 纠正读法右边的灰字：改了哪个字母（「按错 u → o」「按反了」「漏打一个字母」）。 */
    val correctionNote: CorrectionNote?
        get() {
            val correction = correction ?: return null
            val typed = correction.typed
            val fixed = correction.corrected
            return when {
                typed.length == fixed.length -> {
                    val diffs = typed.indices.filter { typed[it] != fixed[it] }
                    when (diffs.size) {
                        1 -> CorrectionNote.Typo(typed[diffs[0]], fixed[diffs[0]])
                        2 -> CorrectionNote.Swapped
                        else -> CorrectionNote.Other
                    }
                }
                typed.length < fixed.length -> CorrectionNote.Missed
                else -> CorrectionNote.Extra
            }
        }

    /**
     * 双拼的拼音行要不要换成纠正后的读法（iOS PinyinRow.doublePinyinBody）：首选就是纠正的词、没分段选过、
     * 纠正的就是现在按的这串键。
     */
    val doublePinyinCorrection: cn.enclavekb.enclave.logic.engine.PendingCorrection?
        get() {
            val c = correction ?: return null
            if (showsNineKey || doublePinyin == null || selections.isNotEmpty()) return null
            return c.takeIf { it.place == 1 && it.typed == rawInput }
        }

    /** 点了纠正读法：按改过的串重输，候选换成按它出（记一步，按删除能退回）。双拼列的是全拼读法，重输用改过的键对。 */
    fun chooseCorrectedReading(reading: String) {
        segmentMenu = false
        platform.feedback(FeedbackKind.CHARACTER)
        val input = if (!showsNineKey && doublePinyin != null) correction?.corrected ?: reading else reading
        output.send(KeyAction.ReplaceInput(input, keep = 0))
    }

    /** 全键盘点了一种切法：按这种切法重输。 */
    fun chooseSegmentation(segmentation: String) {
        segmentMenu = false
        platform.feedback(FeedbackKind.CHARACTER)
        output.send(KeyAction.ReplaceInput(segmentation, keep = 0))
    }

    /** 侧边拼音列顶上那个选过的词：点了退回（按选之前的原始输入重打）。 */
    fun unselectLastWord() {
        platform.feedback(FeedbackKind.CHARACTER)
        val kept = selections.dropLast(1)
        output.send(KeyAction.ReplaceInput(rawInput, keep = kept.size, choice = false))
    }

    private var toastTask: Cancellable? = null

    fun showToast(text: String) = showToast(text, null)

    /** 有第二行时显示 4.5 秒（要看清去哪里处理），一行的 2 秒。 */
    fun showToast(text: String, detail: String?) = showToast(text, detail, if (detail != null) 4500L else 2000L)

    private fun showToast(text: String, detail: String?, durationMs: Long) {
        toast = text
        toastDetail = detail
        toastTask?.cancel()
        toastTask = platform.scheduler.schedule(durationMs) {
            toast = null
            toastDetail = null
        }
    }

    var clock: () -> Long = { System.nanoTime() / 1_000_000 }
    private fun now() = clock()

    companion object {
        /** 改过的键在改过的串里的位置：去掉和原样相同的开头、结尾，剩下的就是按反、换掉、补进的字母（多打删掉的没法标）。 */
        fun changedKeys(correction: cn.enclavekb.enclave.logic.engine.PendingCorrection): IntRange {
            val typed = correction.typed
            val fixed = correction.corrected
            var head = 0
            while (head < minOf(typed.length, fixed.length) && typed[head] == fixed[head]) head++
            var tail = 0
            while (tail < minOf(typed.length, fixed.length) - head && typed[typed.length - 1 - tail] == fixed[fixed.length - 1 - tail]) tail++
            return head until maxOf(head, fixed.length - tail)
        }

        /** 纠正时原样按的键里被换掉、按反、多按的那几个（SP9，双拼按键小块里标浅紫）。 */
        fun typedChangedKeys(correction: cn.enclavekb.enclave.logic.engine.PendingCorrection): Set<Int> {
            val typed = correction.typed.length
            val fixed = correction.corrected.length
            val range = changedKeys(correction)
            val upper = minOf(typed, maxOf(range.first, typed - (fixed - (range.last + 1))))
            return (range.first until maxOf(range.first, upper)).toSet()
        }

        /** 删了候选后撤销条留多久（iOS 3 秒）。 */
        const val CANDIDATE_UNDO_MS = 3000L
        /** 长按候选多久弹气泡（iOS 0.45 秒）。 */
        const val CANDIDATE_LONG_PRESS_MS = 450L
        const val PREF_LAYOUT = "keyboardLayout"
        const val PREF_DISPLAY = "pinyinDisplay"
        const val PREF_QUICK_PUNCT = "quickPunctSide"
        const val PREF_INPUT_LANGUAGE = "inputLanguage"
        const val PREF_HINT_MODE = "doublePinyinHintMode"
        /** 键盘自己记的：双拼「点拼音上屏全拼」说过了（同 iOS，存在键盘自己的存储里）。 */
        const val PREF_FULL_PINYIN_TIP = "doublePinyin.fullPinyinTipShown"
        const val PREF_RECENT_EMOJI = "keyboard.recentEmoji"
        const val PREF_RECENT_KAOMOJI = "keyboard.recentKaomoji"
        private const val DOUBLE_TAP = 350L
        /** 九宫格「'」连点换标点的间隔（iOS cyclePunctuation 0.8 秒）。 */
        private const val PUNCT_CYCLE = 800L
    }
}
