import Foundation

/// 全键盘工具栏入口。iPhone 显示候选时隐藏，iPad 已有专键时不重复放。
/// 不依赖主要语言、AI 配置或剪贴板状态。
struct QuickPanelEntry: Equatable {
    static let width: CGFloat = 58
    static let gap: CGFloat = 5
    static let fadeDuration = 0.12
    static var reservedWidth: CGFloat { width + gap }

    /// 仅在联想栏也显示入口的布局中，扣除右端关闭键已占的宽度。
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
    /// 开始组字、iPhone 出现联想或 iPad 切换键页时递增，回到原布局后旧触点也不能操作面板。
    let generation: UInt

    init?(placement: Placement, fullKeyboard: Bool, hasDedicatedKey: Bool, composing: Bool,
          candidatesExpanded: Bool, editingCard: Bool, expanded: Bool, generation: UInt) {
        guard fullKeyboard, !hasDedicatedKey, !composing, !candidatesExpanded, !editingCard else { return nil }
        self.placement = placement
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
