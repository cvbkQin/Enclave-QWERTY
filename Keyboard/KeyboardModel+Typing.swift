import AudioToolbox
import QuartzCore
import UIKit

/// 打字：按键、组字、上屏，以及把文字送到聊天输入框还是要求框。
extension KeyboardModel {
    /// card：在结果卡片里直接改。
    enum InputTarget { case host, instruction, card }
    /// digits 是九宫格的数字键盘；numbers、symbols 是全键盘那样的数字符号页（九宫格的 #@¥ 也进这里）。
    enum KeyLayer { case letters, numbers, symbols, digits }
    /// iPad 全宽 9 键中间那块放什么（PK17、PK18）：123 的运算符号（九键同时换成 1–9）、#@¥ 的符号、常用语和剪贴板。
    enum PadMiddle { case digits, symbols, quick }
    enum ShiftState { case off, on, locked }

    /// 正在拼，或者还有字母在后台引擎里排着（结果还没回来）。
    var isComposing: Bool { !composition.isEmpty || QueuedEngine.shared.pending > 0 }
    /// 现在画的是五列的九宫格（拼音或数字），按下不出放大气泡。
    var nineGrid: Bool { showsNineKey && (layer == .letters || layer == .digits) }

    func typeLetter(_ letter: String) {
        // App 里的双拼练习：字母原样上屏，练习页看按的是哪个键（键上提示照常，见 practiceContextPhase）。
        if practiceActive {
            if shift == .on { shift = .off }
            commit(letter.lowercased())
            objectWillChange.send()
            return
        }
        let text = shift == .off ? letter : letter.uppercased()
        if shift == .on { shift = .off }
        // 大写字母不进拼音组字，直接上屏（先把排着的字母处理完，顺序才对）。
        if text != letter {
            applyEngineResults(wait: true)
            commit(text)
            return
        }
        if text == "u", !isComposing { beginParallelParts() }
        feedEngine(text)
    }

    /// 字母、九宫格数字交给拼音引擎。拼音引擎在后台算，这里不等，算完由 applyEngineResults 上屏、更新候选。
    func feedEngine(_ key: String) {
        recentCorrection = nil
        dismissCandidateMenu()
        closeCandidateUndo()
        guard let queued = engine as? QueuedEngine else {
            if let output = engine.input(key) { commit(outputText(output)) }
            syncEngine()
            return
        }
        // 能按到键的就是看得见的那个页面：结果交给它（见 bindEngine）。
        bindEngine()
        // pending 不发布变化。首键刚交给后台时就撤掉入口，不等第一批候选回来。
        if composition.isEmpty, queued.pending == 0, quickPanelEntry != nil {
            quickEntryGeneration &+= 1
            objectWillChange.send()
        }
        queued.configureEnglish(chineseWordMode, pinned: commonWordTexts)
        queued.inputLater(key, since: keyEventTime)
        keyEventTime = nil
    }

    /// 取回后台算完的按键：按顺序上屏，再显示最新的拼写和候选。wait：先等排着的键算完（同步操作前用）。
    func applyEngineResults(wait: Bool = false) {
        let queued = QueuedEngine.shared
        let results = wait ? queued.drain() : queued.takeResults()
        guard !results.isEmpty else { return }
        if parts?.dedicated == false, !validPartsFocus {
            invalidateParts(abandonInput: true)
            return
        }
        // 直接出了字或按键被忽略时，拼写可能从头到尾都是空的，也要恢复入口。
        let wasEmpty = composition.isEmpty
        for result in results {
            if let text = result.commit { commit(outputText(text)) }
        }
        syncEngine()
        if wasEmpty, !isComposing, quickPanelEntry != nil { objectWillChange.send() }
        // 下一轮主循环时界面已经按新候选画完，这时记耗时。
        DispatchQueue.main.async {
            let shown = CACurrentMediaTime()
            for result in results {
                QueuedEngine.signposter.endInterval("key", result.signpost)
                TypingStats.record(total: shown - result.queuedAt, engine: result.engineTime)
            }
        }
    }

    /// 候选只先取了第一屏：候选栏滑到最后、展开整页时再往后取。
    func loadMoreCandidates() {
        guard isComposing else { return }
        engine.loadMoreCandidates()
        updateMenuID()
        if engine.candidates.count != candidates.count { candidates = engine.candidates }
    }

    /// 拼写是 v（或 v 后已接了数字）：切到 123 页时不上屏。
    private var keepsNumberComposition: Bool {
        guard let queued = engine as? QueuedEngine else { return false }
        applyEngineResults(wait: true)
        return queued.acceptsNumberKey("0")
    }

    /// 数字、标点等非字母键：先把正在组的字上屏。全键盘打了 v 之后的数字接在拼写后面（快捷输入的大写金额，见 QuickInput）。
    /// 打完「1+2=」这样的算式，候选栏给出结果。
    func typeSymbol(_ symbol: String) {
        if isComposing, let queued = engine as? QueuedEngine {
            applyEngineResults(wait: true)
            if queued.acceptsNumberKey(symbol) {
                queued.inputNumberKey(symbol)
                syncEngine()
                return
            }
        }
        // 首选和符号一起上屏：分两次（先把标记区换成首选、马上再 insertText 符号）时，输入框会把符号插到首选前面（「。壹元整」）。
        var text = symbol
        if isComposing, let first = engine.select(0) { text = outputText(expandPhrase(first)) + symbol }
        commit(text)
        engine.reset()
        syncEngine()
        if symbol == "=" || symbol == "＝", chineseMode, target == .host,
           let before = proxy?.documentContextBeforeInput, let result = QuickInput.calculate(before: before) {
            predictions = [result]
        }
    }

    func deleteKey() {
        if undoCorrection() { return }
        if undoLastChoice() { return }
        if engine.backspace() {
            syncEngine()
            return
        }
        switch target {
        case .host:
            // 删之前核对光标还在刚点的词后面（bug #57）。
            let recent = recentEnglishPick
            let verified = recent.map { $0.document == hostDocumentLive && Date().timeIntervalSince($0.time) < 20 && isAtCaret($0.caret) } ?? false
            let previous = verified ? currentHostCaret() : nil
            notePickDeleted()
            // 删选中的字：帮回后打的字按选中的字数记删了几个（0.99 复审 #280 Z3）。记号离开了就不读（AA13）。
            let selected = replyTypingRecords ? (proxy?.selectedText?.count ?? 0) : 0
            editProxy?.deleteBackward()
            if var recent, let previous {
                let current = currentHostCaret()
                if current.after == previous.after && current.selected.isEmpty &&
                    String(previous.before.dropLast()) == current.before {
                    recent.caret.text.removeLast()
                    if recent.caret.text.isEmpty {
                        (engine as? QueuedEngine)?.rollback(recent.undo)
                        recentEnglishPick = nil
                    } else { recentEnglishPick = recent }
                } else { recentEnglishPick = nil }
            } else { recentEnglishPick = nil }
            noteHostTyped(-1)
            if selected > 1 { noteReplyDeleted(selected - 1) }
            updateAutoShift()
        case .instruction:
            deleteInInstruction()
        case .card:
            deleteInCard()
        }
    }

    func spaceKey() {
        if isComposing {
            selectCandidate(0)
            return
        }
        // 连按两下空格：把第一个空格换成句号，和系统的「句号快捷键」一样。
        let now = Date()
        if target == .host, now.timeIntervalSince(lastSpaceTime) < 0.45,
           let before = proxy?.documentContextBeforeInput, before.hasSuffix(" "),
           let previous = before.dropLast().last, !previous.isWhitespace, !previous.isPunctuation {
            editProxy?.deleteBackward()
            noteHostTyped(-1)
            commit(chineseMode ? "。" : ". ")
            lastSpaceTime = .distantPast
        } else {
            commit(" ")
            lastSpaceTime = now
        }
        // 数字符号页打完空格回到字母；九宫格数字键盘和原生一样留着，方便接着打数字。
        if layer != .letters && layer != .digits {
            invalidatePadQuickEntry()
            layer = .letters
        }
    }

    /// 组字时回车把字母原样上屏；回答卡展开、在识意框里时回车是「识意」（第 70 条）：AI 自己判断改写还是回答，执行中点了是停止。
    func returnKey() {
        if isComposing {
            if let raw = engine.commitComposition() { commit(raw) }
            syncEngine()
            return
        }
        switch target {
        case .host:
            // 对方是发送键（聊天 App 回车就发出去）：这一句发出去了，之后在这个框写的是下一句，离开帮回（0.99 复审 #280 Z2）。
            let sends = Self.replyTyping?.left == false && proxy?.returnKeyType == .send
            editProxy?.insertText("\n")
            noteHostTyped(1)
            if sends { leaveReplyTyping() } else if replyTypingRecords { noteReplyTyped("\n") }
        case .instruction:
            if enterAI != nil { enterAskTapped() } else { commit("\n") }
        case .card:
            commit("\n")
        }
    }

    /// 双拼：点拼写栏（或侧边拼音键）上的全拼，上屏全拼字母（ni hao → nihao），搜人名、填拼音时用；回车照旧上屏按的键（双拼调研 P1）。
    /// 分段选过的字原样带上。
    var canCommitFullPinyin: Bool {
        doublePinyin != nil && !showsNineKey && isComposing && composition.contains(where: { $0.isASCII && $0.isLetter })
    }

    /// 点了上屏的全拼：拼写去掉空格和分隔符。
    var fullPinyinText: String { composition.filter { $0 != " " && $0 != "'" } }

    func commitFullPinyin() {
        guard canCommitFullPinyin else { return }
        let text = fullPinyinText
        showsFullPinyinTip = false
        _ = engine.commitComposition()
        commit(text)
        syncEngine()
    }

    private static let fullPinyinTipKey = "doublePinyin.fullPinyinTipShown"

    /// 双拼下第一次组字：说一次全拼能点（记在键盘自己的存储里，没开完全访问也记得住）。
    private func noteFullPinyinTip() {
        guard canCommitFullPinyin, !UserDefaults.standard.bool(forKey: Self.fullPinyinTipKey) else { return }
        UserDefaults.standard.set(true, forKey: Self.fullPinyinTipKey)
        showsFullPinyinTip = true
    }

    /// 中文整词与英文模式的补全分离，只有普通宿主编辑允许会话内学习。
    private var chineseWordMode: WholeWord.Mode {
        guard UIDevice.current.userInterfaceIdiom == .phone && chineseMode else { return .off }
        guard target == .host, englishWordsAllowed, let proxy, proxy.isSecureTextEntry != true,
              proxy.keyboardType != .URL, proxy.keyboardType != .emailAddress,
              proxy.textContentType != .password, proxy.textContentType != .newPassword,
              proxy.textContentType != .oneTimeCode, proxy.textContentType != .username,
              proxy.textContentType != .creditCardNumber else { return .words }
        return .personalized
    }

    private func updateMenuID() {
        let id = engine.isComposing ? (engine as? QueuedEngine)?.menuID : nil
        if candidateMenuID != id { candidateMenuID = id }
    }

    /// 触摸或读屏主动确认。空格、标点和自动带出不传入按下时的候选批次。
    func activateCandidate(_ index: Int, menu: UUID?) {
        guard isComposing, menu == candidateMenuID else { return }
        if let queued = engine as? QueuedEngine {
            guard let menu, queued.menuID == menu, queued.pending == 0,
                  candidates.indices.contains(index), queued.candidates.indices.contains(index),
                  candidates[index] == queued.candidates[index] else { return }
        }
        selectCandidate(index, explicitMenu: menu)
    }

    func selectCandidate(_ index: Int, explicitMenu: UUID? = nil) {
        if explicitMenu == nil, (engine as? QueuedEngine)?.pending ?? 0 > 0 { applyEngineResults(wait: true) }
        // 等待未完成的按键时，表情可能消失或移位。旧格已换词就忽略这次点击，空格仍选最新首选。
        let displayed = candidates
        let before = choiceState
        if index > 0, engine is QueuedEngine {
            guard displayed.indices.contains(index), engine.candidates.indices.contains(index),
                  displayed[index] == engine.candidates[index] else { return }
        }
        // 选了候选：前面打的拼音键都没按错，算进手指习惯。
        TouchCalibration.confirm()
        let segmented = !engine.selections.isEmpty
        // 只上屏的补充表情不记作选词，随即退格也不应触发删词学习。
        let supplementary = (engine as? QueuedEngine)?.isSupplementaryEmoji(index) == true
        let queue = engine as? QueuedEngine
        let english = queue?.isEnglishWord(index) == true
        let choice = explicitMenu.flatMap { queue?.explicitChoice(index, menu: $0) }
        let caret = choice != nil && chineseWordMode == .personalized && editProxy != nil ? currentHostCaret() : nil
        let marked = hasMarkedText ? lastMarkedText : ""
        let text = engine.select(index)
        // 真正上屏的字（繁体输出时是繁体、常用语展开成原文），撤回纠错、点错候选按它核对、按它删。
        let shown = text.map { english ? $0 : outputText(expandPhrase($0)) }
        if let shown { commit(shown) }
        if let choice, let caret, let shown, let text, !engine.isComposing, !segmented,
           target == .host, chineseWordMode == .personalized {
            let now = currentHostCaret()
            // 宿主可能拒收、截短或延迟。只在同一光标确认完整写入时计分。
            if WholeWord.confirmed(before: caret.before, after: caret.after, marked: marked,
                                   result: now.before, suffix: now.after, selected: now.selected, word: shown),
               let undo = queue?.record(choice, committed: text) {
                recentEnglishPick = (commitCaret(shown), hostDocumentLive, Date(), undo)
            }
        }
        if !english, !supplementary, let text, commonWordTexts.contains(text) { UsageStats.wordCommitted(text) }
        syncEngine()
        recordChoice(from: before)
        // 一次点完、不是首选的词才记：首选本来就排第一，分段选的上屏的是几段拼起来的字。
        if !english, !supplementary, let text, let shown, index > 0, !segmented, !isComposing, chineseMode, target == .host {
            recentPick = RecentPick(word: text, caret: commitCaret(shown), time: Date())
        }
        if let text, let shown, let corrected = engine.lastCorrection, corrected.text == text, !isComposing, target == .host {
            recentCorrection = RecentCorrection(correction: corrected, caret: commitCaret(shown))
            recentPick = nil
        }
        if !english, let text, !isComposing, chineseMode { showPredictions(after: text) }
    }

    /// 候选长按「删除」：只删拼音学到的词，词库自带的词 librime 只会降回原位，不动词库。
    /// 返回 false 表示没删掉。
    @discardableResult
    func deleteLearnedCandidate(_ index: Int) -> Bool {
        guard chineseMode, engine.candidates.indices.contains(index) else { return false }
        let deleted = engine.deleteCandidate(index)
        syncEngine()
        return deleted
    }

    // MARK: - 撤回纠错

    struct RecentCorrection {
        let correction: CommittedCorrection
        /// 上屏的字和那时光标后的文字：按删除时核对光标还在它后面（bug #57）。
        let caret: CommitCaret
    }

    /// 刚上屏了 text：记下光标后的文字，之后按删除时核对光标没被挪走。
    private func commitCaret(_ text: String) -> CommitCaret {
        CommitCaret(text: text, after: proxy?.documentContextAfterInput ?? "")
    }

    /// 光标还停在 caret 记的那段字后面：没点输入框别处、没选字、没换输入框。
    private func isAtCaret(_ caret: CommitCaret) -> Bool {
        let now = currentHostCaret()
        return caret.isAtCaret(before: now.before, after: now.after, selected: now.selected)
    }

    /// 纠正的词上屏后马上按删除：删掉这几个字，恢复成原样按的拼音，和 iOS 撤销自动更正一样；
    /// 同样的输入以后不再纠（CorrectionMemory.reject）。
    /// 光标已经被挪走（点了输入框别处、选了字、换了输入框）就不撤回，照常删一个字：
    /// 不然会在新位置删掉几个字、再冒出拼音（bug #57，07-4 移植时发现）。
    func undoCorrection() -> Bool {
        guard let recent = recentCorrection else { return false }
        recentCorrection = nil
        guard target == .host, !isComposing, isAtCaret(recent.caret) else { return false }
        for _ in 0..<recent.caret.text.count { editProxy?.deleteBackward() }
        noteHostTyped(-recent.caret.text.count)
        CorrectionMemory.reject(recent.correction.typed)
        engine.replaceInput(recent.correction.typed, keeping: [])
        syncEngine()
        return true
    }

    // MARK: - 点错的候选

    struct RecentPick {
        let word: String
        /// 上屏的字里还没被删的部分，和上屏时光标后的文字：每删一个字先核对光标还在它后面（bug #57）。
        var caret: CommitCaret
        let time: Date
    }

    struct RejectedPick {
        let word: String
        let time: Date
    }

    /// 点了候选后马上退格：删完整个词（中间没打别的、没挪光标）就当是点错了。
    /// librime 选一次就把词提到第一（点错「触达」后，再打 chu da 首选就成了「触达」），记下来等它再出现时忘掉。
    /// 按删除、删字之前调用：光标被挪走了，删的就不是这个词（bug #57）。
    func notePickDeleted() {
        guard var pick = recentPick else { return }
        guard isAtCaret(pick.caret) else {
            recentPick = nil
            return
        }
        pick.caret.text.removeLast()
        guard pick.caret.text.isEmpty else {
            recentPick = pick
            return
        }
        recentPick = nil
        if Date().timeIntervalSince(pick.time) < 20 {
            rejectedPick = RejectedPick(word: pick.word, time: Date())
        }
    }

    /// 点错删掉的词又排到了第一：删掉学到的记录，词库自带的词回到原来的位置（和长按候选「删除」一样）。
    /// 两分钟内没再打出来就算了。
    private func forgetRejectedPick() {
        guard let rejected = rejectedPick, QueuedEngine.shared.pending == 0 else { return }
        guard Date().timeIntervalSince(rejected.time) < 120 else {
            rejectedPick = nil
            return
        }
        guard candidates.first == rejected.word, !commonWordTexts.contains(rejected.word) else { return }
        rejectedPick = nil
        deleteLearnedCandidate(0)
    }

    // MARK: - 候选长按（CL1–CL4）

    struct CandidateMenu: Equatable {
        enum Action { case delete, pin, removeCommon }
        let index: Int
        let word: String
        /// 被按的词在候选栏里的中心横坐标（候选栏左边算 0），气泡的尖角对准它。
        let midX: CGFloat
        let actions: [Action]
    }

    /// 长按候选 0.45 秒：按词的来源给不同项。常用词只有「从常用词移除」（系统文本替换、通讯录来的改不了，不弹）；
    /// 拼音候选「删除 | 置顶」；英文候选没有置顶，也没有学到的词可删，不弹。
    func showCandidateMenu(index: Int, midX: CGFloat) {
        guard isComposing, chineseMode, candidates.indices.contains(index) else { return }
        // 表情和日期没有可删除的学习记录，也不能把它们当作后面的文字置顶。
        if let queued = engine as? QueuedEngine, queued.isInsertedCandidate(index) { return }
        let word = candidates[index]
        let actions: [CandidateMenu.Action]
        if commonWordTexts.contains(word) {
            guard CommonWordStore.load().contains(where: { $0.text == word }) else { return }
            actions = [.removeCommon]
        } else {
            actions = CommonWordStore.containsHanzi(word) ? [.delete, .pin] : [.delete]
        }
        keyFeedback(for: .space)
        candidateMenu = CandidateMenu(index: index, word: word, midX: midX, actions: actions)
    }

    func performCandidateMenu(_ action: CandidateMenu.Action) {
        guard let menu = candidateMenu else { return }
        candidateMenu = nil
        keyFeedback(for: .space)
        switch action {
        case .delete:
            // 马上删，再取一遍候选：词还在说明是词库自带的，只是降回了原位（CL4 改提示）。
            closeCandidateUndo()
            applyEngineResults(wait: true)
            let raw = engine.rawInput
            guard let index = engine.candidates.firstIndex(of: menu.word), deleteLearnedCandidate(index) else { return }
            candidateUndo = CandidateUndo(word: menu.word, raw: raw, restored: engine.candidates.contains(menu.word))
            let timer = DispatchWorkItem { [weak self] in self?.closeCandidateUndo() }
            candidateUndoTimer = timer
            DispatchQueue.main.asyncAfter(deadline: .now() + 3, execute: timer)
        case .pin:
            // 加进常用词（排在候选最前），不弹提示，候选顺序马上变。
            let pinyin = CommonWordStore.pinyin(of: menu.word)
            guard !pinyin.isEmpty else { return }
            var words = CommonWordStore.load()
            if !words.contains(where: { $0.text == menu.word }) {
                words.append(CommonWord(text: menu.word, pinyin: pinyin))
                CommonWordStore.save(words)
            }
            refreshCandidatesAfterPhraseChange()
        case .removeCommon:
            CommonWordStore.save(CommonWordStore.load().filter { $0.text != menu.word })
            refreshCandidatesAfterPhraseChange()
        }
    }

    func dismissCandidateMenu() {
        if candidateMenu != nil { candidateMenu = nil }
    }

    struct CandidateUndo: Equatable {
        let word: String
        /// 删的时候的原始输入，撤销时按它把拼写恢复回来。
        let raw: String
        /// 删完词还在：词库自带的词，只是降回了默认位置。
        let restored: Bool
    }

    /// 撤销条上的「撤销」：librime 没有「加回用户词」的接口，就在引擎里把这个词选一次让它重新学到（不上屏），
    /// 再把拼写原样输回去。删完已经打不出这个词时没法撤销，只关掉撤销条。
    func undoCandidateDelete() {
        guard let undo = candidateUndo else { return }
        closeCandidateUndo()
        keyFeedback(for: .space)
        applyEngineResults(wait: true)
        guard engine.rawInput == undo.raw, let index = engine.candidates.firstIndex(of: undo.word) else { return }
        let kept = engine.selections
        _ = engine.select(index)
        engine.replaceInput(undo.raw, keeping: kept)
        syncEngine()
    }

    /// 撤销条到时间或继续打字时关掉。
    func closeCandidateUndo() {
        candidateUndoTimer?.cancel()
        candidateUndoTimer = nil
        if candidateUndo != nil { candidateUndo = nil }
    }

    /// 常用词短语表重写后引擎会重建会话，拼了一半的字母要原样再输一遍。
    func refreshCandidatesAfterPhraseChange() {
        applyEngineResults(wait: true)
        let raw = engine.rawInput
        let kept = engine.selections
        reloadCommonWords()
        if !raw.isEmpty { engine.replaceInput(raw, keeping: kept) }
        syncEngine()
    }

    private func showPredictions(after text: String) {
        predictions = Predictor.next(after: text)
        if !predictions.isEmpty { DailyStats.add("prediction.shown") }
    }

    /// 候选栏里有联想时显示候选栏（没在打拼音）。
    var showsPredictions: Bool { !predictions.isEmpty && !isComposing }

    /// 点了联想词：上屏，再接着联想它后面的词。
    func selectPrediction(_ index: Int) {
        guard predictions.indices.contains(index) else { return }
        if !chineseMode { return selectEnglishSuggestion(index) }
        let word = predictions[index]
        commit(outputText(word))
        // 点联想词省掉的字数（首页「联想帮你少打了 N 个字」）。
        DailyStats.add("prediction.tapped")
        DailyStats.add("prediction.chars", word.count)
        showPredictions(after: word)
    }

    func dismissPredictions() {
        if !predictions.isEmpty { predictions = [] }
    }

    // MARK: - 按键触摸（由 KeyTouchView 调用）

    var layoutState: KeyLayout.State {
        syncPadMetrics()
        return KeyLayout.State(layer: layer, nineKey: showsNineKey, chineseMode: chineseMode, needsGlobeKey: needsGlobeKey,
                               englishOnly: settings.inputLanguage == .englishOnly,
                               composing: isComposing, digitsMore: digitsMore, pinyinSide: pinyinSide, landscape: landscape,
                               // 中文布局选九宫格的人切到英文时用的也是全键盘，一样要有「，。」键（0.97_4 用户反馈英文 26 键没有）。
                               quickPunct: settings.quickPunctSide, pad: KeyboardMetrics.pad,
                               nineOnLeft: settings.nineKeySide == .left, floating: KeyboardMetrics.floating,
                               padLetterHints: settings.padLetterHints, nineEnglish: padNineEnglish)
    }

    func perform(_ kind: KeyKind) {
        if handleParts(kind) { return }
        if case .space = kind, parts != nil {
            applyEngineResults(wait: true)
            if partsSpaceDisabled { return }
        }
        dismissCandidateMenu()
        closeCandidateUndo()
        // 英文的补全和联想每按一个键重新算（删除照常删字，空格照常打空格）。
        if !chineseMode {
            learnCurrentEnglishWord(before: kind)
            performKey(kind)
            // 切回中文时英文的候选不留。
            if chineseMode { dismissPredictions() } else { updateEnglishSuggestions() }
            return
        }
        if showsPredictions {
            switch kind {
            // 有联想时：删除只收起联想，不删字；开了「空格连续联想」时空格上屏第一个联想词。
            case .delete:
                dismissPredictions()
                return
            case .space where Predictor.spaceChains:
                selectPrediction(0)
                return
            default: break
            }
        }
        // 按了别的键：联想收起（打字母时候选栏换成拼音候选）。
        dismissPredictions()
        performKey(kind)
        if !chineseMode { updateEnglishSuggestions() }
    }

    private func performKey(_ kind: KeyKind) {
        switch kind {
        case .letter(let letter): typeLetter(letter)
        case .symbol(let symbol): typeSymbol(symbol)
        case .nine(let key):
            // iPad 9 键中间那块开着符号或常用剪贴板（PK17）：按九键打字就回到联想 / 候选。
            if padMiddle != nil { padMiddle = nil }
            typeNineKey(key)
        case .shift: shiftKey()
        case .delete: deleteKey()
        case .space: spaceKey()
        case .returnKey: returnKey()
        case .toggleChinese:
            // 全宽 iPad 的英文专键不播工具栏淡入，也不把这次切换留给浮动布局。
            if nineGrid, pad == nil { nineToEnglishSwitches &+= 1 }
            toggleChinese()
        // 打字时左列 123 / #@¥ 还在：先把拼音原样上屏（同「确认」），再切过去。
        // 全键盘打了 v 再切到 123 页：留着拼写，接着打的数字出大写金额（见 QuickInput）。
        case .layer(let layer):
            if isComposing && !(layer == .numbers && keepsNumberComposition) { returnKey() }
            switchLayer(layer)
        case .digitPunct: typeSymbol(".")
        // 「，。」键：打拼音时先上屏第一个候选，再出逗号（typeSymbol 一起上屏）。
        case .quickPunct(let chinese): typeSymbol(QuickPunct.tap(chinese: chinese))
        case .digitsMore: digitsMore.toggle()
        case .emoticon: isComposing ? clearComposition() : openPanel(.kaomoji)
        case .emoji: openPanel(.emoji)
        // 「常用」打字时也在：先把拼音原样上屏，再打开。
        case .quickWords:
            if isComposing { returnKey() }
            openQuickPanel()
        case .globe: break
        // iPad（PK1）：Tab 键打一个制表符；右下角收起键盘，正在打的拼音原样留下。
        case .tab: typeSymbol("\t")
        case .dismiss:
            if isComposing, let raw = engine.commitComposition() { commit(raw) }
            engine.reset()
            syncEngine()
            controller?.dismissKeyboard()
        case .padSymbol(let base, let shifted):
            let useShifted = shift == .locked || (shift == .on && shiftFromKey)
            if shift == .on {
                shift = .off
                shiftFromKey = false
            }
            typeSymbol(pairedQuote(useShifted ? shifted : base))
        case .padMiddle(let mode): togglePadMiddle(mode)
        case .swapNineSide: swapNineSide()
        }
    }

    /// iPad 9 键中间那块现在放的是什么：123 是数字页（layer），#@¥、常用剪贴板是 padMiddle。
    var padMiddleShown: PadMiddle? { layer == .digits ? .digits : padMiddle }

    /// iPad 9 键左列 123、#@¥、常用剪贴板（PK17、PK18）：只换中间那块，键盘不变高，不换整页、不开面板。
    /// 三样同时只开一样；再点开着的那颗收回到联想 / 候选。打字时先把拼音原样上屏（同「确认」），和原来一样。
    func togglePadMiddle(_ mode: PadMiddle) {
        let open = padMiddleShown == mode
        if isComposing { returnKey() }
        switch mode {
        case .digits:
            if padMiddle != nil { padMiddle = nil }
            switchLayer(open ? .letters : .digits)
        case .symbols, .quick:
            if layer == .digits { switchLayer(.letters) }
            if mode == .quick && !open { loadQuickWords() }
            padMiddle = open ? nil : mode
        }
    }

    /// iPad 13 寸的引号键（PK2）：前面有没配对的左引号就打右引号，否则打左引号。只看光标前一段。
    private func pairedQuote(_ symbol: String) -> String {
        let pairs = ["‘": "’", "“": "”"]
        guard let close = pairs[symbol] else { return symbol }
        let before = target == .host ? (proxy?.documentContextBeforeInput ?? "") : ""
        let opens = before.filter { String($0) == symbol }.count
        let closes = before.filter { String($0) == close }.count
        return opens > closes ? close : symbol
    }

    /// iPad 11 寸字母键往下滑过了 / 推回去了（PK1）：键帽上灰色小字换到正中，或者换回来。
    func setFlicked(_ id: String, _ on: Bool) {
        if on { keyPresses.flicked.insert(id) } else { keyPresses.flicked.remove(id) }
    }

    func keyPressed(_ key: KeySpec, feedback: Bool = true) {
        settleWrite()
        // 开始打字就把提示卡收起来。
        if gate != nil { dismissGate() }
        // 开始打字，小手指引导就结束。
        endCoach()
        // 按键：识意框的长按菜单收起（AF1「点框外、打字…菜单收起」）。
        if askMenu != nil { askMenu = nil }
        pressedKeys.insert(key.id)
        if feedback { keyFeedback(for: key.kind) }
    }

    func keyReleased(_ id: String) {
        pressedKeys.remove(id)
        if keyPresses.flicked.contains(id) { keyPresses.flicked.remove(id) }
        // 自己打的字系统不一定发 textDidChange，松手时顺便更新发送键。
        refreshHostState()
    }

    func refreshHostState() {
        refreshUndoState()
        let hasText = proxy?.hasText ?? false
        var returnKey = proxy?.returnKeyType ?? .default
        #if DEBUG
        // 截图用：-keyboardDebug send 假装对方是发送键。
        if KeyboardDebug.options.contains("send") { returnKey = .send }
        #endif
        if hasText != hostHasText { hostHasText = hasText }
        // 换了输入框、挪了光标：光标前已经不是刚上屏的那个词，联想就不带过去（不然新框里第一下删除只是收起联想，看着像删不动）。
        if chineseMode, showsPredictions, target == .host, !lastHostCommit.isEmpty,
           // 空框、光标在最前时系统给 nil，当空的算。
           !(proxy?.documentContextBeforeInput ?? "").hasSuffix(lastHostCommit) {
            dismissPredictions()
        }
        if returnKey != hostReturnKey { hostReturnKey = returnKey }
        let keyboardType = proxy?.keyboardType ?? .default
        if keyboardType != hostKeyboardType {
            hostKeyboardType = keyboardType
            applyLayer(for: keyboardType)
        }
    }

    /// 数字、电话、金额输入框直接出数字键盘；数字和标点框出数字符号页；其他输入框回到字母（正在组字时不动）。
    /// 邮箱、网址框像系统键盘一样直接用英文；离开这类框回到别的框时，再切回中文（用户在框里自己切过就不管）。
    private func applyLayer(for keyboardType: UIKeyboardType) {
        guard target == .host, !isComposing else { return }
        let englishField = keyboardType == .emailAddress || keyboardType == .URL
        if englishField, chineseMode {
            toggleChinese()
            autoEnglishField = true
        } else if !englishField, autoEnglishField {
            autoEnglishField = false
            if !chineseMode { toggleChinese() }
        }
        switch keyboardType {
        case .numberPad, .phonePad, .decimalPad, .asciiCapableNumberPad:
            if layer != .digits { switchLayer(.digits) }
        case .numbersAndPunctuation:
            // iPad 9 键（PK17）：数字和符号的框直接出 9 键的 123（1–9 加中间那块的运算符号），不跳全宽符号页。
            let target: KeyLayer = pad != nil && showsNineKey ? .digits : .numbers
            if layer != target { switchLayer(target) }
        default:
            if layer == .digits || layer == .numbers || layer == .symbols { switchLayer(.letters) }
        }
    }

    /// 按下时的震动和声音，声音和系统键盘一样分字符、删除、功能键三种。
    func keyFeedback(for kind: KeyKind) {
        if settings.keyHaptics && hasFullAccess {
            haptic.impactOccurred()
            haptic.prepare()
        }
        if settings.keySound {
            let sound: SystemSoundID
            switch kind {
            case .letter, .symbol, .nine, .digitPunct, .quickPunct, .padSymbol, .space: sound = 1104
            case .delete: sound = 1155
            default: sound = 1156
            }
            AudioServicesPlaySystemSound(sound)
        }
    }

    func setTrackpad(_ active: Bool) {
        if !active { flushCursorMove() }
        trackpadActive = active
        if active {
            settleWrite()
            keyFeedback(for: .space)
        }
        // 拖的时候对方输入框的通知都跳过了（见 KeyboardViewController），松手补一次。
        if !active {
            recordHostCaret()
            fieldDidChange()
            if !chineseMode { updateEnglishSuggestions() }
        }
    }

    /// 触控板拖动：同一帧里的几次移动并成一次 adjustTextPosition。每次调用都要和对方 App 来回一趟，
    /// 手指一动就调、再加上每次调完对方发回来的通知都去读输入框，拖起来一顿一顿的。
    func queueCursorMove(_ offset: Int) {
        pendingCursorMove += offset
        guard !cursorFlushScheduled else { return }
        cursorFlushScheduled = true
        DispatchQueue.main.async { [weak self] in self?.flushCursorMove() }
    }

    func flushCursorMove() {
        cursorFlushScheduled = false
        let offset = pendingCursorMove
        pendingCursorMove = 0
        if offset != 0 { moveCursor(by: offset) }
    }

    func moveCursor(by offset: Int) {
        recentPick = nil
        recentCorrection = nil
        switch target {
        case .host: editProxy?.adjustTextPosition(byCharacterOffset: offset)
        case .card: moveCardCaret(by: offset)
        case .instruction: moveInstructionCaret(by: offset)
        }
    }

    func shiftKey() {
        let now = Date()
        switch shift {
        case .off: shift = .on
        case .on: shift = now.timeIntervalSince(lastShiftTap) < 0.35 ? .locked : .off
        case .locked: shift = .off
        }
        shiftFromKey = shift != .off
        lastShiftTap = now
    }

    func toggleChinese() {
        // 只用英文时没有中文；九宫格布局菜单之类的入口也不切过去。
        if !chineseMode && settings.inputLanguage == .englishOnly { return }
        invalidatePadQuickEntry()
        // 在邮箱框里自己切了中英：之后按用户的来，不再自动切回。
        autoEnglishField = false
        if isComposing, let raw = engine.commitComposition() { commit(raw) }
        engine.reset()
        chineseMode.toggle()
        // 九宫格数字键盘上切英文：回到英文字母。
        if layer == .digits { switchLayer(.letters) }
        if padMiddle != nil { padMiddle = nil }
        // iPad 9 键模式下从英文的 123 / #+= 页切回中文：回到 9 键（中文不再有全宽符号页，符号在中间那块，PK17）。
        if chineseMode, pad != nil, settings.keyboardLayout == .nineKey, layer != .letters { switchLayer(.letters) }
        selectEngine()
        if chineseMode { shift = .off } else { updateAutoShift() }
    }

    /// 键盘弹出时按「主要语言」定中英：英文为主、只用英文每次都从英文开始；
    /// 中文保持上次的状态，只在刚从英文设置改回中文时切回中文。
    func applyInputLanguage() {
        let language = settings.inputLanguage
        defer { appliedLanguage = language }
        switch language {
        case .englishFirst, .englishOnly:
            if chineseMode { toggleChinese() }
        case .chinese:
            if appliedLanguage != nil, appliedLanguage != .chinese, !chineseMode { toggleChinese() }
        }
    }

    /// 九宫格只用于中文拼音；英文模式和拼音不可用时用全键盘。
    var activeLayout: KeyboardLayout {
        chineseMode ? settings.keyboardLayout : .qwerty
    }

    var showsNineKey: Bool { activeLayout == .nineKey && pinyinReady }

    /// 换拼音显示方式（长按中/英的菜单、或 App 键盘页）：高度跟着变（侧边不留拼音行）。
    func setPinyinDisplay(_ display: PinyinDisplay) {
        guard display != settings.pinyinDisplay else { return }
        invalidatePadQuickEntry()
        updateSettings { $0.pinyinDisplay = display }
        closePinyinPickers()
        heightMayChange?()
    }

    /// 收起侧边模式全键盘拼音键的下拉框。
    func closePinyinPickers() {
        if pinyinPopoverOpen { pinyinPopoverOpen = false }
    }

    func setLayout(_ layout: KeyboardLayout) {
        if layout != settings.keyboardLayout { invalidatePadQuickEntry() }
        updateSettings { $0.keyboardLayout = layout }
        if padMiddle != nil { padMiddle = nil }
        selectEngine()
    }

    /// 九宫格的数字键和分词键，直接交给拼音引擎。
    /// 没在打拼音时，分词键是标点键：连按在「，。？！」之间切换，和老式九宫格一样。
    func typeNineKey(_ key: String) {
        if key == "'" && !isComposing {
            cyclePunctuation()
            return
        }
        feedEngine(key)
    }

    private static let cycledMarks = ["，", "。", "？", "！"]

    private func cyclePunctuation() {
        let now = Date()
        let marks = Self.cycledMarks
        if target == .host, now.timeIntervalSince(lastPunctuationTap) < 0.8,
           let last = proxy?.documentContextBeforeInput?.last.map(String.init),
           let index = marks.firstIndex(of: last) {
            editProxy?.deleteBackward()
            noteHostTyped(-1)
            commit(marks[(index + 1) % marks.count])
        } else {
            commit(marks[0])
        }
        lastPunctuationTap = now
    }

    // MARK: - 面板

    func openPanel(_ panel: KeysPanel) {
        candidatesExpanded = false
        keysPanel = panel
    }

    func closePanel() {
        keysPanel = nil
    }

    /// 表情、颜文字面板里点了一个：直接上屏，记进最近使用。
    func pickFromPanel(_ text: String) {
        typeSymbol(text)
        if keysPanel == .emoji { RecentEmoji.add(text) }
        if keysPanel == .kaomoji { RecentKaomoji.add(text) }
    }

    /// 「常用 / 剪贴板」左栏里点了一条常用语：上屏，回到原按键页。
    func pickQuickWord(_ text: String) {
        typeSymbol(text)
        closePanel()
    }

    // MARK: - 选拼音

    /// 九宫格原始输入拆成三段：分段选过词的部分（原样留着），之后到最后一个字母为止是已经选定的拼音，
    /// 后面是还没定的数字（可能带分词符）。拼音栏接着选的是最后一段。原始输入只有数字、字母和分词符，一个字符一个字节。
    private var pinyinSplit: (selected: String, fixed: String, rest: Substring) {
        let raw = engine.rawInput
        let end = min(engine.selections.last?.end ?? 0, raw.count)
        let open = raw.dropFirst(end).drop { $0 == "'" }
        let selected = String(raw.prefix(end))
        guard let lastLetter = open.lastIndex(where: \.isLetter) else { return (selected, "", open) }
        let rest = open[open.index(after: lastLetter)...].drop { $0 == "'" }
        return (selected, String(open[...lastLetter]), rest)
    }

    /// 第一个还没定的字的读法，长的在前；最后是这个数字键上的单个字母。首选候选的读法排第一（94664 的「中」：zhong 在 xiong 前面）。
    /// 一样长的读法按它能打出的最常用词排（纠错用的可能性表，0.94 方案第 6 步），没有表时按字母顺序。
    var pinyinOptions: [String] {
        guard showsNineKey, isComposing else { return [] }
        let split = pinyinSplit
        var options = Self.rankedByLikelihood(PinyinSyllables.options(forDigits: String(split.rest.prefix(while: \.isNumber))))
        if let top = firstOpenSyllable(fixed: split.fixed), let index = options.firstIndex(of: top), index > 0 {
            options.insert(options.remove(at: index), at: 0)
        }
        return options
    }

    /// 主线程用的一份全键盘可能性表（和引擎队列上的分开，KeyLM 不是线程安全的）。
    private static let syllableLM = KeyLM.bundled(nineKey: false)

    /// 一样长的音节按「以它开头的最常用词」排，长的仍在前、单个字母仍在最后。排序是稳定的：分数一样时保持原来的字母顺序。
    static func rankedByLikelihood(_ options: [String]) -> [String] {
        guard let lm = syllableLM else { return options }
        let cost = Dictionary(options.map { ($0, lm.lookup(Array($0.utf8)[...]).prefix ?? .infinity) }, uniquingKeysWith: { a, _ in a })
        return options.enumerated().sorted { a, b in
            if a.element.count != b.element.count { return a.offset < b.offset }
            let ca = cost[a.element]!, cb = cost[b.element]!
            return ca != cb ? ca < cb : a.offset < b.offset
        }.map(\.element)
    }

    /// 全键盘：正在拼的拼音有几种切法时并列（xi'an、xian），现在这种在前；只有一种就只显示这一种。
    /// 分段选过词（拼写栏开头是汉字）时不列，免得重输把选过的词冲掉。
    var pinyinSegmentations: [String] {
        // 双拼的按键串没有别的切法。
        guard !showsNineKey, doublePinyin == nil, isComposing, composition.allSatisfy(\.isASCII) else { return [] }
        let letters = engine.rawInput.filter(\.isLetter).lowercased()
        let current = composition.split(whereSeparator: { $0 == " " || $0 == "'" }).joined(separator: "'").lowercased()
        guard !letters.isEmpty, letters.count <= 16 else { return current.isEmpty ? [] : [current] }
        var options = PinyinSyllables.segmentations(letters)
        guard !options.isEmpty else { return current.isEmpty ? [] : [current] }
        if let index = options.firstIndex(of: current) { options.insert(options.remove(at: index), at: 0) }
        return options
    }

    /// 拼音行上纠错层给出的读法（0.94 纠错显示规格）：text 是「jin'tian」，marked 是改过的字母在 text 里的位置（浅紫底），
    /// place 和候选里一样（1 首选、2 第二）。九宫格拿不到完整拼写、全键盘拼写对不上改过的键时不列。
    struct CorrectedReading: Equatable {
        var text: String
        var marked: Set<Int>
        var place: Int
    }

    var correctedReading: CorrectedReading? {
        guard isComposing, let correction = engine.pendingCorrection else { return nil }
        let spelled = correction.reading.lowercased().split(whereSeparator: { $0 == " " || $0 == "'" }).joined(separator: "'")
        let letters = spelled.filter { $0 != "'" }
        // 双拼按的是键对：读法是改过的键对拼出的全拼（ni'hui），改过的键所在的音节整个标出来（SP9）。
        if !showsNineKey, let scheme = doublePinyin {
            return doublePinyinCorrectedReading(correction, spelled: spelled, scheme: scheme)
        }
        let text: String
        if showsNineKey {
            guard !letters.isEmpty, letters.allSatisfy({ $0.isASCII && $0.isLetter }),
                  PinyinSyllables.digits(of: letters) == correction.corrected else { return nil }
            text = spelled
        } else if letters == correction.corrected {
            text = spelled
        } else {
            text = PinyinSyllables.segmentations(correction.corrected, limit: 1).first ?? correction.corrected
        }
        let changed = Self.changedKeys(correction)
        var marked = Set<Int>()
        var key = 0
        for (offset, char) in text.enumerated() where char != "'" {
            if changed.contains(key) { marked.insert(offset) }
            key += 1
        }
        return CorrectedReading(text: text, marked: marked, place: correction.place)
    }

    /// 改过的键在改过的串里的位置：去掉和原样相同的开头、结尾，剩下的就是按反、换掉、补进的字母（多打删掉的没法标）。
    static func changedKeys(_ correction: PendingCorrection) -> Range<Int> {
        let typed = Array(correction.typed), fixed = Array(correction.corrected)
        var head = 0
        while head < min(typed.count, fixed.count), typed[head] == fixed[head] { head += 1 }
        var tail = 0
        while tail < min(typed.count, fixed.count) - head, typed[typed.count - 1 - tail] == fixed[fixed.count - 1 - tail] { tail += 1 }
        return head..<max(head, fixed.count - tail)
    }

    private func doublePinyinCorrectedReading(_ correction: PendingCorrection, spelled: String, scheme: DoublePinyin) -> CorrectedReading {
        let groups = DoublePinyin.pairs(in: correction.corrected)
        var syllables = spelled.split(separator: "'").map(String.init)
        if syllables.count != groups.count {
            syllables = groups.map { group in
                scheme.readings[group.keys] ?? DoublePinyin.retroflexKeys.first { String($0.value) == group.keys }?.key ?? group.keys
            }
        }
        let changed = Self.changedKeys(correction)
        var marked = Set<Int>()
        var offset = 0
        for (index, syllable) in syllables.enumerated() {
            if index > 0 { offset += 1 }
            if index < groups.count, groups[index].range.overlaps(changed) || (changed.isEmpty && groups[index].range.contains(changed.lowerBound)) {
                marked.formUnion(offset..<(offset + syllable.count))
            }
            offset += syllable.count
        }
        return CorrectedReading(text: syllables.joined(separator: "'"), marked: marked, place: correction.place)
    }

    /// 双拼拼写栏按键后面的灰字（SP9）：换了一个键写「v 改成 c」，别的照全拼的说法。
    var doublePinyinCorrectionNote: String? {
        guard let correction = engine.pendingCorrection else { return nil }
        let typed = Array(correction.typed), fixed = Array(correction.corrected)
        if typed.count == fixed.count {
            let diffs = zip(typed, fixed).filter { $0.0 != $0.1 }
            if diffs.count == 1, let diff = diffs.first {
                return L("\(diff.0) 改成 \(diff.1)", "\(diff.0) → \(diff.1)", "\(diff.0) → \(diff.1)")
            }
        }
        return correctionNote
    }

    /// 全键盘拼音行的各项：原样的切法，加上纠正读法（拼不成时排第一，拼得成时排第二）。
    var pinyinRowSegmentations: [String] {
        var options = pinyinSegmentations
        guard let reading = correctedReading else { return options }
        options.removeAll { $0 == reading.text }
        options.insert(reading.text, at: reading.place == 1 ? 0 : min(1, options.count))
        return options
    }

    /// 点了纠正读法：按改过的串重输，候选换成按它出（九宫格记一步，按删除能退回）。
    func chooseCorrectedReading(_ reading: String) {
        // 双拼列的是全拼读法，重输要用改过的键对。
        let input = !showsNineKey && doublePinyin != nil ? engine.pendingCorrection?.corrected ?? reading : reading
        // 和点候选一样：轻触震动和按键音（设置里开着才有）。
        keyFeedback(for: .space)
        applyEngineResults(wait: true)
        let before = choiceState
        engine.replaceInput(input, keeping: [])
        syncEngine()
        recordChoice(from: before)
    }

    /// 全键盘点了一种切法：按这种切法重输。
    func chooseSegmentation(_ segmentation: String) {
        // 和点候选一样：轻触震动和按键音（设置里开着才有）。
        keyFeedback(for: .space)
        applyEngineResults(wait: true)
        let before = choiceState
        engine.replaceInput(segmentation, keeping: [])
        syncEngine()
        // 删除先撤回这次切法（和九宫格选拼音一样），不是删掉最后一个字母。
        recordChoice(from: before)
    }

    /// 首选候选在第一个没定的字上的读法：拼写栏是首选的拼音（「你好ma」「mi hao」），去掉前面选过的词和已经定下的音节。
    private func firstOpenSyllable(fixed: String) -> String? {
        let spelling = composition.drop { !$0.isASCII }
        let syllables = spelling.split(whereSeparator: { $0 == " " || $0 == "'" })
        let fixedCount = fixed.isEmpty ? 0 : fixed.split(separator: "'").count
        guard syllables.count > fixedCount else { return nil }
        let syllable = String(syllables[fixedCount])
        return syllable.allSatisfy(\.isLetter) ? syllable.lowercased() : nil
    }

    /// 分段选过、还没上屏的词（拼音栏顶上显示）。
    var selectedWords: String {
        guard showsNineKey, isComposing else { return "" }
        return engine.selections.map(\.text).joined()
    }

    /// 选定一个音节：把对应的数字换成字母交回引擎，后面的数字接着拼；分段选过的词重输后选回来。
    func choosePinyin(_ syllable: String) {
        // 和点候选一样：轻触震动和按键音（设置里开着才有）。
        keyFeedback(for: .space)
        // 拼音栏按的是已经算完的输入，后面还排着的数字先算完再拆。
        applyEngineResults(wait: true)
        let kept = engine.selections
        let (selected, fixed, rest) = pinyinSplit
        var open = fixed.isEmpty ? syllable : fixed + "'" + syllable
        let remaining = rest.dropFirst(syllable.count)
        if !remaining.isEmpty { open += (remaining.hasPrefix("'") ? "" : "'") + remaining }
        let raw = selected.isEmpty || selected.hasSuffix("'") ? selected + open : selected + "'" + open
        let before = choiceState
        engine.choosePinyin(raw, keeping: kept)
        syncEngine()
        recordChoice(from: before)
    }

    // MARK: - 退格撤回上一步

    /// 九宫格组字时的一个状态：原始输入和分段选过的词。
    struct ChoiceState: Equatable {
        var raw: String
        var selections: [InputSelection]
    }

    /// 选了一次拼音或分段选了一个词：选之前、选之后的状态。
    struct ChoiceStep {
        var before: ChoiceState
        var after: ChoiceState
    }

    /// 组字时现在的状态；没在组字时为 nil。全键盘也记：分段选词后删除，按原来的键重输再选回去，
    /// 不交给 Rime 自己退格（那样拼写会变成「ni haoshijie」，后面的音节连在一起）。
    private var choiceState: ChoiceState? {
        guard isComposing else { return nil }
        applyEngineResults(wait: true)
        return ChoiceState(raw: engine.rawInput, selections: engine.selections)
    }

    /// 选完还在组字（选的是拼音或词的一段）就记一步；上屏了就清空。
    private func recordChoice(from before: ChoiceState?) {
        guard let before, let after = choiceState, after != before else {
            if !isComposing { choiceSteps = [] }
            return
        }
        choiceSteps.append(ChoiceStep(before: before, after: after))
    }

    /// 退格和别的输入法一样分情况：刚选了词就取消这个词，刚选了拼音就退回数字，之后又打了键就先删键。
    /// 状态正好停在最后一步选完的样子才撤回；之后打了键，先照常删键，删回那个样子再撤回。
    /// Rime 自己的退格在分段选词后又打过键时会直接删掉前面的数字，不会取消选词，所以撤回由这里按记下的状态重输。
    private func undoLastChoice() -> Bool {
        // 还有键排着没算完：最后一步是打键，照常删键。
        guard QueuedEngine.shared.pending == 0, !choiceSteps.isEmpty else { return false }
        guard let current = choiceState else {
            choiceSteps = []
            return false
        }
        // 已经删到这一步之前（或者 Rime 自己取消了选词）的步子不用再撤。
        while let last = choiceSteps.last,
              !(current.raw.hasPrefix(last.after.raw) && current.selections.starts(with: last.after.selections)) {
            choiceSteps.removeLast()
        }
        guard let last = choiceSteps.last, last.after == current else { return false }
        choiceSteps.removeLast()
        engine.replaceInput(last.before.raw, keeping: last.before.selections)
        syncEngine()
        return true
    }

    /// 拼音栏顶上点已选的词：取消最后选的那个词（选过的拼音留着）。
    func unselectLastWord() {
        // 和点候选一样：轻触震动和按键音（设置里开着才有）。
        keyFeedback(for: .space)
        applyEngineResults(wait: true)
        let selections = engine.selections
        guard !selections.isEmpty else { return }
        engine.replaceInput(engine.rawInput, keeping: Array(selections.dropLast()))
        syncEngine()
    }

    // MARK: - 长按备选

    /// held：按住到时间弹出的（不是划出来的）。「，。」键按住弹一排标点，往上划才是十字。
    func showAlternates(for key: KeySpec, containerWidth: CGFloat, origin: CGPoint? = nil, held: Bool = false,
                        allowParts: Bool = false) -> Bool {
        guard !inParts else { return false }
        let prefersRow: Bool = {
            if held, case .quickPunct = key.kind { return true }
            return false
        }()
        if !prefersRow, var options = KeyLayout.cross(for: key.kind, chinese: chineseMode) {
            if allowParts && key.kind == .nine("8") && partsAction(key.kind) { options[.down] = "拆" }
            cross = CrossPopup(key: key, options: options, containerWidth: containerWidth, origin: origin)
            keyFeedback(for: .space)
            return true
        }
        // 双拼提示占据字母小字的位置时仍用原备选。这里只改浮条副本，不影响下滑。
        // 中文引号在弹出时按下滑规则配对，松手直接输入高亮项，不再配对一次。
        var popupKey = key
        if case .letter = key.kind, let flick = key.flick {
            popupKey.flick = keyCapContext.hintScheme == nil ? pairedQuote(flick) : nil
        }
        guard var row = KeyLayout.alternates(for: popupKey, chinese: chineseMode, containerWidth: containerWidth) else { return false }
        if held, allowParts, key.kind == .letter("u"), doublePinyin != nil, partsAction(key.kind) {
            row = AlternatesRow(main: row.main, left: row.left, right: row.right + ["拆"])
        }
        alternates = AlternatesPopup(key: key, row: shift == .off ? row : row.uppercased(), containerWidth: containerWidth,
                                     originX: popupKey.flick == nil ? nil : origin?.x)
        keyFeedback(for: .space)
        return true
    }

    /// 长按「中/英」：弹出拼音布局菜单，先选中当前的布局。
    func showLayoutMenu(for key: KeySpec, containerWidth: CGFloat) {
        layoutMenu = LayoutMenuPopup(key: key, containerWidth: containerWidth,
                                     currentLayout: settings.keyboardLayout, currentDisplay: settings.pinyinDisplay)
        keyFeedback(for: .space)
    }

    func moveAlternates(to point: CGPoint) {
        if var menu = layoutMenu {
            let option = menu.option(at: point)
            if option != menu.hover {
                menu.hover = option
                layoutMenu = menu
                if option != nil { keyFeedback(for: .space) }
            }
            return
        }
        if var popup = cross {
            let direction = popup.direction(at: point)
            if direction != popup.selected {
                popup.selected = direction
                cross = popup
            }
            return
        }
        let x = point.x
        guard var popup = alternates else { return }
        let index = popup.index(atX: x)
        if index != popup.selected {
            popup.selected = index
            alternates = popup
        }
    }

    /// 松手：十字滑回中间算取消。
    func commitAlternate(allowParts: Bool = false) {
        if let menu = layoutMenu {
            layoutMenu = nil
            // 布局存在键盘这边，开了完全访问时和 App 里的设置是同一份，以最后一次改的为准。
            switch menu.hover {
            case .layout(let layout)?:
                if layout != settings.keyboardLayout {
                    if !chineseMode { toggleChinese() }
                    KeyboardDebug.layoutChangedByUser()
                    setLayout(layout)
                }
            case .display(let display)?:
                setPinyinDisplay(display)
            case nil:
                break
            }
            return
        }
        let text: String
        if let popup = cross {
            cross = nil
            guard let direction = popup.selected, let option = popup.options[direction] else { return }
            text = option.allSatisfy(\.isLetter) ? option.lowercased() : option
        } else if let popup = alternates {
            alternates = nil
            text = popup.options[popup.selected]
        } else {
            return
        }
        if text == "拆" {
            if allowParts { startParts() }
            return
        }
        guard !inParts else { return }
        // 九宫格中文下划出来的字母也是拼音：在拼就接着拼（把这一位定成这个字母），没在拼就从它开始拼，
        // 不然空输入框里划一个字母会直接上屏成英文。
        if showsNineKey && layer == .letters && (isComposing || chineseMode) && text.allSatisfy(\.isLetter) {
            feedEngine(text.lowercased())
        } else {
            typeSymbol(text)
        }
        if shift == .on { shift = .off }
    }

    #if DEBUG
    /// 模拟器测内存（debug 选项 memtest）：打一组整句，记下首选、耗时和内存，
    /// 结果写到共享目录 Library/Diagnostics/memtest-gram.json（有整句模型）或 memtest-plain.json。
    func runMemoryTest() {
        let sentences = Self.benchSentences
        let engine = QueuedEngine.shared
        guard self.engine === engine else { return }
        var report: [String: Any] = ["model": TypingStats.modelInUse, "startMB": TypingStats.footprintMB() ?? -1]
        var results: [[String: Any]] = []
        var peak = 0.0
        for sentence in sentences {
            engine.reset()
            let start = CACurrentMediaTime()
            for letter in sentence { _ = engine.input(String(letter)) }
            let memory = TypingStats.footprintMB() ?? -1
            peak = max(peak, memory)
            results.append(["input": sentence, "first": engine.candidates.first ?? "",
                            "ms": (CACurrentMediaTime() - start) * 1000, "mb": memory])
        }
        engine.reset()
        report["sentences"] = results
        report["peakMB"] = peak
        report["afterTypingMB"] = TypingStats.footprintMB() ?? -1
        syncEngine()
        guard let group = SharedStorage.appGroupID.flatMap({ FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: $0) }),
              let data = try? JSONSerialization.data(withJSONObject: report, options: [.prettyPrinted, .sortedKeys]) else { return }
        let out = group.appendingPathComponent("Library/Diagnostics", isDirectory: true)
        try? FileManager.default.createDirectory(at: out, withIntermediateDirectories: true)
        try? data.write(to: out.appendingPathComponent(TypingStats.modelInUse ? "memtest-gram.json" : "memtest-plain.json"))
    }
    #endif

    /// 系统内存警告：记下次数，放掉眼下用不上的那份联想表（各几 MB），少被系统杀掉，下次弹出就少一次冷启动。
    /// 不关 Rime 引擎：试过，实测只省 0.2–0.4MB（词典和整句模型是文件映射，本来就不算进占用），还要丢掉正在拼的内容。
    func noteMemoryWarning() {
        TypingStats.noteMemoryWarning()
        if chineseMode { EnglishPredictor.unload() } else { Predictor.unload() }
    }

    /// 动态热区用的拼音上下文：中文全键盘字母页、拼音引擎在用、没按 Shift 时才有。
    var pinyinContextForTouch: String? {
        // 双拼按键对来挪（见 touchDoublePinyin）；也认全拼时按键不一定成对，只按手指习惯校准。
        guard chineseMode, layer == .letters, shift == .off, engine === QueuedEngine.shared,
              showsNineKey || doublePinyin == nil || !doublePinyinMixFull else { return nil }
        return QueuedEngine.shared.expectedRawInput
    }

    /// 动态热区按哪套双拼算（全键盘、双拼词库时）：按了声母键后，能和它拼上的键更容易按中（双拼调研 P2）。
    var touchDoublePinyin: DoublePinyin? { showsNineKey ? nil : doublePinyin }

    /// 九宫格「重输」：清掉正在拼的内容。
    func clearComposition() {
        engine.reset()
        syncEngine()
    }

    /// 中文模式用拼音引擎，英文模式或词库不可用时字母直接上屏。
    /// 启动 Rime、切方案在后台做，键盘不等它就弹出来：有词库就先当作能用，按键排在引擎准备好之后。
    func selectEngine() {
        invalidateParts()
        engine.reset()
        let queued = QueuedEngine.shared
        bindEngine()
        // 拼音引擎是整个键盘进程共用的，不跟着键盘页面走（#21）：宿主 App 在前台被直接杀掉时，系统不调 viewDidDisappear、
        // 也不发退后台通知，上一个页面没机会清，里面还留着没选字的拼音；新页面接过来再 syncEngine 就把旧拼音放回输入框。
        // 当前用的不是它时它里面的东西都不是这个页面的，先清掉。
        if engine !== queued { queued.reset() }
        let useShared = hasFullAccess
        pinyinReady = RimeEngine.hasDictionary(useShared: useShared)
        doublePinyin = useShared && RimeStore.isDeployed ? DoublePinyin.deployed : nil
        doublePinyinMixFull = doublePinyin != nil && DoublePinyin.deployedMixesFull
        doublePinyinWeakUnits = doublePinyin != nil ? DoublePinyinPracticeStore.weakUnits : []
        TypingStats.modelInUse = useShared && RimeStore.isDeployed
            && !GrammarModel.tag(in: RimeStore.deployedVersion).isEmpty
        engine = chineseMode && pinyinReady ? queued : DirectEngine()
        syncEngine()
        queued.prepare(schema: RimeStore.schema(for: activeLayout), useShared: useShared) { [weak self] ok, source in
            #if DEBUG
            KeyboardProbe.run(fullAccess: useShared, pinyinReady: ok, source: source)
            #endif
            // 联想数据等拼音引擎启动完再读：冷启动时两边一起读词库，抢 CPU 和磁盘，键盘出来得慢。
            if ok {
                TypingStats.noteLaunchEngineReady()
                // 只记第一次好的时刻：之后再准备（切中英、换布局、回前台）不改它，不然「拼音能打」会被后来的准备拉长。
                if self?.engineReadyAt == nil { self?.engineReadyAt = CACurrentMediaTime() }
                Predictor.prepare()
            }
            guard let self, !ok, self.pinyinReady else { return }
            // 词库其实读不出来：退回直接打字母。
            self.pinyinReady = false
            if self.engine === queued {
                self.engine.reset()
                self.engine = DirectEngine()
                self.syncEngine()
            }
        }
    }

    /// 另一根手指先切换键页再切回时，让旧的常用语入口点按失效。由随后的布局更新重画。
    private func invalidatePadQuickEntry() {
        if UIDevice.current.userInterfaceIdiom == .pad { quickEntryGeneration &+= 1 }
    }

    func switchLayer(_ layer: KeyLayer) {
        if layer != self.layer { invalidatePadQuickEntry() }
        self.layer = layer
        if digitsMore { digitsMore = false }
    }

    // MARK: - AI 面板

    /// ✨：展开时照常生成到卡片里；收起时是快速模式，润完直接替换输入框，撤销能退回原文。
    func sparkleTapped() {
        // 快速模式、输入框里没字：不展开回答卡、不调接口、不计次数，也不先弹提示卡；被点的键晃一下（NC1，右边不再出字）。
        if !aiExpanded, target == .host, !isComposing, !isRunning, fieldIsBlank {
            emptyTapped()
            return
        }
        // 点固定键发起的：提示卡点完再接着做时也按那个风格。
        let style = runStyleOverride
        guard passGate(then: { [weak self] in
            self?.runStyleOverride = style
            self?.sparkleTapped()
            self?.runStyleOverride = nil
        }) else { return }
        #if DEBUG
        if debugFakeRun { coachTapped(.sparkle); fakeCoachRun(); return }
        #endif
        coachTapped(.sparkle)
        if target == .card { finishCardEdit() }
        guard !aiExpanded else {
            start(from: .polish) { execute() }
            return
        }
        finishComposition()
        beginQuickMode(source: readField().text)
        start(from: .polish) { execute() }
        // 没开始生成（空输入框提示、没配置、没开完全访问）就展开，把原因显示出来。
        if !isRunning {
            quickSource = nil
            clearQuickStatus()
            setAIExpanded(true)
        }
    }

    func setAIExpanded(_ expanded: Bool) {
        guard expanded != aiExpanded else { return }
        // 收起就看不到卡片了，改到一半的先存下来。
        if target == .card { finishCardEdit() }
        finishComposition()
        if expanded { clearQuickStatus() }
        aiExpanded = expanded
    }

    /// 把正在拼的字母原样上屏，然后清空引擎。
    func finishComposition() {
        if isComposing, let raw = engine.commitComposition() { commit(raw) }
        engine.reset()
        syncEngine()
    }

    // MARK: - 繁体输出（B5）

    /// 开了繁体输出时，拼音打出的字转成繁体再上屏；引擎、学到的词、联想都还按简体走（传给它们的仍是简体）。
    /// 只用在拼音候选、联想上屏的地方，AI 的结果、英文、符号不经过这里。
    func outputText(_ text: String) -> String {
        settings.traditionalOutput ? TraditionalChinese.convert(text) : text
    }

    /// 候选栏、整页候选显示用：和 candidates 一一对应（下标不变），只是换成繁体。
    func displayWords(_ words: [String]) -> [String] {
        settings.traditionalOutput ? words.map(TraditionalChinese.convert) : words
    }

    // MARK: - 内部

    func commit(_ text: String) {
        recentEnglishPick = nil
        // 上屏了别的字，之前点的候选、纠正的词就不是「点了马上删」了。
        recentPick = nil
        recentCorrection = nil
        switch target {
        case .host:
            lastHostCommit = text
            // 选中了字再打：选中的那几个字换掉了，帮回后打的字按删了这么多记（0.99 复审 #280 Z3）。
            if !hasMarkedText, replyTypingRecords, let selected = proxy?.selectedText, !selected.isEmpty {
                noteReplyDeleted(selected.count)
            }
            // 有组字时把标记区直接换成要上屏的字再 unmark，不 insertText：
            // 闲鱼等 Flutter 输入框里，insertText 和空的 setMarkedText 都不会替换标记区，拼音会当正文留下、字还会丢（「hao de好的」，
            // 11-11 闲鱼录屏：选「你好」后框里只剩「ni」）；非空的 setMarkedText 各家都会老实替换（打拼音时一直靠它更新），unmark 后就是正文。
            // 代价：这条路不经过对方的 shouldChangeCharactersIn，用它限字数的框管不住（T9）。7294146 试过先清拼音再 insertText，闲鱼打不了字，已撤回。
            if hasMarkedText, !text.isEmpty {
                editProxy?.setMarkedText(text, selectedRange: NSRange(location: (text as NSString).length, length: 0))
                editProxy?.unmarkText()
                hasMarkedText = false
                lastMarkedText = ""
            } else {
                clearMarkedText()
                editProxy?.insertText(text)
            }
            noteHostTyped(text.count)
            if replyTypingRecords { noteReplyTyped(text) }
            updateAutoShift()
        case .instruction:
            insertInInstruction(text)
        case .card:
            insertInCard(text)
        }
    }

    func syncEngine() {
        updateMenuID()
        if !isComposing && !choiceSteps.isEmpty { choiceSteps = [] }
        // 没变的不设：@Published 设一次就让整个键盘重画一遍。
        let newComposition = engine.composition
        let compositionChanged = newComposition != composition
        if compositionChanged { composition = newComposition }
        syncParallelParts()
        // 修改 AI 结果时选中了一段又打拼音：第一个字母就先删掉选中的字（T105）。
        if compositionChanged, !newComposition.isEmpty, target == .card, cardSelection != nil { dropCardSelectionForComposing() }
        // 123 页上接着 v 打数字（快捷输入的大写金额）时，拼写栏也留着显示 v123.45。
        let row = !composition.isEmpty && (layer == .letters || (engine as? QueuedEngine)?.acceptsNumberKey("0") == true)
        if row != pinyinRowShown {
            pinyinRowShown = row
            if row { noteFullPinyinTip() } else if showsFullPinyinTip { showsFullPinyinTip = false }
        }
        if !row { closePinyinPickers() }
        let newCandidates = engine.candidates
        let candidatesChanged = newCandidates != candidates
        if candidatesChanged { candidates = newCandidates }
        if candidates.isEmpty && candidatesExpanded && parts?.visible.isEmpty != false { candidatesExpanded = false }
        // 拼音像系统输入法一样带下划线显示在输入框里；打进要求框时不显示。
        if target == .host && isComposing && inlinePinyinOff {
            // 输入框不认标记文字：拼音只在键盘上显示，不往输入框里写。
        } else if target == .host && isComposing {
            let previous = hasMarkedText ? lastMarkedText : ""
            // 九宫格：输入框里只写按了的键（一个键一个字母），不写首选补全出来的字母（按一下 4 显示 g，不是 gao），和系统九宫格一样。
            let marked = showsNineKey ? nineKeyTypedSpelling : composition
            // 选中了字再打拼音：第一个字母就把选中的字换掉了，帮回后打的字按删了这么多记（0.99 复审 #280 Z3）。
            if !hasMarkedText, replyTypingRecords, let selected = proxy?.selectedText, !selected.isEmpty {
                noteReplyDeleted(selected.count)
            }
            editProxy?.setMarkedText(marked, selectedRange: NSRange(location: (marked as NSString).length, length: 0))
            hasMarkedText = true
            lastMarkedText = marked
            if !previous.isEmpty, previous != marked { checkMarkedTextReplaced(previous: previous, current: marked) }
        } else {
            clearMarkedText()
        }
        if candidatesChanged { forgetRejectedPick() }
        let raw = engine.rawInput
        if raw != syncedRawInput {
            syncedRawInput = raw
            // 拼写栏和候选都没变（选的拼音就是原来首选的读法）：拼音栏、侧边拼音照样要换成下一个音节的选项。
            if !compositionChanged, !candidatesChanged { objectWillChange.send() }
        }
    }

    /// 换拼音以后看一眼输入框：正常的输入框里光标前是「…现在的拼音」；不认标记文字的输入框（亚朵）
    /// 会把上一次的拼音当正文留下、再插一遍新的，光标前变成「…上一次的拼音 + 现在的拼音」。
    /// 发现了就把这两段都删掉，这个输入框里改成只在键盘上显示拼音。对方输入框更新有时慢一拍，所以稍等再看。
    func checkMarkedTextReplaced(previous: String, current: String) {
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.12) { [weak self] in
            guard let self, !self.inlinePinyinOff, self.hasMarkedText, self.target == .host,
                  self.lastMarkedText == current else { return }
            let before = self.proxy?.documentContextBeforeInput ?? ""
            guard Self.markedTextWasKept(before: before, previous: previous, current: current) else { return }
            self.inlinePinyinOff = true
            self.editProxy?.unmarkText()
            self.hasMarkedText = false
            self.lastMarkedText = ""
            for _ in 0..<(previous.count + current.count) { self.editProxy?.deleteBackward() }
        }
    }

    /// 九宫格输入框里显示的拼写：按了的键一个一个字母，分段选过的字原样（见 NineKeySpelling）。回车、切中英、收起键盘时上屏的也是它（bug #60）。
    var nineKeyTypedSpelling: String {
        NineKeySpelling.typed(composition: composition, raw: engine.rawInput, from: engine.selections.last?.end ?? 0)
    }

    /// 换到对方另一个输入框（键盘没收起）：上一个框「不认标记文字」的记号不带过去。组字中不换，免得拼音一半换了写法。
    func noteHostDocument(_ id: UUID?) {
        if hostDocumentLive != id || (parts != nil && partsHost != id) || (inParts && id == nil) {
            invalidateParts(abandonInput: true)
        }
        // 换了输入框：刚才那次写入不再核对。
        if let live = hostDocumentLive, live != id { settleWrite() }
        // 键盘开着时从帮回那个框换到不给编号的框（搜索框之类）、又回来：在那边打的字不算这个框的，
        // 离开前在这个框里打了还没比到的留着（0.99 复审 #283 AB2、#284 AC3）。
        // 帮回那个框不给编号的，反过来：换到给编号的框、又回来（#287 AE2）。
        if let typing = Self.replyTyping {
            if let document = typing.document {
                if id == nil, hostDocumentLive == document {
                    Self.replyTyping?.leftField()
                } else if id == document, hostDocumentLive == nil {
                    Self.replyTyping?.dropAwayTyping(resume: true)
                }
            } else if id != nil, hostDocumentLive == nil {
                Self.replyTyping?.leftField()
            } else if id == nil, hostDocumentLive != nil {
                Self.replyTyping?.dropAwayTyping(resume: true)
            }
        }
        hostDocumentLive = id
        guard let id, id != hostDocumentID, !isComposing else { return }
        hostDocumentID = id
        if inlinePinyinOff { inlinePinyinOff = false }
    }

    /// 光标前是不是「上一次的拼音 + 现在的拼音」（上一次的没被换掉）。纯函数，单元测试用。
    static func markedTextWasKept(before: String, previous: String, current: String) -> Bool {
        guard !previous.isEmpty, !current.isEmpty, previous != current else { return false }
        return before.hasSuffix(previous + current)
    }

    func clearMarkedText() {
        lastMarkedText = ""
        guard hasMarkedText else { return }
        editProxy?.setMarkedText("", selectedRange: NSRange(location: 0, length: 0))
        editProxy?.unmarkText()
        hasMarkedText = false
    }

    /// 英文模式在句首自动大写，和系统一样；设置里关掉时不动 shift。
    func updateAutoShift() {
        guard settings.autoCapitalize, !chineseMode, target == .host, layer == .letters, shift != .locked else { return }
        let before = proxy?.documentContextBeforeInput ?? ""
        let trimmed = before.trimmingCharacters(in: .whitespaces)
        let sentenceStart = trimmed.isEmpty || before.hasSuffix("\n")
            || (before.hasSuffix(" ") && [".", "?", "!"].contains(trimmed.last.map(String.init) ?? ""))
        // 邮箱、网址、用户名这类输入框说了不要自动大写（autocapitalizationType = .none）：照它的来。
        let hostWantsNone = proxy?.autocapitalizationType == UITextAutocapitalizationType.none
        let wanted: ShiftState = sentenceStart && !hostWantsNone ? .on : .off
        // 没变就不设（同 syncEngine），英文打字时每个键都会走到这里。
        if shift != wanted {
            shift = wanted
            shiftFromKey = false
        }
    }
}

// MARK: - 按键上的字

extension KeyboardModel {
    /// 空格键：中文写「空格」，英文写「space」，打拼音时是「选定」。
    var spaceTitle: String {
        if inParts { return PartsText.choose }
        if isComposing { return "选定" }
        // 词库没部署或没开完全访问时，中文模式也只能直接打字母。
        if chineseMode && !pinyinReady { return "空格（拼音未就绪）" }
        return chineseMode ? "空格" : "space"
    }

    /// 回车键的样子：换行和确认是浅紫底紫字；「执行」实心紫；发送类按输入框有没有字在浅紫和实心紫之间切。
    struct ReturnLook: Equatable {
        /// nil 画换行图标。
        var title: String?
        var solid: Bool
        var bold = false
        /// 回答卡展开、焦点在识意框：三段式识意（第 70 条），这时 title / solid 不用。
        var ai: EnterAI?
    }

    var returnLook: ReturnLook {
        if inParts { return ReturnLook(title: PartsText.exit, solid: false) }
        if isComposing { return ReturnLook(title: "确认", solid: false) }
        if let ai = enterAI { return ReturnLook(title: nil, solid: true, ai: ai) }
        if target == .instruction { return ReturnLook(title: nil, solid: false) }
        if target == .card { return ReturnLook(title: nil, solid: false) }
        if let title = sendTitle { return ReturnLook(title: title, solid: hostHasText, bold: true) }
        return ReturnLook(title: nil, solid: false)
    }

    /// 对方输入框的回车键是发送、搜索、前往这一类时的文字。
    private var sendTitle: String? {
        let titles: (String, String)
        switch hostReturnKey {
        case .send: titles = ("发送", "send")
        case .search, .google, .yahoo: titles = ("搜索", "search")
        case .go, .route: titles = ("前往", "go")
        case .join: titles = ("加入", "join")
        case .done: titles = ("完成", "done")
        case .next: titles = ("下一项", "next")
        case .continue: titles = ("继续", "continue")
        default: return nil
        }
        return chineseMode ? titles.0 : titles.1
    }
}

// MARK: - 模拟器截图用的调试状态

extension KeyboardModel {
    /// 读取主 App 写入的调试选项：expanded（展开面板）、nine / qwerty（布局）、
    /// numbers / symbols（数字、符号层）、english（英文模式）、compose:拼音（模拟正在打拼音）、
    /// instruction（输入要求）、candidates（展开候选）。
    func applyDebugState() {
        let options = KeyboardDebug.options
        guard !options.isEmpty else { return }
        for option in options {
            switch option {
            case "expanded": aiExpanded = true
            case "nine": if settings.keyboardLayout != .nineKey { setLayout(.nineKey) }
            case "qwerty": if settings.keyboardLayout != .qwerty { setLayout(.qwerty) }
            // iPad 9 键在左（PK4）/ 在右（PK3）。
            case "nineLeft": if settings.nineKeySide != .left { updateSettings { $0.nineKeySide = .left } }
            case "nineRight": if settings.nineKeySide != .right { updateSettings { $0.nineKeySide = .right } }
            // iPad 11 寸字母上的数字和符号（PK1）：letterHintsOff 关掉、letterHintsOn 打开；flick 画 q、g 往下滑过了的样子。
            case "letterHintsOff": if settings.padLetterHints { updateSettings { $0.padLetterHints = false } }
            case "letterHintsOn": if !settings.padLetterHints { updateSettings { $0.padLetterHints = true } }
            case "flick": keyPresses.flicked = ["q", "g"]; pressedKeys = ["q", "g"]
            // 拼音显示（F12）：side 侧边、row 上方一行。
            case "side": setPinyinDisplay(.side)
            case "row": setPinyinDisplay(.row)
            case "numbers": layer = .numbers
            case "symbols": layer = .symbols
            case "digits": layer = .digits
            case "digitsMore": layer = .digits; digitsMore = true
            case "english": if chineseMode { toggleChinese() }
            case "prompts": aiRow = .prompts
            case "instruction", "menu": aiExpanded = true
            case "answerStyles": aiExpanded = true; aiRow = .answerStyles
            case "cardExpanded": aiExpanded = true; cardExpanded = true
            #if DEBUG
            case "versions": aiExpanded = true; debugUnblocked = true; loadDebugVersions()
            // cardEdit：停在卡片修改中；cardEdited：已经存了一版「已改」。
            case "cardEdit": aiExpanded = true; debugUnblocked = true; loadDebugVersions(); beginCardEdit(caret: 8)
            case "cardEdited":
                aiExpanded = true; debugUnblocked = true; loadDebugVersions()
                beginCardEdit(); insertInCard("周五补上进度。"); finishCardEdit()
            case "running": aiExpanded = true; debugUnblocked = true; loadDebugRunning()
            case "ask", "askEmpty", "askSelected", "askRewrite", "askAnswerMode", "askAnswer", "askRewriteResult", "askRunning":
                loadDebugAsk(option)
            // 结果卡左边的键：key:insert 默认插入，key:down 滚轮下滑，key:pop 弹出；key:rolled / key:popped 停在换过去的样子。
            case "key:insert": debugResultKey(primary: .insert)
            case "key:down": debugResultKey(swipe: .wheel, wheelUp: false)
            case "key:pop": debugResultKey(swipe: .pop)
            case "key:rolled", "key:popped": debugResultKeyPose = String(option.dropFirst(4))
            // 截图用：替换后「只替换了读到的一段」、去 App 设置的提示，停住不消失。
            case "partialReplace": aiExpanded = true; debugUnblocked = true; loadDebugVersions(); debugShowNote(.partial)
            case "openAppFailed": debugShowAppHint()
            // 截图用：替换、插入、撤销、重做没写进去的提示，停住不消失（放在 lang: 之后）。
            case "note:refused": debugShowNote(.refused)
            case "note:notInserted": debugShowNote(.notInserted)
            case "note:lost": debugShowNote(.lost)
            case "toast:undoRefused", "toast:redoRefused", "toast:fieldChanged":
                let toast = option == "toast:undoRefused" ? Self.undoRefused : option == "toast:redoRefused" ? Self.redoRefused : Self.fieldChanged
                showKeysToast(toast.text, detail: toast.detail, duration: 600)
            // 截图用：读剪贴板被拒的提示条停住不消失，看在窄键盘上会不会被截断（PR #153）。最长的是 iPhone 中文、App 英文
            // （App 名是「飞地输入法」，配英文路径），配 lang:en；iPhone 是英文时 App 名是较短的 Enclave。
            // 放在 lang:ja 之类后面，先换界面语言再出提示。
            case "toast:pasteDenied":
                let denied = ClipboardHistory.pasteDenied
                showKeysToast(denied.reason, detail: denied.path, duration: 600)
            // 截图用：界面语言（和 App 设置里选的是同一个值，会存下来；lang:system 改回跟随 iPhone）。
            case "lang:system", "lang:zh", "lang:en", "lang:ja":
                if let language = AppLanguage(rawValue: String(option.dropFirst(5))) { Loc.setting = language }
            case "quotaUsed": debugShowGate(.quotaUsed)
            // iPad 横排提示卡（PK12）截图用：没开完全访问、第一次发送确认（换了地址）。
            case "gate:fullAccess": debugShowGate(.fullAccess)
            case "gate:consent":
                debugShowGate(.consent(endpoint: "https://api.example.com/v1", previous: "https://old.example.com/v1", purpose: .polish))
            case "quick:running": loadDebugQuick(.running)
            case "quick:done": loadDebugQuick(.done)
            case "quick:failed": loadDebugQuick(.failed)
            case "quick:cycle": loadDebugQuickCycle()
            case "ask:cycle": loadDebugQuickCycle(answer: true)
            // 截图用：没配接口的模拟器上也显示润色、问答键（看 AI 栏排得怎么样）。
            case "ai": debugUnblocked = true
            // 截图用：输入框空着时点 ✨（NC1）：1 秒后点一次，再过 1 秒又点一次，看按钮晃。
            case "emptyTap":
                debugUnblocked = true
                DispatchQueue.main.asyncAfter(deadline: .now() + 1) { [weak self] in self?.sparkleTapped() }
                DispatchQueue.main.asyncAfter(deadline: .now() + 2) { [weak self] in self?.sparkleTapped() }
            case "emoji": keysPanel = .emoji
            case "kaomoji": keysPanel = .kaomoji
            case "quickWords": openQuickPanel()
            // iPad 9 键中间那块（PK17、PK18）：mid:digits 数字和运算符号、mid:symbols 符号、mid:quick 常用语和剪贴板。
            case "mid:digits": togglePadMiddle(.digits)
            case "mid:symbols": togglePadMiddle(.symbols)
            case "mid:quick": togglePadMiddle(.quick)
            case "undo": loadDebugUndo()
            case "memtest": runMemoryTest()
            // 打字性能基准（scripts/bench/run-bench.sh 拉起）：每个进程只跑一次，结果写系统日志和 bench.json。
            case "bench": startBenchmark()
            // 小手指引导：quick / quickrun 是快速模式（收起），其余展开。
            case "coach:quick": debugCoach([.sparkle], expanded: false, menuOpen: false)
            case "coach:quickrun": debugCoach([.run], expanded: false, menuOpen: true)
            case "coach:sparkle": debugCoach([.sparkle, .replace], expanded: true, menuOpen: false)
            case "coach:run": debugCoach([.run, .replace], expanded: true, menuOpen: true)
            case "coach:versions": debugCoach([.run, .versions, .replace], expanded: true, menuOpen: true)
            case "coach:proofread": debugCoach([.sparkle, .versions, .replace], expanded: true, menuOpen: false)
            case "coach:insert": debugCoach([.run, .insert], expanded: true, menuOpen: true)
            #endif
            default: break
            }
        }
        for option in options where option.hasPrefix("compose:") {
            engine.reset()
            for character in option.dropFirst("compose:".count) {
                if let output = engine.input(String(character)) { commit(output) }
            }
            syncEngine()
        }
        if options.contains("candidates") && !candidates.isEmpty { candidatesExpanded = true }
        #if DEBUG
        // 「常用 / 剪贴板」面板（第 62 条）：quickWords:title / content 换显示方式，quickWords:0.33 定比例（0、1 收成竖条）。
        for option in options where option.hasPrefix("quickWords:") {
            let value = String(option.dropFirst("quickWords:".count))
            if keysPanel != .quickWords { openQuickPanel() }
            if let display = PhraseDisplay(rawValue: value) { phraseDisplay = display }
            if let split = Double(value) { quickSplit = QuickSplit.stored(split) }
        }
        // 回车里的识意（第 70 条）：enter:ask 识意准备；enter:empty 框空着；enter:running 判断中；
        // enter:center / enter:up / enter:left 按住回车弹出十字、选中中间 / 润色 / 问答；enter:noAsk / enter:noPolish 当作那个功能关掉。
        let enterOptions = options.filter { $0.hasPrefix("enter:") }.map { String($0.dropFirst("enter:".count)) }
        if !enterOptions.isEmpty {
            loadDebugAsk(enterOptions.contains("empty") ? "askEmpty" : "ask")
            if enterOptions.contains("noAsk") { debugEnterHides.insert(.answer) }
            if enterOptions.contains("noPolish") { debugEnterHides.insert(.rewrite) }
            hostFocused = false
            target = .instruction
            if enterOptions.contains("running") {
                loadDebugAskRunning(nil, auto: true)
            }
            let choices: [String: EnterCrossPopup.Choice] = ["center": .auto, "up": .polish, "left": .ask]
            if let choice = enterOptions.compactMap({ choices[$0] }).first {
                let width = UIScreen.main.bounds.width - KeyboardMetrics.sidePadding * 2
                let layout = KeyLayout.build(layoutState, size: CGSize(width: width, height: KeyboardMetrics.keysHeight))
                if let key = layout.keys.first(where: { $0.kind == .returnKey }),
                   showEnterCross(for: key, containerWidth: width, origin: CGPoint(x: key.cap.midX, y: key.cap.midY)) {
                    enterCross?.selected = choice
                }
            }
        }
        // cross:1:right 按住「,｡?!」往右滑；cross:3:up 按住 DEF 往上滑。
        for option in options where option.hasPrefix("cross:") {
            let parts = option.split(separator: ":").map(String.init)
            guard parts.count >= 2 else { continue }
            let width = UIScreen.main.bounds.width - KeyboardMetrics.sidePadding * 2
            let layout = KeyLayout.build(layoutState, size: CGSize(width: width, height: KeyboardMetrics.keysHeight))
            guard let key = layout.keys.first(where: { $0.id == "n\(parts[1])" }),
                  showAlternates(for: key, containerWidth: width) else { continue }
            let directions: [String: CrossPopup.Direction] = ["left": .left, "up": .up, "right": .right, "down": .down]
            if parts.count > 2 { cross?.selected = directions[parts[2]] }
        }
        // AI 帮回（帮回并入润色）：help:pending / help:typed / help:expanded / help:result / help:pinned / help:dropdown / help:panel。
        applyHelpDebug(options.filter { $0.hasPrefix("help:") }.map { String($0.dropFirst("help:".count)) })
        #endif
    }
}

// MARK: - 英文补全和联想

extension KeyboardModel {
    /// 光标前正在打的英文单词（字母和撇号）。
    private var currentEnglishWord: Substring {
        let before = proxy?.documentContextBeforeInput ?? ""
        return before.suffix { $0.isASCII && ($0.isLetter || $0 == "'") }
    }

    /// 这个输入框里能不能补全、学英文词：开关关着、或在网址和邮箱框里都不（F06：原来只是不显示，照样在本机记词）。
    private var englishWordsAllowed: Bool {
        Predictor.englishEnabled && hostKeyboardType != .URL && hostKeyboardType != .emailAddress
    }

    /// 英文状态下：正在打一个词时给补全；刚打完一个词加空格时给它后面常跟的词。
    func updateEnglishSuggestions() {
        guard !chineseMode, target == .host, layer == .letters,
              keysPanel != .quickWords || quickPanelEntry == nil,
              englishWordsAllowed else {
            predictionReplaces = 0
            dismissPredictions()
            return
        }
        EnglishPredictor.prepare()
        let before = proxy?.documentContextBeforeInput ?? ""
        let word = before.suffix { $0.isASCII && ($0.isLetter || $0 == "'") }
        var words: [String] = []
        var replaces = 0
        if !word.isEmpty {
            words = EnglishPredictor.complete(String(word))
            replaces = word.count
        } else if before.hasSuffix(" ") {
            let previous = before.dropLast().suffix { $0.isASCII && ($0.isLetter || $0 == "'") }
            if !previous.isEmpty { words = EnglishPredictor.next(after: String(previous)) }
        }
        predictionReplaces = replaces
        if words != predictions { predictions = words }
    }

    /// 点了英文补全或联想：换掉正在打的半个词，补上空格，接着联想下一个词。
    func selectEnglishSuggestion(_ index: Int) {
        let word = predictions[index]
        for _ in 0..<predictionReplaces { editProxy?.deleteBackward() }
        noteHostTyped(-predictionReplaces)
        commit(word + " ")
        EnglishPredictor.learn(word)
        DailyStats.add("prediction.tapped")
        DailyStats.add("prediction.chars", max(word.count - predictionReplaces, 0))
        predictionReplaces = 0
        updateEnglishSuggestions()
    }

    /// 打完一个词（按了空格、标点、换行）：记住这个词，下次补全排前面。
    func learnCurrentEnglishWord(before kind: KeyKind) {
        switch kind {
        case .space, .symbol, .quickPunct, .padSymbol, .tab, .returnKey: break
        default: return
        }
        guard target == .host, englishWordsAllowed else { return }
        let word = currentEnglishWord
        if word.count >= 2 { EnglishPredictor.learn(String(word)) }
    }
}

private extension StringProtocol {
    /// 末尾连续满足条件的那一段（标准库只有 prefix(while:)）。
    func suffix(while predicate: (Character) -> Bool) -> SubSequence {
        var start = endIndex
        while start > startIndex {
            let previous = index(before: start)
            guard predicate(self[previous]) else { break }
            start = previous
        }
        return self[start...]
    }
}

// MARK: - App 里的双拼练习（双拼调研 P3-11，设计稿 SP10）
extension KeyboardModel {
    /// 正在 App 的双拼练习页里打：双拼、全键盘中文、对方是练习页那种输入框（英文键盘类型、回车是「前往」、里面最多两个字母），
    /// 而且 App 说练习页开着（DoublePinyinPracticeLink）。这时字母不进拼音引擎。
    var practiceActive: Bool {
        guard doublePinyin != nil, chineseMode, !showsNineKey, target == .host, !isComposing,
              let proxy, proxy.keyboardType == .asciiCapable, proxy.returnKeyType == .go,
              (proxy.documentContextBeforeInput ?? "").count <= 2, (proxy.documentContextAfterInput ?? "").isEmpty
        else { return false }
        return DoublePinyinPracticeLink.isActive
    }

    /// 练习时「跟着按键变」看练习框里已经按对的键：空着该按声母，有一个字母该按韵母。
    var practiceContextPhase: DoublePinyin.HintPhase {
        let before = (proxy?.documentContextBeforeInput ?? "").lowercased().filter { $0.isLetter && $0.isASCII }
        return DoublePinyin.hintPhase(raw: String(before))
    }
}
