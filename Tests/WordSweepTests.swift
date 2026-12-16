import CoreGraphics
import XCTest

/// 大爆炸划选时手指划到了哪个词（bug #75）：手指上下偏一点不换行，明显进到别的行才换。
final class WordSweepTests: XCTestCase {
    /// 三行，每行四个 40 宽的词块，词块间隔 5，行高 30、行间 6（和 WordGridView 一样）：中线 15、51、87。
    private let frames: [CGRect] = (0..<3).flatMap { row in
        (0..<4).map { column in CGRect(x: CGFloat(column) * 45, y: CGFloat(row) * 36, width: 40, height: 30) }
    }
    /// WordGridView.rowSwitch：15 + 6 + 10。
    private let switchDistance: CGFloat = 31

    private func target(_ x: CGFloat, _ y: CGFloat, row: CGFloat?) -> (index: Int, row: CGFloat)? {
        WordSweep.target(frames: frames, at: CGPoint(x: x, y: y), row: row, switchDistance: switchDistance)
    }

    /// 12-16 录屏：在第二行往右划，手指往下偏了 20pt（过了两行正中），原来一下换到第三行。现在还在第二行。
    func testDriftingDownStaysOnTheRow() {
        XCTAssertEqual(target(60, 51 + 20, row: 51)?.index, 5)
        XCTAssertEqual(target(60, 51 + 20, row: 51)?.row, 51)
        XCTAssertEqual(target(60, 51 - 20, row: 51)?.index, 5)
        // 没有「现在这一行」时照旧取最近的一行（这就是原来的算法）。
        XCTAssertEqual(target(60, 51 + 20, row: nil)?.index, 9)
    }

    /// 明显进到下一行（离中线超过 31pt）才换；换过去以后往回偏一点也不跳回来。
    func testMovingIntoAnotherRowSwitches() {
        XCTAssertEqual(target(60, 51 + 32, row: 51)?.index, 9)
        XCTAssertEqual(target(60, 51 + 32, row: 51)?.row, 87)
        XCTAssertEqual(target(60, 87 - 25, row: 87)?.index, 9)
        XCTAssertEqual(target(60, 87 - 33, row: 87)?.index, 5)
        // 一下划过两行：直接到最近的那一行。
        XCTAssertEqual(target(60, 87, row: 15)?.index, 9)
    }

    /// 一行里按横坐标找词：词块之间的空隙对半分，行外取最近的那头。
    func testColumnWithinTheRow() {
        XCTAssertEqual(target(20, 51, row: 51)?.index, 4)
        XCTAssertEqual(target(42, 51, row: 51)?.index, 4)
        XCTAssertEqual(target(43, 51, row: 51)?.index, 5)
        XCTAssertEqual(target(-10, 51, row: 51)?.index, 4)
        XCTAssertEqual(target(400, 51, row: 51)?.index, 7)
        XCTAssertNil(WordSweep.target(frames: [], at: .zero, row: nil, switchDistance: switchDistance))
    }

    /// 停在两个词交界处：还在上一次那个词两边 6.5pt 以内就不换，过了才换（录屏里「跟」「你」交界处来回跳）。
    func testBoundaryKeepsTheLastWord() {
        XCTAssertEqual(WordSweep.target(frames: frames, at: CGPoint(x: 46, y: 51), row: 51, switchDistance: switchDistance, last: 4)?.index, 4)
        XCTAssertEqual(WordSweep.target(frames: frames, at: CGPoint(x: 47, y: 51), row: 51, switchDistance: switchDistance, last: 4)?.index, 5)
        XCTAssertEqual(WordSweep.target(frames: frames, at: CGPoint(x: 39, y: 51), row: 51, switchDistance: switchDistance, last: 5)?.index, 5)
        XCTAssertEqual(WordSweep.target(frames: frames, at: CGPoint(x: 38, y: 51), row: 51, switchDistance: switchDistance, last: 5)?.index, 4)
        // 上一次的词在别的行：不管它。
        XCTAssertEqual(WordSweep.target(frames: frames, at: CGPoint(x: 46, y: 51), row: 51, switchDistance: switchDistance, last: 0)?.index, 5)
    }

    /// 最后一行词少：手指在它右边空白里取这一行最后一个。
    func testShortLastRow() {
        let short = Array(frames.prefix(9))
        let hit = WordSweep.target(frames: short, at: CGPoint(x: 150, y: 87), row: 87, switchDistance: switchDistance)
        XCTAssertEqual(hit?.index, 8)
    }
}
