import SwiftUI

/// PK12：先按原字号试排完整正文，放不下再试原横排允许的最小字号（85%）。
/// 标题、地址或操作撑宽了横排，或说明换行后过高，都改用同一张卡内的纵排。
struct PadConsentLayout<Row: View, Scrolling: View>: View {
    let row: (_ noteSize: CGFloat) -> Row
    let scrolling: () -> Scrolling

    var body: some View {
        GeometryReader { card in
            ViewThatFits {
                MeasuredRow(width: card.size.width) { row(12) }
                MeasuredRow(width: card.size.width) { row(12 * 0.85) }
                scrolling()
            }
            .frame(width: card.size.width, height: card.size.height, alignment: .leading)
        }
    }

    /// ViewThatFits 同时核对宽高时会询问理想尺寸。只给正文折行用的宽度，不限制高度，
    /// 也不把返回宽度钳在卡片宽度内，否则超出的地址和右侧按钮会被误判为放得下。
    private struct MeasuredRow: Layout {
        let width: CGFloat
        private var proposed: ProposedViewSize { ProposedViewSize(width: width, height: nil) }

        func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
            subviews.first?.sizeThatFits(proposed) ?? .zero
        }

        func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
            subviews.first?.place(at: CGPoint(x: bounds.minX, y: bounds.midY), anchor: .leading, proposal: proposed)
        }
    }
}
