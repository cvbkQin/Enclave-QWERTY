import Foundation

/// 全键盘工具栏和联想栏共用一个入口。已有专键的布局不重复放，不依赖 AI 配置或剪贴板状态。
struct QuickPanelEntry: Equatable {
    static let width: CGFloat = 58
    static let gap: CGFloat = 5
    static let fadeDuration = 0.12
    static var reservedWidth: CGFloat { width + gap }

    /// 联想栏右端保留原来的关闭键。扣除它已占的宽度，让按钮与工具栏上的位置重合。
    static func predictionPadding(inset: CGFloat, undoWidth: CGFloat, closeWidth: CGFloat) -> CGFloat {
        reservedWidth + inset + undoWidth - closeWidth
    }

    /// iPad 换到另一种键盘或编辑目标时，原触点松手不能打开新位置的入口。
    enum Placement: Hashable {
        case phone
        case pad(floating: Bool, landscape: Bool, instruction: Bool)
    }

    let placement: Placement
    let expanded: Bool
    /// 开始输入拼音或 iPad 切换键页时递增。松手前即使已经切回，旧按钮也不能打开面板。
    let generation: UInt

    init?(placement: Placement, fullKeyboard: Bool, hasDedicatedKey: Bool, composing: Bool,
          candidatesExpanded: Bool, editingCard: Bool, expanded: Bool, generation: UInt) {
        guard fullKeyboard, !hasDedicatedKey, !composing, !candidatesExpanded, !editingCard else { return nil }
        self.placement = placement
        self.expanded = expanded
        self.generation = generation
    }

    enum Action { case open, close }

    func action(current: QuickPanelEntry?, keyDown: Bool) -> Action? {
        guard !keyDown, current == self else { return nil }
        return expanded ? .close : .open
    }

    /// 手动从九宫格切到英文只淡入一次。首次唤起、选完候选恢复、快速切回时直接显示当前状态。
    static func shouldFade(lastSwitch: UInt?, currentSwitch: UInt, reduceMotion: Bool) -> Bool {
        guard let lastSwitch, !reduceMotion else { return false }
        return lastSwitch != currentSwitch
    }
}
