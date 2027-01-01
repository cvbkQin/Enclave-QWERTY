import XCTest

final class CharacterPartsTests: XCTestCase {
    private let table = CharacterPartsTable(url: Bundle(for: CharacterPartsTests.self)
        .url(forResource: "character_parts", withExtension: "tsv"))

    private func query(_ raw: String, nine: Bool = true, scheme: DoublePinyin? = nil,
                       traditional: Bool = false) -> CharacterParts {
        var value = CharacterParts(nine: nine, scheme: scheme, traditional: traditional)
        for key in raw { value.type(String(key), table: table) }
        return value
    }

    func testExactAndExplicitOnly() throws {
        for (raw, word) in [("546546546", "鑫"), ("648648648", "犇"), ("748474847484", "淼"),
                            ("74983", "明"), ("566456645664", "龘"), ("686868", "森"), ("744744744", "磊"),
                            ("568568568", "品"), ("73668", "休"), ("568568", "吕"), ("74847464", "清")] {
            let value = query(raw)
            let hit = try XCTUnwrap(value.visible.first { $0.word == word }, raw)
            XCTAssertEqual(value.selected(hit, revision: value.revision), word)
            XCTAssertEqual(hit.keys.joined(), raw)
            XCTAssertEqual(hit.forms.count, hit.sounds.count)
        }
        XCTAssertEqual(query("546546546").visible.map(\.word), ["鑫"])
        XCTAssertFalse(query("54654654").visible.contains { $0.word == "鑫" })
        XCTAssertTrue(query("546546555").visible.isEmpty)
        XCTAssertEqual(query("546546555").raw, "546546555")
        XCTAssertTrue(query("22698").visible.count > 16)
    }

    func testDoubleAndFullKeepExactSpelling() {
        for (scheme, code, other) in [(DoublePinyin.flypy, "jbjbjb", "jnjnjn"), (.ziranma, "jnjnjn", "jbjbjb")] {
            XCTAssertEqual(query(code, nine: false, scheme: scheme).visible.first?.word, "鑫")
            XCTAssertFalse(query(other, nine: false, scheme: scheme).visible.contains { $0.word == "鑫" })
            XCTAssertEqual(query("jinjinjin", nine: false, scheme: scheme).visible.first?.word, "鑫")
        }
        XCTAssertEqual(query("jinjinjin", nine: false).visible.first?.word, "鑫")
        XCTAssertEqual(query("mami", nine: false).visible.map(\.word), ["糜", "縻"])
        XCTAssertTrue(query("ujinjinjin", nine: false).visible.isEmpty)
        XCTAssertTrue(query("JINJINJIN", nine: false).raw.isEmpty)
        let simple = query("muhua", nine: false).visible.map(\.word)
        let traditional = query("muhua", nine: false, traditional: true).visible.map(\.word)
        XCTAssertEqual(simple.first, "桦")
        XCTAssertTrue(simple.contains("樺"))
        XCTAssertTrue(traditional.contains("桦"))
        XCTAssertEqual(traditional.prefix(2), ["樺", "瞱"])
    }

    func testSoundShapeRevisionAndUndo() throws {
        var value = query("6868")
        XCTAssertEqual(value.visible.count, 5)
        let first = try XCTUnwrap(value.visible.first)
        let old = value.revision
        value.edit(0)
        XCTAssertEqual(Set(value.options(0)), ["mu", "nv"])
        value.choose("mu", form: "木")
        XCTAssertNil(value.selected(first, revision: old))
        XCTAssertEqual(value.editing, 1)
        XCTAssertEqual(Set(value.options(1, sound: "mu")), ["目", "木", "母"])
        value.choose("mu", form: "木")
        XCTAssertEqual(value.visible.map(\.word), ["林"])
        XCTAssertNil(value.editing)
        value.edit(1)
        value.choose("mu", form: "目")
        XCTAssertEqual(value.visible.map(\.word), ["相"])
        XCTAssertTrue(value.delete(table: table))
        XCTAssertEqual(value.visible.map(\.word), ["林"])
        XCTAssertTrue(value.delete(table: table))
        XCTAssertEqual(value.visible.count, 3)
        value.clearChoices()
        XCTAssertEqual(value.raw, "6868")
        XCTAssertEqual(value.visible.count, 5)
        value.edit(0)
        value.choose("nv", form: "女")
        value.edit(0)
        value.choose("mu", form: "木")
        XCTAssertEqual(value.visible.count, 3)
    }

    func testSplitDeleteAndEmpty() {
        var value = query("")
        value.split()
        XCTAssertFalse(value.delete(table: table))
        value.type("6", table: table)
        value.split()
        value.split()
        value.type("868", table: table)
        XCTAssertTrue(value.visible.isEmpty)
        XCTAssertTrue(value.delete(table: table))
        XCTAssertEqual(value.visible.count, 5)
        XCTAssertEqual(value.raw, "6868")
        for _ in 0..<4 { XCTAssertTrue(value.delete(table: table)) }
        XCTAssertFalse(value.delete(table: table))
        XCTAssertEqual(value.raw, "")
        value.type("68", table: table)
        value.split()
        value.type("68", table: table)
        XCTAssertEqual(value.visible.count, 5)
        XCTAssertEqual(value.displayKeys, ["68", "68"])
    }

    func testFormsPreservedUntilAfterFiltering() {
        var value = query("74847464")
        XCTAssertEqual(value.visible.filter { $0.word == "清" }.count, 1)
        XCTAssertTrue(value.options(0, sound: "shui").contains("氵"))
        value.edit(0)
        value.choose("shui", form: "氵")
        value.choose("qing", form: "青")
        XCTAssertEqual(value.visible.first?.word, "清")
        XCTAssertEqual(value.visible.first?.forms, ["氵", "青"])
        XCTAssertTrue(CharacterPartsTable(url: nil).lookup("6868", nine: true, scheme: nil, traditional: false).isEmpty)
    }
}
