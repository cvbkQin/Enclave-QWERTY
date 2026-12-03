import XCTest

final class LossyArrayTests: XCTestCase {
    private enum Kind: String, Decodable { case own, gov }
    private struct Item: Decodable, Equatable {
        var id: String
        var kind: Kind
    }
    private struct Catalog: Decodable {
        var dicts: LossyArray<Item>
    }

    /// 服务器清单里有老版本不认识的许可类型、缺字段、类型不对的项：跳过这几项，其余照常解出来。
    func testSkipsItemsItCannotDecode() throws {
        let json = """
        {"dicts": [
            {"id": "wow", "kind": "own"},
            {"id": "future", "kind": "somethingNew"},
            {"id": "broken"},
            "not an object",
            42,
            {"id": "huaxue", "kind": "gov", "extra": [1, 2, 3]}
        ]}
        """
        let catalog = try JSONDecoder().decode(Catalog.self, from: Data(json.utf8))
        XCTAssertEqual(catalog.dicts.elements, [Item(id: "wow", kind: .own), Item(id: "huaxue", kind: .gov)])
        XCTAssertEqual(catalog.dicts.skipped, 4)
    }

    func testEmptyArray() throws {
        let catalog = try JSONDecoder().decode(Catalog.self, from: Data(#"{"dicts": []}"#.utf8))
        XCTAssertEqual(catalog.dicts.elements, [])
        XCTAssertEqual(catalog.dicts.skipped, 0)
    }

    /// 不是数组时照样报错（清单格式整个坏了，不能当成空清单）。
    func testNotAnArrayStillThrows() {
        XCTAssertThrowsError(try JSONDecoder().decode(Catalog.self, from: Data(#"{"dicts": {"id": "wow"}}"#.utf8)))
    }
}
