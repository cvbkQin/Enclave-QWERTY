import SwiftUI

// 拼音显示在侧边（F12，功能对照表「拼音显示：上方一行 / 侧边两种模式」）：
// 九宫格打字时左列上三格合成一格拼音列（展开候选时拉长到 4 行），读法多时在列里上下滑；
// 全键盘候选栏最左边一颗拼音键，点开弹出切法和纠正读法。

/// 侧边拼音列 / 拼音键下拉框里的一项。
struct SidePinyinItem: Identifiable, Equatable {
    enum Action: Equatable {
        case reading(String)
        case syllable(String)
        case segmentation(String)
        case unselectWord
    }

    var id: String
    var text: String
    var marked: Set<Int> = []
    var action: Action
    /// 纠正读法：和后面的读法之间画一条细线。
    var corrected = false
    /// 分段选过的词：紫色字。
    var word = false
}

extension KeyboardModel {
    /// 九宫格侧边拼音列的各项：分段选过的词（点了退回）、纠正读法、第一个没定的字的读法和单个字母。
    var sidePinyinItems: [SidePinyinItem] {
        guard showsNineKey, isComposing else { return [] }
        var items: [SidePinyinItem] = []
        let words = selectedWords
        if !words.isEmpty {
            items.append(SidePinyinItem(id: "word", text: words, action: .unselectWord, word: true))
        }
        if let reading = correctedReading {
            items.append(SidePinyinItem(id: "reading", text: reading.text, marked: reading.marked,
                                        action: .reading(reading.text), corrected: true))
        }
        for syllable in pinyinOptions {
            items.append(SidePinyinItem(id: "s." + syllable, text: syllable, action: .syllable(syllable)))
        }
        return items
    }

    /// 全键盘拼音键：现在的切法；切法只有一种、也没有纠正读法时不显示这颗键。
    /// 输入框不认标记文字时（NM2）拼音只在这里显示，所以一直显示，没有切法可选就用整串拼音。
    var pinyinKeyTitle: String? {
        guard pinyinSide, !showsNineKey, isComposing, chineseMode else { return nil }
        let segmentations = pinyinSegmentations
        if let query = parallelParts { return "u" + query.raw }
        if offFieldPinyin != nil { return segmentations.first ?? correctedReading?.text ?? composition }
        guard segmentations.count > 1 || correctedReading != nil else { return nil }
        return segmentations.first ?? correctedReading?.text
    }

    /// 输入框不认标记文字（inlinePinyinOff，亚朵姓名框）时整串拼音只在键盘上显示（NM1、NM2）：
    /// 拼音在上方一行时放在拼音行最左边，侧边九宫格放在候选栏最左边，侧边全键盘就是拼音键本身。普通输入框是 nil。
    var offFieldPinyin: String? {
        guard inlinePinyinOff, target == .host, isComposing, !composition.isEmpty else { return nil }
        // 九宫格和输入框里一样只写按了的键，回车上屏的也是它（bug #60）。
        return showsNineKey ? nineKeyTypedSpelling : composition
    }

    /// 拼音键能不能点开：有切法可选或有纠正读法。
    var pinyinKeyOpens: Bool { parallelParts != nil || pinyinSegmentations.count > 1 || correctedReading != nil }

    /// 纠正读法右边的灰字：改了哪个字母（「按错 u → o」）。
    var correctionNote: String? {
        guard let correction = engine.pendingCorrection else { return nil }
        let typed = Array(correction.typed), fixed = Array(correction.corrected)
        if typed.count == fixed.count {
            let diffs = zip(typed, fixed).filter { $0.0 != $0.1 }
            if diffs.count == 1, let diff = diffs.first {
                return L("按错 \(diff.0) → \(diff.1)", "Typo \(diff.0) → \(diff.1)", "打ち間違い \(diff.0) → \(diff.1)")
            }
            if diffs.count == 2 { return L("按反了", "Swapped", "順番違い") }
        } else if typed.count < fixed.count {
            return L("漏打一个字母", "Missed a letter", "1 文字抜け")
        } else {
            return L("多打一个字母", "Extra letter", "1 文字多い")
        }
        return L("纠正拼写", "Corrected", "修正")
    }

    func performSidePinyin(_ action: SidePinyinItem.Action) {
        switch action {
        case .reading(let text): chooseCorrectedReading(text)
        case .syllable(let syllable): choosePinyin(syllable)
        case .segmentation(let segmentation): chooseSegmentation(segmentation)
        case .unselectWord: unselectLastWord()
        }
        closePinyinPickers()
    }
}

enum SidePinyinStyle {
    static func dynamic(_ light: UInt32, _ dark: UInt32) -> Color {
        func color(_ hex: UInt32) -> UIColor {
            UIColor(red: CGFloat(hex >> 16 & 0xFF) / 255, green: CGFloat(hex >> 8 & 0xFF) / 255, blue: CGFloat(hex & 0xFF) / 255, alpha: 1)
        }
        return Color(UIColor { $0.userInterfaceStyle == .dark ? color(dark) : color(light) })
    }
    /// 第一项 / 选中项：浅紫底 + 主色字。
    static let firstFill = dynamic(0xE4E0FC, 0x2E2766)
    static let mainText = dynamic(0x5B4BE8, 0xB4A9FF)
    static let divider = dynamic(0xE2E2E7, 0x3A3A3C)
    static let hint = dynamic(0x8E8E93, 0x8E8E93)
    static let cellHeight: CGFloat = 38
    /// 拼音键下拉框：浅色白底；深色 #5C5C60，比键盘底色和按键（#474749）都亮一档，盖在按键上也分得清，尖角也看得见。
    static let popoverFill = dynamic(0xFFFFFF, 0x5C5C60)
    static let popoverStroke = Color(UIColor { $0.userInterfaceStyle == .dark ? UIColor(white: 1, alpha: 0.12) : .clear })
}

/// 一项的字：改过的字母浅紫底主色字（同拼音行）。
private struct SidePinyinLabel: View {
    let item: SidePinyinItem
    var size: CGFloat = 17
    var emphasized = false

    var body: some View {
        var runs: [(text: String, marked: Bool)] = []
        for (offset, char) in item.text.enumerated() {
            let isMarked = item.marked.contains(offset)
            if let last = runs.last, last.marked == isMarked {
                runs[runs.count - 1].text.append(char)
            } else {
                runs.append((String(char), isMarked))
            }
        }
        return HStack(spacing: 0) {
            ForEach(Array(runs.enumerated()), id: \.offset) { _, run in
                Text(run.text)
                    .font(.system(size: size, weight: emphasized || item.word ? .semibold : .regular))
                    .foregroundStyle(run.marked || emphasized || item.word ? SidePinyinStyle.mainText : Color.primary)
                    .background(run.marked ? RoundedRectangle(cornerRadius: 4, style: .continuous)
                        .fill(PinyinRow.markedFill).padding(.horizontal, -1) : nil)
            }
        }
        .lineLimit(1)
        .minimumScaleFactor(0.6)
        .truncationMode(.head)
    }
}

/// 九宫格侧边拼音列：竖着排，每项高 38；第一项浅紫底；放不下时上下滑，底部渐隐。
struct SidePinyinColumn: View {
    @ObservedObject var model: KeyboardModel
    let frame: CGRect

    var body: some View {
        let items = model.sidePinyinItems
        let overflow = CGFloat(items.count) * SidePinyinStyle.cellHeight > frame.height - KeyboardMetrics.nineKeyInsetY * 2
        ScrollView(.vertical, showsIndicators: false) {
            LazyVStack(spacing: 0) {
                ForEach(Array(items.enumerated()), id: \.element.id) { index, item in
                    // 用点按手势、不用 Button：上下滑列表时 Button 在键盘里偶尔把松手算成点了一项（模拟器上滑动把 yu 换成了 zuo）。
                    SidePinyinLabel(item: item, emphasized: index == 0 && !item.word)
                        .padding(.horizontal, 4)
                        .frame(maxWidth: .infinity, minHeight: SidePinyinStyle.cellHeight)
                        .background(index == 0 && !item.word ? SidePinyinStyle.firstFill : Color.clear)
                        .contentShape(Rectangle())
                        .onTapGesture { model.performSidePinyin(item.action) }
                    if item.corrected || item.word {
                        Rectangle().fill(SidePinyinStyle.divider).frame(height: 1).padding(.horizontal, 12)
                    }
                }
                if overflow { Color.clear.frame(height: 30) }
            }
        }
        .hidingScrollEdgeEffect()
        // 放不下时在列里上下滑，底部 30 渐隐到按键色（10:19 版去掉 ⌄ 和拼音格子）。
        .overlay(alignment: .bottom) {
            if overflow {
                LinearGradient(colors: [KeyStyle.charKey.opacity(0), KeyStyle.charKey], startPoint: .top, endPoint: .bottom)
                    .frame(height: 30)
                    .allowsHitTesting(false)
            }
        }
        .background(RoundedRectangle(cornerRadius: KeyStyle.cornerRadius, style: .continuous).fill(KeyStyle.charKey))
        .clipShape(RoundedRectangle(cornerRadius: KeyStyle.cornerRadius, style: .continuous))
        .padding(.horizontal, KeyboardMetrics.nineKeyInsetX)
        .padding(.vertical, KeyboardMetrics.nineKeyInsetY)
        .frame(width: frame.width, height: frame.height)
        .offset(x: frame.minX, y: frame.minY)
    }
}

/// 全键盘侧边模式：候选栏最左边的拼音键，高 32、圆角 9；打开弹框时浅紫底主色字。
struct PinyinKey: View {
    @ObservedObject var model: KeyboardModel
    let title: String

    var body: some View {
        let open = model.pinyinPopoverOpen
        // 输入框不认标记文字（NM2）：去掉灰底，改成次要色 + 下划线的文字；点开照旧选切法。
        let plain = model.offFieldPinyin != nil
        let opens = model.pinyinKeyOpens
        // 双拼没有别的切法：点一下上屏全拼（双拼调研 P1）。
        Button {
            if opens { model.pinyinPopoverOpen.toggle() } else if model.canCommitFullPinyin { model.commitFullPinyin() }
        } label: {
            HStack(spacing: 3) {
                if plain && !open {
                    OffFieldPinyinText(text: title, size: 16)
                } else {
                    Text(title).font(.system(size: 16, weight: open ? .semibold : .regular))
                        .foregroundStyle(open ? SidePinyinStyle.mainText : Color.primary)
                        .lineLimit(1)
                }
                if opens {
                    Image(systemName: "chevron.down").font(.system(size: 12))
                        .foregroundStyle(open ? SidePinyinStyle.mainText : SidePinyinStyle.hint)
                }
            }
            .padding(.horizontal, 10)
            .frame(height: 32)
            .background(RoundedRectangle(cornerRadius: 9, style: .continuous)
                .fill(open ? SidePinyinStyle.firstFill : plain ? Color.clear : KeyStyle.charKey))
            .contentShape(Rectangle())
        }
        .buttonStyle(KeyPressStyle())
        // 和按键左边对齐（7），白底块不顶到键盘左上圆角外。
        .padding(.leading, KeyboardMetrics.nineSideMargin)
        .padding(.trailing, 6)
        .frame(maxWidth: 150)
        .fixedSize(horizontal: true, vertical: false)
    }
}

/// 拼音键弹框：「切法」列出所有切法（现在的 ✓），有纠正读法时再一组「纠正」，右边灰字写改了哪个字母。宽 230、圆角 13、每项高 38。
struct PinyinKeyPopover: View {
    @ObservedObject var model: KeyboardModel

    static let width: CGFloat = 230

    var body: some View {
        let segmentations = model.pinyinSegmentations
        let reading = model.correctedReading
        VStack(alignment: .leading, spacing: 0) {
            if let query = model.parallelParts {
                PartsEntry(model: model, revision: query.revision).padding(.horizontal, 8)
            }
            if !segmentations.isEmpty {
                header(L("切法", "Splits", "区切り"))
                ForEach(Array(segmentations.enumerated()), id: \.element) { index, option in
                    row(SidePinyinItem(id: option, text: option, action: .segmentation(option)), selected: index == 0, note: nil)
                }
            }
            if let reading {
                header(L("纠正", "Correction", "修正"))
                row(SidePinyinItem(id: "reading", text: reading.text, marked: reading.marked, action: .reading(reading.text)),
                    selected: false, note: model.correctionNote)
            }
        }
        .padding(6)
        .frame(width: Self.width, alignment: .leading)
        .background(RoundedRectangle(cornerRadius: 13, style: .continuous).fill(SidePinyinStyle.popoverFill)
            .shadow(color: Color(red: 30 / 255, green: 40 / 255, blue: 80 / 255).opacity(0.18), radius: 12, y: 6))
        // 深色下和键盘底色太接近：加一圈细边。
        .overlay(RoundedRectangle(cornerRadius: 13, style: .continuous).strokeBorder(SidePinyinStyle.popoverStroke, lineWidth: 0.5))
        // 顶上的小尖角对着拼音键。
        .overlay(alignment: .topLeading) {
            PopoverPointer().fill(SidePinyinStyle.popoverFill).frame(width: 16, height: 8).offset(x: 30, y: -8)
        }
    }

    private func header(_ text: String) -> some View {
        Text(text).font(.system(size: 12)).foregroundStyle(SidePinyinStyle.hint)
            .padding(.horizontal, 10)
            .frame(height: 24, alignment: .bottomLeading)
    }

    private func row(_ item: SidePinyinItem, selected: Bool, note: String?) -> some View {
        Button { model.performSidePinyin(item.action) } label: {
            HStack {
                SidePinyinLabel(item: item, emphasized: selected)
                Spacer(minLength: 8)
                if let note { Text(note).font(.system(size: 12)).foregroundStyle(SidePinyinStyle.hint) }
                if selected { Image(systemName: "checkmark").font(.system(size: 14, weight: .semibold)).foregroundStyle(SidePinyinStyle.mainText) }
            }
            .padding(.horizontal, 10)
            .frame(height: 38)
            .background(RoundedRectangle(cornerRadius: 9, style: .continuous).fill(selected ? SidePinyinStyle.firstFill : Color.clear))
            .contentShape(Rectangle())
        }
        .buttonStyle(KeyPressStyle())
    }
}

/// 弹框顶上朝上的小尖角。
private struct PopoverPointer: Shape {
    func path(in rect: CGRect) -> Path {
        var path = Path()
        path.move(to: CGPoint(x: rect.minX, y: rect.maxY))
        path.addLine(to: CGPoint(x: rect.midX, y: rect.minY))
        path.addLine(to: CGPoint(x: rect.maxX, y: rect.maxY))
        path.closeSubpath()
        return path
    }
}

/// 输入框不认标记文字时显示在键盘上的整串拼音（NM1、NM2）：次要色、同色下划线，像输入框里正在拼的拼音。不能点。
struct OffFieldPinyinText: View {
    let text: String
    var size: CGFloat = 17

    var body: some View {
        Text(text)
            .font(.system(size: size))
            .foregroundStyle(Color.secondary)
            .lineLimit(1)
            .truncationMode(.head)
            .overlay(alignment: .bottom) {
                Rectangle().fill(Color.secondary).frame(height: 1).offset(y: 1)
            }
            .accessibilityLabel(text)
    }
}
