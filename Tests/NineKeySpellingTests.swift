import XCTest

/// 九宫格输入框里显示、回车上屏的拼写只有按了的键（bug #60）：划 GHI 选 G 再按「确认」，上屏「g」，不是首选的整拼「gao」。
final class NineKeySpellingTests: XCTestCase {
    /// 用户录屏里的情形：划出字母（raw 里是字母）再确认。
    func testSwipedLetterCommitsItself() {
        XCTAssertEqual(NineKeySpelling.committed(composition: "gao", raw: "g", from: 0), "g")
        XCTAssertEqual(NineKeySpelling.committed(composition: "pian", raw: "p", from: 0), "p")
        XCTAssertEqual(NineKeySpelling.committed(composition: "m", raw: "m", from: 0), "m")
    }

    /// 按一下数字键：和系统九宫格一样是这个键的一个字母。
    func testOneDigitCommitsOneLetter() {
        XCTAssertEqual(NineKeySpelling.typed(composition: "gao", raw: "4", from: 0), "g")
        XCTAssertEqual(NineKeySpelling.committed(composition: "gao", raw: "4", from: 0), "g")
    }

    /// 按全了的键：整拼照旧。
    func testFullDigitsCommitWholeSpelling() {
        XCTAssertEqual(NineKeySpelling.committed(composition: "gao", raw: "426", from: 0), "gao")
        XCTAssertEqual(NineKeySpelling.committed(composition: "ni hao", raw: "64426", from: 0), "nihao")
    }

    /// 划出的字母接着数字键。
    func testSwipedLetterThenDigits() {
        XCTAssertEqual(NineKeySpelling.committed(composition: "gao", raw: "g26", from: 0), "gao")
    }

    /// 分段选过的字原样留着，后面只写按了的键。
    func testSelectedSegmentKept() {
        XCTAssertEqual(NineKeySpelling.committed(composition: "你gao", raw: "644", from: 2), "你g")
    }

    /// 拼写和按键对不上（不该出现）：退回原来的整拼，别把按了的键吞掉。
    func testMismatchFallsBackToComposition() {
        XCTAssertEqual(NineKeySpelling.committed(composition: "abc", raw: "999", from: 0), "abc")
    }
}
