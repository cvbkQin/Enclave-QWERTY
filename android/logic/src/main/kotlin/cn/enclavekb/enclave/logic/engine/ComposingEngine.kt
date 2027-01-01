package cn.enclavekb.enclave.logic.engine

import cn.enclavekb.enclave.logic.correction.CorrectionMemory
import cn.enclavekb.enclave.logic.correction.CorrectionMerge
import cn.enclavekb.enclave.logic.correction.Corrector
import cn.enclavekb.enclave.logic.correction.TouchTrail
import cn.enclavekb.enclave.logic.pinyin.DoublePinyin
import cn.enclavekb.enclave.logic.predict.EmojiTable
import cn.enclavekb.enclave.logic.quick.QuickInput
import java.time.LocalDateTime

/**
 * 引擎外层，对应 iOS 的 Keyboard/RimeEngine.swift（加上 QueuedEngine.swift 里插 emoji、日期和 v + 数字的那部分）：
 * - 分段选词后把整句剩下的部分排在候选第一个（选「天道酬勤」的「天道」后，「酬勤」排首位）；
 * - 纠错层：输入像打错了，用第二个会话试打改过的串，把纠正的词插进候选（拼不成放首选，拼得成放第二位）；
 * - 九宫格分段选词（enclave_t9_state.lua 写的 enclave_selected）；
 * - emoji、rq/sj/xq 日期时间插进候选，v + 数字出大写金额。
 *
 * 不是线程安全的：只在引擎线程上调用（librime 也一样）。会话由调用的地方管（[session] 每次取现在的那个，
 * 换了会话就从头来），试打用的第二个会话由 [probeFactory] 建。
 */
class ComposingEngine(
    private val session: () -> EngineSession?,
    private val probeFactory: () -> EngineSession? = { null },
    var config: Config = Config(),
) {
    /** 纠错、emoji 这些可选的东西；键盘弹出时按设置换一份。 */
    data class Config(
        /** 现在的方案是九宫格（enclave_t9）。 */
        val nineKey: Boolean = false,
        /** 全键盘、九宫格的纠错器（表没打进 APK 时为 null，就不纠）。 */
        val qwertyCorrector: Corrector? = null,
        val nineKeyCorrector: Corrector? = null,
        /** 部署的词库全键盘是双拼时的纠错器（按键对纠）。 */
        val doublePinyinCorrector: Corrector? = null,
        val doublePinyin: DoublePinyin? = null,
        /** 双拼也认全拼：分不清按的是哪种，不纠。 */
        val doublePinyinMixFull: Boolean = false,
        /** 设置里的「自动纠错」开关。 */
        val correctsQwerty: Boolean = true,
        val correctsNineKey: Boolean = true,
        val memory: CorrectionMemory? = null,
        val touchTrail: TouchTrail? = null,
        val emoji: EmojiTable? = null,
        /** rq、sj、xq 出日期时间（全键盘）。 */
        val dateShortcuts: Boolean = true,
        /** 填了简码的常用语（候选里的样子）：打简码时排第一，纠错不把它挤下去。 */
        val priorityPhrases: Set<String> = emptySet(),
        val now: () -> LocalDateTime = { LocalDateTime.now() },
    )

    private var current: EngineSession? = null

    /** 拼写栏（引擎的 preedit）；v + 数字时是「v123」。 */
    val composition: String get() = vDigits?.let { "v$it" } ?: engineComposition

    /** 候选栏上的候选（插了 emoji、日期的）；v + 数字时是大写金额那几个。 */
    val candidates: List<String> get() = vDigits?.let(QuickInput::numberCandidates) ?: display

    val isComposing: Boolean get() = composition.isNotEmpty()

    /** 九宫格分段选过、还没上屏的词，按顺序。 */
    var selections: List<InputSelection> = emptyList()
        private set

    /** 刚选了纠正的词上屏：原样按的键和上屏的字。紧接着按删除就撤回（见 InputController）。 */
    var lastCorrection: CommittedCorrection? = null
        private set

    /** 纠错层这会儿插进候选的纠正（拼音行要列出它的读法）。 */
    val pendingCorrection: PendingCorrection? get() = correction?.shown

    private var engineComposition = ""
    /** 引擎的候选，加上整句剩余、纠正词（不含 emoji、日期）。 */
    private var engineCandidates: MutableList<String> = mutableListOf()
    /** 候选栏上的：engineCandidates 插上 extras。 */
    private var display: List<String> = emptyList()
    private var extras: List<Extra> = emptyList()
    /** 分段选词后接着整句的剩下部分，排在候选第一个；引擎自己的候选从 hintOffset 开始。 */
    private var remainder: String? = null
    private val hintOffset: Int get() = if (remainder == null) 0 else 1
    private var correction: Insertion? = null
    private var chosenSyllable: String? = null
    private var declinedContext: Int? = null
    private var correcting = false
    private var probe: EngineSession? = null
    private var probeNineKey = false
    private var vDigits: String? = null

    /** 纠错和同码消歧不同时插。shown 为空的是消歧，removed 记录原生候选的位置。 */
    private data class Insertion(
        val index: Int,
        val text: String,
        var removed: Int?,
        val shown: PendingCorrection?,
    )

    /** 插进候选的 emoji（选它 = 选它前面那个词，上屏换成 emoji）或日期时间（直接上屏）。index 是在候选栏上的位置。 */
    private data class Extra(val index: Int, val text: String, val source: Int?, val word: String?, val supplementary: Boolean = false)

    fun isSupplementaryEmoji(index: Int) = vDigits == null && extras.any { it.index == index && it.supplementary }

    companion object {
        /** 每次按键只取够候选栏第一屏，取得越多引擎查得越深；滑到头或展开整页时再补到 CANDIDATE_LIMIT。 */
        const val FIRST_PAGE = 30
        const val CANDIDATE_LIMIT = 150
    }

    /** 候选能不能插 emoji：没有分段选过的词、首选不是整句剩下的部分。 */
    private val offersEmoji: Boolean get() = remainder == null && selections.isEmpty()

    /** 整词英文不得接管已选拼音、分段尾词、日期、数字，或具有专用含义的简码。 */
    val permitsWholeWord: Boolean get() = offersEmoji && chosenSyllable == null && vDigits == null &&
        isComposing && QuickInput.dateCandidates(rawInput) == null &&
        candidates.firstOrNull() !in config.priorityPhrases
    val attachedIndices: Set<Int> get() = extras.mapTo(mutableSetOf()) { it.index }

    /** 现在的会话；换了会话（引擎重启、重新部署）就丢掉旧状态。 */
    private fun live(): EngineSession? {
        val s = session()
        if (s !== current) {
            current = s
            declinedContext = null
            clearState()
        }
        return s
    }

    private fun clearState() {
        chosenSyllable = null
        engineComposition = ""
        engineCandidates = mutableListOf()
        display = emptyList()
        extras = emptyList()
        selections = emptyList()
        remainder = null
        correction = null
        vDigits = null
    }

    /** 引擎收到的原始按键（九宫格是数字，选过拼音的部分是字母）。 */
    val rawInput: String get() = vDigits?.let { "v$it" } ?: (current?.input() ?: "")

    // MARK: 打字

    /** 输入一个字母（九宫格是数字）。返回要立刻上屏的文字；null 表示进入了组字。 */
    fun input(letter: String): String? {
        vDigits = null
        remainder = null
        lastCorrection = null
        val s = live() ?: return letter
        var handled = false
        for (c in letter) handled = s.processKey(c.code) || handled
        val commit = refresh(s)
        // 引擎不接的键（比如没在组字时的个别符号）原样上屏。
        if (!handled && !isComposing) return (commit ?: "") + letter
        return commit
    }

    /** 组字中按删除键：引擎处理并返回 true；没在组字返回 false。 */
    fun backspace(): Boolean {
        vDigits?.let { digits ->
            vDigits = if (digits.length > 1) digits.dropLast(1) else null
            return true
        }
        val s = live() ?: return false
        if (!isComposing) return false
        remainder = null
        // 分段选过词时，Rime 的删除先把最后选的词退回成拼音。
        s.processKey(EngineSession.BACKSPACE)
        refresh(s)
        return true
    }

    /** 全键盘只打了 v、或已经在打 v 后面的数字时，数字和小数点接上去（快捷输入的大写金额）。 */
    fun acceptsNumberKey(key: String): Boolean {
        if (!QuickInput.isNumberKey(key) || config.nineKey) return false
        return vDigits != null || rawInput == "v"
    }

    fun inputNumberKey(key: String) {
        vDigits = (vDigits ?: "") + key
    }

    /** 选候选栏上第 index 个，返回要上屏的文字。 */
    fun select(index: Int): String? {
        vDigits?.let {
            val chosen = candidates.getOrNull(index)
            reset()
            return chosen
        }
        val s = live() ?: return null
        if (!isComposing) return null
        extras.firstOrNull { it.index == index }?.let { extra ->
            if (extra.source != null) {
                // 选 emoji = 选它前面那个词（Rime 照常学词），上屏的换成 emoji。
                val commit = selectEngine(s, extra.source)
                return if (commit == extra.word) extra.text else commit
            }
            reset()
            return extra.text
        }
        return selectEngine(s, index - extras.count { it.index < index })
    }

    /** 候选长按「删除」：删掉用户词库里学到的这个词。插进去的、删不了的返回 false。 */
    fun deleteCandidate(index: Int): Boolean {
        if (vDigits != null) return false
        val s = live() ?: return false
        if (!isComposing || index !in display.indices || extras.any { it.index == index }) return false
        val engineIndex = index - extras.count { it.index < index }
        if (engineIndex < hintOffset) return false
        val insertion = correction
        val native = if (insertion != null && insertion.index == engineIndex) {
            if (insertion.shown != null) return false
            insertion.removed ?: return false
        } else rimeIndex(engineIndex)
        val deleted = s.deleteCandidate(native)
        remainder = null
        refresh(s)
        return deleted
    }

    /**
     * 放弃候选，把拼写原样上屏（回车键，切中英、收起键盘时也走这里）。
     * 九宫格的原始输入是数字：上屏拼音行显示的那串（按了的键一个一个字母，[NineKeySpelling]），
     * 不是首选补全出来的整拼（iOS bug #60：划出 G 或按一下 4 再确认，上屏 g，不是 gao）。
     */
    fun commitComposition(): String? {
        vDigits?.let {
            reset()
            return it
        }
        val s = live() ?: return null
        if (!isComposing) return null
        val raw = if (config.nineKey) {
            NineKeySpelling.committed(engineComposition, s.input() ?: "", selections.lastOrNull()?.end ?: 0)
        } else {
            s.input()
        }
        s.clear()
        remainder = null
        refresh(s)
        return raw
    }

    /** 只有明确选音且替换了整串数字才能补查第 5、6 项，普通重输不扩大范围。 */
    fun choosePinyin(raw: String, keeping: List<InputSelection> = emptyList()) {
        val full = config.nineKey && keeping.isEmpty() && offersEmoji && EmojiCandidate.fullChoice(raw, rawInput)
        replaceInput(raw, keeping)
        if (full && rawInput == raw) {
            chosenSyllable = raw
            rebuildDisplay()
        }
    }

    /** 整段换掉原始输入（九宫格选拼音、撤回纠错）。分段选过的词重输后再选回来。 */
    fun replaceInput(raw: String, keeping: List<InputSelection> = emptyList()) {
        chosenSyllable = null
        vDigits = null
        val s = live() ?: return
        remainder = null
        s.clear()
        for (c in raw) s.processKey(c.code)
        refresh(s, allowContext = keeping.isEmpty())
        for (selection in keeping) {
            loadMoreCandidates()
            val index = engineCandidates.indices.firstOrNull { engineCandidates[it] == selection.text && it != correction?.index } ?: break
            s.selectCandidate(rimeIndex(index))
            refresh(s)
            val last = selections.lastOrNull()
            if (last == null || last.text != selection.text || last.end < selection.end) break
        }
    }

    fun reset() {
        vDigits = null
        current?.takeIf { it.isAlive }?.clear()
        clearState()
        lastCorrection = null
    }

    fun endSession() {
        declinedContext = null
        reset()
    }

    /** 键盘收起：试打用的会话也关掉。 */
    fun close() {
        endSession()
        probe?.destroy()
        probe = null
    }

    /** 候选栏滑到头、展开整页时调用：在已经取到的后面接着取，一共到 CANDIDATE_LIMIT 个。 */
    fun loadMoreCandidates() {
        val s = current ?: return
        if (vDigits != null || engineComposition.isEmpty()) return
        // 已经从 Rime 取了几个：扣掉插进去的整句剩余、纠正词，加回被拿掉的重复词。
        var loaded = engineCandidates.size - hintOffset
        correction?.let { loaded += (if (it.removed == null) 0 else 1) - 1 }
        if (loaded < FIRST_PAGE || loaded >= CANDIDATE_LIMIT) return
        val more = s.candidates(loaded, CANDIDATE_LIMIT - loaded).toMutableList()
        val c = correction
        val duplicate = if (c != null && c.removed == null) more.indexOf(c.text) else -1
        if (c != null && duplicate >= 0) {
            // 纠正词在后面那页里又出现了：拿掉，留着它插进去的那个。
            more.removeAt(duplicate)
            c.removed = loaded + duplicate
        }
        engineCandidates.addAll(more)
        rebuildDisplay()
    }

    // MARK: 内部

    private fun selectEngine(s: EngineSession, index: Int): String? {
        if (index !in engineCandidates.indices) return null
        if (remainder != null && index == 0) return selectRemainder(s)
        lastCorrection = null
        val c = correction
        if (c != null && index == c.index) {
            if (c.shown != null) return selectCorrection(s, c.text, c.shown)
            val native = c.removed
            if (native != null) {
                s.selectCandidate(native)
                return refresh(s)
            }
            // 本机副会话拼出的句子没有原生位置，直接上屏，禁止试选相邻词。
            reset()
            return c.text
        }
        // 纠正的词放在首选，却选了原样的首选（在第二位）：这个输入以后难纠一点。
        if (c != null && c.index == 0 && index == 1) {
            if (c.shown == null) declinedContext = rawInput.hashCode()
            else config.memory?.declined(rawInput)
        }
        val top = engineCandidates.firstOrNull()
        val chosen = engineCandidates.getOrNull(index)
        val rime = rimeIndex(index)
        remainder = null
        s.selectCandidate(rime)
        val commit = refresh(s)
        // 选了首选整句的开头一段：剩下的部分排在候选第一个。
        if (commit == null && engineComposition.isNotEmpty() && top != null && !chosen.isNullOrEmpty() &&
            top.length > chosen.length && top.startsWith(chosen)
        ) {
            val rest = top.substring(chosen.length)
            if (engineCandidates.firstOrNull() != rest) {
                // 重新读一遍候选，整句剩余插在最前（这时不插纠正词，编号才对得上）。
                remainder = rest
                refresh(s)
            }
        }
        return commit
    }

    /** 选「整句剩下的部分」：在 Rime 的候选里一段段选出同样的字（先挑最长的），学词、上屏都照常走 Rime。 */
    private fun selectRemainder(s: EngineSession): String? {
        var rest = remainder ?: return null
        remainder = null
        refresh(s)
        val commit = StringBuilder()
        while (rest.isNotEmpty() && engineComposition.isNotEmpty()) {
            loadMoreCandidates()
            val c = correction
            var bestIndex = -1
            for ((i, text) in engineCandidates.withIndex()) {
                if (text.isEmpty() || !rest.startsWith(text) || i == c?.index) continue
                if (bestIndex < 0 || text.length > engineCandidates[bestIndex].length) bestIndex = i
            }
            if (bestIndex < 0) break
            val text = engineCandidates[bestIndex]
            s.selectCandidate(rimeIndex(bestIndex))
            refresh(s)?.let { commit.append(it) }
            rest = rest.substring(text.length)
        }
        return commit.toString().ifEmpty { null }
    }

    /** 选了纠正词：把输入换成改过的串，在它的候选里选同样的字（Rime 照常学词、上屏）。 */
    private fun selectCorrection(s: EngineSession, text: String, shown: PendingCorrection): String? {
        val typed = s.input() ?: ""
        config.memory?.accepted(typed)
        correcting = true
        try {
            replaceInput(shown.corrected)
            loadMoreCandidates()
            val index = engineCandidates.indexOf(text)
            if (index < 0) return null
            s.selectCandidate(index)
            val commit = refresh(s)
            if (commit != null && engineComposition.isEmpty()) lastCorrection = CommittedCorrection(typed, commit)
            return commit
        } finally {
            correcting = false
        }
    }

    /** 候选的位置换成 Rime 自己的编号：扣掉前面插进去的整句剩余、纠正词，补上被拿掉的重复词。 */
    private fun rimeIndex(index: Int): Int {
        var rime = index - hintOffset
        correction?.let { c ->
            if (index > c.index) rime -= 1
            val removed = c.removed
            if (removed != null && rime >= removed) rime += 1
        }
        return rime
    }

    /** 读出上屏文字、拼写和候选词。 */
    private fun refresh(s: EngineSession, allowContext: Boolean = true): String? {
        val commit = s.commit()
        engineComposition = s.preedit() ?: ""
        engineCandidates = if (engineComposition.isEmpty()) mutableListOf() else s.candidates(0, FIRST_PAGE).toMutableList()
        selections = if (engineComposition.isEmpty()) emptyList() else readSelections(s)
        chosenSyllable = chosenSyllable?.takeIf { engineComposition.isNotEmpty() && selections.isEmpty() && rawInput.startsWith(it) }
        correction = null
        val r = remainder
        if (r != null) engineCandidates.add(0, r) else {
            applyCorrection(s)
            if (allowContext) applyContext()
        }
        rebuildDisplay()
        return commit
    }

    /** 输入像打错了：纠正的词插进候选，按的键不改。分段选过词的不纠。 */
    private fun applyCorrection(s: EngineSession) {
        if (correcting || selections.isNotEmpty()) return
        val top = engineCandidates.firstOrNull() ?: return
        if (top in config.priorityPhrases) return
        val nineKey = config.nineKey
        val enabled = if (nineKey) config.correctsNineKey else config.correctsQwerty && !config.doublePinyinMixFull
        if (!enabled) return
        val corrector = when {
            nineKey -> config.nineKeyCorrector
            config.doublePinyin != null -> config.doublePinyinCorrector
            else -> config.qwertyCorrector
        } ?: return
        val raw = s.input() ?: return
        val memory = config.memory
        if (memory?.isRejected(raw) == true) return
        val guess = corrector.guess(raw, memory?.bias(raw) ?: 0.0, config.touchTrail?.offsets(raw)) ?: return
        val probed = probeMenu(guess.corrected, 1)?.takeIf { it.words.isNotEmpty() }
        val merged = CorrectionMerge.merge(engineCandidates, raw, guess, probed?.words?.firstOrNull()) ?: return
        engineCandidates = merged.candidates.toMutableList()
        val shown = PendingCorrection(raw, guess.corrected, guess.place, probed?.spelling ?: "")
        correction = Insertion(merged.index, engineCandidates[merged.index], merged.removed, shown)
    }

    private fun applyContext() {
        if (!config.nineKey || correcting || correction != null || selections.isNotEmpty()) return
        val top = engineCandidates.firstOrNull() ?: return
        if (top in config.priorityPhrases) return
        val raw = rawInput
        if (declinedContext == raw.hashCode()) return
        val menu = NineKeyContext.Menu(engineComposition, engineCandidates)
        val item = NineKeyContext.suggest(raw, menu, ::probeMenu) ?: return
        val duplicate = engineCandidates.indexOf(item.text).takeIf { it >= 0 }
        if (duplicate != null) engineCandidates.removeAt(duplicate)
        engineCandidates.add(item.index, item.text)
        if (item.index == 0) engineComposition = item.spelling
        correction = Insertion(item.index, item.text, duplicate, null)
    }

    /** 纠错和语境复用同一副会话。只查拼写和候选，不选词。 */
    private fun probeMenu(input: String, limit: Int): NineKeyContext.Menu? {
        val old = probe
        if (old != null && (probeNineKey != config.nineKey || !old.isAlive)) {
            old.destroy()
            probe = null
        }
        val p = probe ?: probeFactory()?.also {
            probe = it
            probeNineKey = config.nineKey
        } ?: return null
        p.clear()
        for (c in input) p.processKey(c.code)
        val spelling = p.preedit() ?: ""
        val words = p.candidates(0, limit)
        p.clear()
        return NineKeyContext.Menu(spelling, words)
    }

    /** 九宫格方案的 enclave_t9_state.lua 写的：每行「结束位置<Tab>文字」。全键盘方案没有，是空的。 */
    private fun readSelections(s: EngineSession): List<InputSelection> {
        val value = s.property("enclave_selected") ?: return emptyList()
        return value.split('\n').mapNotNull { line ->
            val tab = line.indexOf('\t')
            if (tab <= 0) return@mapNotNull null
            line.substring(0, tab).toIntOrNull()?.let { InputSelection(it, line.substring(tab + 1)) }
        }
    }

    /** 插进 Rime 候选里的：rq、sj、xq 的日期时间；或者紧跟在前几个候选里第一个 emoji 词表里的词后面的 emoji。 */
    private fun rebuildDisplay() {
        val list = engineCandidates
        val result = mutableListOf<Extra>()
        var count = list.size
        val dates = if (offersEmoji && config.dateShortcuts && !config.nineKey) {
            QuickInput.dateCandidates(current?.input() ?: "", config.now())
        } else null
        if (dates != null) {
            for ((offset, text) in dates.withIndex()) {
                if (text in list) continue
                result.add(Extra(minOf(1 + offset, count), text, null, null))
                count++
            }
        } else if (offersEmoji) {
            val emoji = config.emoji
            if (emoji != null && emoji.enabled && list.isNotEmpty()) {
                val raw = rawInput
                val match = EmojiCandidate.match(list, config.nineKey, chosenSyllable == raw, emoji) { index ->
                    if (index == correction?.index) return@match false
                    val spelling = current?.completePreedit(rimeIndex(index)) ?: return@match false
                    val word = list[index]
                    EmojiCandidate.matches(raw, spelling, word.codePointCount(0, word.length) == 1,
                        config.nineKey, config.doublePinyin, config.doublePinyinMixFull)
                }
                if (match != null) {
                    val source = match.source.takeIf { match.learnsWord }
                    result.add(Extra(match.source + 1, match.emoji, source, list[match.source], !match.learnsWord))
                }
            }
        }
        extras = result
        val shown = list.toMutableList()
        for (extra in result) shown.add(extra.index, extra.text)
        display = shown
    }
}
