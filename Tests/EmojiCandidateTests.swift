import XCTest

final class EmojiCandidateTests: XCTestCase {
    private let icons = ["可": "🉑", "可以": "👌", "可乐": "🥤", "鱼": "🐟", "雨": "🌧️"]

    private func pick(_ words: [String], nineKey: Bool = true, excluding: [Int] = []) -> (source: Int, emoji: String)? {
        EmojiCandidate.match(in: words, nineKey: nineKey, lookup: { self.icons[$0] },
                             complete: { !excluding.contains($0) })
    }

    func testSelectionFollowsActualMenu() {
        XCTAssertEqual(pick(["了", "乐", "可"])?.source, 2)
        XCTAssertEqual(pick(["可", "棵"])?.source, 0)
        XCTAssertNil(pick(["了", "乐", "勒"]))
        XCTAssertNil(pick(["可", "🉑"]))
        XCTAssertNil(pick([]))
    }

    func testFullWordAndPartialSelection() {
        XCTAssertEqual(pick(["可", "可以", "可乐"])?.emoji, "👌")
        XCTAssertEqual(pick(["可", "可以", "可乐"], excluding: [0, 1])?.emoji, "🥤")
        for word in ["可是", "可能", "可惜"] {
            XCTAssertNil(pick([word, "可"], excluding: [1]))
        }
    }

    func testOrderAndSearchLimit() {
        XCTAssertEqual(pick(["鱼", "雨"])?.emoji, "🐟")
        XCTAssertEqual(pick(["雨", "鱼"])?.emoji, "🌧️")
        XCTAssertEqual(pick(["与", "于", "无", "鱼"])?.source, 3)
        XCTAssertNil(pick(["与", "于", "无", "组", "鱼"]))
        XCTAssertNil(pick(["与", "于", "无", "鱼"], nineKey: false))
        XCTAssertEqual(pick(["与", "于", "鱼"], nineKey: false)?.source, 2)
    }

    func testNineKeyRequiresCandidateSpecificFullSpelling() {
        func matches(_ raw: String, _ spelling: String, single: Bool = false) -> Bool {
            EmojiCandidate.matchesInput(raw, spelling: spelling, single: single, nineKey: true,
                                        doublePinyin: nil, mixFull: false)
        }
        XCTAssertTrue(matches("53", "ke", single: true))
        XCTAssertTrue(matches("53", "le", single: true))
        XCTAssertFalse(matches("le", "ke", single: true))
        XCTAssertFalse(matches("5", "k", single: true))
        XCTAssertFalse(matches("5", "ke", single: true))
        for keys in ["5394", "ke'yi", "ke94", "ke'94", "53'yi"] {
            XCTAssertTrue(matches(keys, "ke yi"))
        }
        XCTAssertFalse(matches("535", "ke le"))
        XCTAssertFalse(matches("539", "ke yi"))
        XCTAssertFalse(matches("ke'xi", "ke", single: true))
        XCTAssertFalse(matches("53'2", "ke", single: true))
        XCTAssertFalse(matches("53", "", single: true))
        XCTAssertFalse(matches("ke'xi", "ke yi"))
    }

    func testSingleCharacterOnFullKeyboard() {
        func matches(_ raw: String, scheme: DoublePinyin? = nil, mix: Bool = false) -> Bool {
            EmojiCandidate.matchesInput(raw, spelling: "", single: true, nineKey: false,
                                        doublePinyin: scheme, mixFull: mix)
        }
        XCTAssertTrue(matches("ke"))
        XCTAssertFalse(matches("k"))
        for scheme in DoublePinyin.allCases {
            XCTAssertTrue(matches(scheme.code(for: "xue")!, scheme: scheme))
            XCTAssertFalse(matches("x", scheme: scheme))
            XCTAssertFalse(matches("xue", scheme: scheme))
            XCTAssertTrue(matches("xue", scheme: scheme, mix: true))
        }
    }
}
