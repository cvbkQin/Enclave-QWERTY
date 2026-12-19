import Foundation

/// 打字出 emoji 候选（0.95 A5）：在完整匹配的词后紧挨着放一个 emoji，
/// 整屏最多一个，不抢首选（同 iOS 原生拼音、rime-emoji）。
/// 词表 Keyboard/Emoji/zh_emoji.tsv 由 scripts/build-emoji.py 从 Unicode CLDR 的中文 emoji 注释生成（含国旗：打「日本」出 🇯🇵，不收 🇹🇼）。
/// 每个词最多 3 个 emoji，取系统能显示的第一个（太新的 emoji 在旧系统上是方框，按 EmojiCatalog 的版本表藏掉）。
/// 只在引擎队列上用（见 QueuedEngine）。
enum EmojiTable {
    /// 主线程在键盘弹出时更新，后台引擎每次生成候选时只读取一次。
    private static let lock = NSLock()
    private static var isEnabled = true
    static var enabled: Bool {
        get { lock.withLock { isEnabled } }
        set { lock.withLock { isEnabled = newValue } }
    }

    private static let table: [String: [String]] = {
        let bundle = Bundle(for: BundleToken.self)
        guard let url = bundle.url(forResource: "zh_emoji", withExtension: "tsv"),
              let text = try? String(contentsOf: url, encoding: .utf8) else { return [:] }
        let supported = EmojiCatalog.lookup
        return parse(text) { supported[$0] != nil }
    }()

    static func parse(_ text: String, supports: (String) -> Bool) -> [String: [String]] {
        var result: [String: [String]] = [:]
        for line in text.split(separator: "\n") {
            let parts = line.split(separator: "\t", maxSplits: 1)
            guard parts.count == 2 else { continue }
            let list = parts[1].split(separator: " ").map(String.init)
                .filter(supports)
            if !list.isEmpty { result[String(parts[0])] = list }
        }
        return result
    }

    static func emoji(for word: String) -> String? {
        table[word]?.first
    }

    private final class BundleToken {}
}
