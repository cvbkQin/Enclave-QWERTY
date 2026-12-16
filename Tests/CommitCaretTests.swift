import XCTest

/// 撤回纠错、点错候选前核对光标还在刚上屏的字后面（bug #57）。
final class CommitCaretTests: XCTestCase {
    func testRightAfterCommit() {
        let caret = CommitCaret(text: "你好", after: "")
        XCTAssertTrue(caret.isAtCaret(before: "我说你好", after: "", selected: ""))
    }

    func testCommitInMiddleOfText() {
        let caret = CommitCaret(text: "你好", after: "，再见")
        XCTAssertTrue(caret.isAtCaret(before: "我说你好", after: "，再见", selected: ""))
    }

    /// 系统对长文本只给光标前一截，这一截还以刚上屏的字结尾就算在。
    func testTruncatedContextStillMatches() {
        let caret = CommitCaret(text: "你好", after: "")
        XCTAssertTrue(caret.isAtCaret(before: "句话的后半截你好", after: "", selected: ""))
    }

    /// 07-4 报的情形：「你好你好」末尾上屏第二个「你好」，点到两个中间。光标前还是以「你好」结尾，光标后多了「你好」。
    func testTappedBetweenSameWords() {
        let caret = CommitCaret(text: "你好", after: "")
        XCTAssertFalse(caret.isAtCaret(before: "你好", after: "你好", selected: ""))
    }

    /// 点到前面别的地方：光标前已经不以这个词结尾。
    func testTappedElsewhere() {
        let caret = CommitCaret(text: "你好", after: "")
        XCTAssertFalse(caret.isAtCaret(before: "我说", after: "你好", selected: ""))
    }

    /// 换了一个空输入框（系统给 nil，当空的）。
    func testOtherEmptyField() {
        let caret = CommitCaret(text: "你好", after: "")
        XCTAssertFalse(caret.isAtCaret(before: "", after: "", selected: ""))
    }

    /// 选中了字：删除删的是选中的字。
    func testSelectionBlocks() {
        let caret = CommitCaret(text: "你好", after: "")
        XCTAssertFalse(caret.isAtCaret(before: "我说你好", after: "", selected: "说你好"))
    }

    /// 点错的候选删了一个字：还剩的那部分仍在光标前。
    func testPartlyDeletedPick() {
        var caret = CommitCaret(text: "触达", after: "")
        caret.text.removeLast()
        XCTAssertTrue(caret.isAtCaret(before: "已经触", after: "", selected: ""))
    }

    func testEmptyTextNeverMatches() {
        let caret = CommitCaret(text: "", after: "")
        XCTAssertFalse(caret.isAtCaret(before: "你好", after: "", selected: ""))
    }

    /// 0.99 三审 R4（给长了）：「好好」光标在中间，上屏「好」→「好好|好」；点到第一个「好」后面 →「好|好好」。
    /// 光标后「好好」以上屏时的「好」开头，放宽的话认成原处、在新位置删字。
    func testRepeatedWordLongerAfterNotAccepted() {
        let caret = CommitCaret(text: "好", after: "好")
        XCTAssertFalse(caret.isAtCaret(before: "好", after: "好好", selected: ""))
        XCTAssertTrue(caret.isAtCaret(before: "好好", after: "好", selected: ""))
    }

    /// 0.99 三审 R4（给短了）：开头上屏「好」→「好|好好」；点到第二个「好」后面 →「好好|好」。
    /// 光标后「好」是上屏时「好好」的前半截，放宽的话也认成原处。
    func testRepeatedWordShorterAfterNotAccepted() {
        let caret = CommitCaret(text: "好", after: "好好")
        XCTAssertFalse(caret.isAtCaret(before: "好好", after: "好", selected: ""))
        XCTAssertTrue(caret.isAtCaret(before: "好", after: "好好", selected: ""))
    }

    /// 系统给的光标后长短不一：退成普通删除（安全的方向），清单 23 按这个结案。
    func testAfterMustMatchExactly() {
        let caret = CommitCaret(text: "你好", after: "，再见。后面")
        XCTAssertFalse(caret.isAtCaret(before: "我说你好", after: "，再见。后面还有很多字", selected: ""))
        XCTAssertFalse(caret.isAtCaret(before: "我说你好", after: "，再见", selected: ""))
        XCTAssertTrue(caret.isAtCaret(before: "我说你好", after: "，再见。后面", selected: ""))
    }

    /// 0.99 复审 R2：输入框里有「好」、光标在开头，上屏「好好」→「好好|好」，再点到第一个「好」后面 →「好|好好」。
    /// 光标前「好」是「好好」的后半截、光标后「好好」以「好」开头：光标前放宽的话会认成还在原处，撤回纠错在新位置删字。
    func testTappedNearStartWithRepeatedWord() {
        let caret = CommitCaret(text: "好好", after: "好")
        XCTAssertFalse(caret.isAtCaret(before: "好", after: "好好", selected: ""))
        XCTAssertTrue(caret.isAtCaret(before: "好好", after: "好", selected: ""))
    }

    /// 光标前要以上屏的字结尾，系统给得比它还短也不算。
    func testShortBeforeWindowNotAccepted() {
        let caret = CommitCaret(text: "一整句很长的话", after: "")
        XCTAssertFalse(caret.isAtCaret(before: "长的话", after: "", selected: ""))
    }
}
