import CoreText
import UIKit

/// 识意框（AskField）里字的排版（bug #73，design/ask-field-edit AF1）：点在第几个字后面、光标和选中那段在哪，
/// 用来挪光标、对准菜单的箭头。框里的字是 SwiftUI Text 画的，拿不到排版结果，这里照它的画法自己量：
/// 一行，写长了省略（光标在末尾、或全选着时从开头省略，不然省略末尾）；光标是一张 2pt 宽的图，插在字中间。
/// iPad 框里的两行（boxed）用 TextKit 另算，见 boxedIndex、boxedX。
enum AskFieldLayout {
    /// 框里显示的字：换行显示成空格（AF1「粘贴的字有换行时，框里按一行显示」）。一个字换一个字，字数和光标位置不变。
    static func display(_ text: String) -> String {
        text.contains(where: \.isNewline) ? String(text.map { $0.isNewline ? " " : $0 }) : text
    }

    /// 每个字的分界（0...字数）离行首多远：不省略、不算光标图。
    static func offsets(_ text: String, font: UIFont) -> [CGFloat] {
        guard !text.isEmpty else { return [0] }
        let key = OffsetsKey(text: text, font: font.fontName, size: font.pointSize)
        if let hit = offsetsCache.first(where: { $0.key == key }) { return hit.offsets }
        let line = CTLineCreateWithAttributedString(NSAttributedString(string: text, attributes: [.font: font]))
        var result: [CGFloat] = [0]
        result.reserveCapacity(text.count + 1)
        var utf16 = 0
        for character in text {
            utf16 += character.utf16.count
            result.append(max(CTLineGetOffsetForStringIndex(line, utf16, nil), result[result.count - 1]))
        }
        offsetsCache.insert((key, result), at: 0)
        if offsetsCache.count > 2 { offsetsCache.removeLast() }
        return result
    }

    private struct OffsetsKey: Equatable {
        var text: String
        var font: String
        var size: CGFloat
    }

    /// 最近量过的两份（0.99 复审 #302）：抽屉开着时，对方输入框里打一个字、光标闪一下，框都要重画、重量一遍，
    /// 逐个字量大约是字数的平方，粘几千字进框以后会卡。两份是因为拼拼音时框里画的连着拼音，点按、菜单算的不连。
    private static var offsetsCache: [(key: OffsetsKey, offsets: [CGFloat])] = []

    static func ellipsisWidth(_ font: UIFont) -> CGFloat {
        ceil(("…" as NSString).size(withAttributes: [.font: font]).width)
    }

    /// 一行的排版：露出来的是哪一截、每个分界画在哪。框里照这一截画（前后放不下的画「…」），不交给 Text 自己省略：
    /// Text 自己省略时，光标挪到中间那截被省略掉就看不见；量的字宽和它画的差一点，露出来的就差一个字，点的位置偏一个字
    /// （bug #73 模拟器复测 12-15）。量的时候少算 slack 宽，免得画的时候 Text 又省略一次。
    struct Line: Equatable {
        /// 每个字的分界离行首多远（offsets 量的）。
        let offsets: [CGFloat]
        /// 光标图插在第几个字后面；nil 是没画光标（没在框里打字、全选着）。
        let caretImage: Int?
        let caretWidth: CGFloat
        let ellipsis: CGFloat
        /// 露出来的第一个、最后一个分界。
        private(set) var start = 0
        private(set) var end: Int
        /// 开头省略了（前面画「…」）。
        var headCut: Bool { start > 0 }
        /// 末尾省略了（后面画「…」）。
        var tailCut: Bool { end < offsets.count - 1 }

        /// focus：一定要露出来的那个分界（光标；全选着是末尾）。放不下时按这个顺序挑：
        /// 末尾那截（前面「…」）露得出 focus 就用它，打字时光标在末尾、点了中间的字，框里不跳；
        /// 不然开头那截（后面「…」）；再不然中间一截，focus 靠右边，两头都是「…」。
        /// keep：点框之前露着的那截从哪起。从它起的那截还露得出 focus 就不换，点了中间的字框里不跳
        /// （模拟器复测 12-15：很长、两头都是「…」时点中间的字，原来每次重挑一截、光标放到右边，整段跳一下）；
        /// 只是那截已经到了末尾、前面还空得出地方时，换成末尾那截（删掉末尾的字时往前多露，不在右边留空）。
        init(offsets: [CGFloat], caretImage: Int?, caretWidth: CGFloat = 2, ellipsis: CGFloat, width: CGFloat,
             focus: Int, keep: Int? = nil, slack: CGFloat = 3) {
            let offsets = offsets.isEmpty ? [0] : offsets
            let count = offsets.count - 1
            let caret = caretImage.map { min(max($0, 0), count) }
            let focus = min(max(focus, 0), count)
            self.offsets = offsets
            self.caretImage = caret
            self.caretWidth = caretWidth
            self.ellipsis = ellipsis
            end = count
            let room = width - slack
            let plain = Self.plain(offsets, caretImage: caret, caretWidth: caretWidth)
            // 第 index 个分界右边（光标图正好在这里时连光标图）。
            let right: (Int) -> CGFloat = { index in plain(index) + (caret == index ? caretWidth : 0) }
            guard count > 0, right(count) > room else { return }
            // 从 from 起、到 to 为止的一截放不放得下（前后省略了就各画一个「…」）。
            let fits: (Int, Int) -> Bool = { from, to in
                (from > 0 ? ellipsis : 0) + right(to) - plain(from) + (to < count ? ellipsis : 0) <= room
            }
            let tail = (1...count).first { fits($0, count) }
            if let keep, keep <= focus, let kept = (focus...count).last(where: { fits(keep, $0) }),
               !(kept == count && (tail ?? keep) < keep) {
                start = keep
                end = kept
            } else if let tail, focus >= tail {
                start = tail
            } else if let head = (0...count).last(where: { right($0) + ellipsis <= room }), focus <= head {
                end = head
            } else {
                let first = (0...focus).first { ellipsis + right(focus) - plain($0) + ellipsis <= room } ?? focus
                start = first
                end = (focus...count).last { ellipsis + right($0) - plain(first) + ellipsis <= room } ?? focus
            }
        }

        private static func plain(_ offsets: [CGFloat], caretImage: Int?, caretWidth: CGFloat) -> (Int) -> CGFloat {
            { index in offsets[index] + (caretImage.map { index > $0 ? caretWidth : 0 } ?? 0) }
        }

        /// 第 index 个分界画在哪（省略掉的算到露出来的那一头）。
        func x(_ index: Int) -> CGFloat {
            let index = min(max(index, start), end)
            let plain = Self.plain(offsets, caretImage: caretImage, caretWidth: caretWidth)
            return (headCut ? ellipsis : 0) + plain(index) - plain(start)
        }

        /// 点在 x 处：离得最近的那个分界（点在「…」上算露出来的那一头）。
        func index(at x: CGFloat) -> Int {
            var best = start
            var distance = CGFloat.greatestFiniteMagnitude
            for index in start...end {
                let gap = abs(self.x(index) - x)
                if gap < distance {
                    best = index
                    distance = gap
                }
            }
            return best
        }

        /// 露出来的字（连前后的「…」）有多宽：全选时浅紫底的宽，菜单箭头对着它的中间。
        var drawnWidth: CGFloat {
            x(end) + (caretImage == end ? caretWidth : 0) + (tailCut ? ellipsis : 0)
        }

        /// 露出来的那一截。
        var window: Window { Window(start: start, end: end, count: offsets.count - 1) }

        /// 照这一截切字：from..<to 落在露出来的范围里的那段（前后的「…」另画）。
        func slice(_ characters: [Character], _ from: Int, _ to: Int) -> String {
            window.slice(characters, from, to)
        }
    }

    // MARK: 露出来的那一截

    /// 露出来的那一截（第 start 到第 end 个分界），前后省略了就各画一个「…」。
    struct Window: Equatable {
        var start: Int
        var end: Int
        var count: Int
        var headCut: Bool { start > 0 }
        var tailCut: Bool { end < count }

        /// from..<to 落在露出来的范围里的那段（前后的「…」另画）。
        func slice(_ characters: [Character], _ from: Int, _ to: Int) -> String {
            let lower = max(from, start), upper = min(to, end, characters.count)
            return lower < upper ? String(characters[lower..<upper]) : ""
        }

        /// 框里画的字：「…」、露出来的那截、「…」。
        func shown(_ characters: [Character]) -> String {
            (headCut ? "…" : "") + slice(characters, start, end) + (tailCut ? "…" : "")
        }

        /// 原文第 index 个分界在画的字里是第几个。
        func shownIndex(_ index: Int) -> Int { min(max(index, start), end) - start + (headCut ? 1 : 0) }

        /// 画的字里第 index 个分界是原文的第几个（点在「…」上算露出来的那一头）。
        func textIndex(shown index: Int) -> Int { min(max(index - (headCut ? 1 : 0) + start, start), end) }
    }

    // MARK: iPad 框里两行（PadAskArea）

    /// iPad 框里两行露哪一截（和一行的 Line 一样挑，见 Line.init 的说明），「放得下」按 TextKit 排成几行算，少算 slack 宽。
    /// 原来交给 Text 自己省略：光标在末尾时它画的是「第一行 + …末尾一截」，点了第二行的字就跳回开头两行、光标看不见，
    /// 点的位置也对不上（06 iPad 验证 12-15）。
    /// caret：打字时夹在 focus 处画的光标图有多大（nil 是没画），排的时候在那里垫一个一样大的占位，见 BoxCaret。
    static func boxWindow(_ characters: [Character], font: UIFont, width: CGFloat, lines: Int = 2,
                          focus: Int, caret: CGRect? = nil, keep: Int? = nil, slack: CGFloat = 3) -> Window {
        let count = characters.count
        let focus = min(max(focus, 0), count)
        let key = BoxKey(text: String(characters), font: font.fontName, size: font.pointSize, width: width, lines: lines,
                         focus: focus, caret: caret, keep: keep, slack: slack)
        if let cached = boxCache, cached.key == key { return cached.window }
        let room = width - slack
        let fits: (Int, Int) -> Bool = { from, to in
            let head = from > 0 ? "…" : ""
            let piece = head + String(characters[from..<to]) + (to < count ? "…" : "")
            // 光标在这一截里才垫占位；排到 lines + 1 行就够判断，长字不整段排（0.99 复审 #303）。
            let mark: BoxCaret? = caret.flatMap { bounds in
                from <= focus && focus <= to ? BoxCaret(at: head.count + focus - from, bounds: bounds) : nil
            }
            return lineCount(piece, font: font, width: room, caret: mark, maxLines: lines + 1) <= lines
        }
        var window = Window(start: 0, end: count, count: count)
        if count > 0, !fits(0, count) {
            let tail = firstTrue(1...count) { fits($0, count) }
            if let keep, keep <= focus, let kept = lastEnd(from: focus, count: count, { fits(keep, $0) }),
               !(kept == count && (tail ?? keep) < keep) {
                window = Window(start: keep, end: kept, count: count)
            } else if let tail, focus >= tail {
                window.start = tail
            } else if let head = lastEnd(from: 0, count: count, { fits(0, $0) }), focus <= head {
                window.end = head
            } else {
                let first = firstTrue(0...focus) { fits($0, focus) } ?? focus
                window = Window(start: first, end: lastEnd(from: focus, count: count) { fits(first, $0) } ?? focus, count: count)
            }
        }
        boxCache = (key, window)
        return window
    }

    /// 从 lower 到 count 里，ok 的最后一个。到 count（末尾）时后面不画「…」，比差一两个字、带「…」的还容易放下，
    /// 不是先真后假，二分会跳过它：先单独试 count，再在 lower...count−1 里二分（0.99 复审 #303）。
    static func lastEnd(from lower: Int, count: Int, _ ok: (Int) -> Bool) -> Int? {
        if ok(count) { return count }
        return lower < count ? lastTrue(lower...(count - 1), ok) : nil
    }

    private struct BoxKey: Equatable {
        var text: String
        var font: String
        var size: CGFloat
        var width: CGFloat
        var lines: Int
        var focus: Int
        var caret: CGRect?
        var keep: Int?
        var slack: CGFloat
    }

    /// 两行框里打字时夹在字中间画的光标图（2pt 宽，AskField 照 Text(Image) 画）。SwiftUI 排字时它占着宽，第一行差不到
    /// 2pt 就满时会把行尾的字挤到第二行；排字算点在哪、箭头对哪、放不放得下时在同一处垫一个一样大的占位，和画的对上
    /// （0.99 复审 #303 AJ1：原来不垫，点第二行落点偏右一个字）。at：插在（画的字里）第几个字后面；bounds：照画的大小、
    /// 往下挪多少（和 baselineOffset 一样）。
    struct BoxCaret: Equatable {
        var at: Int
        var bounds: CGRect
    }

    /// 上一次算的那截：框里的光标每 0.5 秒闪一次就重画一次，字和光标没变就不再排。
    private static var boxCache: (key: BoxKey, window: Window)?

    /// 排成几行（宽 width，不限高；maxLines 大于 0 时最多排这么多行）。caret：在那里垫光标图的占位。
    static func lineCount(_ text: String, font: UIFont, width: CGFloat, caret: BoxCaret? = nil, maxLines: Int = 0) -> Int {
        guard !text.isEmpty else { return 0 }
        return BoxedLayout(text: text, font: font, width: max(width, 1), caret: caret, maxLines: maxLines).lines.count
    }

    /// range 里 ok 先假后真：第一个真的。
    private static func firstTrue(_ range: ClosedRange<Int>, _ ok: (Int) -> Bool) -> Int? {
        var low = range.lowerBound, high = range.upperBound
        guard ok(high) else { return nil }
        while low < high {
            let mid = (low + high) / 2
            if ok(mid) { high = mid } else { low = mid + 1 }
        }
        return low
    }

    /// range 里 ok 先真后假：最后一个真的。
    private static func lastTrue(_ range: ClosedRange<Int>, _ ok: (Int) -> Bool) -> Int? {
        var low = range.lowerBound, high = range.upperBound
        guard ok(low) else { return nil }
        while low < high {
            let mid = (low + high + 1) / 2
            if ok(mid) { low = mid } else { high = mid - 1 }
        }
        return low
    }

    /// 两行的框：点在 point 处是画的字（shown，连「…」）里的第几个分界。point 在字上面、下面时按第一行、最后一行算。
    /// caret：打字时画着的光标图（见 BoxCaret），点在它上面算光标那个分界。
    static func boxedIndex(at point: CGPoint, shown: String, font: UIFont, width: CGFloat, caret: BoxCaret? = nil) -> Int {
        guard !shown.isEmpty, width > 0 else { return 0 }
        let layout = BoxedLayout(text: shown, font: font, width: width, caret: caret)
        var point = point
        if let last = layout.lines.last { point.y = min(max(point.y, 0), last.maxY - 1) }
        var fraction: CGFloat = 0
        let glyph = layout.manager.glyphIndex(for: point, in: layout.container, fractionOfDistanceThroughGlyph: &fraction)
        let range = layout.manager.characterRange(forGlyphRange: NSRange(location: glyph, length: 1), actualGlyphRange: nil)
        return characterIndex(utf16: layout.textUTF16(fraction > 0.5 ? NSMaxRange(range) : range.location), in: shown)
    }

    /// 两行的框：画的字里第 index 个分界（光标）画在哪一横坐标。
    /// - 画着光标图（caret，打字时）、index 就是它：光标图的中间。
    /// - 不然画在前一个字后面：正好在换行处时在上一行行尾，不在下一行开头（06 iPad 验证 12-15：菜单箭头原来指到了第二行开头）。
    static func boxedX(_ index: Int, shown: String, font: UIFont, width: CGFloat, caret: BoxCaret? = nil) -> CGFloat {
        guard !shown.isEmpty, width > 0 else { return 0 }
        let layout = BoxedLayout(text: shown, font: font, width: width, caret: caret)
        let manager = layout.manager
        if let caret, caret.at == index, let mark = layout.caretUTF16 {
            let glyphs = manager.glyphRange(forCharacterRange: NSRange(location: mark, length: 1), actualCharacterRange: nil)
            return manager.boundingRect(forGlyphRange: glyphs, in: layout.container).midX
        }
        guard index > 0 else { return 0 }
        let utf16 = layout.storageUTF16(min(utf16Offset(of: index, in: shown), (shown as NSString).length))
        let before = (layout.storage.string as NSString).rangeOfComposedCharacterSequence(at: utf16 - 1)
        let glyphs = manager.glyphRange(forCharacterRange: before, actualCharacterRange: nil)
        return manager.boundingRect(forGlyphRange: glyphs, in: layout.container).maxX
    }

    private struct BoxedLayout {
        let storage: NSTextStorage
        let manager = NSLayoutManager()
        let container: NSTextContainer
        var lines: [CGRect] = []
        /// 光标图的占位在排的字里的 UTF-16 位置（没垫是 nil）。
        let caretUTF16: Int?

        init(text: String, font: UIFont, width: CGFloat, caret: BoxCaret? = nil, maxLines: Int = 0) {
            let string = NSMutableAttributedString(string: text, attributes: [.font: font])
            if let caret {
                let attachment = NSTextAttachment()
                attachment.bounds = caret.bounds
                let mark = NSMutableAttributedString(attachment: attachment)
                mark.addAttribute(.font, value: font, range: NSRange(location: 0, length: mark.length))
                let at = min(utf16Offset(of: caret.at, in: text), string.length)
                string.insert(mark, at: at)
                caretUTF16 = at
            } else {
                caretUTF16 = nil
            }
            storage = NSTextStorage(attributedString: string)
            container = NSTextContainer(size: CGSize(width: width, height: .greatestFiniteMagnitude))
            container.lineFragmentPadding = 0
            container.maximumNumberOfLines = max(maxLines, 0)
            manager.addTextContainer(container)
            storage.addLayoutManager(manager)
            manager.ensureLayout(for: container)
            var lines: [CGRect] = []
            manager.enumerateLineFragments(forGlyphRange: manager.glyphRange(for: container)) { rect, _, _, _, _ in
                lines.append(rect)
            }
            self.lines = lines
        }

        /// 原文（不连占位）的 UTF-16 位置在排的字里是第几个：占位前面的不变，后面的加 1。
        func storageUTF16(_ offset: Int) -> Int {
            guard let mark = caretUTF16, offset > mark else { return offset }
            return offset + 1
        }

        /// 排的字里的 UTF-16 位置换回原文：占位后面的减 1，占位本身两边都算光标那个分界。
        func textUTF16(_ offset: Int) -> Int {
            guard let mark = caretUTF16, offset > mark else { return offset }
            return offset - 1
        }
    }

    /// UTF-16 位置换成第几个字后面（落在一个字中间时算到这个字前面）。
    static func characterIndex(utf16 offset: Int, in text: String) -> Int {
        var utf16 = 0
        var index = 0
        for character in text {
            let next = utf16 + character.utf16.count
            if next > offset { return index }
            utf16 = next
            index += 1
        }
        return index
    }

    static func utf16Offset(of index: Int, in text: String) -> Int {
        text.prefix(max(index, 0)).utf16.count
    }

    // MARK: 菜单弹在哪

    /// 菜单（size 连上面的小箭头）的框，箭头尖在菜单里的横坐标。keyboard：整个键盘的大小；margin：离键盘左右边至少留多少。
    /// 弹在识意框下面：菜单顶 = 框底 + 10，箭头尖离框约 2（AF1）。水平对着箭头，靠边时往里挪，箭头还对着字
    /// （CardEditMenu 里箭头离两端至少 19）。下面放不下（横屏九宫格的识意框就在按键最底下）：贴着那一行字下面，再不够往上收。
    static func menuFrame(_ source: AskMenuSource, size: CGSize, keyboard: CGSize, margin: CGFloat) -> (frame: CGRect, arrowX: CGFloat) {
        let x = min(max(source.anchorX - size.width / 2, margin), max(margin, keyboard.width - margin - size.width))
        var y = source.field.maxY + 2
        if y + size.height > keyboard.height - 2 {
            y = max(min(source.line.maxY + 3, keyboard.height - 2 - size.height), 0)
        }
        return (CGRect(origin: CGPoint(x: x, y: y), size: size), source.anchorX - x)
    }
}

/// 识意框的菜单从哪里弹（都是键盘坐标，KeyboardView 的 "keyboard"）：识意框、框里那一行字、箭头对着的横坐标。
/// AskField 菜单开着时交上来，KeyboardView 盖在整个键盘最上面画（不被卡片边框、按键、横屏九宫格两边压住）。
struct AskMenuSource: Equatable {
    var field: CGRect
    var line: CGRect
    var anchorX: CGFloat
}
