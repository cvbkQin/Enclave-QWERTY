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
        let line = CTLineCreateWithAttributedString(NSAttributedString(string: text, attributes: [.font: font]))
        var result: [CGFloat] = [0]
        result.reserveCapacity(text.count + 1)
        var utf16 = 0
        for character in text {
            utf16 += character.utf16.count
            result.append(max(CTLineGetOffsetForStringIndex(line, utf16, nil), result[result.count - 1]))
        }
        return result
    }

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

        /// 照这一截切字：from..<to 落在露出来的范围里的那段（前后的「…」另画）。
        func slice(_ characters: [Character], _ from: Int, _ to: Int) -> String {
            let lower = max(from, start), upper = min(to, end, characters.count)
            return lower < upper ? String(characters[lower..<upper]) : ""
        }
    }

    // MARK: iPad 框里两行（PadAskArea）

    /// 两行的框：点在 point 处是第几个字后面。写满两行以后照框里的画法估：光标在末尾时露出来的是最后两行，不然是头两行。
    static func boxedIndex(at point: CGPoint, text: String, font: UIFont, width: CGFloat, head: Bool) -> Int {
        guard !text.isEmpty, width > 0 else { return 0 }
        let layout = BoxedLayout(text: text, font: font, width: width)
        var point = point
        if head, layout.lines.count > 2 { point.y += layout.lines[layout.lines.count - 2].minY }
        if let last = layout.lines.last { point.y = min(max(point.y, 0), last.maxY - 1) }
        var fraction: CGFloat = 0
        let glyph = layout.manager.glyphIndex(for: point, in: layout.container, fractionOfDistanceThroughGlyph: &fraction)
        let range = layout.manager.characterRange(forGlyphRange: NSRange(location: glyph, length: 1), actualGlyphRange: nil)
        return characterIndex(utf16: fraction > 0.5 ? NSMaxRange(range) : range.location, in: text)
    }

    /// 两行的框：第 index 个字后面（光标）画在哪一横坐标。
    static func boxedX(_ index: Int, text: String, font: UIFont, width: CGFloat, head: Bool) -> CGFloat {
        guard !text.isEmpty, width > 0 else { return 0 }
        let layout = BoxedLayout(text: text, font: font, width: width)
        let utf16 = utf16Offset(of: index, in: text)
        let manager = layout.manager
        if utf16 >= (text as NSString).length {
            let glyph = max(manager.numberOfGlyphs - 1, 0)
            return manager.boundingRect(forGlyphRange: NSRange(location: glyph, length: 1), in: layout.container).maxX
        }
        let glyph = manager.glyphIndexForCharacter(at: utf16)
        return manager.boundingRect(forGlyphRange: NSRange(location: glyph, length: 1), in: layout.container).minX
    }

    private struct BoxedLayout {
        let storage: NSTextStorage
        let manager = NSLayoutManager()
        let container: NSTextContainer
        var lines: [CGRect] = []

        init(text: String, font: UIFont, width: CGFloat) {
            storage = NSTextStorage(string: text, attributes: [.font: font])
            container = NSTextContainer(size: CGSize(width: width, height: .greatestFiniteMagnitude))
            container.lineFragmentPadding = 0
            manager.addTextContainer(container)
            storage.addLayoutManager(manager)
            manager.ensureLayout(for: container)
            var lines: [CGRect] = []
            manager.enumerateLineFragments(forGlyphRange: manager.glyphRange(for: container)) { rect, _, _, _, _ in
                lines.append(rect)
            }
            self.lines = lines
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
