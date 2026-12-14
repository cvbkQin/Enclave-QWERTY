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
    /// 这段后面是什么（读的时候系统给的光标后去掉这段的部分）。替换前核对光标后用：
    /// 读的时候光标在末尾，现在光标后也要没有字（0.99 审查 B2 同类）；长文本光标在句中，光标后也要还是那些字（0.99 复审 N15）。
    let afterEdge: Around.Edge
    /// 这段前面是什么。写进去的一段、选中的字记下来（0.99 复审 S1）：替换前核对光标前以「这段前面的字 + 这段」结尾，
    /// 光标停在同样几个字的另一处后面就对不上。读输入框得到的一段不核对（.unknown），它本身就从句首或输入框开头起。
    let beforeEdge: Around.Edge

    init(before: String, after: String, longText: Bool) {
        beforeEdge = .unknown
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
            afterEdge = after.isEmpty ? .text("") : .stop
            return
        }
        let chars = Array(before)
        let start = Self.start(in: chars, limit: limit, lookahead: lookahead)
        beforeCount = chars.count - start
        afterCount = 0
        text = String(chars[start...])
        afterEdge = .known(after)
    }

    /// 刚写进去的一段（替换、撤销、重做之后光标正好在它末尾）或选中的字：下次替换就删它。
    /// before、after：写之前（选中时）读到的这段前面、后面是什么。
    init(written text: String, before: Around.Edge = .unknown, after: Around.Edge = .unknown) {
        beforeCount = text.count
        afterCount = 0
        self.text = text
        beforeEdge = before
        afterEdge = after
    }

    /// 输入框光标前后还是读到时的样子：光标前以这段的前半截结尾、光标后以后半截开头、再往后还是这段后面的字。
    /// 系统这次给的光标前文字比读的时候短（只给了一截），像是真截断（见 ends）才算。
    /// 原来读的时候光标在末尾也不核对光标后，「好的好的」读完点到两个中间，光标前的「好的」按给短了算也对得上，
    /// 替换时删的是前一个「好的」（0.99 审查 B2 同类）。
    /// 记了这段前面是什么（beforeEdge）就照撤销的核对法看光标前（precedes）：「好的，好的」选中第一个「好的」改写，
    /// 取消选中点到句末再替换，原来换掉的是第二个（0.99 复审 S1）。
    /// typed：记下这段以后又经键盘打过字（净字数不为 0），见 precedes。
    func matches(before: String, after: String, typed: Bool = false) -> Bool {
        let head = String(text.prefix(beforeCount))
        let tail = String(text.suffix(afterCount))
        guard Self.precedes(before, head, beforeEdge, typed: typed) else { return false }
        if after.hasPrefix(tail) { return Self.follows(String(after.dropFirst(afterCount)), afterEdge) }
        // 系统这次给的光标后比这段的后半截还短：像是真截断（见 starts），给的这截对得上就算，再往后的看不到。
        return Self.starts(after, with: tail)
    }

    /// AI 改的那段前后的字，撤销、重做前核对光标还停在那段后面（bug #59）。
    /// 都是改之前读的：改完马上读，系统给的前后文字有时慢一拍，读到的还是改之前的（0.99 审查 B3）。
    struct Around: Equatable {
        /// 留多少字核对就够了。
        static let keep = 40

        /// 那段一边是什么。
        enum Edge: Equatable {
            /// 系统给的那边的字（前面留最后 40 字、后面留前 40 字）。空的：到了输入框开头、末尾（系统给的本来就是空的）。
            case text(String)
            /// 系统给的那截正好到那段为止（被那段整个读掉了）：可能是输入框开头、末尾，也可能只是本段的头尾（系统常常只给到本段）。
            /// 核对时那边要么没有字，要么隔着换行（0.99 复审 R1、N18）。
            case stop
            /// 不知道（系统这次给的比那段还短）：只核对那段本身。
            case unknown

            /// 光标后读到的字：留前 40 字。
            static func known(_ after: String) -> Edge { .text(String(after.prefix(Around.keep))) }
            /// 光标前读到的字：留最后 40 字。
            static func knownBefore(_ before: String) -> Edge { .text(String(before.suffix(Around.keep))) }
        }

        var before: Edge
        var after: Edge

        init(before: Edge, after: Edge) {
            self.before = before
            self.after = after
        }

        /// 系统给的光标前后（插入、选中替换时读的，没被读掉）；nil 是不知道。
        init(before: String?, after: String?) {
            self.before = before.map(Edge.knownBefore) ?? .unknown
            self.after = after.map(Edge.known) ?? .unknown
        }
    }

    /// 删这段、写进 AI 结果之前，这段前后是什么（照改之前读到的算，0.99 审查 B3）。before、after 是这次核对 matches 用的那两截。
    /// 系统只给光标附近一截（常常只到本段为止）：那截被这段整个读掉了，不等于到了输入框开头、末尾，记成 stop（0.99 复审 R1、N18）；
    /// 系统给的那截本来就是空的，才算开头、末尾。给短了（matches 的容忍）是不知道。
    func around(before: String, after: String) -> Around {
        let head = String(text.prefix(beforeCount))
        let tail = String(text.suffix(afterCount))
        let beforeEdge: Around.Edge
        if before.hasSuffix(head) {
            let rest = String(before.dropLast(beforeCount))
            beforeEdge = rest.isEmpty && !before.isEmpty ? .stop : .knownBefore(rest)
        } else {
            beforeEdge = .unknown
        }
        let afterEdge: Around.Edge
        if after.hasPrefix(tail) {
            let rest = String(after.dropFirst(afterCount))
            afterEdge = rest.isEmpty && !after.isEmpty ? .stop : .known(rest)
        } else {
            afterEdge = .unknown
        }
        return Around(before: beforeEdge, after: afterEdge)
    }

    /// AI 改过的那段还在光标前、光标没挪（撤销、重做前核对，bug #59）：光标前以「那段前面的字 + text」结尾、光标后还是那段后面的字、
    /// 没选中文字。系统给的前后文字只是光标附近一截、长短不一，给的这截都对得上就算（和 matches 一样）。
    /// 那段在输入框末尾（插入、替换最常见）时光标后要一个字都没有，在开头时光标前要正好是 text：原来光标后是空的就等于不核对，
    /// 「好的」后面插入「好的」、光标点到两个中间也能撤销；撤销了插入再重做（text 为空）光标挪到哪都能点（0.99 审查 B2）。
    static func caretFollows(_ text: String, around: Around, before: String, after: String, selected: String,
                             typed: Bool = false) -> Bool {
        selected.isEmpty && precedes(before, text, around.before, typed: typed) && follows(after, around.after)
    }

    /// 光标前以 text 结尾，再往前是 edge。
    /// typed：改完（读完）以后又经键盘打过字、删过字，净字数不为 0（含回车）。这时光标前是 text 不一定是 AI 写的那段，
    /// 可能是另起一段又打了一遍：系统只给本段时光标前正好就是 text，给全文时中间又隔着别的段，单看系统给的字分不出来（0.99 复审 S2）。
    /// 所以只有记下了那段前面的字（.text）、能对上时才算；stop、不知道的一律不算（方向安全：撤销灰、替换报「对不上」）。
    static func precedes(_ before: String, _ text: String, _ edge: Around.Edge, typed: Bool = false) -> Bool {
        switch edge {
        case .text(let expected) where expected.isEmpty:
            // 在输入框开头：光标前就是 text（系统给短了的话是它的后半截）。
            // 改完又打过字：光标前正好是 text 也可能是另起一段新打的（系统只给本段），不算（0.99 复审 #276 U2）。
            if typed { return false }
            return before == text || (before.count < text.count && ends(before, with: text))
        case .text(let expected):
            // 光标前露出了 text 前面的一点（expected 的后半截）：照 expected 核对。改完又打过字的要原样看到「expected + text」，
            // 不再容忍截短（0.99 复审 #276 U2）。
            if before.count > text.count {
                return typed ? before.hasSuffix(expected + text) : ends(before, with: expected + text)
            }
            // 系统给的不比 text 长：看不到 text 前面是不是 expected。正好是 text（截在 text 开头）、截在 text 的句中或句末，
            // 都分不出是系统截短了还是光标停在同样几个字的另一处，不算（「好的。好的」选中第二个改写，点到第一个后面再替换，
            // 原来截在句末也对得上，U1）。只认截在 text 里面的换行后（text 有好几段、系统只给本段）或给得够长（40 字以上）。
            guard !typed, !before.isEmpty, before.count < text.count, text.hasSuffix(before) else { return false }
            let chars = Array(text)
            return before.count >= Around.keep || chars[chars.count - before.count - 1].isNewline
        case .stop:
            if typed { return false }
            // 系统给的那截到 text 开头为止：text 前面要么没有字，要么是换行（本段开头）。
            if before.count <= text.count { return before == text || ends(before, with: text) }
            guard before.hasSuffix(text) else { return false }
            var lead = before.dropLast(text.count)
            guard lead.last?.isNewline == true else { return false }
            // 换行前面又是一模一样的 text：是改完以后另起一段又打了一遍，光标停在新打的那段后面，撤销会删掉新打的（0.99 复审 Q3）。
            while lead.last?.isNewline == true { lead = lead.dropLast() }
            return text.isEmpty || !lead.hasSuffix(text)
        case .unknown:
            return !typed && ends(before, with: text)
        }
    }

    /// 光标后接着是 edge：系统给长了算，给短了像真截断才算（见 starts），但在末尾时光标后要一个字都没有；到那截为止（stop）时光标后没有字或者以换行开头；
    /// 不知道时不核对。
    static func follows(_ after: String, _ edge: Around.Edge) -> Bool {
        switch edge {
        case .text(let expected) where expected.isEmpty:
            return after.isEmpty
        case .text(let expected):
            return starts(after, with: expected)
        case .stop:
            return after.first.map(\.isNewline) ?? true
        case .unknown:
            return true
        }
    }

    /// 光标前以 head 结尾。系统给的光标前比 head 还短时，要像真截断才算：给的够长（40 字以上），或者正好从 head 里一个句末、换行后面开始
    /// （系统常常只给到本段、本句）。原来给短了一律算，撤销插入后光标挪到「哈哈哈」这类重复字中间，重做也亮着（0.99 复审 N12）。
    static func ends(_ before: String, with head: String) -> Bool {
        if before.hasSuffix(head) { return true }
        guard !before.isEmpty, head.hasSuffix(before) else { return false }
        if before.count >= Around.keep { return true }
        let chars = Array(head)
        return startsSentence(chars, at: chars.count - before.count)
    }

    /// 光标后以 tail 开头。系统给的光标后比 tail 还短时，和 ends 一样要像真截断才算：给的够长（40 字以上），
    /// 或者正好截在一个句末、换行处。原来给短了一律算，「哈哈|哈哈」插入、撤销后光标右挪一格到「哈哈哈|哈」，重做也亮着（0.99 复审 Q4）。
    static func starts(_ after: String, with tail: String) -> Bool {
        if after.hasPrefix(tail) { return true }
        guard !after.isEmpty, tail.hasPrefix(after) else { return false }
        if after.count >= Around.keep { return true }
        let chars = Array(tail)
        return startsSentence(chars, at: after.count) || chars[after.count].isNewline
    }

    /// chars 里 index 处是不是一句的开头：前一个字是句末、换行，或者前面是英文「. 」「! 」「? 」（0.99 复审 Q8），
    /// 或者正好截在英文句号和后面的空格之间（「.|␣」，0.99 复审 S10）。
    private static func startsSentence(_ chars: [Character], at index: Int) -> Bool {
        guard index > 0, index <= chars.count else { return true }
        let previous = chars[index - 1]
        if sentenceEnds.contains(previous) || previous.isNewline { return true }
        if latinEnds.contains(previous), index < chars.count, chars[index] == " " { return true }
        return previous == " " && index >= 2 && latinEnds.contains(chars[index - 2])
    }

    private static let latinEnds: Set<Character> = [".", "!", "?"]

    private static let sentenceEnds: Set<Character> = ["。", "．", "！", "？", "!", "?", "；", ";", "…", "\n", "\r"]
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
