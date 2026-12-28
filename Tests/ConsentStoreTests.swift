import XCTest

/// 按接口地址的发送同意：逐个撤回、各自的时间、旧数据，以及隐私页上的行（F14）。
final class ConsentStoreTests: XCTestCase {
    private let polish = "api.example.com", answer = "ask.example.net", day = Date(timeIntervalSince1970: 1_797_739_200)

    override func setUp() {
        super.setUp()
        ConsentStore.revoke()
    }

    override func tearDown() {
        ConsentStore.revoke()
        super.tearDown()
    }

    private func settings(_ base: String, answer: String? = nil) -> EnclaveSettings {
        var settings = EnclaveSettings()
        settings.baseURL = "https://\(base)/v1"
        settings.model = "demo"
        settings.separateAnswer = answer != nil
        settings.answerBaseURL = answer.map { "https://\($0)/v1" } ?? ""
        settings.answerModel = answer == nil ? "" : "demo"
        return settings
    }

    func testRevokeKeepsTheOther() throws {
        for revoked in [polish, answer] {
            ConsentStore.revoke()
            ConsentStore.grant(polish)
            ConsentStore.grant(answer, retaining: polish)
            let before = ConsentStore.records
            XCTAssertEqual(before.map(\.endpoint), [polish, answer])
            XCTAssertTrue(before.allSatisfy { $0.date != nil })
            ConsentStore.revoke(revoked)
            XCTAssertFalse(ConsentStore.isConsented(revoked))
            XCTAssertEqual(ConsentStore.records, before.filter { $0.endpoint != revoked })
        }
    }

    func testRevokeAll() {
        ConsentStore.grant(polish)
        ConsentStore.revoke(polish)
        XCTAssertEqual(ConsentStore.records, [])
        for key in ["consent.endpoint", "consent.date", "consent.endpoints", "consent.dates"] {
            XCTAssertNil(SharedStorage.defaults.object(forKey: key), key)
        }
    }

    func testPortsAreSeparate() {
        ConsentStore.grant("192.168.1.20:11434")
        ConsentStore.grant("192.168.1.20:8080")
        ConsentStore.revoke("192.168.1.20:8080")
        XCTAssertTrue(ConsentStore.isConsented("192.168.1.20:11434"))
        XCTAssertFalse(ConsentStore.isConsented("192.168.1.20:8080"))
        XCTAssertFalse(ConsentStore.isConsented("192.168.1.20"))
    }

    /// 旧版只存了最近一次的时间：另一个地址没有时间，不能补上别的时间。
    func testLegacyDates() {
        ConsentStore.seedLegacyForTesting([polish, answer], date: day)
        XCTAssertEqual(ConsentStore.records, [.init(endpoint: polish, date: nil), .init(endpoint: answer, date: day)])
        ConsentStore.revoke(polish)
        XCTAssertEqual(ConsentStore.records, [.init(endpoint: answer, date: day)])

        ConsentStore.seedLegacyForTesting([polish, answer], date: day)
        ConsentStore.revoke(answer)
        XCTAssertEqual(ConsentStore.records, [.init(endpoint: polish, date: nil)])

        ConsentStore.seedLegacyForTesting([polish], date: nil)
        XCTAssertEqual(ConsentStore.records, [.init(endpoint: polish, date: nil)])
        // 再同意另一个时，旧地址原来的时间跟着留下。
        ConsentStore.seedLegacyForTesting([polish], date: day)
        ConsentStore.grant(answer, retaining: polish)
        XCTAssertEqual(ConsentStore.records.first, .init(endpoint: polish, date: day))
        XCTAssertNotEqual(ConsentStore.records.last?.date, day)
    }

    /// 确认卡的「原来是……」：换了地址才写，撤回后重新确认不写，另一路在用的地址不算。
    func testReplacedAddress() {
        ConsentStore.grant(polish)
        XCTAssertEqual(ConsentStore.replaced(besides: nil), polish)
        ConsentStore.grant(answer, retaining: polish)
        XCTAssertEqual(ConsentStore.replaced(besides: answer), polish)
        ConsentStore.revoke(polish)
        XCTAssertNil(ConsentStore.replaced(besides: answer))
        XCTAssertNil(ConsentStore.replaced(besides: nil))

        ConsentStore.revoke()
        ConsentStore.grant(answer)
        XCTAssertNil(ConsentStore.replaced(besides: answer))
    }

    func testRows() {
        let records = [answer, "old.example.org", polish].map { ConsentStore.Record(endpoint: $0, date: nil) }
        func rows(_ settings: EnclaveSettings) -> [String] {
            ConsentRow.rows(records, settings: settings).map { "\($0.endpoint) \($0.use)" }
        }
        XCTAssertEqual(rows(settings(polish, answer: answer)), ["\(polish) polish", "\(answer) answer", "old.example.org unused"])
        XCTAssertEqual(rows(settings(polish)), ["\(polish) both", "\(answer) unused", "old.example.org unused"])
        XCTAssertEqual(rows(settings(polish, answer: polish)), ["\(polish) both", "\(answer) unused", "old.example.org unused"])
        // 单独设了问答但没填好，问答用不了，不能写成在用润色的地址。
        var unfinished = settings(polish)
        unfinished.separateAnswer = true
        XCTAssertEqual(rows(unfinished).first, "\(polish) polish")
    }

    func testRowDetail() {
        let language = Loc.setting
        defer { Loc.setting = language }
        let row = ConsentRow(endpoint: answer, date: day, use: .answer)
        Loc.setting = .zh
        XCTAssertEqual(row.detail, "用于问答 · 2026年12月20日同意")
        XCTAssertEqual(ConsentRow(endpoint: answer, date: nil, use: .unused).detail, "现在没在用")
        Loc.setting = .en
        XCTAssertEqual(row.detail, "Used for Q&A · Dec 20, 2026")
        Loc.setting = .ja
        XCTAssertEqual(row.detail, "「質問」で使用 · 2026年12月20日に許可")
    }
}
