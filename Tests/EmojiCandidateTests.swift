import XCTest

final class EmojiCandidateTests: XCTestCase {
    private let icons = ["可": "🉑", "可以": "👌", "可乐": "🥤", "鱼": "🐟", "雨": "🌧️"]

    private func pick(_ words: [String], nineKey: Bool = true, excluding: [Int] = [],
                      chose: Bool = false) -> EmojiCandidate.Match? {
        EmojiCandidate.match(in: words, nineKey: nineKey, choseSyllable: chose, lookup: { self.icons[$0] },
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

    func testHandSelectionRequiresOneWholeSyllableForTheOriginalDigits() {
        XCTAssertTrue(EmojiCandidate.isFullChoice("yu", replacing: "98"))
        XCTAssertTrue(EmojiCandidate.isFullChoice("e", replacing: "3"))
        for (spelling, raw) in [("yu", "yu"), ("yu", "9"), ("yu", "982"), ("yu", "99"),
                                ("y", "9"), ("zh", "94"), ("yu'2", "982"), ("ke'xi", "5394"),
                                ("ke", "53'"), ("y8", "98"), ("", "")] {
            XCTAssertFalse(EmojiCandidate.isFullChoice(spelling, replacing: raw), spelling + " " + raw)
        }
    }

    func testFifthAndSixthAreSupplementaryOnlyAfterChoosing() {
        for rank in 5...7 {
            let words = Array(repeating: "于", count: rank - 1) + ["雨", "与"]
            XCTAssertNil(pick(words))
            XCTAssertNil(pick(words, nineKey: false, chose: true))
            let match = pick(words, chose: true)
            if rank == 7 {
                XCTAssertNil(match)
            } else {
                XCTAssertEqual(match?.source, rank - 1)
                XCTAssertEqual(match?.emoji, "🌧️")
                XCTAssertEqual(match?.learnsWord, false)
            }
        }
    }

    func testExistingSelectionAndLearningTakePrecedenceOverFallback() {
        for chosen in [false, true] {
            let words = ["了", "乐", "可", "棵", "可以", "可乐"]
            let match = pick(words, chose: chosen)
            XCTAssertEqual(match?.source, 2)
            XCTAssertEqual(match?.learnsWord, true)
            XCTAssertEqual(pick(["可", "可以", "乐", "棵", "可乐"], chose: chosen)?.source, 1)
        }
        let words = ["与", "于", "余", "语", "雨", "鱼"]
        XCTAssertEqual(pick(words, chose: true)?.source, 4)
        XCTAssertEqual(pick(words, excluding: [4], chose: true)?.source, 5)
        XCTAssertNil(pick(words, excluding: [4, 5], chose: true))
        XCTAssertEqual(pick(words + ["🌧️"], chose: true)?.source, 5)
        XCTAssertNil(pick(words + ["🌧️", "🐟"], chose: true))
    }

    func testNoExtraLookupsOnOrdinaryInputOrExistingHit() {
        let words = ["与", "于", "余", "语", "雨", "鱼", "可"]
        var inspected: [String] = []
        func lookup(_ word: String) -> String? {
            inspected.append(word)
            return icons[word]
        }
        _ = EmojiCandidate.match(in: words, nineKey: true, lookup: lookup, complete: { _ in true })
        XCTAssertEqual(inspected, Array(words.prefix(4)))
        inspected = []
        let chosen = ["可"] + words
        _ = EmojiCandidate.match(in: chosen, nineKey: true, choseSyllable: true, lookup: lookup, complete: { _ in true })
        XCTAssertEqual(inspected, Array(chosen.prefix(4)))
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
