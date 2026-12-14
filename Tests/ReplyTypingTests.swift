import XCTest

/// 帮回后在输入框里打的字算不算「我想说的意思」（0.99 复审 #276 U3、#278 X1、X4–X8、#279 Y1、Y3–Y6、Y12）：比内容，不数按键。
final class ReplyTypingTests: XCTestCase {
    private let doc = UUID()

    private func typing(seen: String?) -> ReplyTyping {
        ReplyTyping(startedAt: Date(timeIntervalSince1970: 1), historyID: "h1", index: 0, document: doc, seen: seen, changeCount: 7)
    }

    func testTypedTextKeepsReply() {
        var t = typing(seen: "")
        t.noteTyped("改到")
        XCTAssertTrue(t.check("改到"))
        XCTAssertEqual(t.typed, "")
        t.noteTyped("周五")
        XCTAssertTrue(t.check("改到周五"))
        XCTAssertEqual(t.seen, "改到周五")
        XCTAssertFalse(t.left)
    }

    /// 打了几个字、系统还没通知就又打了几个：多出来的那段在 typed 里就算。
    func testCheckLagsBehindTyping() {
        var t = typing(seen: "")
        t.noteTyped("改到周五")
        XCTAssertTrue(t.check("改到"))
        XCTAssertEqual(t.typed, "周五")
        XCTAssertTrue(t.check("改到周五"))
        XCTAssertEqual(t.typed, "")
    }

    /// Y5：连打相同的字、系统慢一拍只给了一个：从前往后配，剩下的下一次还对得上。
    func testRepeatedCharacters() {
        var t = typing(seen: "好")
        t.noteTyped("哈哈")
        XCTAssertTrue(t.check("好哈"))
        XCTAssertEqual(t.typed, "哈")
        XCTAssertTrue(t.check("好哈哈"))
        t.noteTyped("666")
        XCTAssertTrue(t.check("好哈哈6"))
        XCTAssertTrue(t.check("好哈哈666"))
        XCTAssertFalse(t.left)
    }

    /// X5：本键盘退格、删选中的字，只是少了字。
    func testDeletingKeepsReply() {
        var t = typing(seen: "改到周五")
        t.noteDeleted(1)
        XCTAssertTrue(t.check("改到周"))
        t.noteDeleted(3)
        XCTAssertTrue(t.check(""))
        XCTAssertTrue(t.check(""))
        XCTAssertFalse(t.left)
    }

    /// Y12：本键盘没删字，框却空了（对方 App 发送后清空）：之后写的是下一句，离开帮回。
    func testClearedByHostLeaves() {
        var t = typing(seen: "改到周五")
        XCTAssertFalse(t.check(""))
        XCTAssertTrue(t.left)
        t.noteTyped("下一句")
        XCTAssertFalse(t.check("下一句"))
    }

    /// X5：选中几个字后打字，多出来的就是打的字。
    func testReplacingSelectionKeepsReply() {
        var t = typing(seen: "我明天去")
        t.noteTyped("后")
        XCTAssertTrue(t.check("我后天去"))
        XCTAssertEqual(t.typed, "")
    }

    /// X4：对方 App 的粘贴菜单粘进来的、新聊天里看到的草稿，都是别的内容：离开，之后一直不算，字也清掉（Y1）。
    func testOtherTextLeaves() {
        var t = typing(seen: "好")
        XCTAssertFalse(t.check("好晚上5点 万象城见"))
        XCTAssertTrue(t.left)
        XCTAssertNil(t.seen)
        XCTAssertFalse(t.check("好"))

        var draft = typing(seen: "")
        draft.noteTyped("改")
        XCTAssertFalse(draft.check("上次那个文件发我一下"))
        XCTAssertEqual(draft.typed, "")
    }

    /// X6：换段后系统只给本段；挪光标回到前面认过的一段，也还是认过的字。
    func testNewParagraph() {
        var t = typing(seen: "第一段")
        t.noteTyped("\n")
        XCTAssertTrue(t.check(""))
        t.noteTyped("第二段")
        XCTAssertTrue(t.check("第二段"))
        XCTAssertTrue(t.check("第一段"))
        XCTAssertTrue(t.check("第二段"))
        XCTAssertFalse(t.check("第二段晚上5点"))
        XCTAssertTrue(t.left)
    }

    /// Y6：挪光标到帮回前就有、没认过的一段：说不准，这一次不算，但不记死；回到原来那段还接着认。
    func testUnknownParagraphIsUnsure() {
        var t = typing(seen: "改到周五")
        XCTAssertFalse(t.check("帮回前就写好的另一段"))
        XCTAssertFalse(t.left)
        XCTAssertEqual(t.seen, "改到周五")
        XCTAssertTrue(t.check("改到周五"))
    }

    /// X6、Y6：长输入框只给一截：往后打时前面的字被挤掉、末尾退格时前面又露出来、段首退格合成一段。
    func testWindowShift() {
        var t = typing(seen: "abcdefghij")
        t.noteTyped("XY")
        XCTAssertTrue(t.check("cdefghijXY"))
        XCTAssertEqual(t.typed, "")

        var middle = typing(seen: "abcdefghi")
        middle.noteTyped("XY")
        XCTAssertTrue(middle.check("cdefXYghi"))

        var pasted = typing(seen: "abcdefghij")
        pasted.noteTyped("XY")
        XCTAssertFalse(pasted.check("粘贴的cdefghijXY"))

        var back = typing(seen: "cdefghijXY")
        back.noteDeleted(1)
        XCTAssertTrue(back.check("bcdefghijX"))

        var merged = typing(seen: "第二段")
        merged.noteDeleted(1)
        XCTAssertTrue(merged.check("第一段第二段"))
    }

    /// X7：帮回这一版出来时在打拼音（看不到输入框）：第一次看到的算起点。
    func testStartsWhenFirstSeen() {
        var t = typing(seen: nil)
        t.noteTyped("你好")
        XCTAssertTrue(t.check("你好"))
        XCTAssertEqual(t.seen, "你好")
        XCTAssertEqual(t.typed, "")
        XCTAssertFalse(t.check("你好晚上5点"))
    }

    /// Y1：typed 有上限，打太多（一直没对上过）就离开，字清掉。
    func testTypedLimit() {
        var t = typing(seen: "")
        t.noteTyped(String(repeating: "字", count: 700))
        XCTAssertTrue(t.left)
        XCTAssertEqual(t.typed, "")
    }

    /// X1、Y1：收起时只留摘要；弹出时还是原来那个框、字对得上就接着认，对方 App 清空了框、换了字都离开（Y12）。
    func testParkAndReappearSameField() {
        var t = typing(seen: "")
        t.noteTyped("改到周五")
        XCTAssertTrue(t.check("改到周五"))
        t.park()
        XCTAssertNil(t.seen)
        XCTAssertEqual(t.digest, ReplyTyping.digest("改到周五"))
        var back = t
        XCTAssertTrue(back.reappear(field: "改到周五", document: doc))
        XCTAssertEqual(back.seen, "改到周五")
        back.noteTyped("晚上")
        XCTAssertTrue(back.check("改到周五晚上"))

        var cleared = t
        XCTAssertFalse(cleared.reappear(field: "", document: doc))
        XCTAssertTrue(cleared.left)
        XCTAssertNil(cleared.digest)
        var changed = t
        XCTAssertFalse(changed.reappear(field: "改到周五 晚上5点 万象城见", document: doc))
    }

    /// X1、X8：认不出是不是原来那个框（编号变了、没有）：框里正好是上次认过的才接着算；空框、别的字离开。
    func testReappearUnknownField() {
        var same = typing(seen: "改到周五")
        XCTAssertTrue(same.reappear(field: "改到周五", document: UUID()))
        var typedMore = typing(seen: "改到")
        typedMore.noteTyped("周五")
        XCTAssertTrue(typedMore.reappear(field: "改到周五", document: nil))
        var parked = typing(seen: "改到周五")
        parked.park()
        XCTAssertTrue(parked.reappear(field: "改到周五", document: UUID()))
        var empty = typing(seen: "改到周五")
        XCTAssertFalse(empty.reappear(field: "", document: UUID()))
        XCTAssertTrue(empty.left)
        var shorter = typing(seen: "改到周五")
        XCTAssertFalse(shorter.reappear(field: "改到", document: UUID()))
        var other = typing(seen: "改到周五")
        XCTAssertFalse(other.reappear(field: "上次那个文件", document: UUID()))
        var busy = typing(seen: "改到周五")
        XCTAssertFalse(busy.reappear(field: nil, document: UUID()))
    }

    /// Y1：存盘不带输入框的字，只有摘要；离开以后连摘要也不存。
    func testStoredWithoutText() throws {
        var t = typing(seen: "改到")
        t.noteTyped("周五")
        _ = t.check("改到周五")
        let data = try JSONEncoder().encode(t)
        let json = String(decoding: data, as: UTF8.self)
        XCTAssertFalse(json.contains("改到"))
        let decoded = try JSONDecoder().decode(ReplyTyping.self, from: data)
        XCTAssertNil(decoded.seen)
        XCTAssertEqual(decoded.typed, "")
        XCTAssertEqual(decoded.digest, ReplyTyping.digest("改到周五"))
        XCTAssertEqual(decoded.changeCount, 7)
        XCTAssertEqual(decoded.historyID, "h1")

        t.leave()
        let gone = try JSONDecoder().decode(ReplyTyping.self, from: JSONEncoder().encode(t))
        XCTAssertNil(gone.digest)
        XCTAssertTrue(gone.left)
    }

    /// Y1：会话没了、清除 AI 历史、撤回同意时存盘的那条删掉。
    func testClearedWithSessionAndHistory() {
        ReplyTyping.save(typing(seen: "改到周五"))
        XCTAssertNotNil(ReplyTyping.load())
        SessionStore.save(nil)
        XCTAssertNil(ReplyTyping.load())
        ReplyTyping.save(typing(seen: "改到周五"))
        AIHistory.clear()
        XCTAssertNil(ReplyTyping.load())
        ReplyTyping.save(typing(seen: "改到周五"))
        PrivacyConsent.revoke()
        XCTAssertNil(ReplyTyping.load())
    }

    func testBelongsToSession() {
        var session = EditSession(mode: .polish, original: "周四能来吗")
        session.startedAt = Date(timeIntervalSince1970: 1)
        session.historyID = "h1"
        XCTAssertTrue(typing(seen: nil).belongs(to: session))
        session.historyID = "h2"
        XCTAssertFalse(typing(seen: nil).belongs(to: session))
    }
}
