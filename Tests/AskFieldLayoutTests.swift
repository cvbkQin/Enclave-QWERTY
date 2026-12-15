import UIKit
import XCTest

/// 识意框长按菜单（bug #73，AF1）：点在第几个字后面、光标画在哪、菜单弹在哪。
final class AskFieldLayoutTests: XCTestCase {
    /// 十个字，每个 10 宽。
    private let tens: [CGFloat] = (0...10).map { CGFloat($0) * 10 }

    func testDisplayTurnsNewlinesIntoSpacesKeepingCount() {
        let text = "第一行\n第二行\r\n第三行"
        let shown = AskFieldLayout.display(text)
        XCTAssertEqual(shown, "第一行 第二行 第三行")
        XCTAssertEqual(shown.count, text.count)
        XCTAssertEqual(AskFieldLayout.display("没有换行"), "没有换行")
    }

    func testOffsetsGrowWithEachCharacter() {
        let font = UIFont.systemFont(ofSize: 15)
        let offsets = AskFieldLayout.offsets("上海 ok👍🏽", font: font)
        XCTAssertEqual(offsets.count, "上海 ok👍🏽".count + 1)
        XCTAssertEqual(offsets.first, 0)
        XCTAssertEqual(offsets, offsets.sorted())
        XCTAssertGreaterThan(offsets[1], 5)
        XCTAssertEqual(AskFieldLayout.offsets("", font: font), [0])
    }

    /// 放得下：点在哪个分界附近就是哪个；光标图后面的字往右挪 2。
    func testFittingLineMapsToNearestBoundary() {
        let line = AskFieldLayout.Line(offsets: tens, caretImage: 3, ellipsis: 8, width: 200, head: false)
        XCTAssertEqual(line.index(at: -5), 0)
        XCTAssertEqual(line.index(at: 14), 1)
        XCTAssertEqual(line.index(at: 16), 2)
        XCTAssertEqual(line.x(3), 30)
        XCTAssertEqual(line.x(4), 42)
        XCTAssertEqual(line.index(at: 43), 4)
        XCTAssertEqual(line.index(at: 500), 10)
        XCTAssertEqual(line.drawnWidth, 102)
    }

    /// 光标在末尾、写长了：从开头省略，露出来的是末尾那截，点在「…」上算露出来的第一个字前面。
    func testHeadTruncationShowsTheEnd() {
        let line = AskFieldLayout.Line(offsets: tens, caretImage: 10, ellipsis: 8, width: 50, head: true)
        XCTAssertEqual(line.start, 6)
        XCTAssertEqual(line.end, 10)
        XCTAssertEqual(line.x(6), 8)
        XCTAssertEqual(line.x(10), 48)
        XCTAssertEqual(line.index(at: 0), 6)
        XCTAssertEqual(line.index(at: 29), 8)
        XCTAssertEqual(line.x(2), 8, "省略掉的算到露出来的那一头")
    }

    /// 光标在中间、写长了：省略末尾，点在「…」上算露出来的最后一个字后面。
    func testTailTruncationShowsTheStart() {
        let line = AskFieldLayout.Line(offsets: tens, caretImage: 2, ellipsis: 8, width: 50, head: false)
        XCTAssertEqual(line.start, 0)
        XCTAssertEqual(line.end, 4)
        XCTAssertEqual(line.index(at: 49), 4)
        XCTAssertEqual(line.drawnWidth, 50)
    }

    /// 全选着（没有光标图、从开头省略）：浅紫底的宽就是整行，菜单箭头对着它的中间。
    func testSelectedLineFillsWidth() {
        let line = AskFieldLayout.Line(offsets: tens, caretImage: nil, ellipsis: 8, width: 60, head: true)
        XCTAssertTrue(line.headCut)
        XCTAssertLessThanOrEqual(line.drawnWidth, 60)
        XCTAssertGreaterThan(line.drawnWidth, 50)
        let short = AskFieldLayout.Line(offsets: Array(tens.prefix(4)), caretImage: nil, ellipsis: 8, width: 60, head: true)
        XCTAssertFalse(short.headCut)
        XCTAssertEqual(short.drawnWidth, 30)
    }

    func testCharacterIndexFromUTF16() {
        let text = "a👍🏽b"
        XCTAssertEqual(AskFieldLayout.characterIndex(utf16: 0, in: text), 0)
        XCTAssertEqual(AskFieldLayout.characterIndex(utf16: 1, in: text), 1)
        XCTAssertEqual(AskFieldLayout.characterIndex(utf16: 2, in: text), 1, "落在表情中间算到它前面")
        XCTAssertEqual(AskFieldLayout.characterIndex(utf16: 5, in: text), 2)
        XCTAssertEqual(AskFieldLayout.characterIndex(utf16: 99, in: text), 3)
        XCTAssertEqual(AskFieldLayout.utf16Offset(of: 2, in: text), 5)
    }

    /// iPad 框里两行：点在最前面是 0，点在短短一行的右边是末尾；光标在末尾时画在字后面。
    func testBoxedIndexAndCaret() {
        let font = UIFont.systemFont(ofSize: 15)
        let text = "上海有什么好吃的"
        XCTAssertEqual(AskFieldLayout.boxedIndex(at: CGPoint(x: 0, y: 5), text: text, font: font, width: 300, head: true), 0)
        XCTAssertEqual(AskFieldLayout.boxedIndex(at: CGPoint(x: 290, y: 5), text: text, font: font, width: 300, head: true), text.count)
        let end = AskFieldLayout.boxedX(text.count, text: text, font: font, width: 300, head: true)
        let middle = AskFieldLayout.boxedX(4, text: text, font: font, width: 300, head: true)
        XCTAssertGreaterThan(end, middle)
        XCTAssertGreaterThan(middle, 0)
        XCTAssertEqual(AskFieldLayout.boxedIndex(at: CGPoint(x: middle + 1, y: 5), text: text, font: font, width: 300, head: true), 4)
    }

    /// 菜单弹在识意框下面（顶 = 框底 + 10，箭头尖在框底 + 2），对着箭头；靠边往里挪，离键盘边 8。
    func testMenuFrameBelowFieldAndClamped() {
        let keyboard = CGSize(width: 375, height: 400)
        let size = CGSize(width: 120, height: 46)
        let field = CGRect(x: 8, y: 100, width: 359, height: 36)
        let line = CGRect(x: 20, y: 108, width: 300, height: 20)
        let middle = AskFieldLayout.menuFrame(AskMenuSource(field: field, line: line, anchorX: 180), size: size, keyboard: keyboard, margin: 8)
        XCTAssertEqual(middle.frame, CGRect(x: 120, y: 138, width: 120, height: 46))
        XCTAssertEqual(middle.arrowX, 60)
        let left = AskFieldLayout.menuFrame(AskMenuSource(field: field, line: line, anchorX: 20), size: size, keyboard: keyboard, margin: 8)
        XCTAssertEqual(left.frame.minX, 8)
        XCTAssertEqual(left.arrowX, 12)
        let right = AskFieldLayout.menuFrame(AskMenuSource(field: field, line: line, anchorX: 370), size: size, keyboard: keyboard, margin: 8)
        XCTAssertEqual(right.frame.maxX, 367)
    }

    /// 横屏九宫格：识意框在按键最底下，框下面放不下，就贴着那一行字下面。
    func testMenuFrameMovesUpWhenNoRoomBelow() {
        let keyboard = CGSize(width: 800, height: 180)
        let field = CGRect(x: 300, y: 70, width: 250, height: 108)
        let line = CGRect(x: 310, y: 114, width: 230, height: 20)
        let placed = AskFieldLayout.menuFrame(AskMenuSource(field: field, line: line, anchorX: 400),
                                              size: CGSize(width: 120, height: 46), keyboard: keyboard, margin: 8)
        XCTAssertEqual(placed.frame.minY, 132)
        XCTAssertLessThanOrEqual(placed.frame.maxY, 178)
    }
}
