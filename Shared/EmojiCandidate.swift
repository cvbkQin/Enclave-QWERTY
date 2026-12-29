import Foundation

/// T132：只给完整的文字候选加一枚表情，返回原文字的下标。范围由引擎确认，纯逻辑不试选。
enum EmojiCandidate {
    struct Match {
        let source: Int
        let emoji: String
        let learnsWord: Bool
    }

    /// 只从选音动作调用。须恰好把整串九宫格数字换成一个完整音节，不能靠拼写里有字母推断。
    static func isFullChoice(_ syllable: String, replacing raw: String) -> Bool {
        syllables.contains(syllable) && raw.utf8.elementsEqual(syllable.utf8) { $0 == digits[$1] }
    }

    static func match(in words: [String], nineKey: Bool, choseSyllable: Bool = false,
                      lookup: (String) -> String?, complete: (Int) -> Bool) -> Match? {
        let limit = nineKey ? 4 : 3
        let extend = nineKey && choseSyllable
        var single: Match?
        // 前四项照旧按完整词优先。已有单字命中时也不让后两项抢占图标。
        for index in words.prefix(extend ? 6 : limit).indices {
            let extra = index >= limit
            if extra, let single { return single }
            let word = words[index]
            guard let emoji = lookup(word), !words.contains(emoji), complete(index) else { continue }
            let match = Match(source: index, emoji: emoji, learnsWord: !extra)
            if extra || word.count > 1 { return match }
            if single == nil { single = match }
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
