import SwiftUI
import UIKit

// 剪贴板（B1，CB1–CB4；T97 点开就存，design/clipboard-autosave CA1）：判断有没有新复制的内容只看 changeCount 和 hasStrings，
// 不读内容（系统不弹提示）。剪贴板一栏露出来时（打开面板、点竖条恢复、iPad 切到剪贴板标签）才读 UIPasteboard.general.string，
// 存成第一条、不粘贴，系统这时在顶部弹「粘贴自…」横幅。像密码或验证码的不读不存，留一行「点一下粘贴」。
// 「自动保存复制的内容」开着时（方案 B，CA2）：键盘出现、每秒轮询发现换过就读出来存。存下来时键盘上不出自己的提示，也不亮小紫点，
// 只有系统读剪贴板时自己弹的「粘贴自…」（cvbk 11-25 16:38、11-26 04:29，对齐清单第 95 条）。
// 例外：读剪贴板被拒（「从其他 App 粘贴」设成「拒绝」等）时提示没有粘贴权限，同一次复制一次、一天最多一次
// （02 12-06，ClipboardHistory.shouldTellRefusal，PR #153 复核 D）。
// 只有 changeCount 和存在 App Group 里的上次值不同才读：没新复制时呼出键盘不读，系统也不弹横幅。
extension KeyboardModel {
    private static let splitKey = "quick.split"

    /// 键盘出现、回到前台时查一次。没开完全访问时读不了剪贴板。返回这次看的 changeCount（没看时为 nil），
    /// 剪贴板轮询从它算起（PR #151 复核第 6 条）。
    @discardableResult
    func checkClipboard() -> Int? {
        #if DEBUG
        if debugHelpClipboard { return nil }
        #endif
        guard hasFullAccess else {
            if clipboardHasNew { clipboardHasNew = false }
            return nil
        }
        let board = UIPasteboard.general
        let count = board.changeCount
        ClipboardHistory.dropStaleCounts(changeCount: count)
        let new = ClipboardHistory.hasNew(changeCount: count, hasStrings: board.hasStrings)
        if clipboardHasNew != new { clipboardHasNew = new }
        // 换了一次复制：上次「像密码」的判断不算数了。
        if clipboardSensitive && (!new || clipboardSensitiveCount != count) { clipboardSensitive = false }
        refreshHelpCopy()
        return count
    }

    /// 剪贴板一栏露出来了（ClipboardList 出现）：记录开着、有新复制的文字就读出来存成第一条，不粘贴（方案 A）。
    /// 收起成竖条时这一栏不在，不读；点竖条恢复后才读。像密码或验证码的不读，留虚线行等用户点。
    func clipboardColumnShown() -> UUID {
        let id = clipboardCapture.showColumn()
        // 等一帧再查。中间如果已经切回常用语、收起了栏或重新打开，旧任务不启动。
        DispatchQueue.main.async { [weak self] in
            guard let self, self.clipboardCapture.visibleColumn == id, self.clipboardPanelShowing else { return }
            self.captureNewClipboard(auto: false)
        }
        return id
    }

    /// 「自动保存复制的内容」开着（方案 B，CA2）：键盘出现时、每秒轮询发现 changeCount 变了时调用，
    /// 有新复制的文字就读出来存，存下来时不出提示；被拒时提示没有粘贴权限，一天最多一次（见 noteClipboardRefused）。
    /// 键盘收起时不轮询，不读。
    func autoSaveClipboard() {
        guard ClipboardHistory.autoSaveActive else { return }
        captureNewClipboard(auto: true)
    }

    /// 两种读法共用：先只看元数据（changeCount、hasStrings、条目类型、detectPatterns，系统不弹提示），
    /// 像密码或验证码的不读，其余读出来存成第一条。auto 为 false 时只在剪贴板一栏还开着时存。
    private func captureNewClipboard(auto: Bool) {
        #if DEBUG
        if debugHelpClipboard { return }
        #endif
        guard hasFullAccess else { return }
        let board = UIPasteboard.general
        let count = board.changeCount
        guard ClipboardHistory.shouldCapture(enabled: ClipboardHistory.isEnabled, columnVisible: true, changeCount: count,
                                             hasStrings: board.hasStrings, last: ClipboardHistory.lastChangeCount,
                                             refused: auto ? ClipboardHistory.refusedChangeCount : nil) else { return }
        if clipboardSensitiveCount == count || board.types.isEmpty || ClipboardHistory.isConcealed(types: board.types) {
            return markClipboardSensitive(count)
        }
        // 同一次复制已经在查了（轮询和打开面板撞在一起）：不重复查。
        guard let request = clipboardCapture.begin(changeCount: count, auto: auto,
                                                  autoSaveActive: ClipboardHistory.autoSaveActive,
                                                  consentAt: ClipboardHistory.autoSaveConsentAt) else { return }
        // 纯数字（验证码、手机号）或系统无法判断时，不读内容、不弹横幅。
        board.detectPatterns(for: [.number]) { [weak self] result in
            let digits = (try? result.get())?.contains(.number) != false
            Task { @MainActor in
                guard let self else { return }
                let access = self.hasFullAccess && self.controller?.hasFullAccess == true
                guard self.clipboardCapture.finish(request, hasFullAccess: access, enabled: ClipboardHistory.isEnabled,
                                                   autoSaveActive: auto && ClipboardHistory.autoSaveActive,
                                                   consentAt: ClipboardHistory.autoSaveConsentAt),
                      auto || self.clipboardPanelShowing, UIPasteboard.general.changeCount == count,
                      ClipboardHistory.lastChangeCount != count else { return }
                if digits { return self.markClipboardSensitive(count) }
                // 面板开着时新的一条直接出现在列表最上面，标「新」；没开着就只是存下来。
                self.captureClipboard(request)
            }
        }
    }

    /// 剪贴板一栏收起时竖条上的 7pt 紫点：有新复制的内容。开了自动保存就不亮（cvbk 11-26 04:29「既然有横幅提示，
    /// 那就不要键盘上的这个点了」），新复制的已经存下来了。
    var clipboardDotShown: Bool { hasFullAccess && clipboardHasNew && !ClipboardHistory.autoSaveActive }

    /// 「常用 / 剪贴板」开着（iPhone 面板，或 iPad 9 键中间那块）。
    var clipboardPanelShowing: Bool { keysPanel == .quickWords || padMiddle == .quick }

    private func markClipboardSensitive(_ count: Int) {
        clipboardSensitiveCount = count
        if !clipboardSensitive { clipboardSensitive = true }
    }

    /// 读出新复制的文字，存成第一条（和已有的一条相同时挪到最前），记下 changeCount。不上屏。图片之类不存。
    /// 被拒（读出 nil）不记 changeCount，见 noteClipboardRefused（bug #51）。空字符串照旧算看过。
    @discardableResult
    private func captureClipboard(_ request: ClipboardCapture.Request) -> Bool {
        let count = request.changeCount
        let auto = request.column == nil
        let board = UIPasteboard.general
        func mayRead() -> Bool {
            guard hasFullAccess, controller?.hasFullAccess == true, ClipboardHistory.isEnabled,
                  clipboardCapture.isCurrent(request, autoSaveActive: auto && ClipboardHistory.autoSaveActive,
                                             consentAt: ClipboardHistory.autoSaveConsentAt),
                  auto || clipboardPanelShowing, board.changeCount == count,
                  ClipboardHistory.lastChangeCount != count, clipboardSensitiveCount != count else { return false }
            let types = board.types
            guard !types.isEmpty, !ClipboardHistory.isConcealed(types: types) else {
                markClipboardSensitive(count)
                return false
            }
            return true
        }
        guard mayRead() else { return false }
        let read = ClipboardHistory.readResult(hasStrings: board.hasStrings, string: board.string)
        guard mayRead() else { return false }
        if let text = read.text, ClipboardHistory.isPureNumber(text) {
            markClipboardSensitive(count)
            return false
        }
        if read == .refused {
            noteClipboardRefused(count, from: auto ? .autoSave : .panel)
            return false
        }
        ClipboardHistory.lastChangeCount = count
        clipboardHasNew = false
        clipboardSensitive = false
        guard let text = read.text else { return false }
        withAnimation(.easeOut(duration: 0.25)) { clipItems = ClipboardHistory.add(text) }
        return true
    }

    /// 系统说剪贴板里有文字，读出来却是 nil（bug #51，0.98 审查）：「从其他 App 粘贴」设成「拒绝」，或者「询问」时点了「不允许」。
    /// 原来读之前就把 changeCount 记成看过，之后打开剪贴板一栏也不再读，这一次复制就漏存了。现在不记：
    /// 有新复制的标记、提示行照旧，打开剪贴板一栏、点提示行还会读；只记下这一次，自动保存不再自己去读它（不然每次弹出键盘都问一遍）。
    /// 再告诉用户没有权限、去哪里改：设成「拒绝」时系统不问、直接读不到，原来点了提示行、帮回键都没反应（PR #151 复审第 4 条）。
    /// 提示几次见 ClipboardHistory.shouldTellRefusal（02 定稿 12-06）。两行（上行原因、下行路径），停 4.5 秒。
    func noteClipboardRefused(_ count: Int, from source: ClipboardHistory.ReadSource) {
        ClipboardHistory.refusedChangeCount = count
        let now = Date()
        guard ClipboardHistory.shouldTellRefusal(changeCount: count, source: source, told: ClipboardHistory.refusalToldChangeCount,
                                                 autoToldAt: ClipboardHistory.autoRefusalToldAt, now: now) else { return }
        ClipboardHistory.refusalToldChangeCount = count
        if source == .autoSave { ClipboardHistory.autoRefusalToldAt = now }
        let denied = ClipboardHistory.pasteDenied
        // 两行：上行原因、下行路径，要看清路径，显示 4.5 秒（02 定稿 12-06，design/paste-toast/说明.md）。
        showKeysToast(denied.reason, detail: denied.path, duration: 4.5)
    }

    /// 离开面板（返回、点常用语上屏、收起键盘）：记下时间，之后再存的下次标「新」。
    func noteClipboardPanelLeft() {
        clipboardCapture.hideColumn()
        ClipboardHistory.panelLeftAt = Date()
    }

    /// 九宫格的 123 和数字输入框的专用数字键盘都是 digits。全键盘的数字、符号页则沿用工具栏。
    var quickPanelEntry: QuickPanelEntry? {
        guard keysPanel == nil || keysPanel == .quickWords, !landscapeSplit else { return nil }
        let placement: QuickPanelEntry.Placement
        switch UIDevice.current.userInterfaceIdiom {
        case .phone: placement = .phone
        case .pad:
            placement = .pad(floating: pad == nil, landscape: pad?.landscape == true, instruction: target == .instruction)
        default: return nil
        }
        // 全宽九键转英文，字母页和数字符号页第二排都已有专键。浮动时没有，改由工具栏接替。
        return QuickPanelEntry(placement: placement, fullKeyboard: !nineGrid && layer != .digits,
                               hasDedicatedKey: padNineEnglish, composing: isComposing,
                               candidatesExpanded: candidatesExpanded, editingCard: target == .card,
                               expanded: keysPanel == .quickWords, generation: quickEntryGeneration)
    }

    /// 显示与点按再排除联想。英文补全仍用 quickPanelEntry 判断面板打开时是否应停止补全。
    var visibleQuickPanelEntry: QuickPanelEntry? {
        quickPanelEntry?.visible(phone: UIDevice.current.userInterfaceIdiom == .phone, predicting: showsPredictions)
    }

    /// 抬手再核对，不能走九宫格 perform(.quickWords) 会先把拼音原样上屏的路径。
    func tapQuickPanelEntry(_ entry: QuickPanelEntry) {
        guard let action = entry.action(current: visibleQuickPanelEntry, keyDown: !pressedKeys.isEmpty) else { return }
        dismissPredictions()
        predictionReplaces = 0
        switch action {
        case .open:
            openQuickPanel()
        case .close:
            clipMenu = nil
            closePanel()
        }
    }

    /// 打开「常用 / 剪贴板」（对齐清单第 62 条）：左常用语、右剪贴板，比例照上次。
    func openQuickPanel() {
        loadQuickWords()
        openPanel(.quickWords)
    }

    /// 读常用语、剪贴板记录：打开「常用 / 剪贴板」面板、iPad 9 键中间那块换成常用剪贴板（PK17）时各读一次。
    func loadQuickWords() {
        checkClipboard()
        reloadClips()
        quickPhrases = CommonWordStore.keyboardPhrases
        phraseDisplay = CommonWordStore.phraseDisplay
        quickSplit = QuickSplit.stored(SharedStorage.defaults.object(forKey: Self.splitKey) as? Double)
        // 上次离开面板以后存进来的标「新」；第一次打开没有记录，从现在算。
        clipNewAfter = ClipboardHistory.panelLeftAt ?? Date()
        clipMenu = nil
        clipClearArmed = false
    }

    /// 常用语栏头的切换钮：标题和内容 → 标题 → 内容 → 标题和内容。和 App 共用一个值。
    func cyclePhraseDisplay() {
        phraseDisplay = phraseDisplay.next
        CommonWordStore.phraseDisplay = phraseDisplay
    }

    /// 拖完分割线、点竖条恢复：记下比例，下次打开照旧。
    func setQuickSplit(_ split: CGFloat) {
        if QuickSplit.collapsedSide(split) == .clipboard { clipboardCapture.hideColumn() }
        quickSplit = split
        SharedStorage.defaults.set(Double(split), forKey: Self.splitKey)
    }

    func reloadClips() {
        clipItems = hasFullAccess ? ClipboardHistory.load() : []
    }

    /// 点提示行：这时才读剪贴板。读到的文字上屏，记下 changeCount，紫点消失。
    /// 两种情况才有这一行：记录关着（只粘贴，add 不存）；像密码或验证码（save 为 false，不存）。
    func pasteNewClipboard(save: Bool = true) {
        let board = UIPasteboard.general
        let count = board.changeCount
        let read = ClipboardHistory.readResult(hasStrings: board.hasStrings, string: board.string)
        if read == .refused {
            // 被拒（bug #51）：不粘贴，这一行留着、不算看过；提示没有权限、去哪里改，不提示「只能粘贴文字」（那是图片之类才说的）。
            return noteClipboardRefused(count, from: .tap)
        }
        guard let text = read.text else {
            // 图片之类、空字符串：不存，也算看过了。只有图片之类才提示「只能粘贴文字」，空的不提示，免得以为复制的是图片（PR #151 复审第 7 条）。
            ClipboardHistory.lastChangeCount = count
            clipboardHasNew = false
            if read == .noText { showKeysToast(L("只能粘贴文字", "Only text can be pasted", "貼り付けられるのはテキストだけです")) }
            return
        }
        notePastedAsRequest(text, count: count)
        pasteText(text)
        ClipboardHistory.lastChangeCount = count
        clipboardHasNew = false
        clipboardSensitive = false
        if save, board.changeCount == count, clipboardSensitiveCount != count,
           !board.types.isEmpty, !ClipboardHistory.isConcealed(types: board.types), !ClipboardHistory.isPureNumber(text) {
            clipItems = ClipboardHistory.add(text)
        }
    }

    /// 点列表里的一条：插入到光标处，面板不关（方便连续粘贴）。
    func pasteClip(_ item: ClipItem) {
        clipMenu = nil
        notePastedAsRequest(item.text, count: nil)
        pasteText(item.text)
    }

    /// 剪贴板面板里粘贴：贴进对方输入框的是「别的内容」，不算帮回后打的「意思」，离开帮回（0.99 复审 #278 X4）。
    private func pasteText(_ text: String) {
        let host = target == .host
        commit(text)
        if host { leaveReplyTyping() }
    }

    /// 把刚复制的字贴进识意框当要求（0.99 复审 #276 U3 的例外，T1 那种：复制了「晚上5点 万象城见」贴进识意框）：
    /// 这份复制不算「新的复制」，帮回卡上接着帮回，帮回键也不为它弹出。count：读剪贴板时的 changeCount；
    /// 从列表里贴的没有，就看它是不是剪贴板里最新的那份（已经读进记录、排在第一条）。
    /// 只在卡上是活着的帮回版时这样算（#278 X10）：没有帮回卡时贴进识意框的就是普通的要求，复制照旧等着帮回。
    func notePastedAsRequest(_ text: String, count: Int?) {
        guard target == .instruction, session?.currentIsReply == true, cardResultIsLive(allowingFailedRun: true) else { return }
        let current = UIPasteboard.general.changeCount
        let latest = count ?? (ClipboardHistory.lastChangeCount == current && clipItems.first?.text == text ? current : nil)
        guard let latest else { return }
        if helpPending { markHelpCopyUsed(count: latest) }
        // 帮回键没在等（开关关着、过了 60 秒）也一样：这份复制不算又复制了别的话（X2）。
        noteOwnClipboardChange()
    }

    enum ClipAction { case paste, addToPhrases, copy, delete }

    func performClipAction(_ action: ClipAction, item: ClipItem) {
        clipMenu = nil
        switch action {
        case .paste:
            notePastedAsRequest(item.text, count: nil)
            pasteText(item.text)
        case .addToPhrases:
            // 只存常用语（F13，用户 12-27 定）：原来还悄悄存一份到常用词，删了常用语那份还在。以前存进常用词的不动。
            // 新加的没有简码，不进候选，不用重写短语表。
            var phrases = CommonWordStore.keyboardPhrases
            if phrases.contains(where: { $0.text == item.text }) {
                quickPhrases = phrases
                showKeysToast(L("★ 常用语里已有这条", "★ Already in your phrases", "★ すでに定型文にあります"))
            } else {
                phrases.append(KeyboardPhrase(text: item.text))
                CommonWordStore.keyboardPhrases = phrases
                quickPhrases = phrases
                showKeysToast(L("★ 已加到常用语", "★ Added to phrases", "★ 定型文に追加しました"),
                              detail: L("可在 App 里加标题和简码", "Add a title or shortcut in the app", "タイトルと略語はアプリで設定できます"),
                              duration: 2.5)
            }
            objectWillChange.send()
        case .copy:
            UIPasteboard.general.string = item.text
            // 自己写进去的不算「新复制的内容」，也不是待回的复制。
            noteOwnCopy()
            showKeysToast(L("已复制", "Copied", "コピーしました"))
        case .delete:
            ClipboardHistory.remove(item.id)
            withAnimation(.easeOut(duration: 0.2)) { reloadClips() }
        }
    }

    /// 「清空」：第一次点变成「确认清空」，3 秒内再点才清。
    func tapClearClips() {
        if clipClearArmed {
            clipClearArmed = false
            ClipboardHistory.clear()
            withAnimation(.easeOut(duration: 0.2)) { reloadClips() }
        } else {
            clipClearArmed = true
            DispatchQueue.main.asyncAfter(deadline: .now() + 3) { [weak self] in self?.clipClearArmed = false }
        }
    }

    /// detail：第二行（粘贴权限、已加到常用语的提示用，KeysToast 有第二行时换成两行的圆角矩形）。
    func showKeysToast(_ text: String, detail: String? = nil, duration: TimeInterval = 1.8) {
        withAnimation(.easeOut(duration: 0.15)) { keysToast = KeysToastMessage(text: text, detail: detail) }
        keysToastTimer?.cancel()
        let timer = DispatchWorkItem { [weak self] in
            withAnimation(.easeIn(duration: 0.25)) { self?.keysToast = nil }
        }
        keysToastTimer = timer
        DispatchQueue.main.asyncAfter(deadline: .now() + duration, execute: timer)
    }
}
