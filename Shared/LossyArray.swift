import Foundation

/// 解码数组时跳过解不开的元素，其余照常用。
///
/// 用在服务器发来的清单上（在线词库 catalog.json）：服务器以后加了老版本 App 不认识的东西
/// （例如新的许可类型），老版本只是不显示那一项，不会整份清单都读不出来。
struct LossyArray<Element: Decodable>: Decodable {
    var elements: [Element]
    /// 跳过了几项。
    var skipped: Int

    init(from decoder: Decoder) throws {
        var container = try decoder.unkeyedContainer()
        var elements: [Element] = []
        var skipped = 0
        while !container.isAtEnd {
            if let element = try? container.decode(Element.self) {
                elements.append(element)
            } else {
                // 解码失败时容器不前进，用一个什么都收的类型把这一项读掉。
                _ = try container.decode(Ignored.self)
                skipped += 1
            }
        }
        self.elements = elements
        self.skipped = skipped
    }

    private struct Ignored: Decodable {
        init(from decoder: Decoder) throws {}
    }
}
