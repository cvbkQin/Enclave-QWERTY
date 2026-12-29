import XCTest

final class WholeWordTests: XCTestCase {
    private let group = ["good", "home", "gone", "hood"]
    private let original = ["公鹅", "共轭", "宫娥", "工", "宫", "公", "好", "轰"]

    private func query(_ input: String = "4663") -> WholeWord.Query {
        WholeWord.Query(raw: input, nineKey: true, scheme: nil)!
    }

    private func menu(_ memory: WholeWord.Memory, protected: Bool = false) -> WholeWord.Menu {
        let q = query()
        return WholeWord.Menu(query: q, source: original, hits: group, score: memory[q.code],
                              protectFirst: protected, attached: [])!
    }

    func testExactDigitsLetterConstraintsAndCase() {
        XCTAssertTrue(query("474663").matches("iPhone"))
        XCTAssertTrue(query("i'74663").matches("iPhone"))
        XCTAssertTrue(query("i74663").matches("iPhone"))
        XCTAssertFalse(query("g'74663").matches("iPhone"))
        XCTAssertFalse(query("474").matches("iPhone"))
        XCTAssertFalse(query("4746632").matches("iPhone"))
        XCTAssertFalse(query("4663").matches("homes"))
        for raw in ["a", "2", "ke", "ke'53", "53'53", "2'0", "22'"] {
            XCTAssertNil(WholeWord.Query(raw: raw, nineKey: true, scheme: nil), raw)
        }
        let q = WholeWord.Query(raw: "wifi", nineKey: false, scheme: .flypy)!
        for word in ["Wi-Fi", "WiFi", "Wi-Fi 6"] { XCTAssertTrue(q.matches(word)) }
        XCTAssertFalse(q.matches("Wi"))
        XCTAssertNil(WholeWord.Query(raw: "wo'iphone", nineKey: false, scheme: nil))
    }

    func testOrderAndSourceMapping() {
        let q = query()
        let source = ["看", "见", "走", "🚶", "home", "看", "good", "去"]
        let result = WholeWord.Menu(query: q, source: source, hits: group + group, score: nil,
                                    protectFirst: false, attached: [3])!
        XCTAssertEqual(Array(result.words.prefix(4)), ["看", "见", "走", "🚶"])
        XCTAssertEqual(result.original.compactMap { $0 }, [0, 1, 2, 3, 5, 7])
        for (i, word) in result.words.enumerated() {
            if let ix = result.original[i] { XCTAssertEqual(word, source[ix]) }
            else { XCTAssertTrue(group.contains(word)) }
        }
        for word in group { XCTAssertEqual(result.words.filter { $0 == word }.count, 1) }
        XCTAssertNil(WholeWord.Menu(query: q, source: original, hits: ["house"], score: nil,
                                    protectFirst: false, attached: []))
    }

    func testPromotionReversalAndUndo() {
        let code = query().code
        var memory = WholeWord.Memory()
        let baseline = menu(memory).words
        XCTAssertEqual(baseline[4], "home")
        memory.record(code, english: "home")
        XCTAssertEqual(menu(memory).words[1], "home")
        let redo = memory.record(code, english: "home")!
        XCTAssertEqual(menu(memory).words.first, "home")
        XCTAssertEqual(menu(memory, protected: true).words.first, original.first)
        memory.rollback(redo)
        XCTAssertEqual(menu(memory).words[1], "home")
        memory.record(code, english: "home")
        memory.record(code, english: nil)
        XCTAssertEqual(menu(memory).words[1], "home")
        memory.record(code, english: nil)
        XCTAssertEqual(menu(memory).words, baseline)
        memory.record(code, english: "good")
        memory.record(code, english: "home")
        XCTAssertEqual(menu(memory).words[1], "home")
        memory.rollback(redo)
        XCTAssertEqual(menu(memory).words[1], "home")
        for layout in ["full", "flypy", "ziranma"] {
            XCTAssertNil(memory[WholeWord.Code(layout: layout, input: "home")])
        }
        let existing = WholeWord.Menu(query: query(), source: ["good"] + original, hits: group,
                                      score: memory[code], protectFirst: false, attached: [])!
        XCTAssertEqual(existing.words.first, "good")
    }

    func testStrongChineseAndReadback() {
        for (key, spelling, first) in [("he", "he", "和"), ("women", "wo men", "我们"), ("ai", "ai", "爱")] {
            for nine in [true, false] {
                XCTAssertTrue(WholeWord.protectChinese(raw: nine ? NineKeyContext.digits(key) : key,
                    spelling: spelling, nineKey: nine, scheme: nil, first: first))
            }
        }
        func confirmed(_ result: String, after: String = "。", selected: String = "") -> Bool {
            WholeWord.confirmed(before: "我用iphone", after: "。", marked: "iphone",
                                result: result, suffix: after, selected: selected, word: "iPhone")
        }
        XCTAssertTrue(confirmed("我用iPhone"))
        XCTAssertFalse(confirmed("我用iphone"))
        XCTAssertFalse(confirmed("我用iPh"))
        XCTAssertFalse(confirmed("我用iPhone", after: ""))
        XCTAssertFalse(confirmed("我用iPhone", selected: "x"))
        XCTAssertFalse(confirmed("别处iPhone"))
    }
}
