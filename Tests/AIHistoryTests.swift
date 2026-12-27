import XCTest

/// 历史记录（第 48 条）：一轮会话记成一条的样子，保留时间和 1,000 条上限。
final class AIHistoryTests: XCTestCase {
    func testPolishEntry() throws {
        var session = EditSession(mode: .polish, original: "明天开会的事情我再跟你确认下时间哈")
        session.append("明天开会的时间，我再跟你确认一下。")
        session.noteCurrent(style: "正式", provider: "DeepSeek")
        session.append("明天会议的具体时间，我稍后再和您确认一下。")
        session.noteCurrent(style: "正式", provider: "DeepSeek")
        session.markCurrentUsed("replaced")
        session.append("明天会议的具体时间，我下午再和您确认。", edited: true)

        let entry = try XCTUnwrap(AIHistoryEntry(session: session))
        XCTAssertEqual(entry.kind, .polish)
        XCTAssertEqual(entry.id, session.historyID)
        XCTAssertEqual(entry.versions.count, 3)
        XCTAssertEqual(entry.usedIndex, 1)
        XCTAssertEqual(entry.shown, "明天会议的具体时间，我稍后再和您确认一下。")
        XCTAssertEqual(entry.versions[1].use, .replaced)
        XCTAssertTrue(entry.versions[2].edited)
        XCTAssertNil(entry.versions[2].style)
        XCTAssertEqual(entry.versions[0].provider, "DeepSeek")
        XCTAssertTrue(entry.matches("稍后"))
        XCTAssertFalse(entry.matches("天气"))
    }

    func testAnswerEntry() throws {
        var session = EditSession(mode: .polish, original: "下午去外滩拍照")
        session.appendAsk("多云转小雨，建议带伞。", answer: true, replacingLast: false,
                          source: .init(question: "今天上海天气怎么样", context: "下午去外滩拍照"))
        session.markSearched(by: "Kimi")
        let entry = try XCTUnwrap(AIHistoryEntry(session: session))
        XCTAssertEqual(entry.kind, .answer)
        XCTAssertEqual(entry.original, "今天上海天气怎么样")
        XCTAssertEqual(entry.context, "下午去外滩拍照")
        XCTAssertTrue(entry.searched)
        XCTAssertNil(entry.usedIndex)
        XCTAssertTrue(entry.matches("SHANGHAI") == false && entry.matches("外滩"))
    }

    func testSkipsEmptyAndLegacySessions() {
        XCTAssertNil(AIHistoryEntry(session: EditSession(mode: .polish, original: "没出结果")))
        var legacy = EditSession(mode: .polish, original: "旧数据")
        legacy.append("结果")
        legacy.historyID = nil
        XCTAssertNil(AIHistoryEntry(session: legacy))
    }

    func testOldSessionDataStillDecodes() throws {
        let old = #"{"mode":"polish","original":"原话","versions":["一版"],"currentIndex":0,"conversation":[]}"#
        let session = try JSONDecoder().decode(EditSession.self, from: Data(old.utf8))
        XCTAssertNil(session.historyID)
        XCTAssertEqual(session.current, "一版")
    }

    /// 0.95_7 起每一版记时间、来源、用时，替换记时间；旧记录（只有开始时间）isLegacy。
    func testTimelineFields() throws {
        let start = Date(timeIntervalSince1970: 1_000_000)
        var session = EditSession(mode: .polish, original: "原文")
        session.startedAt = start
        session.append("第一版")
        session.noteCurrent(style: "润色", provider: "DeepSeek", source: EditSession.VersionSource.polish, ms: 800,
                            at: start.addingTimeInterval(2))
        session.append("第一版改", edited: true)
        session.noteEdit(from: 0, at: start.addingTimeInterval(20))
        session.markCurrentUsed("inserted", at: start.addingTimeInterval(30))

        let entry = try XCTUnwrap(AIHistoryEntry(session: session))
        XCTAssertFalse(entry.isLegacy)
        XCTAssertEqual(entry.versions[0].ms, 800)
        XCTAssertEqual(entry.versions[0].source, EditSession.VersionSource.polish)
        XCTAssertEqual(entry.versions[1].source, EditSession.VersionSource.edit)
        XCTAssertEqual(entry.versions[1].editedFrom, 0)
        XCTAssertEqual(entry.versions[1].usedAt, start.addingTimeInterval(30))
        XCTAssertEqual(entry.endDate, start.addingTimeInterval(30))

        // 撤销：去掉用过的时间。
        session.markCurrentUsed(nil)
        XCTAssertNil(try XCTUnwrap(AIHistoryEntry(session: session)).versions[1].usedAt)

        // 旧记录：没有每一版的时间。
        var old = EditSession(mode: .polish, original: "原文")
        old.append("结果")
        old.noteCurrent(style: "口语", provider: "DeepSeek")
        old.versionInfo?["0"]?.at = nil
        XCTAssertTrue(try XCTUnwrap(AIHistoryEntry(session: old)).isLegacy)
    }

    /// 0.95_6 存的历史文件（没有时间线字段）照样读得出来。
    func testOldEntryDecodes() throws {
        let json = #"[{"id":"a","kind":"polish","date":1000,"original":"原文","context":"","versions":[{"text":"结果","edited":false,"style":"正式","use":"replaced"}]}]"#
        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .secondsSince1970
        let entries = try decoder.decode([AIHistoryEntry].self, from: Data(json.utf8))
        XCTAssertTrue(entries[0].isLegacy)
        XCTAssertEqual(entries[0].usedIndex, 0)
    }

    /// 11-30 cvbk：输入框空着用「问答」写了一段好评（帮我写会话），放进输入框时标点变了一处，再 ✨ 润色成英文。
    /// 输入框里的字还算这次会话（不另开一条），润色那版接在同一条里标「润」，写「✨ 润色」不写「换成」。
    func testPolishAfterAnswerStaysInOneEntry() throws {
        let answer = "今天来这家餐厅吃饭，体验特别好，尤其是服务员 Anita，态度热情又周到，全程都很有耐心，推荐菜品也很实在。菜品味道不错，环境也舒服，下次还会再来。"
        let pasted = answer.replacingOccurrences(of: "实在。", with: "实在\n")
        var session = EditSession(mode: .write, original: "帮我写一段餐厅的好评，服务员是 anita")
        session.appendAsk(answer, answer: true, replacingLast: false,
                          source: .init(question: "帮我写一段餐厅的好评，服务员是 anita", context: ""))
        session.noteCurrent(style: nil, provider: "DeepSeek", source: EditSession.VersionSource.ask, ms: 1000)

        XCTAssertFalse(session.belongs(to: pasted))
        XCTAssertTrue(session.continues(in: pasted))

        session.append("Came to this restaurant today and had a really great experience.")
        session.noteCurrent(style: "润色", provider: "DeepSeek", source: EditSession.VersionSource.polish, ms: 1500)
        session.markCurrentUsed("replaced")

        let entry = try XCTUnwrap(AIHistoryEntry(session: session))
        XCTAssertEqual(entry.kind, .answer)
        XCTAssertEqual(entry.original, "帮我写一段餐厅的好评，服务员是 anita")
        XCTAssertEqual(entry.versions.count, 2)
        XCTAssertEqual(entry.versionKind(0), .answer)
        XCTAssertEqual(entry.versionKind(1), .polish)
        XCTAssertEqual(entry.usedIndex, 1)
        XCTAssertNil(entry.switchedStyle(at: 1))
    }

    /// 帮我写会话里：帮我写、按要求改出来的算回答，润色的不算，手改的跟着改的那一版。
    func testWriteSessionAnswerFlags() throws {
        var session = EditSession(mode: .write, original: "写一句请假的话")
        session.append("明天想请一天假。")
        session.noteCurrent(style: "正式", provider: "DeepSeek", source: EditSession.VersionSource.write)
        session.append("明天我想请一天假，望批准。")
        session.noteCurrent(style: "正式", provider: "DeepSeek", source: EditSession.VersionSource.polish)
        session.append("明天我想请一天假，望您批准。", edited: true)
        session.noteEdit(from: 1)
        session.append("明天想请假一天。", edited: true)
        session.noteEdit(from: 0)

        let entry = try XCTUnwrap(AIHistoryEntry(session: session))
        XCTAssertEqual(entry.kind, .answer)
        XCTAssertEqual(entry.versions.map { $0.answer }, [true, false, false, true])
    }

    /// 「换成『X』」只和前面润色、帮回的那版比：中间隔着手改、识意不算换；问答后第一次润色也不算。
    func testSwitchedStyle() throws {
        var session = EditSession(mode: .polish, original: "原文原文")
        session.append("一")
        session.noteCurrent(style: "正式", provider: nil, source: EditSession.VersionSource.polish)
        session.append("二", edited: true)
        session.noteEdit(from: 0)
        session.append("三")
        session.noteCurrent(style: "正式", provider: nil, source: EditSession.VersionSource.polish)
        session.append("四")
        session.noteCurrent(style: "口语", provider: nil, source: EditSession.VersionSource.polish)
        session.appendAsk("五", answer: true, replacingLast: false)
        session.noteCurrent(style: "直击要害", provider: nil, source: EditSession.VersionSource.ask)
        session.append("六")
        session.noteCurrent(style: "口语", provider: nil, source: EditSession.VersionSource.polish)

        let entry = try XCTUnwrap(AIHistoryEntry(session: session))
        XCTAssertEqual([0, 2, 3, 5].map { entry.switchedStyle(at: $0) }, [nil, nil, "口语", nil])
    }

    /// 还算不算这次会话：原样包含照旧算；轻改（标点、空白、大小写、几个字）、只放进一部分也算；别的话、太短的不算。
    func testSessionContinues() {
        var session = EditSession(mode: .polish, original: "那个明天的会我可能去不了")
        session.append("明天的会议我可能无法参加，抱歉。")
        XCTAssertTrue(session.continues(in: ""))
        XCTAssertTrue(session.continues(in: "好的。明天的会议我可能无法参加，抱歉。"))
        XCTAssertTrue(session.continues(in: "明天的会议我可能无法参加 抱歉"))
        XCTAssertTrue(session.continues(in: "明天的会议我可能没法参加，抱歉。"))
        XCTAssertTrue(session.continues(in: "明天的会议我可能无法参加"))
        XCTAssertFalse(session.continues(in: "周末一起去爬山吧，天气好像不错"))
        XCTAssertFalse(session.continues(in: "明天见"))

        var english = EditSession(mode: .polish, original: "see you tomorrow at the station")
        english.append("See you tomorrow at the station!")
        XCTAssertTrue(english.continues(in: "see you tomorrow at the STATION"))
        XCTAssertFalse(english.continues(in: "Are you free for lunch on Friday?"))
    }

    /// 12-27 cvbk：先问答，隔一阵输入框空着帮回，新帮回接进了旧问答那条，排在旧时间下面。
    /// 回新的一句另开一条、排在前面；回同一句（重写、再复制一遍）接着；后面的润色照旧接在这次帮回里。
    func testReplyToNewMessageStartsNewEntry() throws {
        var answer = EditSession(mode: .write, original: "猴子爱吃什么")
        answer.startedAt = Date(timeIntervalSinceNow: -4000)
        answer.appendAsk("香蕉。", answer: true, replacingLast: false, source: .init(question: "猴子爱吃什么", context: ""))
        XCTAssertTrue(answer.continues(in: ""))

        var first = EditSession.forReply(to: "周末一起买吗", original: "", current: answer, again: false)
        XCTAssertNotEqual(first.historyID, answer.historyID)
        XCTAssertTrue(first.versions.isEmpty)
        first.append("好，我看看。")
        first.markReply(.init(message: "周末一起买吗"))
        let old = try XCTUnwrap(AIHistoryEntry(session: answer)), new = try XCTUnwrap(AIHistoryEntry(session: first))
        XCTAssertEqual(new.kind, .reply)
        XCTAssertEqual(new.original, "周末一起买吗")
        XCTAssertEqual(old.versions.count, 1)
        XCTAssertEqual(AIHistory.pruned([old, new], retention: .forever).map(\.id), [new.id, old.id])

        XCTAssertEqual(EditSession.forReply(to: "周末一起买吗", original: "", current: first, again: false), first)
        first.append("好的，我看看。")
        XCTAssertEqual(EditSession.forReply(to: "周末一起买吗", original: "", current: first, again: false), first)

        let second = EditSession.forReply(to: "那几点见", original: "", current: first, again: false)
        XCTAssertNotEqual(second.historyID, first.historyID)
        XCTAssertTrue(second.versions.isEmpty)
        // 接着卡上这一版重写的，总接着这一条。
        XCTAssertEqual(EditSession.forReply(to: "那几点见", original: "", current: first, again: true), first)
    }

    /// 0.99 复审 #276 U5：帮回重写时输入框里留着的「我想说的意思」算这次会话的字（只认整段一样）。
    func testReplyMeaningBelongsToSession() {
        var session = EditSession(mode: .polish, original: "")
        session.append("好的，周四见")
        session.markReply(EditSession.ReplySource(message: "周四能来吗", request: nil, meaning: nil))
        session.append("周五可以吗？周四我有事")
        session.markReply(EditSession.ReplySource(message: "周四能来吗", request: nil, meaning: "改到周五"))
        XCTAssertTrue(session.belongs(to: "改到周五"))
        XCTAssertTrue(session.continues(in: " 改到周五\n"))
        XCTAssertTrue(session.belongs(to: "改到周五 // 客气点"))
        XCTAssertFalse(session.belongs(to: "我们改到周五晚上吧"))
        XCTAssertFalse(session.continues(in: "下周再说"))
    }

    /// 0.99 复审 #276 U6：用卡上的复制图标复制过的版本记在会话里，翻到别的版本不算。
    func testCopiedVersion() throws {
        var session = EditSession(mode: .polish, original: "原文")
        session.append("第一版")
        session.append("第二版")
        XCTAssertFalse(session.currentCopied)
        session.markCurrentCopied()
        session.markCurrentCopied()
        XCTAssertTrue(session.currentCopied)
        XCTAssertEqual(session.copiedVersions, ["1"])
        session.currentIndex = 0
        XCTAssertFalse(session.currentCopied)
        let decoded = try JSONDecoder().decode(EditSession.self, from: JSONEncoder().encode(session))
        XCTAssertEqual(decoded.copiedVersions, ["1"])
        XCTAssertNil(try JSONDecoder().decode(EditSession.self, from: Data(
            #"{"mode":"polish","original":"原话","versions":["一版"],"currentIndex":0,"conversation":[]}"#.utf8)).copiedVersions)
    }

    /// 0.99 复审 #277 W12、#278 X9：联网换出来的新回答，原来那段复制、替换、插入过都不算它用过。
    func testSearchedAnswerIsNotUsed() {
        var session = EditSession(mode: .polish, original: "无印良品周末几点关门？")
        session.append("一般晚上 9 点")
        session.markCurrentUsed("inserted")
        session.markCurrentCopied()
        XCTAssertTrue(session.currentUsed)
        session.replaceCurrentAnswer("周末营业到晚上 10 点", searchedBy: "Kimi")
        XCTAssertFalse(session.currentUsed)
        XCTAssertFalse(session.currentCopied)
        XCTAssertNil(session.usedTimes?["0"])
        XCTAssertEqual(session.currentSearchedBy, "Kimi")
    }

    func testPruned() throws {
        let now = Date()
        func entry(daysAgo: Double) throws -> AIHistoryEntry {
            var session = EditSession(mode: .polish, original: "原文")
            session.append("结果")
            session.startedAt = now.addingTimeInterval(-daysAgo * 86_400)
            return try XCTUnwrap(AIHistoryEntry(session: session))
        }
        let entries = [try entry(daysAgo: 1), try entry(daysAgo: 10), try entry(daysAgo: 40), try entry(daysAgo: 400)]
        XCTAssertEqual(AIHistory.pruned(entries, now: now, retention: .week).count, 1)
        XCTAssertEqual(AIHistory.pruned(entries, now: now, retention: .month).count, 2)
        XCTAssertEqual(AIHistory.pruned(entries, now: now, retention: .year).count, 3)
        XCTAssertEqual(AIHistory.pruned(entries, now: now, retention: .forever).count, 4)

        let many = try (0..<1_005).map { try entry(daysAgo: Double($0) / 100) }
        let kept = AIHistory.pruned(many, now: now, retention: .forever)
        XCTAssertEqual(kept.count, AIHistory.maxEntries)
        XCTAssertEqual(kept.first?.id, many.first?.id)
    }
}
