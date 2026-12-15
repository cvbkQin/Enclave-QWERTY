import UIKit

// 识意框的长按菜单（bug #73，design/ask-field-edit AF1，cvbk 12-15 交付）：粘贴、全选、剪切、拷贝。
// 识意框（AskField）是键盘自己画的，没有系统输入框的编辑菜单。菜单和修改 AI 结果时的 CardEditMenu（ES1）是同一个气泡，
// 弹在识意框下面，箭头对着光标或选中那段的中间（位置由 AskField 算）。不做选一个词、拖柄、按住拖光标、放大镜。
extension KeyboardModel {
    enum AskMenu: Equatable {
        /// 光标处（AF1 ①②）：「全选 / 粘贴」，框空时只有「粘贴」。
        case caret
        /// 全选着（AF1 ③）：「剪切 / 拷贝 / 粘贴」。
        case selection
    }

    /// 在识意框里打字（帮回等着的时候不算，HW1 ①）。
    var askEditing: Bool { target == .instruction && !helpWaiting }

    /// 菜单里有哪几项，顺序照系统。剪贴板里没有字时没有「粘贴」；框空时没有「全选」。
    /// 没开完全访问时写不进系统剪贴板，没有「剪切」「拷贝」（剪切会只删字、拷不走；0.99 复审 #302），
    /// 也不给「全选」（全选了也只能删或打字换掉；0.99 复审 #303）。
    /// 「粘贴」照旧有：点了提示没有粘贴权限、去哪里改。
    /// 只看 hasStrings，不读剪贴板内容，系统不弹「粘贴自…」。
    var askMenuItems: [CardMenuItem] { askMenu.map(askMenuItems(for:)) ?? [] }

    private func askMenuItems(for menu: AskMenu) -> [CardMenuItem] {
        let paste = UIPasteboard.general.hasStrings
        switch menu {
        case .caret: return (instruction.isEmpty || !hasFullAccess ? [] : [.selectAll]) + (paste ? [.paste] : [])
        case .selection: return (hasFullAccess ? [.cut, .copy] : []) + (paste ? [.paste] : [])
        }
    }

    /// 弹出、收起菜单。不在识意框里打字、正在拼拼音、没有能用的项（框空、剪贴板也没字）时不弹。
    func showAskMenu(_ menu: AskMenu?) {
        var menu = menu
        if let shown = menu {
            let usable = askEditing && !isComposing && (shown == .caret || askSelected && !instruction.isEmpty)
            if !usable || askMenuItems(for: shown).isEmpty { menu = nil }
        }
        if askMenu != menu { askMenu = menu }
    }

    /// 点识意框（AF1）。index 是点在第几个字后面（nil：没算出来）。
    /// - 没在框里打字：进编辑，和原来一样（光标不动）。
    /// - 正在拼拼音：不动，拼完再说。
    /// - 全选着、菜单开着：取消全选、收起菜单，光标挪到点的地方（点框里别处）。
    /// - 点在光标上：弹「全选 / 粘贴」（AF1 ②「光标已经在那里时再点一下」）；点在别处：光标挪过去。
    func askFieldTapped(at index: Int?) {
        guard askEditing else { return focusAsk() }
        guard !isComposing, let index else { return showAskMenu(nil) }
        if askSelected || askMenu != nil {
            showAskMenu(nil)
            if askSelected { askSelected = false }
            setInstructionCaret(index)
        } else if index == instructionCaret {
            showAskMenu(.caret)
        } else {
            setInstructionCaret(index)
        }
    }

    /// 按住识意框约 0.45 秒（AF1 ①–③）。
    /// - 全选着（回答卡重新展开时那样）：弹「剪切 / 拷贝 / 粘贴」。
    /// - 不然进编辑、光标挪到手指下（框空时在开头），弹「全选 / 粘贴」；框空、剪贴板也没字就只进编辑。
    func askFieldLongPressed(at index: Int?) {
        if askEditing, askSelected, !instruction.isEmpty, !isComposing { return showAskMenu(.selection) }
        if !askEditing { focusAsk() }
        guard !isComposing else { return }
        if let index { setInstructionCaret(index) }
        showAskMenu(.caret)
    }

    func performAskMenu(_ item: CardMenuItem) {
        switch item {
        case .select, .selectAll: selectAllInAsk(showingMenu: true)
        case .copy: copyAskText()
        case .cut: cutAskText()
        case .paste: pasteInAsk()
        }
    }

    /// 全选：整段垫浅紫底（askSelected），菜单换成「剪切 / 拷贝 / 粘贴」（AF1 ③）。VoiceOver 的「全选」不弹菜单。
    func selectAllInAsk(showingMenu: Bool) {
        enterAsk()
        guard !instruction.isEmpty, !isComposing else { return showAskMenu(nil) }
        if !askSelected { askSelected = true }
        showAskMenu(showingMenu ? .selection : nil)
    }

    /// 拷贝框里的字：写进系统剪贴板，记成自己复制的（不弹帮回键、剪贴板不亮小紫点）。菜单收起、全选留着，和系统一样。
    /// 没开完全访问写不进去，不动。
    func copyAskText() {
        showAskMenu(nil)
        guard !instruction.isEmpty, hasFullAccess else { return }
        UIPasteboard.general.string = instruction
        noteOwnCopy()
        keyFeedback(for: .space)
    }

    /// 剪切：拷贝后清空识意框。没开完全访问拷不走，字也不删。
    func cutAskText() {
        guard !instruction.isEmpty, hasFullAccess else { return showAskMenu(nil) }
        copyAskText()
        setInstruction("")
    }

    /// 粘贴（AF1 ④）：全选着换掉整段，不然插在光标处，光标停在贴进来的字后面。剪贴板里没有字就不动。
    /// 读剪贴板被拒：和卡片里粘贴、点提示行一样，提示没有粘贴权限、去哪里改。
    /// 卡上是活着的帮回版时，贴进来的这份复制算要求，不算又复制了别的话（notePastedAsRequest，0.99 复审 #276 U3）。
    func pasteInAsk() {
        showAskMenu(nil)
        enterAsk()
        let board = UIPasteboard.general
        let count = board.changeCount
        let read = ClipboardHistory.readResult(hasStrings: board.hasStrings, string: board.string)
        if read == .refused { return noteClipboardRefused(count, from: .tap) }
        guard let text = read.text, !text.isEmpty else { return }
        // 框里正在拼的拼音先落下，贴的字跟在后面。
        finishComposition()
        notePastedAsRequest(text, count: count)
        keyFeedback(for: .space)
        insertInInstruction(text)
    }

    /// VoiceOver 在别处直接点「粘贴」「全选」：先进识意框。对方输入框里正在拼的拼音先落在输入框里再换过来，
    /// 不带进识意框（0.99 复审 #302；点、按住框进编辑照旧，拼音跟过来接着拼）。
    private func enterAsk() {
        guard !askEditing else { return }
        if target != .instruction { finishComposition() }
        focusAsk()
    }

    /// 光标挪到第 index 个字后面（取消全选）。
    private func setInstructionCaret(_ index: Int) {
        moveInstructionCaret(by: min(max(index, 0), instruction.count) - instructionCaret)
    }
}
