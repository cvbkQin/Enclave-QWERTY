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

    private func follows(_ text: String, _ around: FieldSpan.Around, before: String, after: String, selected: String = "") -> Bool {
        FieldSpan.caretFollows(text, around: around, before: before, after: after, selected: selected)
    }

    /// 刚替换完：光标前是 AI 写的那段，光标后没变。
    func testUndoAllowedRightAfterEdit() {
        XCTAssertTrue(follows("改好的句子。", .init(before: "前文", after: ""), before: "前文改好的句子。", after: ""))
        XCTAssertTrue(follows("改好的句子。", .init(before: "前文", after: "后文"), before: "前文改好的句子。", after: "后文"))
    }

    /// 替换完又打了字：按字数删会删掉新打的字和结果的一部分，不能撤销。
    func testUndoBlockedAfterTyping() {
        XCTAssertFalse(follows("改好的句子。", .init(before: "前文", after: ""), before: "前文改好的句子。再", after: ""))
    }

    /// 点到结果中间：光标前不以结果结尾，光标后也变了。
    func testUndoBlockedAfterCaretMoved() {
        XCTAssertFalse(follows("改好的句子。", .init(before: "前文", after: ""), before: "前文改好的", after: "句子。"))
    }

    /// 光标前还以结果结尾，但光标后变了（「好好」里第一个「好」是插入的，点到了最后）。
    func testUndoBlockedWhenAfterChanged() {
        XCTAssertFalse(follows("好", .init(before: "", after: "好"), before: "好好", after: ""))
    }

    /// 选中了字：删除删的是选中的字。
    func testUndoBlockedWithSelection() {
        XCTAssertFalse(follows("改好的句子。", .init(before: "前文", after: ""), before: "前文改好的句子。", after: "", selected: "句子。"))
    }

    /// 系统只给光标前后一截、长短不一：给的这截对得上、又像真截断（够长，或截在句末、换行）就算。
    func testUndoAllowedWithTruncatedContext() {
        XCTAssertTrue(follows("第一段。\n第二段。", .init(before: "开头。", after: "后面还有。很长的文字"), before: "第二段。", after: "后面还有。"))
        // 光标后截在半句中间、又不够长：像是挪了光标，不算（0.99 复审 Q4）。
        XCTAssertFalse(follows("第一段。\n第二段。", .init(before: "开头。", after: "后面还有很长的文字"), before: "第二段。", after: "后面还有"))
        XCTAssertTrue(follows("第一段。\n第二段。", .init(before: "开头。", after: "后面还有"), before: "很早以前写的开头。第一段。\n第二段。",
                              after: "后面还有很长的文字"))
        // 光标前一个字都没给：核对不了，不撤销。
        XCTAssertFalse(follows("第一段。\n", .init(before: "开头", after: ""), before: "", after: ""))
        XCTAssertFalse(follows("第一段。\n", .init(before: "", after: ""), before: "", after: ""))
    }

    /// 0.99 审查 B2：「好的」后面插入「好的」（在末尾，光标后没有字），光标点到两个「好的」中间：
    /// 原来光标后是空的就不核对，撤销亮着，删的是用户原来的「好的」。
    func testUndoBlockedBetweenSameWordsAtEnd() {
        let around = FieldSpan.Around(before: "好的", after: "")
        XCTAssertFalse(follows("好的", around, before: "好的", after: "好的"))
        XCTAssertTrue(follows("好的", around, before: "好的好的", after: ""))
        // 「你好你好」：上屏位置前面也是同样的字。
        XCTAssertFalse(follows("你好", .init(before: "你好", after: ""), before: "你好", after: "你好"))
    }

    /// 0.99 审查 B2：撤销了插入（text 为空）再重做，原来光标挪到哪都亮着，点了把 AI 的字插到新位置。
    func testRedoInsertNeedsSamePlace() {
        let around = FieldSpan.Around(before: "前文", after: "")
        XCTAssertTrue(follows("", around, before: "前文", after: ""))
        // 点到中间。
        XCTAssertFalse(follows("", around, before: "前", after: "文"))
        // 撤销后又在末尾打了字。
        XCTAssertFalse(follows("", around, before: "前文再打", after: ""))
        // 在句中插入的，光标后照旧要对得上。
        XCTAssertTrue(follows("", .init(before: "前文", after: "后文"), before: "前文", after: "后文"))
        XCTAssertFalse(follows("", .init(before: "前文", after: "后文"), before: "随便什么", after: "后文"))
        XCTAssertFalse(follows("", .init(before: "前文", after: "后文"), before: "前文", after: "别的"))
    }

    /// 空输入框插入、撤销后：光标前后都要还是空的，打了字就不重做。
    func testRedoInEmptyField() {
        let around = FieldSpan.Around(before: "", after: "")
        XCTAssertTrue(follows("", around, before: "", after: ""))
        XCTAssertFalse(follows("", around, before: "随便", after: ""))
        // 撤销前：插入的就是全部。
        XCTAssertTrue(follows("插入的", around, before: "插入的", after: ""))
        XCTAssertFalse(follows("插入的", around, before: "新打的插入的", after: ""))
    }

    /// 只留前后 40 字核对。
    func testAroundKeepsNearbyText() {
        let long = String(repeating: "长", count: 100)
        let around = FieldSpan.Around(before: "开头" + long, after: long + "结尾")
        XCTAssertEqual(around.before, .text(String(repeating: "长", count: FieldSpan.Around.keep)))
        XCTAssertEqual(around.after, .text(String(repeating: "长", count: FieldSpan.Around.keep)))
        XCTAssertEqual(FieldSpan.Around(before: nil, after: "").before, .unknown)
    }

    // MARK: - 替换前读那段前后（0.99 审查 B3）

    /// 系统给的光标前后那截被整段读掉：不知道是不是到了输入框开头、末尾（系统常常只给到本段），记成「到这里为止」（0.99 复审 R1、N18）。
    func testAroundOfWholeWindowStops() {
        let span = FieldSpan(before: "前面的字。要改的一句", after: "光标后", longText: false)
        let around = span.around(before: "前面的字。要改的一句", after: "光标后")
        XCTAssertEqual(around, FieldSpan.Around(before: .stop, after: .stop))
        XCTAssertTrue(follows("改好的", around, before: "改好的", after: ""))
        XCTAssertFalse(follows("改好的", around, before: "改好的再打", after: ""))
    }

    /// 0.99 复审 N18：短输入框整段替换后，用户在别处又打出一模一样的 AI 结果，光标停在那里：撤销不能亮。
    func testWholeFieldReplaceNotFollowedElsewhere() {
        let around = FieldSpan.Around(before: .stop, after: .stop)
        XCTAssertFalse(follows("改好的", around, before: "改好的。又打了改好的", after: ""))
        XCTAssertFalse(follows("改好的", around, before: "改好的", after: "后面又打的"))
        // 隔着换行（系统只给本段）照样能撤销。
        XCTAssertTrue(follows("改好的", around, before: "上一段。\n改好的", after: "\n下一段"))
    }

    /// 0.99 复审 N12：在「哈哈|哈哈」插入后撤销，光标挪到「哈|哈哈哈」：光标前「哈」是「哈哈」的后半截，原来按给短了算，重做亮着、插错位置。
    func testRedoNotAcceptedBetweenRepeatedChars() {
        let around = FieldSpan.Around(before: "哈哈", after: "哈哈")
        XCTAssertFalse(follows("", around, before: "哈", after: "哈哈哈"))
        XCTAssertTrue(follows("", around, before: "哈哈", after: "哈哈"))
        // 给短了但够长，或者从句末、换行后开始，照旧算。
        let long = String(repeating: "长", count: FieldSpan.Around.keep)
        XCTAssertTrue(FieldSpan.ends(long, with: "开头。" + long))
        XCTAssertTrue(FieldSpan.ends("第二句", with: "第一句。第二句"))
        XCTAssertFalse(FieldSpan.ends("二句", with: "第一句。第二句"))
    }

    /// 0.99 复审 N15：长文本光标在句中，读完以后光标后变了（挪了光标）：替换前核对对不上。
    func testLongTextMatchesChecksAfter() throws {
        let text = try fixture("长文本测试-2000字")
        let span = FieldSpan(before: text, after: "后文。", longText: false)
        XCTAssertTrue(span.matches(before: text, after: "后文。"))
        XCTAssertTrue(span.matches(before: text, after: "后文。还有更多"))
        XCTAssertFalse(span.matches(before: text, after: "别的字"))
    }

    /// 0.99 复审 R1：多段文字，系统只给本段（光标前「第一」、光标后「段。」，后面其实还有「\n第二段。」）。
    /// 替换完系统给多了（带上第二段）：撤销照样能点，下一次替换照样对得上。
    func testAroundInMultiParagraphField() {
        let span = FieldSpan(before: "第一", after: "段。", longText: false)
        XCTAssertTrue(span.matches(before: "第一", after: "段。"))
        let around = span.around(before: "第一", after: "段。")
        XCTAssertEqual(around.before, .stop)
        XCTAssertEqual(around.after, .stop)
        XCTAssertTrue(follows("改好的一段。", around, before: "前一段。\n改好的一段。", after: "\n第二段。"))
        XCTAssertTrue(follows("改好的一段。", around, before: "改好的一段。", after: ""))
        let written = FieldSpan(written: "改好的一段。", after: around.after)
        XCTAssertTrue(written.matches(before: "改好的一段。", after: "\n第二段。"))
    }

    /// 系统给的光标前后本来就是空的：才算输入框开头、末尾。
    func testAroundAtRealEdges() {
        let span = FieldSpan(before: "", after: "", longText: false)
        XCTAssertEqual(span.around(before: "", after: ""), FieldSpan.Around(before: "", after: ""))
        let end = FieldSpan(before: "整段。", after: "", longText: false)
        let around = end.around(before: "整段。", after: "")
        XCTAssertEqual(around.before, .stop)
        XCTAssertEqual(around.after, .text(""))
        XCTAssertFalse(follows("改好。", around, before: "改好。", after: "后来打的"))
    }

    /// 长文本光标在句中：只读光标前几句整句，那段前面、光标后的字都记下（用改之前读到的，不在改完后再读）。
    /// 改完以后光标挪到「后文。」后面：光标后对不上，撤销灰掉。
    func testAroundOfLongFieldMidText() throws {
        let text = try fixture("长文本测试-2000字")
        let span = FieldSpan(before: text, after: "后文。", longText: false)
        XCTAssertEqual(span.afterCount, 0)
        let around = span.around(before: text, after: "后文。")
        let kept = String(text.dropLast(span.beforeCount))
        XCTAssertEqual(around.before, .text(String(kept.suffix(FieldSpan.Around.keep))))
        XCTAssertEqual(around.after, .text("后文。"))
        XCTAssertTrue(follows("新句子。", around, before: kept + "新句子。", after: "后文。"))
        XCTAssertFalse(follows("新句子。", around, before: kept + "新句子。后文。", after: ""))
    }

    /// 系统这次给的光标前比那段还短（matches 的容忍）：不知道那段前面是什么，只核对光标前是写进去的字。
    func testAroundWithTruncatedBefore() {
        let span = FieldSpan(before: "前面的字。要改的一句", after: "", longText: false)
        XCTAssertTrue(span.matches(before: "要改的一句", after: ""))
        let around = span.around(before: "要改的一句", after: "")
        XCTAssertEqual(around.before, .unknown)
        XCTAssertEqual(around.after, .text(""))
        XCTAssertTrue(follows("改好的", around, before: "随便什么改好的", after: ""))
        XCTAssertFalse(follows("改好的", around, before: "改好的再打", after: ""))
    }

    // MARK: - 替换前核对：读的时候光标在末尾（0.99 审查 B2 同类）

    /// 「好的好的」读完，光标点到两个中间：光标前的「好的」按系统给短了也对得上，原来光标后不核对，替换时删错。
    func testMatchesNeedsEndWhenReadAtEnd() {
        let span = FieldSpan(before: "好的好的", after: "", longText: false)
        XCTAssertFalse(span.matches(before: "好的", after: "好的"))
        XCTAssertTrue(span.matches(before: "好的好的", after: ""))
        // 系统给短了、又不是从句末开始：像是挪到了重复字中间，不算（0.99 复审 N12）。
        XCTAssertFalse(span.matches(before: "的好的", after: ""))
        let sentence = FieldSpan(before: "第一句。好的好的", after: "", longText: false)
        XCTAssertTrue(sentence.matches(before: "好的好的", after: ""))
    }

    /// 写进去时在末尾的那段，下次替换照样要光标在末尾；不知道的照旧不核对光标后。
    func testWrittenSpanAtEnd() {
        XCTAssertFalse(FieldSpan(written: "新写的", after: .text("")).matches(before: "前面新写的", after: "后"))
        XCTAssertTrue(FieldSpan(written: "新写的", after: .text("")).matches(before: "前面新写的", after: ""))
        XCTAssertTrue(FieldSpan(written: "新写的").matches(before: "前面新写的", after: "后"))
    }

    // MARK: - 0.99 复审 PR #271（Q1、Q3、Q4、Q8）

    /// Q1：选中「明天」让 AI 改写，之后点到句末取消选中再替换：光标前不以「明天」结尾，对不上，不替换整句。
    /// 光标还停在原来选中的那段后面才替换。
    func testSelectionSpanNeedsCaretAfterIt() {
        let span = FieldSpan(written: "明天")
        XCTAssertFalse(span.matches(before: "我们明天去公园", after: ""))
        XCTAssertTrue(span.matches(before: "我们明天", after: "去公园"))
    }

    /// Q3：短输入框整段替换后，另起一段又打了一模一样的 AI 结果，光标停在新打的后面：撤销不能亮。
    func testUndoNotAcceptedAfterSameTextOnNewLine() {
        let around = FieldSpan.Around(before: .stop, after: .text(""))
        XCTAssertFalse(follows("改好的", around, before: "改好的\n改好的", after: ""))
        XCTAssertFalse(follows("改好的", around, before: "改好的\n\n改好的", after: ""))
        // 上一段不是同样的字（系统只给本段，替换后给多了）：照旧能撤销。
        XCTAssertTrue(follows("改好的", around, before: "前一段。\n改好的", after: ""))
    }

    /// Q4：「哈哈|哈哈」插入、撤销后光标右挪一格到「哈哈哈|哈」：光标后「哈」是「哈哈」的前半截，原来按给短了算，重做亮着、插错位置。
    func testRedoNotAcceptedAfterCaretMovedRight() {
        let around = FieldSpan.Around(before: "哈哈", after: "哈哈")
        XCTAssertFalse(follows("", around, before: "哈哈哈", after: "哈"))
        XCTAssertTrue(follows("", around, before: "哈哈", after: "哈哈"))
        // 替换前核对也一样：光标后给短了要像真截断。
        let span = FieldSpan(before: "哈哈", after: "哈哈", longText: false)
        XCTAssertFalse(span.matches(before: "哈哈哈", after: "哈"))
        XCTAssertTrue(FieldSpan.starts("第一句。", with: "第一句。第二句"))
        XCTAssertTrue(FieldSpan.starts("第一句", with: "第一句\n第二句"))
        XCTAssertFalse(FieldSpan.starts("第一", with: "第一句。第二句"))
    }

    /// Q8：英文「. 」后面截断、全角「．」后面截断都算句末。
    func testLatinSentenceEndCountsAsCut() {
        XCTAssertTrue(FieldSpan.ends("World is big.", with: "Hello there. World is big."))
        XCTAssertTrue(FieldSpan.ends("第二句", with: "第一句．第二句"))
        XCTAssertFalse(FieldSpan.ends("orld is big.", with: "Hello there. World is big."))
        XCTAssertTrue(FieldSpan.starts("Hello there. ", with: "Hello there. World is big."))
    }

    // MARK: - 0.99 复审 PR #274（S1、S2、S10）

    /// S1：「好的，好的」选中第一个「好的」改写，取消选中点到句末再替换：光标前的「好的」是另一处，对不上。
    /// 记下了选中的字前面是什么（这里是输入框开头），光标回到原来那段后面才替换。
    func testSelectionSpanChecksTextBeforeIt() {
        let first = FieldSpan(written: "好的", before: .text(""))
        XCTAssertFalse(first.matches(before: "好的，好的", after: ""))
        XCTAssertTrue(first.matches(before: "好的", after: "，好的"))
        // 选中的是第二个「好的」：光标停在第一个后面对不上，停在第二个后面对得上。
        let second = FieldSpan(written: "好的", before: .knownBefore("好的，"))
        XCTAssertFalse(second.matches(before: "好的", after: "，好的"))
        XCTAssertTrue(second.matches(before: "好的，好的", after: ""))
        // 替换选中的字以后、撤销重做写回以后也一样带着前面的字：换一版再替换，照样核对。
        let written = FieldSpan(written: "收到", before: .knownBefore("好的，"))
        XCTAssertTrue(written.matches(before: "好的，收到", after: ""))
        XCTAssertFalse(written.matches(before: "收到", after: "，好的，收到"))
    }

    /// S2：短输入框整段替换成「改好的」以后，回车再打一遍「改好的」：系统只给本段、或给全文但中间隔着别的段，
    /// 单看系统给的字分不出是不是 AI 写的那段。改完以后经键盘打过字（净字数不为 0）就不认 stop，撤销灰。
    func testUndoNotAcceptedAfterRetypingSameText() {
        let around = FieldSpan.Around(before: .stop, after: .text(""))
        XCTAssertFalse(FieldSpan.caretFollows("改好的", around: around, before: "改好的", after: "", selected: "", typed: true))
        XCTAssertFalse(FieldSpan.caretFollows("改好的", around: around, before: "改好的\n别的\n改好的", after: "", selected: "", typed: true))
        // 没打过字（或打了又删回去，净字数为 0）：照旧能撤销。
        XCTAssertTrue(FieldSpan.caretFollows("改好的", around: around, before: "改好的", after: "", selected: "", typed: false))
        // 记下了那段前面的字：打过字也照它核对，对得上就能撤销。
        let known = FieldSpan.Around(before: "前文。", after: "")
        XCTAssertTrue(FieldSpan.caretFollows("改好的", around: known, before: "前文。改好的", after: "", selected: "", typed: true))
        XCTAssertFalse(FieldSpan.caretFollows("改好的", around: known, before: "前文。改好的\n改好的", after: "", selected: "", typed: true))
        // 不知道那段前面是什么：打过字也不认。
        let unknown = FieldSpan.Around(before: .unknown, after: .text(""))
        XCTAssertFalse(FieldSpan.caretFollows("改好的", around: unknown, before: "改好的", after: "", selected: "", typed: true))
        // 替换前核对也一样：读完以后又打过字，读到的那段前面又不知道，就报对不上。
        let span = FieldSpan(before: "改好的", after: "", longText: false)
        XCTAssertTrue(span.matches(before: "改好的", after: ""))
        XCTAssertFalse(span.matches(before: "改好的", after: "", typed: true))
    }

    // MARK: - 0.99 复审 PR #276（U1、U2）

    /// U1：「好的。好的」「好的\n好的」选中第二个「好的」改写，取消选中、点到第一个后面再替换：系统给的光标前正好是「好的」，
    /// 看不到前面是不是「好的。」，不算对上。光标回到第二个后面、系统给的带上前文才替换。
    func testSelectionSpanNeedsTextBeforeVisible() {
        let period = FieldSpan(written: "好的", before: .knownBefore("好的。"))
        XCTAssertFalse(period.matches(before: "好的", after: "。好的"))
        XCTAssertTrue(period.matches(before: "好的。好的", after: ""))
        let newline = FieldSpan(written: "好的", before: .knownBefore("好的\n"))
        XCTAssertFalse(newline.matches(before: "好的", after: "\n好的"))
        XCTAssertTrue(newline.matches(before: "好的\n好的", after: ""))
        // 截在 text 的句末也不算；截在 text 里面的换行后（系统只给本段）照旧算。
        let multi = FieldSpan(written: "第一段。第二句。", before: .knownBefore("开头。"))
        XCTAssertFalse(multi.matches(before: "第二句。", after: ""))
        XCTAssertTrue(follows("第一段。\n第二段。", .init(before: "开头。", after: ""), before: "第二段。", after: ""))
    }

    /// U2：插入（前面记的是具体的字，或输入框开头）以后回车再打一遍同样的字，系统只给本段：撤销不能亮。
    /// 改完又打过字时要原样看到「前面的字 + 那段」。
    func testUndoAfterRetypingWithKnownTextBefore() {
        let start = FieldSpan.Around(before: "", after: "")
        XCTAssertFalse(FieldSpan.caretFollows("改好的", around: start, before: "改好的", after: "", selected: "", typed: true))
        XCTAssertTrue(FieldSpan.caretFollows("改好的", around: start, before: "改好的", after: "", selected: "", typed: false))
        let known = FieldSpan.Around(before: "前文。", after: "")
        XCTAssertFalse(FieldSpan.caretFollows("改好的", around: known, before: "改好的", after: "", selected: "", typed: true))
        XCTAssertFalse(FieldSpan.caretFollows("改好的", around: known, before: "前文。改好的\n改好的", after: "", selected: "", typed: true))
        XCTAssertTrue(FieldSpan.caretFollows("改好的", around: known, before: "很早的。前文。改好的", after: "", selected: "", typed: true))
        // 打过字时不再容忍截短：系统只给了「文。改好的」也不算。
        XCTAssertFalse(FieldSpan.caretFollows("改好的", around: known, before: "文。改好的", after: "", selected: "", typed: true))
    }

    /// 0.99 复审 #277 W3：选中得到的段（光标后核对不了）要原样看到「前面的字 + 那段」，截在句末、换行后都不算。
    func testSelectionSpanNeedsWholeTextBefore() {
        let third = FieldSpan(written: "好的", before: .knownBefore("好的。好的。"))
        XCTAssertFalse(third.matches(before: "好的。好的", after: "。好的"))
        XCTAssertTrue(third.matches(before: "好的。好的。好的", after: ""))
        let lines = FieldSpan(written: "收到", before: .knownBefore("收到\n收到\n"))
        XCTAssertFalse(lines.matches(before: "收到\n收到", after: "\n收到"))
        XCTAssertTrue(lines.matches(before: "收到\n收到\n收到", after: ""))
        // 选中的是输入框开头那段：光标前要正好是它，截在它里面的换行后也不算。
        let start = FieldSpan(written: "收到\n收到", before: .text(""))
        XCTAssertFalse(start.matches(before: "收到", after: "\n收到"))
        XCTAssertTrue(start.matches(before: "收到\n收到", after: ""))
    }

    /// 0.99 复审 #277 W4：撤销、重做能核对光标后，系统这次只给本句、本段时照旧容忍截短。
    func testUndoStillToleratesTruncatedBefore() {
        let sentence = FieldSpan.Around(before: "前一句。", after: "")
        XCTAssertTrue(follows("插入的。", sentence, before: "插入的。", after: ""))
        let paragraph = FieldSpan.Around(before: "上一段\n", after: "")
        XCTAssertTrue(follows("新一段", paragraph, before: "新一段", after: ""))
        // 改完又打过字照旧要原样看到（U2）。
        XCTAssertFalse(FieldSpan.caretFollows("新一段", around: paragraph, before: "新一段", after: "", selected: "", typed: true))
    }

    /// S10：截在英文句号和后面的空格之间（「.|␣」）也算句末。
    func testCutBetweenPeriodAndSpaceCountsAsSentenceEnd() {
        XCTAssertTrue(FieldSpan.ends(" World is big.", with: "Hello there. World is big."))
        XCTAssertTrue(FieldSpan.starts("Hello there.", with: "Hello there. World is big."))
        // 句号后面不是空格（小数点、网址）：不算。
        XCTAssertFalse(FieldSpan.ends("14 apples", with: "About 3.14 apples"))
        XCTAssertFalse(FieldSpan.starts("About 3.", with: "About 3.14 apples"))
    }
}
