import Foundation

/// 全键盘工具栏入口。只看当前按键页，不依赖主要语言、AI 配置或剪贴板状态。
struct QuickPanelEntry: Equatable {
    static let width: CGFloat = 58
    static let gap: CGFloat = 5
    static let fadeDuration = 0.12
    static var reservedWidth: CGFloat { width + gap }

    /// 仅在联想栏也显示入口的布局中，扣除右端关闭键已占的宽度。
    static func predictionPadding(inset: CGFloat, undoWidth: CGFloat, closeWidth: CGFloat) -> CGFloat {
        reservedWidth + inset + undoWidth - closeWidth
    }

    let expanded: Bool
    /// 开始组字或 iPhone 出现联想时递增。即使松手前已回到工具栏，旧触点也不能再操作面板。
    let generation: UInt

    init?(phone: Bool, fullKeyboard: Bool, composing: Bool, candidatesExpanded: Bool, editingCard: Bool,
          expanded: Bool, generation: UInt) {
        guard phone, fullKeyboard, !composing, !candidatesExpanded, !editingCard else { return nil }
        self.expanded = expanded
        self.generation = generation
    }

    enum Action { case open, close }

    /// iPhone 的入口与撤销一起让位给整条候选栏。绘制、留白和抬手用同一个结果。
    func visible(phone: Bool, predicting: Bool) -> Self? {
        phone && predicting ? nil : self
    }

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
