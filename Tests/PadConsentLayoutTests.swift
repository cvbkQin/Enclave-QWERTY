import SwiftUI
import XCTest

final class PadConsentLayoutTests: XCTestCase {
    private enum Choice: Hashable { case normal, compact, scrolling }

    // 用绘制回调记录真正显示的一项，候选视图被测量时不能当作已经显示。
    @MainActor
    private func rendered<Row: View>(width: CGFloat, height: CGFloat, row: @escaping (CGFloat) -> Row) -> Set<Choice> {
        var drawn = Set<Choice>()
        func marker(_ choice: Choice) -> some View {
            Canvas { _, _ in drawn.insert(choice) }
        }

        let content = PadConsentLayout { size in
            row(size).background(marker(size == 12 ? .normal : .compact))
        } scrolling: {
            marker(.scrolling)
        }
        .frame(width: width, height: height)
        let renderer = ImageRenderer(content: content)
        renderer.scale = 1
        XCTAssertNotNil(renderer.cgImage)
        return drawn
    }

    @MainActor func testWidthIncludesFixedTitleAndActions() {
        // 同一窗口换地址、加端口或换操作，不能只看窗口的宽度。
        for header: CGFloat in [240, 380, 240] {
            let result = rendered(width: 464, height: 76) { _ in
                HStack(spacing: 14) {
                    Color.clear.frame(width: header, height: 24).fixedSize()
                    Color.clear.frame(width: 155, height: 53).fixedSize()
                }
            }
            XCTAssertEqual(result, header == 240 ? [.normal] : [.scrolling])
        }
    }

    @MainActor func testFullNoteAndAvailableHeightDecideWhetherToScroll() {
        // 实际卡高 100 / 116，两边各扣去 12 pt 的内边距。
        for (height, natural, expected): (CGFloat, CGFloat, Choice) in [
            (76, 76, .normal), (76, 86, .compact), (76, 100, .scrolling), (92, 86, .normal)
        ] {
            let result = rendered(width: 784, height: height) { size in
                Color.clear.frame(height: natural * size / 12)
            }
            XCTAssertEqual(result, [expected])
        }
    }

    @MainActor func testWrappingUsesWidthRemainingAfterButtons() {
        // 同一个目标和同一段说明，宽时能折行放下，收窄后需要滚动。
        let note = String(repeating: "请核对发送地址和端口。", count: 12)
        for width: CGFloat in [784, 464, 784] {
            let result = rendered(width: width, height: 76) { size in
                HStack(spacing: 14) {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(verbatim: "test.svc.invalid:8443").fixedSize().frame(height: 24)
                        Text(verbatim: note).font(.system(size: size)).fixedSize(horizontal: false, vertical: true)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    Color.clear.frame(width: 155, height: 53)
                }
            }
            XCTAssertEqual(result, width == 464 ? [.scrolling] : [.normal])
        }
    }
}
