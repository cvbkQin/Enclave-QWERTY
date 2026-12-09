import XCTest

/// AI 读输入框里的哪一段（FieldSpan）：100 / 200 字上限、按整句截、替换前核对。
final class FieldSpanTests: XCTestCase {
    private func fixture(_ name: String) throws -> String {
        let url = try XCTUnwrap(Bundle(for: Self.self).url(forResource: name, withExtension: "txt"))
        return try String(contentsOf: url, encoding: .utf8)
    }

    func testLimits() {
        XCTAssertEqual(FieldSpan.limits(longText: false).limit, 100)
        XCTAssertEqual(FieldSpan.limits(longText: false).lookahead, 150)
        XCTAssertEqual(FieldSpan.limits(longText: true).limit, 200)
        XCTAssertEqual(FieldSpan.limits(longText: true).lookahead, 250)
    }

    func testShortTextIsReadWhole() {
        let span = FieldSpan(before: "abc。def", after: "ghi", longText: false)
        XCTAssertEqual(span.text, "abc。defghi")
        XCTAssertEqual(span.beforeCount, 7)
        XCTAssertEqual(span.afterCount, 3)
    }

    /// 2000 字的长文本：只读光标前最后几句整句，开头是「第 N 句」，不超过上限。
    func testLongFixtureCutsAtSentence() throws {
        let text = try fixture("长文本测试-2000字")
        let normal = FieldSpan(before: text, after: "", longText: false)
        XCTAssertEqual(normal.beforeCount, 76)
        XCTAssertEqual(normal.afterCount, 0)
        XCTAssertTrue(normal.text.hasPrefix("第55句："))
        XCTAssertTrue(text.hasSuffix(normal.text))

        let long = FieldSpan(before: text, after: "", longText: true)
        XCTAssertEqual(long.beforeCount, 190)
        XCTAssertTrue(long.text.hasPrefix("第52句："))
    }

    func testUniqueFixture() throws {
        let text = try fixture("长文本测试-不重复")
        let normal = FieldSpan(before: text, after: "", longText: false)
        XCTAssertEqual(normal.beforeCount, 85)
        XCTAssertTrue(normal.text.hasPrefix("第53句："))
        let long = FieldSpan(before: text, after: "", longText: true)
        XCTAssertEqual(long.beforeCount, 176)
        XCTAssertTrue(long.text.hasPrefix("第49句："))
    }

    /// 不到上限的长度都不硬截；全文没有任何断点、又超过 lookahead 时才硬截 100 字。
    func testHardCutWithoutBoundary() {
        let text = String(repeating: "一二三四五六七八九十", count: 20)
        let span = FieldSpan(before: text, after: "", longText: false)
        XCTAssertEqual(span.beforeCount, 100)
    }

    /// 没有句末时退到逗号。
    func testFallsBackToClause() {
        let text = String(repeating: "这是一句话，", count: 30)
        let span = FieldSpan(before: text, after: "", longText: false)
        XCTAssertEqual(span.beforeCount, 96)
        XCTAssertTrue(span.text.hasPrefix("这是一句话，"))
    }

    /// 系统给的光标前文字从半句话开始（以标点开头）：跳到第一个句末之后。
    func testSkipsTruncatedHead() {
        let span = FieldSpan(before: "，后半句。完整的一句。", after: "", longText: false)
        XCTAssertEqual(span.text, "完整的一句。")
        XCTAssertEqual(span.beforeCount, 6)
    }

    func testMatches() {
        let span = FieldSpan(before: "前面的字。要改的一句", after: "光标后", longText: false)
        XCTAssertTrue(span.matches(before: "前面的字。要改的一句", after: "光标后"))
        // 系统这次只给了一截光标前文字。
        XCTAssertTrue(span.matches(before: "要改的一句", after: "光标后"))
        XCTAssertFalse(span.matches(before: "别的内容", after: "光标后"))
        XCTAssertFalse(span.matches(before: "前面的字。要改的一句", after: "不一样"))
    }

    func testWrittenSpan() {
        let span = FieldSpan(written: "新写的")
        XCTAssertEqual(span.beforeCount, 3)
        XCTAssertEqual(span.afterCount, 0)
        XCTAssertTrue(span.matches(before: "前面新写的", after: ""))
    }

    // MARK: - 撤销、重做前核对光标（bug #59）

    /// 刚替换完：光标前是 AI 写的那段，光标后没变。
    func testUndoAllowedRightAfterEdit() {
        XCTAssertTrue(FieldSpan.caretFollows("改好的句子。", afterAtEdit: "", before: "前文改好的句子。", after: "", selected: ""))
        XCTAssertTrue(FieldSpan.caretFollows("改好的句子。", afterAtEdit: "后文", before: "前文改好的句子。", after: "后文", selected: ""))
    }

    /// 替换完又打了字：按字数删会删掉新打的字和结果的一部分，不能撤销。
    func testUndoBlockedAfterTyping() {
        XCTAssertFalse(FieldSpan.caretFollows("改好的句子。", afterAtEdit: "", before: "前文改好的句子。再", after: "", selected: ""))
    }

    /// 点到结果中间：光标前不以结果结尾，光标后也变了。
    func testUndoBlockedAfterCaretMoved() {
        XCTAssertFalse(FieldSpan.caretFollows("改好的句子。", afterAtEdit: "", before: "前文改好的", after: "句子。", selected: ""))
    }

    /// 光标前还以结果结尾，但光标后变了（「好好」里第一个「好」是插入的，点到了最后）。
    func testUndoBlockedWhenAfterChanged() {
        XCTAssertFalse(FieldSpan.caretFollows("好", afterAtEdit: "好", before: "好好", after: "", selected: ""))
    }

    /// 选中了字：删除删的是选中的字。
    func testUndoBlockedWithSelection() {
        XCTAssertFalse(FieldSpan.caretFollows("改好的句子。", afterAtEdit: "", before: "前文改好的句子。", after: "", selected: "句子。"))
    }

    /// 系统只给光标前后一截、长短不一：给的这截对得上就算。
    func testUndoAllowedWithTruncatedContext() {
        XCTAssertTrue(FieldSpan.caretFollows("第一段。\n第二段。", afterAtEdit: "后面还有很长的文字", before: "第二段。",
                                             after: "后面还有", selected: ""))
        // 光标前一个字都没给：核对不了，不撤销。
        XCTAssertFalse(FieldSpan.caretFollows("第一段。\n", afterAtEdit: "", before: "", after: "", selected: ""))
    }

    /// 撤销了插入再重做：光标前不用核对，只看光标后。
    func testRedoInsertChecksAfterOnly() {
        XCTAssertTrue(FieldSpan.caretFollows("", afterAtEdit: "后文", before: "随便什么", after: "后文", selected: ""))
        XCTAssertFalse(FieldSpan.caretFollows("", afterAtEdit: "后文", before: "随便什么", after: "别的", selected: ""))
    }
}
