import CryptoKit
import XCTest

/// 帮回后在输入框里打的字算不算「我想说的意思」（0.99 复审 #276 U3、#278 X1、X4–X8、#279 Y1、Y3–Y6、Y12、#280 Z1–Z7、Z10、
/// #282 AA1–AA3、AA5–AA7、AA9、#283 AB1–AB4、AB8、#284 AC1、AC3、AC4、#286 AD1、#287 AE1、#288 AF1、AF2）：
/// 比内容，不数按键。
final class ReplyTypingTests: XCTestCase {
    private let doc = UUID()

    private func typing(seen: ReplyTyping.Field?) -> ReplyTyping {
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

        // 自己把字删光了，整个框都空了（系统说没有字）：还在帮回里。
        var all = typing(seen: "改到周五")
        all.noteDeleted(4)
        XCTAssertTrue(all.check("", cleared: true))
        XCTAssertFalse(all.left)
    }

    /// Z1：收着回答卡打字时隔一阵才比一次，中间退格重打、标点连按、双空格句号、英文补全都算自己打的。
    func testDeletedWhileTypingKeepsReply() {
        var t = typing(seen: "")
        t.noteTyped("改到周五")
        t.noteDeleted(2)
        t.noteTyped("周六")
        XCTAssertTrue(t.check("改到周六"))
        XCTAssertEqual(t.typed, "")

        var marks = typing(seen: "好")
        marks.noteTyped("，")
        marks.noteDeleted(1)
        marks.noteTyped("。")
        XCTAssertTrue(marks.check("好。"))

        var english = typing(seen: "ok ")
        english.noteTyped("hel")
        english.noteDeleted(3)
        english.noteTyped("hello ")
        XCTAssertTrue(english.check("ok hello "))
        XCTAssertFalse(english.left)

        // 多出来的有不是自己打的字：照旧离开。
        var pasted = typing(seen: "好")
        pasted.noteTyped("改到周五")
        pasted.noteDeleted(2)
        XCTAssertFalse(pasted.check("好改到晚上5点"))
        XCTAssertTrue(pasted.left)
    }

    /// Y12：本键盘没删字，框却空了（对方 App 发送后清空）：之后写的是下一句，离开帮回。
    func testClearedByHostLeaves() {
        var t = typing(seen: "改到周五")
        XCTAssertFalse(t.check("", cleared: true))
        XCTAssertTrue(t.left)
        t.noteTyped("下一句")
        XCTAssertFalse(t.check("下一句"))

        // 框里别处还有字，只是光标前后这一截是空的：说不准，不记死。
        var elsewhere = typing(seen: "改到周五")
        XCTAssertFalse(elsewhere.check(""))
        XCTAssertFalse(elsewhere.left)
    }

    /// Z2：按键盘回车发送，对方 App 清空了框：打过回车也离开；没比到清空那一下就接着写了下一句，也不当成回旧消息的意思。
    func testSentByReturnLeaves() {
        var t = typing(seen: "改到周五")
        t.noteTyped("\n")
        XCTAssertFalse(t.check("", cleared: true))
        XCTAssertTrue(t.left)

        var next = typing(seen: "改到周五")
        next.noteTyped("下一句")
        XCTAssertFalse(next.check("下一句"))
        XCTAssertFalse(next.left)
    }

    /// AA2：没比到对方清空那一下就接着写了下一句，句尾和原来的一样（「？」）：少了的字不是本键盘删的，说不准，不当成意思。
    func testSentThenSameEndingIsUnsure() {
        var t = typing(seen: "改到周五？")
        t.noteTyped("那周六呢？")
        XCTAssertFalse(t.check("那周六呢？"))
        XCTAssertFalse(t.left)
    }

    /// AA5、AB4、AC1：帮回时框是空的，打的字还没比到整个框就是空的：这一下不算在帮回里，但不离开、打的字留着
    /// （可能是打完「好的」马上点了对方的发送键，也可能只是系统慢一拍）。真发出去了的，接着写下一句不当成意思；
    /// 系统慢的下一次就配上。空框里按回车（单行框什么都不加）、打了又删光的都还在帮回里。
    func testSentBeforeCheckedFromBlank() {
        var sent = typing(seen: "")
        sent.noteTyped("好的")
        XCTAssertFalse(sent.check("", cleared: true))
        XCTAssertFalse(sent.left)
        XCTAssertEqual(sent.typed, "好的")
        sent.noteTyped("下")
        XCTAssertFalse(sent.check("下"))
        sent.noteTyped("一句")
        XCTAssertFalse(sent.check("下一句"))

        var slow = typing(seen: "")
        slow.noteTyped("好")
        XCTAssertFalse(slow.check("", cleared: true))
        XCTAssertTrue(slow.check("好"))
        XCTAssertFalse(slow.left)

        var enter = typing(seen: "")
        enter.noteTyped("\n")
        XCTAssertTrue(enter.check("", cleared: true))
        enter.noteTyped("好")
        XCTAssertTrue(enter.check("好"))

        var undone = typing(seen: "")
        undone.noteTyped("好")
        undone.noteDeleted(1)
        XCTAssertTrue(undone.check("", cleared: true))
        XCTAssertFalse(undone.left)
    }

    /// AD1：帮回时框是空的、打完马上发送（可能已发出）：之后框还是空的也不算在帮回里，收起键盘直接离开（不存空串的摘要，
    /// 弹出时空框会和它对上）；真配上打的字才接着认。
    func testMaybeSentStaysOut() {
        var t = typing(seen: "")
        t.noteTyped("好的")
        XCTAssertFalse(t.check("", cleared: true))
        XCTAssertTrue(t.maybeSent)
        t.park()
        XCTAssertTrue(t.left)
        XCTAssertNil(t.digest)

        // 键盘开着：接着打的是下一句，离开（AE1：原来说不准、不记死）。
        var open = typing(seen: "")
        open.noteTyped("好的")
        XCTAssertFalse(open.check("", cleared: true))
        open.noteTyped("下")
        XCTAssertFalse(open.check("下"))
        XCTAssertTrue(open.left)
        open.noteDeleted(1)
        XCTAssertFalse(open.check("", cleared: true))
        XCTAssertFalse(open.check(""))

        // 只是系统慢一拍：配上了就接着认，收起时照常存摘要。
        var slow = typing(seen: "")
        slow.noteTyped("好")
        XCTAssertFalse(slow.check("", cleared: true))
        XCTAssertTrue(slow.check("好"))
        XCTAssertFalse(slow.maybeSent)
        slow.park()
        XCTAssertFalse(slow.left)
        XCTAssertEqual(slow.digest, ReplyTyping.digest("好"))
    }

    /// AE1：可能已发出以后，「打了又删、重打」凑够删的字数也不认回帮回里；空框里按退格（删不动）不留删的字数。
    /// 只有框里出现的正好是发送前打的那些字（系统慢一拍）才接着认。认过的段也不认。
    func testMaybeSentOnlyClearedByLag() {
        // 打「明天」、删两下、重打「后天见」：原来「明天」说不准，删的 2 个字又刚好跳过「好的」，认回帮回里。现在打「明天」就离开。
        var retype = typing(seen: "")
        retype.noteTyped("好的")
        XCTAssertFalse(retype.check("", cleared: true))
        retype.noteTyped("明天")
        XCTAssertFalse(retype.check("明天"))
        retype.noteDeleted(2)
        XCTAssertFalse(retype.check("", cleared: true))
        retype.noteTyped("后天见")
        XCTAssertFalse(retype.check("后天见"))
        XCTAssertTrue(retype.left)

        // 发出后在空框里按两下退格，再打「明」：删不动的 2 个字不留。
        var backspace = typing(seen: "")
        backspace.noteTyped("好的")
        XCTAssertFalse(backspace.check("", cleared: true))
        backspace.noteDeleted(2)
        XCTAssertFalse(backspace.check("", cleared: true))
        XCTAssertEqual(backspace.deleted, 0)
        XCTAssertEqual(backspace.typed, "好的")
        backspace.noteTyped("明")
        XCTAssertFalse(backspace.check("明"))
        XCTAssertTrue(backspace.left)

        // 中间没比到：退格两下、打「明」一起来，也不拿删的字数跳过。
        var together = typing(seen: "")
        together.noteTyped("好的")
        XCTAssertFalse(together.check("", cleared: true))
        together.noteDeleted(2)
        together.noteTyped("明")
        XCTAssertFalse(together.check("明"))
        XCTAssertTrue(together.left)

        // 系统慢一拍：框里出现的是发送前打的字（可以只出来一部分，后面接着打的留着下次配）。
        var slow = typing(seen: "")
        slow.noteTyped("好的")
        XCTAssertFalse(slow.check("", cleared: true))
        slow.noteTyped("吧")
        XCTAssertTrue(slow.check("好的"))
        XCTAssertFalse(slow.maybeSent)
        XCTAssertEqual(slow.typed, "吧")
        XCTAssertTrue(slow.check("好的吧"))
        XCTAssertFalse(slow.left)

        // 认过的段也不认：键盘开着时换到不给编号的框，打了和认过的一段一样的字。
        var known = typing(seen: "")
        known.known = "\u{1F}改到周五"
        known.noteTyped("好的")
        XCTAssertFalse(known.check("", cleared: true))
        XCTAssertFalse(known.recognizes("改到周五"))
    }

    /// #287 复审顺手：认过的是空框、打的字（回车不算）还没比到就收起了：弹出时空框和空串摘要分不出来，离开。
    /// 只有回车、或者都比到了的照常存摘要。
    func testParkBlankWithUncheckedTyping() {
        var t = typing(seen: "")
        t.noteTyped("好的")
        t.park(unchecked: true)
        XCTAssertTrue(t.left)
        XCTAssertNil(t.digest)

        var enter = typing(seen: "")
        enter.noteTyped("\n")
        enter.park(unchecked: true)
        XCTAssertFalse(enter.left)
        XCTAssertEqual(enter.digest, ReplyTyping.digest(""))

        var checked = typing(seen: "")
        checked.noteTyped("好的")
        XCTAssertTrue(checked.check("好的"))
        checked.park()
        XCTAssertFalse(checked.left)
        XCTAssertEqual(checked.digest, ReplyTyping.digest("好的"))
    }

    /// AF1：收起、退后台时「空框没比到就离开」和 check 一个口径：在别的框里打的、删的不算；打了又删掉的不算没比到。
    /// 退后台也走这一条。
    func testLeaveIfMaybeSent() {
        // 帮回框不给编号、是空的，到给编号的搜索框打「张三」再收起：不离开。
        var search = typing(seen: "")
        search.leftField()
        search.noteTyped("张三")
        search.park()
        XCTAssertFalse(search.left)
        XCTAssertEqual(search.digest, ReplyTyping.digest(""))

        // 打一个字又删掉、没比到就收起：和 check 一样接着认。
        var undone = typing(seen: "")
        undone.noteTyped("好")
        undone.noteDeleted(1)
        undone.park(unchecked: true)
        XCTAssertFalse(undone.left)

        // 退后台：打的字没比到，离开；比到了的不离开。
        var background = typing(seen: "")
        background.noteTyped("好的")
        background.leaveIfMaybeSent()
        XCTAssertTrue(background.left)
        var matched = typing(seen: "")
        matched.noteTyped("好的")
        XCTAssertTrue(matched.check("好的"))
        matched.leaveIfMaybeSent()
        XCTAssertFalse(matched.left)
    }

    /// AE2、AF2：帮回框不给编号、键盘开着时这一次给了编号：框里有字、正好是认过的那截（或认过的再加上给编号前打的），
    /// 又没有给编号以后打、删的字，才算同一个框后来才给编号；空框、换过去以后打了字、对不上的都不收。
    func testLateDocument() throws {
        var same = typing(seen: "改到周五")
        same.document = nil
        same.leftField()
        XCTAssertTrue(same.acceptsLateDocument("改到周五"))
        XCTAssertFalse(same.acceptsLateDocument("别的聊天"))

        // 打了字以后系统才给编号：给编号前打的还没比到，也算。
        var typedFirst = typing(seen: "改到周五")
        typedFirst.document = nil
        typedFirst.noteTyped("晚")
        typedFirst.leftField()
        XCTAssertTrue(typedFirst.acceptsLateDocument("改到周五晚"))

        // 给了编号以后打、删的字：可能是换到了别的框，不收。
        var typedAfter = typing(seen: "改到周五")
        typedAfter.document = nil
        typedAfter.leftField()
        typedAfter.noteTyped("晚")
        XCTAssertFalse(typedAfter.acceptsLateDocument("改到周五晚"))
        var deletedAfter = typing(seen: "改到周五")
        deletedAfter.document = nil
        deletedAfter.leftField()
        deletedAfter.noteDeleted(1)
        XCTAssertFalse(deletedAfter.acceptsLateDocument("改到周五"))

        // 两个空框（AE2）。
        var blank = typing(seen: "")
        blank.document = nil
        blank.leftField()
        XCTAssertFalse(blank.acceptsLateDocument(""))

        // 收起再弹出时没给编号、对上了摘要（Z4），之后才给编号。
        var parked = typing(seen: "改到周五")
        parked.document = nil
        parked.park()
        let stored = try JSONDecoder().decode(ReplyTyping.self, from: JSONEncoder().encode(parked))
        XCTAssertTrue(stored.acceptsLateDocument("改到周五"))
        XCTAssertFalse(stored.acceptsLateDocument(""))
    }

    /// AB1：回车后接着打的字：换段后系统只给新的一段、单行框回车什么都不加，都还在帮回里（回车不算跳过的字）。
    func testTypingAfterReturn() {
        var paragraph = typing(seen: "好")
        paragraph.noteTyped("\n嗯")
        XCTAssertTrue(paragraph.check("嗯"))
        XCTAssertFalse(paragraph.left)

        var single = typing(seen: "好")
        single.noteTyped("\n的")
        XCTAssertTrue(single.check("好的"))
        single.noteTyped("呀")
        XCTAssertTrue(single.check("好的呀"))

        // 回车前打的在上一段里、看不到了：拿最后一段配。
        var earlier = typing(seen: "好")
        earlier.noteTyped("的\n嗯")
        XCTAssertTrue(earlier.check("嗯"))
    }

    /// AB3：只删了字、系统慢一拍框里还没变：删的字数留着，下一次读到整框空了还算自己删光的。光标前没字时按退格（删不动）不留。
    func testDeleteLagKeepsCount() {
        var t = typing(seen: "好的")
        t.noteDeleted(2)
        XCTAssertTrue(t.check("好的"))
        XCTAssertEqual(t.deleted, 2)
        XCTAssertTrue(t.check("", cleared: true))
        XCTAssertFalse(t.left)

        var start = typing(seen: ReplyTyping.Field(before: "", after: "好的"))
        start.noteDeleted(1)
        XCTAssertTrue(start.check(ReplyTyping.Field(before: "", after: "好的")))
        XCTAssertEqual(start.deleted, 0)
    }

    /// AB2、AC3、AC4：键盘开着时换到不给编号的框（搜索框）打字：只认和认过的一模一样的（认过的段整段比），在那边打的字、
    /// 删的字不拿来配；回到原来那个框时只丢那边打的，离开前在原来那个框里打了还没比到的留着。
    func testUnidentifiedField() {
        var t = typing(seen: "改到周五")
        t.noteTyped("晚")
        t.leftField()
        t.noteTyped("周六")
        t.noteDeleted(1)
        XCTAssertFalse(t.recognizes("周"))
        XCTAssertEqual(t.typed, "晚")
        XCTAssertEqual(t.deleted, 0)
        XCTAssertFalse(t.left)
        XCTAssertTrue(t.recognizes("改到周五"))
        t.noteTyped("呢")
        t.dropAwayTyping(resume: true)
        XCTAssertNil(t.away)
        XCTAssertEqual(t.typed, "晚")
        XCTAssertTrue(t.check("改到周五晚"))

        // 认过的段整段比：只是其中几个字的不算。
        var paragraphs = typing(seen: "第二段")
        paragraphs.known = "\u{1F}第一段"
        XCTAssertTrue(paragraphs.recognizes("第一段"))
        XCTAssertFalse(paragraphs.recognizes("一段"))
    }

    /// AA5、AA6：整个框空了算自己删光的，要删的字盖住原来的字和后来打的字；光标不在末尾时全选删除也算。
    func testClearedBySelfNeedsAllDeleted() {
        var short = typing(seen: "好")
        short.noteTyped("的")
        short.noteDeleted(1)
        XCTAssertFalse(short.check("", cleared: true))
        XCTAssertFalse(short.left)

        var all = typing(seen: "好")
        all.noteTyped("的")
        all.noteDeleted(2)
        XCTAssertTrue(all.check("", cleared: true))

        // 打了又删回去：删的字数不留着，之后对方清空了框照样离开。
        var undone = typing(seen: "好")
        undone.noteTyped("x")
        undone.noteDeleted(1)
        XCTAssertTrue(undone.check("好"))
        XCTAssertEqual(undone.deleted, 0)
        XCTAssertFalse(undone.check("", cleared: true))
        XCTAssertTrue(undone.left)

        // AC1：单行框里删光了原来的字、按了回车（什么都不加）：回车不用删。
        var enter = typing(seen: "好")
        enter.noteDeleted(1)
        enter.noteTyped("\n")
        XCTAssertTrue(enter.check("", cleared: true))

        // AA6：光标在中间，全选后用键盘删除。
        var middle = typing(seen: ReplyTyping.Field(before: "改到", after: "周五"))
        middle.noteDeleted(4)
        XCTAssertTrue(middle.check("", cleared: true))
        XCTAssertFalse(middle.left)
    }

    /// X5：选中几个字后打字，多出来的就是打的字（选中的字数记成删的，Z3）。
    func testReplacingSelectionKeepsReply() {
        var t = typing(seen: "我明天去")
        t.noteDeleted(1)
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

        // 段首退格把上一段合进来：上一段是这一轮认过的才接着认；帮回前就有的说不准（Z3）。
        var merged = typing(seen: ReplyTyping.Field(before: "", after: "第二段"))
        merged.known = "第一段"
        merged.noteDeleted(1)
        XCTAssertTrue(merged.check(ReplyTyping.Field(before: "第一段", after: "第二段")))
        var mergedOld = typing(seen: ReplyTyping.Field(before: "", after: "第二段"))
        mergedOld.noteDeleted(1)
        XCTAssertFalse(mergedOld.check(ReplyTyping.Field(before: "帮回前的一段", after: "第二段")))
        XCTAssertFalse(mergedOld.left)
    }

    /// Z3：删过字以后，系统给的得和认过的对得上、露出来的不比删的多；挪到另一段退格、退格后用对方的粘贴菜单粘进来都不算。
    func testDeletingThenOtherText() {
        var moved = typing(seen: "改到周五")
        moved.noteDeleted(1)
        XCTAssertFalse(moved.check("帮回前就有的另一段"))
        XCTAssertFalse(moved.left)
        XCTAssertEqual(moved.seen, "改到周五")

        var pasted = typing(seen: "abc")
        pasted.noteDeleted(1)
        XCTAssertFalse(pasted.check("abXYZ"))
        XCTAssertTrue(pasted.left)

        // 删选中的字按选中的字数记：少了一大截也认。
        var selection = typing(seen: "我明天下午去")
        selection.noteDeleted(4)
        XCTAssertTrue(selection.check("我去"))

        // 全选后重打：选中的字数记成删的，多出来的是打的字。
        var retyped = typing(seen: "改到周五")
        retyped.noteDeleted(4)
        retyped.noteTyped("周六见")
        XCTAssertTrue(retyped.check("周六见"))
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
        XCTAssertFalse(cleared.reappear(field: "", document: doc, cleared: true))
        XCTAssertTrue(cleared.left)
        XCTAssertNil(cleared.digest)
        // Z5：同框对不上说不准，不记死；之后对上了接着认。
        var changed = t
        XCTAssertFalse(changed.reappear(field: "改到周五 晚上5点 万象城见", document: doc))
        XCTAssertFalse(changed.left)
        XCTAssertNotNil(changed.digest)
        XCTAssertTrue(changed.check("改到周五"))
        XCTAssertEqual(changed.seen, "改到周五")
    }

    /// Z5：收起时没比成（正在选字），之后又打过字：存个标记，弹出时还是原来那个框、框里有字就从那里接着认；换了框不认。
    func testParkUncheckedThenReappear() throws {
        var t = typing(seen: "改到")
        t.noteTyped("周五")
        t.park(unchecked: true)
        XCTAssertTrue(t.pending)
        let stored = try JSONDecoder().decode(ReplyTyping.self, from: JSONEncoder().encode(t))
        XCTAssertTrue(stored.pending)

        var same = stored
        XCTAssertTrue(same.reappear(field: "改到周五", document: doc))
        XCTAssertEqual(same.seen, "改到周五")
        XCTAssertFalse(same.pending)

        var other = stored
        XCTAssertFalse(other.reappear(field: "改到周五", document: UUID()))
        XCTAssertTrue(other.left)

        // 比过了（没有后来打的字）就不用标记。
        var checked = typing(seen: "改到周五")
        checked.park(unchecked: true)
        XCTAssertFalse(checked.pending)
    }

    /// AA1：存盘读回来的、弹出时认不出是不是原来那个框（这一次没有编号）、框是空的：之后比的时候也不拿空框去对空串的摘要
    /// （换了聊天的空框和帮回时的空框一样），也不收这个框。还是原来那个框（编号一样）照常认；框里有字、对上了也认。
    func testUnconfirmedBlankFieldNotAdopted() throws {
        var blank = typing(seen: "")
        blank.park()
        let stored = try JSONDecoder().decode(ReplyTyping.self, from: JSONEncoder().encode(blank))
        XCTAssertFalse(stored.fieldConfirmed)

        var other = stored
        XCTAssertFalse(other.reappear(field: "", document: nil))
        XCTAssertFalse(other.check(""))
        XCTAssertFalse(other.check("那周六呢"))
        XCTAssertNil(other.seen)
        XCTAssertFalse(other.left)

        var busy = stored
        XCTAssertFalse(busy.reappear(field: nil, document: nil))
        XCTAssertFalse(busy.check(""))

        var same = stored
        XCTAssertTrue(same.reappear(field: "", document: doc))
        XCTAssertTrue(same.fieldConfirmed)

        var text = typing(seen: "改到周五")
        text.park()
        var textStored = try JSONDecoder().decode(ReplyTyping.self, from: JSONEncoder().encode(text))
        XCTAssertFalse(textStored.reappear(field: nil, document: nil))
        XCTAssertTrue(textStored.check("改到周五"))
        XCTAssertTrue(textStored.fieldConfirmed)
    }

    /// AA3：收起时没比成（pending），弹出那一下正在打拼音、选着字（看不到框）：留到第一次看到字的时候，还是原来那个框就接着认。
    func testPendingWaitsForField() throws {
        var t = typing(seen: "改到")
        t.noteTyped("周五")
        t.park(unchecked: true)
        let stored = try JSONDecoder().decode(ReplyTyping.self, from: JSONEncoder().encode(t))

        var same = stored
        XCTAssertTrue(same.reappear(field: nil, document: doc))
        XCTAssertTrue(same.pending)
        XCTAssertTrue(same.check("改到周五晚上"))
        XCTAssertFalse(same.pending)
        XCTAssertEqual(same.seen, "改到周五晚上")

        // 认不出是不是原来那个框：不收。
        var unknown = stored
        XCTAssertFalse(unknown.reappear(field: nil, document: nil))
        XCTAssertFalse(unknown.check("改到周五晚上"))
        XCTAssertTrue(unknown.pending)
    }

    /// AA7：帮回结果在键盘收起以后才回来（起点记成 nil）：弹出时还是原来那个框就从那里接着认；认不出的框不当起点，换了框离开。
    func testResultWhileParked() throws {
        let stored = try JSONDecoder().decode(ReplyTyping.self, from: JSONEncoder().encode(typing(seen: nil)))
        XCTAssertNil(stored.digest)

        var same = stored
        XCTAssertTrue(same.reappear(field: "改到周五", document: doc))
        XCTAssertEqual(same.seen, "改到周五")

        var other = stored
        XCTAssertFalse(other.reappear(field: "别的聊天", document: nil))
        XCTAssertFalse(other.check("别的聊天"))
        XCTAssertNil(other.seen)
        XCTAssertFalse(other.left)

        var moved = stored
        XCTAssertFalse(moved.reappear(field: "别的聊天", document: UUID()))
        XCTAssertTrue(moved.left)
    }

    /// Z4：弹出时系统没给编号，也照样严格比：对得上才接着认（之后照常比），对不上说不准、原来的编号留着。
    func testReappearWithoutDocument() {
        var parked = typing(seen: "改到周五")
        parked.park()
        var other = parked
        XCTAssertFalse(other.reappear(field: "别的 App 里的草稿", document: nil))
        XCTAssertFalse(other.left)
        XCTAssertEqual(other.document, doc)
        XCTAssertTrue(other.reappear(field: "改到周五", document: doc))

        var same = parked
        XCTAssertTrue(same.reappear(field: "改到周五", document: nil))
        XCTAssertNil(same.document)
        XCTAssertFalse(same.check("改到周五晚上5点"))
        XCTAssertTrue(same.left)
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

    /// Z6：摘要加了只在本机的密钥，不是光看字就能算出来的 SHA-256；同一把密钥算出来的一样，换了密钥就对不上。
    func testDigestUsesKey() {
        let digest = ReplyTyping.digest("好的")
        XCTAssertEqual(digest.count, 64)
        XCTAssertEqual(digest, ReplyTyping.digest("好的"))
        let plain = SHA256.hash(data: Data("好的".utf8)).map { String(format: "%02x", $0) }.joined()
        XCTAssertNotEqual(digest, plain)
        ReplyTypingKey.remove()
        XCTAssertNotEqual(ReplyTyping.digest("好的"), digest)
    }

    /// Z7、Z10：盘上那条被删了（清除 AI 历史、撤回同意）就不写回；整条删时开发中存过字的 v1 一起删。
    func testUpdateSkipsDeletedRecord() {
        let defaults = SharedStorage.defaults
        let keys = ["privacy.agreedVersion", "privacy.agreedAt", "privacy.seenVersion"]
        let saved = keys.map { defaults.object(forKey: $0) }
        defer { for (key, value) in zip(keys, saved) { defaults.set(value, forKey: key) } }

        let t = typing(seen: "改到周五")
        PrivacyConsent.agree()
        ReplyTyping.save(nil)
        XCTAssertFalse(ReplyTyping.update(t))
        XCTAssertNil(ReplyTyping.load())
        ReplyTyping.start(t)
        XCTAssertTrue(ReplyTyping.update(t))
        XCTAssertNotNil(ReplyTyping.load())
        PrivacyConsent.revoke()
        XCTAssertFalse(ReplyTyping.update(t))
        XCTAssertNil(ReplyTyping.load())

        defaults.set(Data("改到周五".utf8), forKey: "replyTyping.v1")
        ReplyTyping.save(nil)
        XCTAssertNil(defaults.object(forKey: "replyTyping.v1"))
    }

    /// AA9、AB8：重装后第一次打开 App（App Group 里没有「查过」的标记）时，盘上没有帮回的记号就删掉钥匙串里留下的密钥；
    /// 有记号时不删；只查一次（之后键盘新一次帮回刚写的钥匙不会被 App 删掉）。
    func testKeyRemovedWhenUnused() {
        let defaults = SharedStorage.defaults
        defaults.removeObject(forKey: ReplyTypingKey.checkedKey)
        defer { defaults.removeObject(forKey: ReplyTypingKey.checkedKey) }
        ReplyTyping.save(nil)
        ReplyTyping.save(typing(seen: "改到周五"))
        let kept = ReplyTyping.digest("好的")
        ReplyTypingKey.removeIfUnused()
        XCTAssertEqual(ReplyTyping.digest("好的"), kept)
        XCTAssertTrue(defaults.bool(forKey: ReplyTypingKey.checkedKey))

        defaults.removeObject(forKey: ReplyTyping.key)
        ReplyTypingKey.removeIfUnused()
        XCTAssertEqual(ReplyTyping.digest("好的"), kept)

        defaults.removeObject(forKey: ReplyTypingKey.checkedKey)
        ReplyTypingKey.removeIfUnused()
        XCTAssertNotEqual(ReplyTyping.digest("好的"), kept)
        XCTAssertTrue(ReplyTypingKey.isLoaded)
    }

    func testConsume() {
        XCTAssertEqual(ReplyTyping.consume("改到周六", from: "改到周五周六"), "")
        XCTAssertEqual(ReplyTyping.consume("哈", from: "哈哈"), "哈")
        XCTAssertNil(ReplyTyping.consume("晚上", from: "改到周五"))
        // AA5：跳过的字最多是删掉的那么多。
        XCTAssertEqual(ReplyTyping.consume("改到周六", from: "改到周五周六", skipping: 2), "")
        XCTAssertNil(ReplyTyping.consume("改到周六", from: "改到周五周六", skipping: 1))
        XCTAssertNil(ReplyTyping.consume("下一句", from: "好的下一句", skipping: 0))
        // AB1：回车不算跳过的字。
        XCTAssertEqual(ReplyTyping.consume("嗯", from: "\n嗯", skipping: 0), "")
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
