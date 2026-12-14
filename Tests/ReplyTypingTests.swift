import XCTest

/// 帮回后在输入框里打的字算不算「我想说的意思」（0.99 复审 #276 U3、#278 X1、X4–X8）：比内容，不数按键。
final class ReplyTypingTests: XCTestCase {
    private let doc = UUID()

    private func typing(seen: String?) -> ReplyTyping {
        ReplyTyping(startedAt: Date(timeIntervalSince1970: 1), original: "周四能来吗", index: 0, document: doc, seen: seen, changeCount: 7)
    }

    func testTypedTextKeepsReply() {
        var t = typing(seen: "")
        t.typed += "改到"
        XCTAssertTrue(t.check("改到"))
        XCTAssertEqual(t.typed, "")
        t.typed += "周五"
        XCTAssertTrue(t.check("改到周五"))
        XCTAssertEqual(t.seen, "改到周五")
        XCTAssertFalse(t.left)
    }

    /// 打了几个字、系统还没通知就又打了几个：多出来的那段在 typed 里就算。
    func testCheckLagsBehindTyping() {
        var t = typing(seen: "")
        t.typed += "改到周五"
        XCTAssertTrue(t.check("改到"))
        XCTAssertEqual(t.typed, "周五")
        XCTAssertTrue(t.check("改到周五"))
        XCTAssertEqual(t.typed, "")
    }

    /// X5：退格、空框里退格、选中几个字删掉，都只是少了字。
    func testDeletingKeepsReply() {
        var t = typing(seen: "改到周五")
        XCTAssertTrue(t.check("改到周"))
        XCTAssertTrue(t.check(""))
        XCTAssertTrue(t.check(""))
        XCTAssertFalse(t.left)
    }

    /// X5：选中几个字后打字，多出来的就是打的字。
    func testReplacingSelectionKeepsReply() {
        var t = typing(seen: "我明天去")
        t.typed += "后"
        XCTAssertTrue(t.check("我后天去"))
        XCTAssertEqual(t.typed, "")
    }

    /// X4：对方 App 的粘贴菜单粘进来的、换了聊天看到的草稿，都是别的内容：离开，之后一直不算。
    func testOtherTextLeaves() {
        var t = typing(seen: "好")
        XCTAssertFalse(t.check("好晚上5点 万象城见"))
        XCTAssertTrue(t.left)
        XCTAssertFalse(t.check("好"))

        var draft = typing(seen: "")
        draft.typed += "改"
        XCTAssertFalse(draft.check("上次那个文件发我一下"))
    }

    /// X6：换段后系统只给本段；挪光标回到前面一段，系统给的换成了那一段，也还是认过的字。
    func testNewParagraph() {
        var t = typing(seen: "第一段")
        t.typed += "\n"
        XCTAssertTrue(t.check(""))
        t.typed += "第二段"
        XCTAssertTrue(t.check("第二段"))
        XCTAssertTrue(t.check("第一段"))
        XCTAssertTrue(t.check("第二段"))
        XCTAssertFalse(t.check("没见过的一段"))
    }

    /// X6：长输入框只给一截，往后打时前面的字被挤掉。
    func testWindowShift() {
        var t = typing(seen: "abcdefghij")
        t.typed += "XY"
        XCTAssertTrue(t.check("cdefghijXY"))
        XCTAssertEqual(t.typed, "")

        var middle = typing(seen: "abcdefghi")
        middle.typed += "XY"
        XCTAssertTrue(middle.check("cdefXYghi"))

        var pasted = typing(seen: "abcdefghij")
        pasted.typed += "XY"
        XCTAssertFalse(pasted.check("粘贴的cdefghijXY"))
    }

    /// X7：帮回这一版出来时在打拼音（看不到输入框）：第一次看到的算起点。
    func testStartsWhenFirstSeen() {
        var t = typing(seen: nil)
        t.typed += "你好"
        XCTAssertTrue(t.check("你好"))
        XCTAssertEqual(t.seen, "你好")
        XCTAssertEqual(t.typed, "")
        XCTAssertFalse(t.check("你好晚上5点"))
    }

    /// X1：收起再弹出，还是原来那个框就照常比。
    func testReappearSameField() {
        var t = typing(seen: "")
        t.typed += "改到周五"
        XCTAssertTrue(t.reappear(field: "改到周五", document: doc))
        XCTAssertEqual(t.seen, "改到周五")
        var cleared = typing(seen: "改到周五")
        XCTAssertTrue(cleared.reappear(field: "", document: doc))
    }

    /// X1、X8：认不出是不是原来那个框（编号变了、没有）：框里正好是上次看到的（加后来打的）才接着算；空框、别的字离开。
    func testReappearUnknownField() {
        var same = typing(seen: "改到周五")
        XCTAssertTrue(same.reappear(field: "改到周五", document: UUID()))
        var typedMore = typing(seen: "改到")
        typedMore.typed += "周五"
        XCTAssertTrue(typedMore.reappear(field: "改到周五", document: nil))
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

    func testCodable() throws {
        var t = typing(seen: "改到")
        t.typed = "周五"
        _ = t.check("改到周五")
        let decoded = try JSONDecoder().decode(ReplyTyping.self, from: JSONEncoder().encode(t))
        XCTAssertEqual(decoded, t)
    }
}
