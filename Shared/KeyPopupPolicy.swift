/// 字符键的放大气泡、键帽按下变色和首排气泡的层级共用同一个判断。
/// 看当前页是否画成九宫格，因为九宫格也能切到全键盘的符号页。
struct KeyPopupPolicy: Equatable {
    let showsPopups: Bool

    init(enabled: Bool, nineGrid: Bool, fullWidthPad: Bool) {
        showsPopups = enabled && !nineGrid && !fullWidthPad
    }

    func highlightsKey(pressed: Bool, typesCharacter: Bool) -> Bool {
        pressed && !(showsPopups && typesCharacter)
    }
}
