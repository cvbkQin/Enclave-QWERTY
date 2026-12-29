import Foundation

/// T154：只查本次完整英文码。候选下标始终指向混排前的同一份文字和表情快照。
enum WholeWord {
    enum Mode { case off, words, personalized }

    struct Code: Hashable {
        let layout: String
        let input: String
    }

    struct Query {
        let code: Code
        let lookup: String
        let nineKey: Bool
        private static let keys = Dictionary(uniqueKeysWithValues:
            zip("abcdefghijklmnopqrstuvwxyz".utf8, "22233344455566677778889999".utf8))

        init?(raw: String, nineKey: Bool, scheme: DoublePinyin?) {
            guard (2...40).contains(raw.utf8.count) else { return nil }
            self.nineKey = nineKey
            if nineKey {
                // 选定多字母拼音后保留原中文意图，只接受逐个指定的字母和数字。
                let groups = raw.split(separator: "'", omittingEmptySubsequences: false)
                guard groups.allSatisfy({ group in
                    !group.isEmpty && !zip(group, group.dropFirst()).contains { $0.isLetter && $1.isLetter }
                }), !raw.contains("'") || raw.contains(where: \.isLetter) else { return nil }
                let value = groups.joined()
                let digits = value.utf8.compactMap { (50...57).contains($0) ? $0 : Self.keys[$0] }
                guard digits.count == value.utf8.count, digits.count >= 2 else { return nil }
                code = Code(layout: "t9", input: value)
                lookup = String(decoding: digits, as: UTF8.self)
            } else {
                guard raw.utf8.allSatisfy({ (97...122).contains($0) }) else { return nil }
                code = Code(layout: scheme?.rawValue ?? "full", input: raw)
                lookup = raw
            }
        }

        static func spelling(_ word: String) -> String {
            String(decoding: word.lowercased().utf8.filter { (97...122).contains($0) }, as: UTF8.self)
        }

        func matches(_ word: String) -> Bool {
            let letters = Self.spelling(word)
            guard letters.utf8.count == code.input.utf8.count else { return false }
            return zip(letters.utf8, code.input.utf8).allSatisfy { $0 == $1 || (nineKey && Self.keys[$0] == $1) }
        }
    }

    /// 只保存查词命中的词面，中文选择只消减同码偏好。第一档提到第二，第二档可提到首位。
    struct Memory {
        struct Score: Equatable {
            let word: String
            let count: Int
        }

        struct Undo {
            fileprivate let code: Code
            fileprivate let previous: Score?
            fileprivate let revision: Int
        }

        private var scores = [Code: Score]()
        private var recent = [Code]()
        private var revision = 0

        subscript(_ code: Code) -> Score? { scores[code] }

        @discardableResult mutating func record(_ code: Code, english: String?) -> Undo? {
            let previous = scores[code]
            guard previous != nil || english != nil else { return nil }
            revision &+= 1
            if let word = english {
                let count = previous?.word == word ? min(2, (previous?.count ?? 0) + 1) : 1
                scores[code] = Score(word: word, count: count)
            } else if let previous {
                scores[code] = previous.count == 2 ? Score(word: previous.word, count: 1) : nil
            }
            recent.removeAll { $0 == code }
            recent.append(code)
            if recent.count > 64 { scores[recent.removeFirst()] = nil }
            return Undo(code: code, previous: previous, revision: revision)
        }

        mutating func rollback(_ undo: Undo) {
            guard revision == undo.revision else { return }
            revision &+= 1
            scores[undo.code] = undo.previous
        }
    }

    static func confirmed(before: String, after: String, marked: String, result: String, suffix: String,
                          selected: String, word: String) -> Bool {
        guard !word.isEmpty, selected.isEmpty, after == suffix, result.hasSuffix(word) else { return false }
        let unmarked = !marked.isEmpty && before.hasSuffix(marked) ? String(before.dropLast(marked.count)) : before
        return result == unmarked + word
    }

    private static let syllables = Set(PinyinTable.syllables)

    static func protectChinese(raw: String, spelling: String, nineKey: Bool,
                               scheme: DoublePinyin?, first: String) -> Bool {
        let parts = spelling.split { $0 == " " || $0 == "'" }.map(String.init)
        guard !parts.isEmpty, first.contains(where: { !$0.isASCII }) else { return false }
        if !nineKey, let scheme, raw.utf8.count % 2 == 0 {
            let chars = Array(raw)
            if stride(from: 0, to: chars.count, by: 2).allSatisfy({ scheme.isSyllableCode(String(chars[$0...($0 + 1)])) }) {
                return true
            }
        }
        if parts.allSatisfy(syllables.contains) {
            let letters = parts.joined()
            return nineKey ? NineKeyContext.digits(letters) == raw : letters == raw
        }
        return false
    }

    struct Menu {
        let code: Code
        var words: [String]
        /// nil 只表示整词英文，其他项精确指向原菜单（含原插入项）。
        var original: [Int?]

        init?(query: Query, source: [String], hits: [String], score: Memory.Score?,
              protectFirst: Bool, attached: Set<Int>) {
            var seen = Set<String>()
            var english = hits.filter { query.matches($0) && seen.insert($0).inserted }
            guard !english.isEmpty else { return nil }
            let preferred = score.flatMap { english.contains($0.word) ? $0 : nil }
            let oldFirst = source.first.flatMap { seen.contains($0) ? $0 : nil }
            if let preferred { english.removeAll { $0 == preferred.word }; english.insert(preferred.word, at: 0) }
            if let oldFirst { english.removeAll { $0 == oldFirst }; english.insert(oldFirst, at: 0) }

            code = query.code
            let kept = source.indices.filter { !seen.contains(source[$0]) }
            words = kept.map { source[$0] }
            original = kept.map { Optional($0) }
            for (offset, word) in english.enumerated() {
                let rank: Int
                if word == oldFirst { rank = 0 }
                else if let preferred, preferred.word == word {
                    rank = preferred.count == 2 && !protectFirst && oldFirst == nil ? 0 : 1
                } else {
                    // 长码前排最多三个整词；短码先留出中文位置。其余同码仍可横滑或展开选择。
                    let leading = query.lookup.count >= 4 ? 3 : 1
                    rank = offset < leading ? 3 + offset : 7 + offset
                }
                var at = min(max(rank, offset), words.count)
                if let first = source.firstIndex(of: word), first < at, first > 0 {
                    at = max(offset, first)
                }
                if at < original.count, let index = original[at], attached.contains(index) { at += 1 }
                words.insert(word, at: at)
                original.insert(nil, at: at)
            }
        }
    }
}
