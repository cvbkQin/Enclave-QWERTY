import Foundation

/// T132：只给完整的文字候选加一枚表情，返回原文字的下标。范围由引擎确认，纯逻辑不试选。
enum EmojiCandidate {
    static func match(in words: [String], nineKey: Bool, lookup: (String) -> String?,
                      complete: (Int) -> Bool) -> (source: Int, emoji: String)? {
        var single: (source: Int, emoji: String)?
        // 九宫格第四名后的图标通常还在首屏。全拼、双拼维持前三。
        for index in words.prefix(nineKey ? 4 : 3).indices {
            let word = words[index]
            guard let emoji = lookup(word), !words.contains(emoji), complete(index) else { continue }
            if word.count > 1 { return (index, emoji) }
            if single == nil { single = (index, emoji) }
        }
        return single
    }

    private static let syllables = Set(PinyinTable.syllables)
    private static let digits = Dictionary(uniqueKeysWithValues:
        zip("abcdefghijklmnopqrstuvwxyz".utf8, "22233344455566677778889999".utf8))

    /// 九宫格核对每个音节，允许已选音节和数字混排。全键盘只对单字排除简拼，保留多字简拼选词。
    static func matchesInput(_ raw: String, spelling: String, single: Bool, nineKey: Bool,
                             doublePinyin: DoublePinyin?, mixFull: Bool) -> Bool {
        guard !raw.isEmpty else { return false }
        if !nineKey {
            guard single else { return true }
            if let scheme = doublePinyin {
                if scheme.isSyllableCode(raw) { return true }
                if !mixFull { return false }
            }
            return syllables.contains(raw)
        }

        let parts = spelling.split { $0 == " " || $0 == "'" }
        guard !parts.isEmpty, !single || (parts.count == 1 && syllables.contains(String(parts[0]))) else { return false }
        var keys = raw.utf8[...]
        for (i, part) in parts.enumerated() {
            if i > 0, keys.first == 39 { keys.removeFirst() } // 手选音节后键盘插入的分隔符
            for letter in part.utf8 {
                guard let digit = digits[letter], let key = keys.popFirst(), key == digit || key == letter else { return false }
            }
        }
        return keys.isEmpty
    }
}
