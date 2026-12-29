import Foundation

/// 独立查表，普通拼音不经过这里。表按首列数字键排序，按需映射，只解码同码的几十行。
struct CharacterPartsTable {
    static let bundled = CharacterPartsTable(url: Bundle.main.url(forResource: "character_parts", withExtension: "tsv"))
    private let data: Data

    init(url: URL?) {
        data = url.flatMap { try? Data(contentsOf: $0, options: .mappedIfSafe) } ?? Data()
    }

    struct Hit: Equatable {
        let word: String
        let pronunciation: String
        let sounds: [String]
        let forms: [String]
        let keys: [String]
        let weight: Int
        let scripts: Int

        var reading: String { Self.tone(word, fallback: pronunciation) }

        // 仅在系统标调和随包单字读音一致时显示声调。缺读音保留空白。
        static func tone(_ word: String, fallback: String) -> String {
            guard !fallback.isEmpty, let value = word.applyingTransform(.toLatin, reverse: false),
                  value.lowercased().replacingOccurrences(of: "ü", with: "v")
                    .folding(options: .diacriticInsensitive, locale: nil) == fallback else { return fallback }
            return value.lowercased()
        }
    }

    private static let codes = Dictionary(uniqueKeysWithValues: DoublePinyin.allCases.map { scheme in
        var pairs = [String: [String]]()
        for item in scheme.codes {
            for code in [item.code] + item.alternates { pairs[code, default: []].append(item.syllable) }
        }
        return (scheme, pairs)
    })

    private func rows(_ digits: String, keys: [String]? = nil) -> [Hit] {
        let needle = Array((digits + "\t").utf8)
        return data.withUnsafeBytes { bytes -> [Hit] in
            let buffer = bytes.bindMemory(to: UInt8.self)
            var lo = 0, hi = buffer.count
            while lo < hi {
                var mid = (lo + hi) / 2
                while mid > lo && buffer[mid - 1] != 10 { mid -= 1 }
                if buffer[mid...].prefix(needle.count).lexicographicallyPrecedes(needle) {
                    lo = mid
                    while lo < hi && buffer[lo] != 10 { lo += 1 }
                    if lo < hi { lo += 1 }
                } else {
                    hi = mid
                }
            }
            var hits = [Hit]()
            while lo < buffer.count && buffer[lo...].starts(with: needle) {
                let start = lo
                while lo < buffer.count && buffer[lo] != 10 { lo += 1 }
                let fields = String(decoding: buffer[start..<lo], as: UTF8.self)
                    .split(separator: "\t", omittingEmptySubsequences: false)
                lo += 1
                guard fields.count == 7, fields[1].count == 1, let weight = Int(fields[5]), let mask = Int(fields[6]) else { continue }
                let sounds = fields[3].split(separator: " ").map(String.init)
                let forms = fields[4].split(separator: " ").map(String.init)
                guard sounds.count >= 2, forms.count == sounds.count, keys == nil || keys?.count == sounds.count else { continue }
                hits.append(Hit(word: String(fields[1]), pronunciation: String(fields[2]), sounds: sounds, forms: forms,
                                keys: keys ?? sounds.map(NineKeyContext.digits), weight: weight, scripts: mask))
            }
            return hits
        }
    }

    func lookup(_ raw: String, nine: Bool, scheme: DoublePinyin?, traditional: Bool) -> [Hit] {
        guard raw.count >= 2, raw.count <= 64 else { return [] }
        let wanted = traditional ? 2 : 1
        func ordered(_ hits: [Hit]) -> [Hit] {
            hits.sorted { a, b in
                let x = a.scripts & wanted, y = b.scripts & wanted
                if x != y { return x > y }
                return a.weight > b.weight
            }
        }
        if nine {
            guard raw.utf8.allSatisfy({ (50...57).contains($0) }) else { return [] }
            return ordered(rows(raw))
        }
        let digits = NineKeyContext.digits(raw)
        guard !digits.isEmpty else { return [] }
        var result = [Hit]()
        if let scheme, raw.count.isMultiple(of: 2) {
            let pairs = DoublePinyin.pairs(in: raw, from: 0).map(\.keys)
            var paths = [[String]()]
            for pair in pairs {
                let options = Self.codes[scheme]?[pair] ?? []
                paths = paths.flatMap { path in options.map { path + [$0] } }
                if paths.isEmpty || paths.count > 128 { paths = []; break }
            }
            result = ordered(paths.flatMap { path in
                rows(NineKeyContext.digits(path.joined()), keys: pairs).filter { $0.sounds == path }
            })
        }
        result += ordered(rows(digits).filter { $0.sounds.joined() == raw }.map {
            Hit(word: $0.word, pronunciation: $0.pronunciation, sounds: $0.sounds, forms: $0.forms,
                keys: $0.sounds, weight: $0.weight, scripts: $0.scripts)
        })
        return result
    }
}

/// 专用查字或普通全拼 u 的快照。保留所有拆法到筛选结束，显示时才按目标字去重。
struct CharacterParts {
    typealias Hit = CharacterPartsTable.Hit
    let nine: Bool
    let scheme: DoublePinyin?
    let traditional: Bool
    let dedicated: Bool
    private(set) var raw = ""
    private(set) var all = [Hit]()
    private(set) var visible = [Hit]()
    private(set) var editing: Int?
    private(set) var revision = UUID()

    struct Choice: Equatable {
        let sound: String
        let form: String?
    }
    private struct Filter {
        var splits = Set<Int>()
        var choices = [Int: Choice]()
    }
    private var filter = Filter()
    private var history = [Filter]()

    init(nine: Bool, scheme: DoublePinyin?, traditional: Bool, dedicated: Bool = true) {
        self.nine = nine
        self.scheme = scheme
        self.traditional = traditional
        self.dedicated = dedicated
    }

    var canSplit: Bool { nine && !raw.isEmpty && !filter.splits.contains(raw.count) }
    var filtered: Bool { !filter.choices.isEmpty || !filter.splits.isEmpty }
    var displayKeys: [String] {
        guard let hit = visible.first else {
            var pieces = [String](), next = ""
            for (i, char) in raw.enumerated() {
                next.append(char)
                if filter.splits.contains(i + 1) { pieces.append(next); next = "" }
            }
            if !next.isEmpty { pieces.append(next) }
            return pieces
        }
        return hit.keys.enumerated().map { filter.choices[$0.offset]?.form ?? $0.element }
    }

    func choice(_ index: Int) -> Choice? { filter.choices[index] }

    private func matches(_ hit: Hit, before: Int? = nil) -> Bool {
        var remaining = filter.splits
        var end = 0
        for (index, key) in hit.keys.enumerated() {
            end += key.count
            remaining.remove(end)
            if let before, index >= before { continue }
            guard let pick = filter.choices[index] else { continue }
            if pick.sound != hit.sounds[index] || (pick.form != nil && pick.form != hit.forms[index]) { return false }
        }
        return remaining.isEmpty && (before != nil || filter.choices.keys.allSatisfy { $0 < hit.forms.count })
    }

    func options(_ index: Int, sound: String? = nil) -> [String] {
        var seen = Set<String>()
        return all.compactMap { hit in
            guard hit.forms.indices.contains(index), matches(hit, before: index),
                  sound == nil || hit.sounds[index] == sound else { return nil }
            let item = sound == nil ? hit.sounds[index] : hit.forms[index]
            return seen.insert(item).inserted ? item : nil
        }
    }

    private mutating func refresh() {
        revision = UUID()
        var seen = Set<String>()
        visible = all.filter { matches($0) && seen.insert($0.word).inserted }
    }

    mutating func type(_ keys: String, table: CharacterPartsTable = .bundled) {
        guard !keys.isEmpty, keys.utf8.allSatisfy({ nine ? (50...57).contains($0) : (97...122).contains($0) }) else { return }
        raw += keys
        editing = nil
        all = table.lookup(raw, nine: nine, scheme: scheme, traditional: traditional)
        refresh()
    }

    mutating func split() {
        guard canSplit else { return }
        history.append(filter)
        filter.splits.insert(raw.count)
        refresh()
    }

    mutating func edit(_ index: Int?) {
        if let index, visible.first?.keys.indices.contains(index) != true, !(index == 0 && filtered) { return }
        editing = index
        revision = UUID()
    }

    mutating func choose(_ sound: String, form: String? = nil) {
        guard let index = editing, options(index).contains(sound) else { return }
        if let form, !options(index, sound: sound).contains(form) { return }
        history.append(filter)
        filter.choices = filter.choices.filter { $0.key < index }
        filter.choices[index] = Choice(sound: sound, form: form)
        refresh()
        if form != nil { editing = (visible.first?.forms.count ?? 0) > index + 1 ? index + 1 : nil }
    }

    mutating func clearChoices() {
        filter.choices.removeAll()
        filter.splits.removeAll()
        history.removeAll()
        editing = nil
        refresh()
    }

    /// false 只表示本来就空，调用方退出本模式，不能把这次退格交给正文。
    mutating func delete(table: CharacterPartsTable = .bundled) -> Bool {
        editing = nil
        if let last = history.popLast() {
            filter = last
        } else if !raw.isEmpty {
            raw.removeLast()
            all = table.lookup(raw, nine: nine, scheme: scheme, traditional: traditional)
        } else {
            return false
        }
        refresh()
        return true
    }

    func selected(_ hit: Hit, revision token: UUID) -> String? {
        guard revision == token, visible.contains(hit) else { return nil }
        return hit.word
    }
}
