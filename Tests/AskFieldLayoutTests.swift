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

    /// 量过的留两份（0.99 复审 #302）：换字、换字号都重量，轮着用的两份拿回来和重量的一样。
    func testOffsetsCacheKeysOnTextAndFont() {
        let small = UIFont.systemFont(ofSize: 13.5), large = UIFont.systemFont(ofSize: 20)
        let first = AskFieldLayout.offsets("问个问题", font: small)
        let bigger = AskFieldLayout.offsets("问个问题", font: large)
        XCTAssertGreaterThan(bigger[4], first[4])
        let other = AskFieldLayout.offsets("问个wen问题", font: small)
        XCTAssertEqual(other.count, 8)
        XCTAssertEqual(AskFieldLayout.offsets("问个问题", font: small), first)
        XCTAssertEqual(AskFieldLayout.offsets("问个问题", font: large), bigger)
    }

    /// 放得下：点在哪个分界附近就是哪个；光标图后面的字往右挪 2。
    func testFittingLineMapsToNearestBoundary() {
        let line = AskFieldLayout.Line(offsets: tens, caretImage: 3, ellipsis: 8, width: 200, focus: 3)
        XCTAssertFalse(line.headCut)
        XCTAssertFalse(line.tailCut)
        XCTAssertEqual(line.index(at: -5), 0)
        XCTAssertEqual(line.index(at: 14), 1)
        XCTAssertEqual(line.index(at: 16), 2)
        XCTAssertEqual(line.x(3), 30)
        XCTAssertEqual(line.x(4), 42)
        XCTAssertEqual(line.index(at: 43), 4)
        XCTAssertEqual(line.index(at: 500), 10)
        XCTAssertEqual(line.drawnWidth, 102)
    }

    /// 光标在末尾、写长了：露出来的是末尾那截，前面「…」；点在「…」上算露出来的第一个字前面。
    func testCaretAtEndShowsTheEnd() {
        let line = AskFieldLayout.Line(offsets: tens, caretImage: 10, ellipsis: 8, width: 50, focus: 10, slack: 0)
        XCTAssertEqual(line.start, 6)
        XCTAssertEqual(line.end, 10)
        XCTAssertTrue(line.headCut)
        XCTAssertFalse(line.tailCut)
        XCTAssertEqual(line.x(6), 8)
        XCTAssertEqual(line.x(10), 48)
        XCTAssertEqual(line.index(at: 0), 6)
        XCTAssertEqual(line.index(at: 29), 8)
        XCTAssertEqual(line.x(2), 8, "省略掉的算到露出来的那一头")
    }

    /// 末尾那截露着时点了中间的字（模拟器复测 12-15：原来框里跳回开头、光标被「…」挡住）：还是露末尾那截，光标看得见。
    func testTappingInsideTheEndKeepsTheEndShown() {
        let line = AskFieldLayout.Line(offsets: tens, caretImage: 8, ellipsis: 8, width: 50, focus: 8, slack: 0)
        XCTAssertEqual(line.start, 6)
        XCTAssertEqual(line.end, 10)
        XCTAssertEqual(line.x(8), 28)
        XCTAssertEqual(line.index(at: 29), 8)
    }

    /// 光标在开头那截里、末尾那截露不出它：露开头，后面「…」。
    func testCaretNearStartShowsTheStart() {
        let line = AskFieldLayout.Line(offsets: tens, caretImage: 2, ellipsis: 8, width: 50, focus: 2, slack: 0)
        XCTAssertEqual(line.start, 0)
        XCTAssertEqual(line.end, 4)
        XCTAssertTrue(line.tailCut)
        XCTAssertEqual(line.index(at: 49), 4)
        XCTAssertEqual(line.drawnWidth, 50)
        XCTAssertEqual(line.slice(Array("0123456789"), 0, 10), "0123")
    }

    /// 很长、光标在中间：两头都是「…」，光标靠右边露着。
    func testCaretInTheMiddleOfLongText() {
        let offsets: [CGFloat] = (0...20).map { CGFloat($0) * 10 }
        let line = AskFieldLayout.Line(offsets: offsets, caretImage: 10, ellipsis: 8, width: 50, focus: 10, slack: 0)
        XCTAssertEqual(line.start, 7)
        XCTAssertEqual(line.end, 10)
        XCTAssertTrue(line.headCut)
        XCTAssertTrue(line.tailCut)
        XCTAssertEqual(line.x(10), 38)
        XCTAssertLessThanOrEqual(line.drawnWidth, 50)
        XCTAssertEqual(line.index(at: 0), 7)
    }

    /// 很长、两头都是「…」时点了露着那截里的字（模拟器复测 12-15：原来整段跳一下）：还露原来那截。
    func testTapInsideMiddleWindowKeepsIt() {
        let offsets: [CGFloat] = (0...20).map { CGFloat($0) * 10 }
        let kept = AskFieldLayout.Line(offsets: offsets, caretImage: 8, ellipsis: 8, width: 50, focus: 8, keep: 7, slack: 0)
        XCTAssertEqual(kept.start, 7)
        XCTAssertEqual(kept.end, 10)
        let fresh = AskFieldLayout.Line(offsets: offsets, caretImage: 8, ellipsis: 8, width: 50, focus: 8, slack: 0)
        XCTAssertEqual(fresh.start, 5, "不记的话光标又放到靠右")
        let away = AskFieldLayout.Line(offsets: offsets, caretImage: 15, ellipsis: 8, width: 50, focus: 15, keep: 7, slack: 0)
        XCTAssertGreaterThan(away.start, 7, "光标挪出那截就换")
    }

    /// 记着的那截已经到了末尾、前面空得出地方（删了末尾的字）：换成末尾那截，右边不留空。
    func testKeptWindowAtEndGivesWayToTail() {
        let line = AskFieldLayout.Line(offsets: tens, caretImage: 9, ellipsis: 8, width: 50, focus: 9, keep: 8, slack: 0)
        XCTAssertEqual(line.start, 6)
        XCTAssertEqual(line.end, 10)
    }

    /// 少算 slack 宽，画的时候 Text 不会再省略一次。
    func testSlackLeavesRoom() {
        let line = AskFieldLayout.Line(offsets: tens, caretImage: 10, ellipsis: 8, width: 50, focus: 10)
        XCTAssertEqual(line.start, 7)
        XCTAssertLessThanOrEqual(line.drawnWidth, 47)
    }

    /// 全选着（没有光标图、露末尾那截）：浅紫底的宽，菜单箭头对着它的中间。
    func testSelectedLineFillsWidth() {
        let line = AskFieldLayout.Line(offsets: tens, caretImage: nil, ellipsis: 8, width: 60, focus: 10, slack: 0)
        XCTAssertTrue(line.headCut)
        XCTAssertEqual(line.start, 5)
        XCTAssertEqual(line.drawnWidth, 58)
        let short = AskFieldLayout.Line(offsets: Array(tens.prefix(4)), caretImage: nil, ellipsis: 8, width: 60, focus: 3, slack: 0)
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
        XCTAssertEqual(AskFieldLayout.boxedIndex(at: CGPoint(x: 0, y: 5), shown: text, font: font, width: 300), 0)
        XCTAssertEqual(AskFieldLayout.boxedIndex(at: CGPoint(x: 290, y: 5), shown: text, font: font, width: 300), text.count)
        let end = AskFieldLayout.boxedX(text.count, shown: text, font: font, width: 300)
        let middle = AskFieldLayout.boxedX(4, shown: text, font: font, width: 300)
        XCTAssertGreaterThan(end, middle)
        XCTAssertGreaterThan(middle, 0)
        XCTAssertEqual(AskFieldLayout.boxedIndex(at: CGPoint(x: middle + 1, y: 5), shown: text, font: font, width: 300), 4)
    }

    /// 两行字：光标正好在换行处时画在上一行行尾，不在下一行开头（06 iPad 验证：菜单箭头原来指到第二行开头）。
    func testBoxedCaretAtLineBreakStaysOnFirstLine() {
        let font = UIFont.systemFont(ofSize: 15)
        let text = String(repeating: "上海有什么好吃的", count: 3)
        XCTAssertGreaterThanOrEqual(AskFieldLayout.lineCount(text, font: font, width: 150), 2)
        for index in 1...text.count {
            XCTAssertGreaterThan(AskFieldLayout.boxedX(index, shown: text, font: font, width: 150), 0, "第 \(index) 个字后面")
        }
    }

    /// iPad 两行露哪一截：放得下全露；光标在末尾露末尾那截（前面「…」），在开头露开头那截，在中间两头「…」；
    /// 露出来的连「…」排得下两行，再往前多露一个字就排不下。
    func testBoxWindow() {
        let font = UIFont.systemFont(ofSize: 15)
        let short = Array("上海有什么好吃的")
        XCTAssertEqual(AskFieldLayout.boxWindow(short, font: font, width: 300, focus: 8),
                       AskFieldLayout.Window(start: 0, end: 8, count: 8))
        let long = Array(String(repeating: "一二三四五六七八九十", count: 8))
        let fitsTwo: (AskFieldLayout.Window) -> Bool = {
            AskFieldLayout.lineCount($0.shown(long), font: font, width: 147) <= 2
        }
        let end = AskFieldLayout.boxWindow(long, font: font, width: 150, focus: 80)
        XCTAssertTrue(end.headCut)
        XCTAssertFalse(end.tailCut)
        XCTAssertTrue(fitsTwo(end))
        XCTAssertFalse(fitsTwo(AskFieldLayout.Window(start: end.start - 1, end: 80, count: 80)))
        let start = AskFieldLayout.boxWindow(long, font: font, width: 150, focus: 3)
        XCTAssertFalse(start.headCut)
        XCTAssertTrue(start.tailCut)
        XCTAssertTrue(fitsTwo(start))
        let middle = AskFieldLayout.boxWindow(long, font: font, width: 150, focus: 40)
        XCTAssertTrue(middle.headCut)
        XCTAssertTrue(middle.tailCut)
        XCTAssertTrue((middle.start...middle.end).contains(40))
        XCTAssertTrue(fitsTwo(middle))
        // 点了露着那截里的字：还露原来那截。
        let kept = AskFieldLayout.boxWindow(long, font: font, width: 150, focus: middle.start + 1, keep: middle.start)
        XCTAssertEqual(kept.start, middle.start)
        // 点「…」后面的第一个字：换回原文的那个分界。
        XCTAssertEqual(middle.textIndex(shown: 0), middle.start)
        XCTAssertEqual(middle.textIndex(shown: 3), middle.start + 2)
        XCTAssertEqual(middle.shownIndex(middle.start + 2), 3)
        // 打字时垫着光标图的占位：露的那截连占位照样排得下两行。
        let bounds = CGRect(x: 0, y: -4, width: 2, height: 19)
        let typing = AskFieldLayout.boxWindow(long, font: font, width: 150, focus: 80, caret: bounds)
        XCTAssertFalse(typing.tailCut)
        XCTAssertGreaterThanOrEqual(typing.start, end.start)
        let mark = AskFieldLayout.BoxCaret(at: typing.shownIndex(80), bounds: bounds)
        XCTAssertLessThanOrEqual(AskFieldLayout.lineCount(typing.shown(long), font: font, width: 147, caret: mark), 2)
    }

    /// 打字时两行框里夹着 2pt 宽的光标图（0.99 复审 #303 AJ1）：第一行差不到 2pt 就满时，光标图把行尾的字挤到第二行。
    /// 排字时垫了占位，点第二行开头算的是被挤下来的那个字前面，不再偏右一个字；点在光标图上算光标那个分界；箭头对着光标图中间。
    func testBoxedCaretPlaceholderMatchesDrawnCaret() {
        let font = UIFont.systemFont(ofSize: 15)
        let text = "一二三四五六七八九十"
        let offsets = AskFieldLayout.offsets(text, font: font)
        let width = offsets[5] + 1
        let caret = AskFieldLayout.BoxCaret(at: 2, bounds: CGRect(x: 0, y: -4, width: 2, height: 19))
        XCTAssertEqual(AskFieldLayout.lineCount("一二三四五", font: font, width: width), 1)
        XCTAssertEqual(AskFieldLayout.lineCount("一二三四五", font: font, width: width, caret: caret), 2)
        let secondLine = CGPoint(x: 1, y: 28)
        XCTAssertEqual(AskFieldLayout.boxedIndex(at: secondLine, shown: text, font: font, width: width), 5)
        XCTAssertEqual(AskFieldLayout.boxedIndex(at: secondLine, shown: text, font: font, width: width, caret: caret), 4)
        XCTAssertEqual(AskFieldLayout.boxedIndex(at: CGPoint(x: offsets[2] + 1, y: 5), shown: text, font: font, width: width,
                                                 caret: caret), 2)
        XCTAssertEqual(AskFieldLayout.boxedIndex(at: CGPoint(x: offsets[3] + 2, y: 5), shown: text, font: font, width: width,
                                                 caret: caret), 3)
        XCTAssertEqual(AskFieldLayout.boxedX(2, shown: text, font: font, width: width, caret: caret), offsets[2] + 1, accuracy: 0.5)
        XCTAssertEqual(AskFieldLayout.boxedX(3, shown: text, font: font, width: width, caret: caret), offsets[3] + 2, accuracy: 0.5)
        // 排到第三行就停（长字时不整段排）。
        XCTAssertEqual(AskFieldLayout.lineCount(String(repeating: text, count: 5), font: font, width: width, maxLines: 3), 3)
    }

    /// 露到末尾时后面不画「…」，比差一个字、带「…」的还容易放下：先试末尾（0.99 复审 #303）。
    func testLastEndTriesTheEndFirst() {
        XCTAssertEqual(AskFieldLayout.lastEnd(from: 2, count: 10) { $0 <= 4 || $0 == 10 }, 10)
        XCTAssertEqual(AskFieldLayout.lastEnd(from: 2, count: 10) { $0 <= 4 }, 4)
        XCTAssertNil(AskFieldLayout.lastEnd(from: 5, count: 10) { $0 <= 4 })
        XCTAssertNil(AskFieldLayout.lastEnd(from: 10, count: 10) { _ in false })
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
