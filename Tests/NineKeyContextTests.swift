import XCTest

final class NineKeyContextTests: XCTestCase {
    private typealias Menu = NineKeyContext.Menu
    private func digits(_ spelling: String) -> String { NineKeyContext.digits(spelling) }

    private func suggest(_ spelling: String, _ words: [String], _ dictionary: [String: String],
                         original: String? = nil) -> NineKeyContext.Suggestion? {
        let current = Menu(spelling: original ?? spelling, words: words)
        return NineKeyContext.suggest(raw: digits(spelling), current: current) { key, limit in
            XCTAssertLessThanOrEqual(limit, 24)
            // 查组件必须指定读音，查上下文和专名则用数字。
            for (reading, text) in dictionary {
                let input = reading.contains("'") ? reading : self.digits(reading)
                if input == key || reading == key { return Menu(spelling: reading, words: [text]) }
            }
            return nil
        }
    }

    private let parts = ["tong'yi": "同意", "qian'wen": "前文"]
    private let opinion = "tong yi qian wen"

    func testExactDigitsAndSyllables() {
        XCTAssertEqual(digits("ke'le"), "5353")
        XCTAssertEqual(digits("ab-c"), "")
        XCTAssertTrue(NineKeyContext.complete(Menu(spelling: "ke le", words: ["可乐"]), raw: "5353"))
        XCTAssertFalse(NineKeyContext.complete(Menu(spelling: "ke le", words: ["可乐"]), raw: "535"))
        XCTAssertFalse(NineKeyContext.complete(Menu(spelling: "ke le", words: ["可"]), raw: "5353"))
        XCTAssertFalse(NineKeyContext.complete(Menu(spelling: "ke l", words: ["可乐"]), raw: "535"))
    }

    func testExplicitInputAndShortPrefixesDoNotProbe() {
        let raw = digits(opinion)
        for code in ["", "53", "535", "ke'xi", "ke53", "wo" + raw, "96'" + raw,
                     String(raw.dropLast()), String(repeating: raw, count: 6)] {
            let result = NineKeyContext.suggest(raw: code, current: Menu(spelling: opinion, words: ["通义千问"])) { _, _ in
                XCTFail("不应查词")
                return nil
            }
            XCTAssertNil(result)
        }
    }

    func testBareWordKeepsFirstAndDoesNotRepeatAlternatives() {
        XCTAssertEqual(suggest(opinion, ["通义千问", "同一"], parts)?.index, 1)
        XCTAssertNil(suggest(opinion, ["通义千问", "同意前文"], parts))
        XCTAssertNil(suggest(opinion, ["同意前文"], parts))
        XCTAssertNil(suggest(opinion, ["通义千问"], ["tong'yi": "同意"]))
    }

    func testKeepSameLengthSecondChoiceWhenUndetermined() {
        let result = suggest(opinion, ["通义千问", "同一篇文"], parts)
        XCTAssertEqual(result?.index, 2)
        XCTAssertEqual(result?.text, "同意前文")
    }

    func testLeftAndRightContextAreIndependent() {
        let left = suggest("ta ye " + opinion, ["他也通义千问"], parts)
        XCTAssertEqual(left?.text, "他也同意前文")
        XCTAssertEqual(left?.index, 0)
        let right = suggest(opinion + " de jie lun", ["通义千问的结论"], parts)
        XCTAssertEqual(right?.text, "同意前文的结论")
        XCTAssertEqual(right?.spelling, opinion + " de jie lun")
    }

    func testProductMustExistAndCoverTheInput() {
        let name = [opinion: "通义千问"]
        XCTAssertEqual(suggest("deng lu " + opinion, ["登录同意前文"], name)?.text, "登录通义千问")
        XCTAssertEqual(suggest(opinion + " de ban ben", ["同意前文的版本"], name)?.text, "通义千问的版本")
        XCTAssertNil(suggest("deng lu " + opinion, ["登录同意前文"], parts))
        XCTAssertNil(suggest("deng lu " + opinion, ["登录同意前文"], [opinion: "通义"]))
    }

    func testResegmentOnlyCompleteSurroundings() {
        let raw = digits("wo " + opinion)
        let current = Menu(spelling: "wo tong yi qian w", words: ["我通义千问"])
        for reading in ["w", "wu", "wo"] {
            let result = NineKeyContext.suggest(raw: raw, current: current) { key, _ in
                if key == self.digits("wo") { return Menu(spelling: reading, words: ["我"]) }
                return self.parts[key].map { Menu(spelling: key, words: [$0]) }
            }
            XCTAssertEqual(result?.text, reading == "wo" ? "我同意前文" : nil)
        }
        XCTAssertNil(suggest("wo " + opinion + " k", ["我通义千问可"], parts))
    }

    func testRetainParticlesAndDistinguishModifierFromVerb() {
        let words = ["da": "打", "kong'tiao": "空调"]
        let action = suggest("wo xiang da kong tiao ba", ["我想大空调吧"], words.merging(["ba": "把"]) { old, _ in old })
        XCTAssertEqual(action?.text, "我想打空调吧")
        let device = suggest("mai liang tai da kong tiao", ["买两台打空调"], ["da": "大", "kong'tiao": "空调"])
        XCTAssertEqual(device?.text, "买两台大空调")
    }

    func testOverlappingReadingsAndNewObjects() {
        let reset = suggest("bu chong xin fa song", ["补充锌发送"], ["bu": "不", "chong'xin": "重新", "fa'song": "发送"])
        XCTAssertEqual(reset?.text, "不重新发送")
        let noun = suggest("ying gai bu chong gai", ["应该不重改"], ["bu'chong": "补充", "gai": "钙"])
        XCTAssertEqual(noun?.text, "应该补充钙")
        let verb = suggest("qing chong xin lian jie", ["请重新链接"], ["chong'xin": "重新", "lian'jie": "连接"])
        XCTAssertEqual(verb?.text, "请重新连接")
    }
}
