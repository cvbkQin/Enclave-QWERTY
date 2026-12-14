import Foundation

/// AI 这次读输入框里的哪一段。输入法不适合处理很长的文字，默认最多读光标前 100 字左右，
/// 而且按完整的句子或段落截：往回最多看 150 字找句号、问号、换行这类断点，取不超过 100 字的最长一段整句；
/// 100 字内没有断点就放宽到 150 字，再没有就退到逗号，实在没有才硬截 100 字。
/// 光标前后加起来不到 100 字就全读（光标在中间也一样）。「处理长文本」打开时是 200 / 250 字。
/// 发给 AI 时记下这一段，替换时先核对光标前后还是它，再按 beforeCount / afterCount 删；不在替换时重算，
/// 系统每次给的光标前文字长短不一，重算的起点会在句子之间跳。读不到的字一个不动，撤销也能原样还原。
struct FieldSpan: Equatable {
    /// 平时 100 字、往回最多看 150 字；「处理长文本」打开时 200 / 250。
    static func limits(longText: Bool) -> (limit: Int, lookahead: Int) { longText ? (200, 250) : (100, 150) }

    let beforeCount: Int
    let afterCount: Int
    let text: String
    /// 读的时候光标后一个字都没有（光标在输入框末尾）。替换前核对时光标后也要是空的（0.99 审查 B2 同类）。
    let atEnd: Bool

    init(before: String, after: String, longText: Bool) {
        atEnd = after.isEmpty
        let (limit, lookahead) = Self.limits(longText: longText)
        // 系统对很长的输入框只给光标前一截，这一截可能从半句话开始。以标点开头的肯定是被截过的（真正的输入框不会以「，」开头）：
        // 跳到第一个句末之后再读，别把半句话交给 AI、替换时又把它删掉。找不到句末就跳过开头的标点。
        var before = before
        if let first = before.first, Self.cutMarks.contains(first) {
            let chars = Array(before)
            let next = chars.indices.dropFirst().first { Self.sentenceEnds.contains(chars[$0 - 1]) && !Self.cutMarks.contains(chars[$0]) }
                ?? chars.firstIndex { !Self.cutMarks.contains($0) }
                ?? chars.count
            before = String(chars[next...])
        }
        if before.count + after.count <= limit {
            beforeCount = before.count
            afterCount = after.count
            text = before + after
            return
        }
        let chars = Array(before)
        let start = Self.start(in: chars, limit: limit, lookahead: lookahead)
        beforeCount = chars.count - start
        afterCount = 0
        text = String(chars[start...])
    }

    /// 刚写进去的一段（替换、撤销、重做之后光标正好在它末尾）：下次替换就删它。atEnd：写完时光标后没有字（不知道就当有）。
    init(written text: String, atEnd: Bool = false) {
        beforeCount = text.count
        afterCount = 0
        self.text = text
        self.atEnd = atEnd
    }

    /// 输入框光标前后还是读到时的样子：光标前以这段的前半截结尾、光标后以后半截开头。
    /// 系统这次给的光标前文字比读的时候短（只给了一截），只要给的这截都对得上也算。
    /// 读的时候光标在末尾，现在光标后也要没有字：原来光标后不核对，「好的好的」读完点到两个中间，光标前的「好的」
    /// 按给短了算也对得上，替换时删的是前一个「好的」（0.99 审查 B2 同类）。
    func matches(before: String, after: String) -> Bool {
        let head = String(text.prefix(beforeCount))
        let tail = String(text.suffix(afterCount))
        let beforeOK = before.hasSuffix(head) || (!before.isEmpty && head.hasSuffix(before))
        let afterOK = atEnd ? after.isEmpty : after.hasPrefix(tail) || (!after.isEmpty && tail.hasPrefix(after))
        return beforeOK && afterOK
    }

    /// AI 改的那段前后的字，撤销、重做前核对光标还停在那段后面（bug #59）。
    /// 都是改之前读的：改完马上读，系统给的前后文字有时慢一拍，读到的还是改之前的（0.99 审查 B3）。
    struct Around: Equatable {
        /// 留多少字核对就够了。
        static let keep = 40

        /// 那段前面的字（系统给的那截的最后 40 字）。""：那段在输入框开头（系统给的光标前本来就是空的）。
        /// nil：不知道，只核对光标前以那段结尾。
        var before: String?
        /// 那段后面的字（前 40 字）。""：那段在输入框末尾（系统给的光标后本来就是空的）。nil：不知道，不核对光标后。
        var after: String?

        init(before: String?, after: String?) {
            self.before = before.map { String($0.suffix(Self.keep)) }
            self.after = after.map { String($0.prefix(Self.keep)) }
        }
    }

    /// 删这段、写进 AI 结果之前，这段前后是什么（照改之前读到的算，0.99 审查 B3）。before、after 是这次核对 matches 用的那两截。
    /// 系统只给光标附近一截（常常只到本段为止）：那截被这段整个读掉了，不等于到了输入框开头、末尾，记成不知道（nil）。
    /// 原来记成开头、末尾，多段文字里替换完撤销一直灰着、再换一版替换报「对不上」（0.99 复审 R1）。
    /// 系统给的那截本来就是空的，才算开头、末尾。给短了（matches 的容忍）也是不知道。
    func around(before: String, after: String) -> Around {
        let head = String(text.prefix(beforeCount))
        let tail = String(text.suffix(afterCount))
        let restBefore = before.hasSuffix(head) ? String(before.dropLast(beforeCount)) : nil
        let restAfter = after.hasPrefix(tail) ? String(after.dropFirst(afterCount)) : nil
        return Around(before: restBefore?.isEmpty == true && !before.isEmpty ? nil : restBefore,
                      after: restAfter?.isEmpty == true && !after.isEmpty ? nil : restAfter)
    }

    /// AI 改过的那段还在光标前、光标没挪（撤销、重做前核对，bug #59）：光标前以「那段前面的字 + text」结尾、光标后还是那段后面的字、
    /// 没选中文字。系统给的前后文字只是光标附近一截、长短不一，给的这截都对得上就算（和 matches 一样）。
    /// 那段在输入框末尾（插入、替换最常见）时光标后要一个字都没有，在开头时光标前要正好是 text：原来光标后是空的就等于不核对，
    /// 「好的」后面插入「好的」、光标点到两个中间也能撤销；撤销了插入再重做（text 为空）光标挪到哪都能点（0.99 审查 B2）。
    /// 不知道那段后面是什么（nil）时不核对光标后。
    static func caretFollows(_ text: String, around: Around, before: String, after: String, selected: String) -> Bool {
        guard selected.isEmpty else { return false }
        let beforeOK: Bool
        if around.before == "" {
            beforeOK = before == text || (!before.isEmpty && text.hasSuffix(before))
        } else {
            let head = (around.before ?? "") + text
            beforeOK = before.hasSuffix(head) || (!before.isEmpty && head.hasSuffix(before))
        }
        let afterOK = around.after.map { Self.follows(after, $0) } ?? true
        return beforeOK && afterOK
    }

    /// 光标后还是 expected：系统给长了、给短了都算，但 expected 是空的（在末尾）时光标后要一个字都没有。
    static func follows(_ after: String, _ expected: String) -> Bool {
        if expected.isEmpty { return after.isEmpty }
        return after.hasPrefix(expected) || (!after.isEmpty && expected.hasPrefix(after))
    }

    private static let sentenceEnds: Set<Character> = ["。", "！", "？", "!", "?", "；", ";", "…", "\n", "\r"]
    /// 真正的输入框不会以这些标点开头，光标前那一截以它们开头就是被系统截过的。
    private static let cutMarks: Set<Character> = ["，", ",", "、", "。", "．", "；", ";", "：", ":", "！", "!", "？", "?", "」", "』", "）", ")", "”"]
    private static let clauseEnds: Set<Character> = ["，", ",", "、", "：", ":"]

    /// 从哪个下标开始读（含）。
    static func start(in chars: [Character], limit: Int, lookahead: Int) -> Int {
        guard chars.count > limit else { return 0 }
        let count = chars.count
        // index 是一段的开头：前一个字是断点。英文句号后面跟空格也算。
        func isBoundary(_ index: Int, _ ends: Set<Character>) -> Bool {
            guard index > 0 else { return true }
            let previous = chars[index - 1]
            if ends.contains(previous) { return true }
            if ends == sentenceEnds, previous == " ", index >= 2, chars[index - 2] == "." { return true }
            return false
        }
        func earliest(within length: Int, _ ends: Set<Character>) -> Int? {
            let lowest = max(0, count - length)
            // 从最远处往近找，第一个断点就是最长的一段；跳过光标前紧挨着的空段。
            for index in lowest..<count where isBoundary(index, ends) && count - index > 0 {
                return index
            }
            return nil
        }
        return earliest(within: limit, sentenceEnds)
            ?? earliest(within: lookahead, sentenceEnds)
            ?? earliest(within: limit, clauseEnds)
            ?? count - limit
    }
}
