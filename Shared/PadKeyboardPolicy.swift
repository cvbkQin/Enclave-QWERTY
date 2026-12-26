import CoreGraphics

enum PadKeyboardPolicy {
    /// PK1/PK2：宿主指定的独立数字键盘只有四排，外层键区可能预留四排或五排。
    /// 保留原底排高度，前三排平分余量。每排含上下各半条缝。
    struct DigitRows {
        let pitch: CGFloat
        let last: CGFloat

        init(height: CGFloat, top: CGFloat, bottom: CGFloat, gap: CGFloat, bottomKeyHeight: CGFloat) {
            let room = max(0, height - top - bottom + gap)
            last = min(room / 4, bottomKeyHeight + gap)
            pitch = (room - last) / 3
        }

        func height(row: Int, rows: Int) -> CGFloat {
            CGFloat(rows - 1) * pitch + (row + rows == 4 ? last : pitch)
        }
    }

    /// PK6：全宽九键在中区滚动，没有整页候选的收起箭头。
    static func collapseCandidates(wasFullWidth: Bool, fullWidth: Bool, nineGrid: Bool) -> Bool {
        !wasFullWidth && fullWidth && nineGrid
    }
}
