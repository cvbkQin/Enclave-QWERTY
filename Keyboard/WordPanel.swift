import NaturalLanguage
import SwiftUI

/// 分词面板拆出来的一块：词或标点，按原文顺序。
struct WordToken: Identifiable, Equatable {
    let id: Int
    let text: String
    let punctuation: Bool
    /// 拉丁字母的词：拼起来时和前一个英文词之间加空格。
    let latin: Bool

    /// 用系统分词（NLTokenizer）拆，英文按词；词和词中间的标点各成一块，空白丢掉。
    static func split(_ text: String) -> [WordToken] {
        let tokenizer = NLTokenizer(unit: .word)
        tokenizer.string = text
        var pieces: [(String, Bool)] = []
        var cursor = text.startIndex
        func addGap(_ gap: Substring) {
            for char in gap where !char.isWhitespace { pieces.append((String(char), true)) }
        }
        tokenizer.enumerateTokens(in: text.startIndex..<text.endIndex) { range, _ in
            addGap(text[cursor..<range.lowerBound])
            pieces.append((String(text[range]), false))
            cursor = range.upperBound
            return true
        }
        addGap(text[cursor...])
        return pieces.enumerated().map { index, piece in
            WordToken(id: index, text: piece.0, punctuation: piece.1,
                      latin: !piece.1 && piece.0.unicodeScalars.contains { $0.isASCII && CharacterSet.letters.contains($0) })
        }
    }

    /// 按原顺序拼起来，中间不加空格，两个英文词之间加一个空格。
    static func join(_ tokens: [WordToken]) -> String {
        var out = ""
        var previousLatin = false
        for token in tokens {
            if token.latin && previousLatin { out += " " }
            out += token.text
            previousLatin = token.latin
        }
        return out
    }
}

/// 分词面板怎么收起（02 大爆炸过渡，design/bigbang-anim/说明.md）：点 × 直接收；点「插入」选中的词先往上飞走；
/// 点「复制」选中的词先放大一下。「插入/复制后关闭」关着时面板不收，不走这里。
enum WordPanelExit: Equatable {
    case close, insert, copy

    /// 先做的那一步做多久再开始收起（飞走 0.12 秒后、放大 0.10 秒后）。
    /// 点 × 也等 0.03 秒：点的那一下先把按键放回来（透明、不带动画），开始收时按键再往回淡；
    /// 两步要分在两次提交里，否则放回来的按键也跟着那次动画淡入，叠成两层淡入，回来得慢。
    var lead: TimeInterval {
        switch self {
        case .close: return 0.03
        case .insert: return 0.12
        case .copy: return 0.10
        }
    }
}

/// 大爆炸（分词面板）开收的节奏（02 定稿，cvbk 12-14「交付」；润色、问答、帮回、识意的结果卡都一样）。
/// 整套 0.35 秒内，打开后马上能点词。系统开了「减弱动态效果」：面板和按键只交叉淡入淡出 0.15 秒。
enum WordPanelMotion {
    /// 面板底和边框从上往下拉开、往上卷回去：和点候选栏箭头展开整页候选一样（CandidateReveal）。
    static let reveal = Animation.spring(response: 0.26, dampingFraction: 0.92)
    /// 减弱动态效果时面板、按键的交叉淡入淡出。
    static let fade = Animation.linear(duration: 0.15)
    /// 打开：按键 0.22 秒淡出、缩到 0.94 倍（锚点上边中间），easeIn 慢起步：面板从上往下拉开，盖到之前下面几排还看得见，
    /// 空格那排不露底色（原来 0.12 秒 easeOut，按键淡完面板还没拉到最下排，空了约 0.1 秒；02 12-15 改）。
    static let keysOut = Animation.easeIn(duration: 0.22)
    /// 打开后多久不再画按键（openWordPanel）：比淡出长出一截，留出建面板那一帧的延迟。
    static let keysParkDelay: TimeInterval = 0.5
    /// 收起：按键从 0.94 倍、透明回到原样 0.18 秒，和内容淡出同时开始（比面板卷回去早 0.04 秒，先在面板底下淡），
    /// 面板卷到哪、露出来的按键已经回来大半，两者叠着走，不出现空白。02 稿是比面板晚 0.06 秒，
    /// 模拟器上面板卷得快，离开最下排后空了约 0.08 秒，所以提前（0.99 复审 AH1 复查）。
    static let keysBack = Animation.easeOut(duration: 0.18)
    static let keysScale: CGFloat = 0.94
    /// 打开：提示行、底栏晚 0.10 秒淡入 0.15 秒。
    static let chromeIn = Animation.linear(duration: 0.15).delay(0.10)
    /// 收起：提示行、底栏、词块 0.12 秒淡出。
    static let contentOut: TimeInterval = 0.12
    /// 长按成立时结果卡正文后面闪一下功能色底：0 → 22% → 0，0.1 秒升、0.25 秒落。
    static let flashUp = Animation.easeOut(duration: 0.1)
    static let flashDown = Animation.easeOut(duration: 0.25)
    static let flashPeak: TimeInterval = 0.1
    static let flashOpacity = 0.22
}

/// 长按结果卡打开的分词面板（BB1–BB5）：盖住按键区，直角框里是提示行、词块、底栏。
/// 词块区是 UIKit 自己滚动（WordGridView），划选和点选也在那边判定，SwiftUI 这里只管选了哪些。
struct WordPanel: View {
    @ObservedObject var model: KeyboardModel
    @State private var tokens: [WordToken] = []
    @State private var selected: Set<Int> = []
    /// 「插入/复制后关闭」（BT1），默认开，键盘和 App 共用。
    @AppStorage("pick.autoClose", store: SharedStorage.defaults) private var autoClose = true
    /// 开关关着时插入、复制后左上角的「已插入 / 已复制 N 个」，1.5 秒后换回提示。
    @State private var doneNote: String?
    @State private var doneToken = 0
    /// 提示行、底栏：打开动画时晚 0.10 秒淡入（02 大爆炸过渡），减弱动态效果时一开始就在。
    @State private var chromeShown: Bool
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    /// 这块面板是第几次打开的（KeyboardModel.wordPanelGeneration，也是它在 KeysView 里的 .id）。收起途中又打开了新的一块时，
    /// 这块还在往上卷、照样收到状态更新，可开收的状态已经是新那块的了：当它一直在收，提示行、底栏、词块不再亮回来，也不接触摸
    /// （bug #68 复查：插入后马上重开，旧面板顶上闪一下「已选 22 个」）。
    private let generation: Int
    private var stale: Bool { model.wordPanelGeneration != generation }
    private var collapsing: Bool { model.wordPanelCollapsing || stale }
    private var leaving: WordPanelExit? { stale ? .close : model.wordPanelLeaving }

    init(model: KeyboardModel) {
        _model = ObservedObject(wrappedValue: model)
        _chromeShown = State(initialValue: !model.wordPanelPopIn)
        generation = model.wordPanelGeneration
    }

    /// 收起时提示行、底栏淡掉（减弱动态效果时整块面板一起淡，不另外淡）。
    private var chromeOpacity: Double {
        chromeShown && !(collapsing && !reduceMotion) ? 1 : 0
    }

    var body: some View {
        VStack(spacing: 8) {
            hintRow
                .opacity(chromeOpacity)
                .animation(.linear(duration: WordPanelMotion.contentOut), value: collapsing)
            WordGrid(tokens: tokens, selected: $selected, haptics: model.settings.keyHaptics && model.hasFullAccess,
                     popIn: model.wordPanelPopIn, leaving: leaving, collapsing: collapsing)
            bottomBar
                .opacity(chromeOpacity)
                .animation(.linear(duration: WordPanelMotion.contentOut), value: collapsing)
        }
        .padding(8)
        .background(Rectangle().fill(Brand.wordPanelFill))
        .overlay(Rectangle().strokeBorder(Brand.wordPanelStroke, lineWidth: 1))
        .allowsHitTesting(!stale)
        .onAppear {
            tokens = WordToken.split(model.wordPanelText)
            if !chromeShown { withAnimation(WordPanelMotion.chromeIn) { chromeShown = true } }
        }
    }

    private var hintRow: some View {
        HStack(spacing: 8) {
            Group {
                if let doneNote {
                    Text(doneNote).fontWeight(.semibold).foregroundStyle(Brand.deepPurple)
                } else {
                    Text(selected.isEmpty
                         ? L("点选，或按住横着划选；竖着划是滚动", "Tap or drag sideways to select; swipe up and down to scroll", "タップか横になぞって選択、縦はスクロール")
                         : L("已选 \(selected.count) 个", "\(selected.count) selected", "\(selected.count) 個選択"))
                    .foregroundStyle(Color.secondary)
                }
            }
            .lineLimit(1)
            .minimumScaleFactor(0.8)
            // VoiceOver 读不了「划选」：换成能照着做的一句。
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(doneNote ?? (selected.isEmpty
                ? L("分词面板。轻点两下选中一个词，再点插入或复制", "Word panel. Double-tap words to select them, then Insert or Copy", "単語パネル。ダブルタップで単語を選び、挿入かコピーを押します")
                : L("已选 \(selected.count) 个", "\(selected.count) selected", "\(selected.count) 個選択")))
            Spacer(minLength: 0)
            autoCloseToggle
        }
        .font(.system(size: 12.5))
    }

    /// 右边「插入/复制后关闭」+ 34×20 的开关（BT1）：开 #5B4BE8，关 #D1D1D6 / 深色 #48484A；圆钮 16 白色，0.2 秒滑动，切换时轻触感。
    private var autoCloseToggle: some View {
        Button {
            if model.hasFullAccess { model.haptic.impactOccurred() }
            withAnimation(.easeInOut(duration: 0.2)) { autoClose.toggle() }
        } label: {
            HStack(spacing: 6) {
                Text(L("插入/复制后关闭", "Close after insert/copy", "挿入・コピー後に閉じる"))
                    .foregroundStyle(Color.secondary)
                    .lineLimit(1)
                    .minimumScaleFactor(0.8)
                    .layoutPriority(1)
                ZStack(alignment: autoClose ? .trailing : .leading) {
                    Capsule().fill(autoClose ? Brand.pickToggleOn : Brand.pickToggleOff)
                    Circle().fill(Color.white)
                        .frame(width: 16, height: 16)
                        .shadow(color: .black.opacity(0.25), radius: 1, y: 1)
                        .padding(2)
                }
                .frame(width: 34, height: 20)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(L("插入或复制后关闭面板", "Close panel after insert or copy", "挿入・コピー後にパネルを閉じる"))
        .accessibilityValue(autoClose ? L("开", "On", "オン") : L("关", "Off", "オフ"))
        .accessibilityAddTraits(.isButton)
    }

    /// 开关关着：面板留着，选中清空，左上角显示「已插入 / 已复制 N 个」1.5 秒，读屏读一次。
    private func showDone(inserted: Bool, count: Int) {
        let note = inserted ? L("已插入 \(count) 个", "Inserted \(count)", "\(count) 個挿入しました")
                            : L("已复制 \(count) 个", "Copied \(count)", "\(count) 個コピーしました")
        selected = []
        doneNote = note
        doneToken += 1
        let token = doneToken
        UIAccessibility.post(notification: .announcement, argument: note)
        DispatchQueue.main.asyncAfter(deadline: .now() + 1.5) {
            if token == doneToken { doneNote = nil }
        }
    }

    private var chosenText: String {
        WordToken.join(tokens.filter { selected.contains($0.id) })
    }

    private var bottomBar: some View {
        GeometryReader { geo in
            // 插入、复制一样大；「全选」和「×」一样大，宽度比 1.5 : 1。
            let gap: CGFloat = 6
            let unit = (geo.size.width - gap * 3) / 5
            let empty = selected.isEmpty
            let all = !tokens.isEmpty && selected.count == tokens.count
            HStack(spacing: gap) {
                barButton(L("插入", "Insert", "挿入"), fill: AnyShapeStyle(LinearGradient(colors: Brand.insertGradient, startPoint: .topLeading, endPoint: .bottomTrailing)),
                          text: .white, width: unit * 1.5, enabled: !empty) {
                    let count = selected.count
                    model.insertWords(chosenText, close: autoClose)
                    if !autoClose { showDone(inserted: true, count: count) }
                }
                barButton(L("复制", "Copy", "コピー"), fill: AnyShapeStyle(LinearGradient(colors: Brand.copyGradient, startPoint: .topLeading, endPoint: .bottomTrailing)),
                          text: .white, width: unit * 1.5, enabled: !empty) {
                    let count = selected.count
                    model.copyWords(chosenText, close: autoClose)
                    if !autoClose { showDone(inserted: false, count: count) }
                }
                barButton(all ? L("全不选", "None", "全解除") : L("全选", "All", "全選択"), fill: AnyShapeStyle(KeyStyle.charKey),
                          text: .primary, width: unit, enabled: !tokens.isEmpty) {
                    selected = all ? [] : Set(tokens.map(\.id))
                }
                barButton("", icon: "xmark", fill: AnyShapeStyle(KeyStyle.charKey), text: .primary, width: unit, enabled: true) {
                    model.closeWordPanel()
                }
                .accessibilityLabel(L("关闭", "Close", "閉じる"))
            }
            .frame(maxWidth: .infinity)
        }
        .frame(height: 34)
    }

    private func barButton(_ title: String, icon: String? = nil, fill: AnyShapeStyle, text: Color, width: CGFloat,
                           enabled: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Group {
                if let icon {
                    Image(systemName: icon).font(.system(size: 14, weight: .semibold))
                } else {
                    Text(title).font(.system(size: 14, weight: .semibold)).lineLimit(1).minimumScaleFactor(0.7)
                }
            }
            .foregroundStyle(text)
            .frame(width: width, height: 34)
            .background(RoundedRectangle(cornerRadius: 9, style: .continuous).fill(fill))
        }
        .buttonStyle(KeyPressStyle())
        .disabled(!enabled)
        .opacity(enabled ? 1 : 0.4)
    }
}

/// 词块区：系统滚动 + 只在横着划时才开始的划选手势（BB5）。
private struct WordGrid: UIViewRepresentable {
    let tokens: [WordToken]
    @Binding var selected: Set<Int>
    let haptics: Bool
    /// 打开时词块一个接一个蹦出来（02 大爆炸过渡）；只在建视图时看一次。
    var popIn = false
    /// 正在收：插入飞走、复制放大（各播一次）。
    var leaving: WordPanelExit?
    /// 开始收起：词块淡掉。
    var collapsing = false

    func makeUIView(context: Context) -> WordGridView {
        let view = WordGridView()
        view.onChange = { selected = $0 }
        view.popIn = popIn
        return view
    }

    func updateUIView(_ view: WordGridView, context: Context) {
        view.onChange = { selected = $0 }
        view.haptics = haptics
        view.update(tokens: tokens, selected: selected)
        view.leave(leaving, collapsing: collapsing)
    }
}

/// 词块排成流式多行，自己滚动。
/// - 手指走过 10pt 按方向定：|dy| ≥ 0.6|dx| 交给系统滚动（按下的词不变色）；更平才进划选。
/// - 划选：从按下的那个词按阅读顺序一路选到手指下的词，能跨行；起点原来没选就加选，选了就取消选；靠近上下边 32pt 自动滚
///   （越靠边越快，最快每秒约六行）；每变一个词轻震。
///   手指上下偏一点不换行，明显进到别的行才换；停在两个词交界处不来回跳（WordSweep，bug #75）。
/// - 点选：10pt 内抬起算一下，抬起时变色（0.12 秒过渡），不缩放、不改大小。按下时只轻微变暗。
final class WordGridView: UIScrollView {
    var onChange: ((Set<Int>) -> Void)?
    var haptics = false
    /// 第一次排好词块时让它们蹦出来（02 大爆炸过渡），播一次就清掉。
    var popIn = false
    /// 收起时已经播过的：插入飞走 / 复制放大、词块淡掉，各播一次。
    private var playedExit: WordPanelExit?
    private var fadedOut = false

    private var tokens: [WordToken] = []
    private var selected: Set<Int> = []
    private var chips: [UILabel] = []
    private var frames: [CGRect] = []
    private var laidOutWidth: CGFloat = -1

    private static let font = UIFont.systemFont(ofSize: 14)
    private static let chipHeight: CGFloat = 30
    private static let gap: CGFloat = 5
    private static let lineGap: CGFloat = 6
    private static let fadeTop: CGFloat = 18
    private static let fadeBottom: CGFloat = 22
    /// 划选时手指离现在这一行的中线多远才换行：过了两行之间的空隙、再进到那一行词块的三分之一（bug #75）。
    private static let rowSwitch: CGFloat = chipHeight / 2 + lineGap + chipHeight / 3

    /// 划选：起点、是加选还是取消选、划之前的选中、上次手指所在的词、它在哪一行（中线 y）。
    private var sweep: (start: Int, adding: Bool, base: Set<Int>, last: Int, row: CGFloat)?
    private var sweepPoint: CGPoint?
    /// 手指按下的位置。划选从按下的那个词算起（bug #74），不按划选手势认出来那一刻往回推。
    private var touchDown: CGPoint?
    private var autoScroll: CADisplayLink?
    private let feedback = UISelectionFeedbackGenerator()
    private var pressed: Int?
    private let fadeMask = CAGradientLayer()

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = .clear
        alwaysBounceVertical = true
        delaysContentTouches = false
        showsHorizontalScrollIndicator = false
        #if compiler(>=6.2)
        if #available(iOS 26.0, *) {
            for effect in [topEdgeEffect, bottomEdgeEffect, leftEdgeEffect, rightEdgeEffect] { effect.isHidden = true }
        }
        #endif
        let pan = UIPanGestureRecognizer(target: self, action: #selector(handleSweep(_:)))
        sweepGate.view = self
        pan.delegate = sweepGate
        pan.maximumNumberOfTouches = 1
        addGestureRecognizer(pan)
        // 滚动等划选先表态：划选只在横着划时开始，竖着划它不开始，滚动接着走。
        panGestureRecognizer.require(toFail: pan)
        addGestureRecognizer(UITapGestureRecognizer(target: self, action: #selector(handleTap(_:))))
        // 上下渐隐：底部一直有（提示下面还有），滚下来后顶部也有。
        fadeMask.colors = [UIColor.black.cgColor, UIColor.black.cgColor, UIColor.black.cgColor, UIColor.clear.cgColor]
        layer.mask = fadeMask
    }

    required init?(coder: NSCoder) { fatalError("init(coder:) has not been implemented") }

    func update(tokens newTokens: [WordToken], selected newSelected: Set<Int>) {
        if newTokens != tokens {
            tokens = newTokens
            chips.forEach { $0.removeFromSuperview() }
            chips = tokens.map { token in
                let label = UILabel()
                label.text = token.text
                label.font = Self.font
                label.textAlignment = .center
                label.layer.cornerRadius = 7
                label.layer.cornerCurve = .continuous
                label.layer.masksToBounds = true
                label.isAccessibilityElement = true
                label.accessibilityTraits = .button
                addSubview(label)
                return label
            }
            laidOutWidth = -1
            setNeedsLayout()
        }
        // 划选进行中以这里自己的状态为准，SwiftUI 回传的旧值不覆盖。
        guard sweep == nil, newSelected != selected else { return }
        let changed = selected.symmetricDifference(newSelected)
        selected = newSelected
        for index in changed where index < chips.count { style(index, animated: true) }
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        fadeMask.frame = CGRect(origin: contentOffset, size: bounds.size)
        let h = max(bounds.height, 1)
        let top = contentOffset.y > 1 ? Self.fadeTop / h : 0
        fadeMask.colors = [UIColor.black.withAlphaComponent(top > 0 ? 0 : 1).cgColor, UIColor.black.cgColor,
                           UIColor.black.cgColor, UIColor.black.withAlphaComponent(contentSize.height > bounds.height + 1 ? 0 : 1).cgColor]
        fadeMask.locations = [0, NSNumber(value: Double(top)), NSNumber(value: Double(1 - Self.fadeBottom / h)), 1]
        CATransaction.commit()
        guard bounds.width != laidOutWidth else { return }
        laidOutWidth = bounds.width
        var x: CGFloat = 0, y: CGFloat = 0
        frames = tokens.map { token in
            let padding: CGFloat = token.punctuation ? 5 : 8
            let text = ceil((token.text as NSString).size(withAttributes: [.font: Self.font]).width)
            let width = min(max(text + padding * 2, token.punctuation ? 22 : 30), bounds.width)
            if x > 0 && x + width > bounds.width {
                x = 0
                y += Self.chipHeight + Self.lineGap
            }
            defer { x += width + Self.gap }
            return CGRect(x: x, y: y, width: width, height: Self.chipHeight)
        }
        for (index, chip) in chips.enumerated() {
            // 用 bounds + center 摆：蹦出来、飞走时词块带着 transform，这时设 frame 会算错。
            let frame = frames[index]
            chip.bounds = CGRect(origin: .zero, size: frame.size)
            chip.center = CGPoint(x: frame.midX, y: frame.midY)
            style(index, animated: false)
        }
        contentSize = CGSize(width: bounds.width, height: (frames.last?.maxY ?? 0) + Self.fadeBottom)
        if contentSize.height > bounds.height { flashScrollIndicators() }
        if popIn, !chips.isEmpty, bounds.width > 0, bounds.height > 0 {
            popIn = false
            playPopIn()
        }
    }

    // MARK: 开收过渡（02 大爆炸，design/bigbang-anim/说明.md）

    /// 打开：词块按阅读顺序一个接一个从上方 14pt、0.5 倍、透明蹦到原位，带一点回弹；每个晚 12ms，词多时压缩，
    /// 最后一个最多晚 0.16 秒开始。只动第一屏能看到的，下面的直接放好。动画中就能点、能划。
    private func playPopIn() {
        guard !UIAccessibility.isReduceMotionEnabled else { return }
        let visible = chips.indices.filter { frames[$0].minY < bounds.height }
        let step = min(0.012, 0.16 / Double(max(visible.count - 1, 1)))
        let start = CGAffineTransform(translationX: 0, y: -14).scaledBy(x: 0.5, y: 0.5)
        for (order, index) in visible.enumerated() {
            let chip = chips[index]
            chip.alpha = 0
            chip.transform = start
            UIView.animate(withDuration: 0.3, delay: 0.06 + Double(order) * step, usingSpringWithDamping: 0.68,
                           initialSpringVelocity: 0, options: [.allowUserInteraction]) {
                chip.alpha = 1
                chip.transform = .identity
            }
        }
    }

    /// 收起：leaving 是先做的那一步（插入：选中的往上飞 28pt、淡掉 0.18 秒，没选的 0.12 秒淡掉；
    /// 复制：选中的放大到 1.08 再回来 0.16 秒），collapsing 时词块 0.12 秒淡掉（插入时已经飞走、淡掉了）。
    /// 减弱动态效果时都不做，整块面板一起淡。
    func leave(_ exit: WordPanelExit?, collapsing: Bool) {
        guard let exit else {
            playedExit = nil
            fadedOut = false
            return
        }
        guard !UIAccessibility.isReduceMotionEnabled else { return }
        if playedExit == nil {
            playedExit = exit
            stopAutoScroll()
            sweep = nil
            setPressed(nil)
            switch exit {
            case .insert:
                for (index, chip) in chips.enumerated() {
                    if selected.contains(index) {
                        UIView.animate(withDuration: 0.18, delay: 0, options: [.curveEaseIn, .beginFromCurrentState]) {
                            chip.transform = CGAffineTransform(translationX: 0, y: -28)
                            chip.alpha = 0
                        }
                    } else {
                        UIView.animate(withDuration: 0.12, delay: 0, options: [.curveLinear, .beginFromCurrentState]) {
                            chip.alpha = 0
                        }
                    }
                }
            case .copy:
                for index in selected where index < chips.count {
                    let chip = chips[index]
                    UIView.animateKeyframes(withDuration: 0.16, delay: 0, options: [.beginFromCurrentState]) {
                        UIView.addKeyframe(withRelativeStartTime: 0, relativeDuration: 0.5) {
                            chip.transform = CGAffineTransform(scaleX: 1.08, y: 1.08)
                        }
                        UIView.addKeyframe(withRelativeStartTime: 0.5, relativeDuration: 0.5) {
                            chip.transform = .identity
                        }
                    }
                }
            case .close:
                break
            }
        }
        if collapsing, !fadedOut, exit != .insert {
            fadedOut = true
            UIView.animate(withDuration: WordPanelMotion.contentOut, delay: 0, options: [.curveLinear, .beginFromCurrentState]) {
                for chip in self.chips { chip.alpha = 0 }
            }
        }
    }

    private func style(_ index: Int, animated: Bool) {
        let chip = chips[index], token = tokens[index]
        let on = selected.contains(index)
        let apply = {
            var fill = on ? UIColor(Brand.purple) : UIColor(KeyStyle.charKey)
            if index == self.pressed && !on {
                fill = fill.blended(with: self.traitCollection.userInterfaceStyle == .dark
                    ? UIColor.white.withAlphaComponent(0.08) : UIColor.black.withAlphaComponent(0.06))
            }
            chip.backgroundColor = fill
            chip.textColor = on ? .white : (token.punctuation ? .secondaryLabel : .label)
        }
        chip.accessibilityTraits = on ? [.button, .selected] : .button
        if animated {
            UIView.transition(with: chip, duration: 0.12, options: [.transitionCrossDissolve, .allowUserInteraction], animations: apply)
        } else {
            apply()
        }
    }

    override func traitCollectionDidChange(_ previous: UITraitCollection?) {
        super.traitCollectionDidChange(previous)
        for index in chips.indices { style(index, animated: false) }
    }

    // MARK: 按下变暗、点选

    private func index(at point: CGPoint) -> Int? {
        frames.firstIndex { $0.insetBy(dx: -2.5, dy: -3).contains(point) }
    }

    private func setPressed(_ index: Int?) {
        let old = pressed
        pressed = index
        for i in [old, index].compactMap({ $0 }) where i < chips.count { style(i, animated: false) }
    }

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) {
        super.touchesBegan(touches, with: event)
        guard let touch = touches.first else { return }
        let point = touch.location(in: self)
        touchDown = point
        if !isDecelerating { setPressed(index(at: point)) }
    }

    override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent?) {
        super.touchesMoved(touches, with: event)
        if isDragging, pressed != nil { setPressed(nil) }
    }

    override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent?) {
        super.touchesEnded(touches, with: event)
        setPressed(nil)
    }

    override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent?) {
        super.touchesCancelled(touches, with: event)
        setPressed(nil)
    }

    @objc private func handleTap(_ recognizer: UITapGestureRecognizer) {
        guard let index = index(at: recognizer.location(in: self)) else { return }
        setPressed(nil)
        if selected.contains(index) { selected.remove(index) } else { selected.insert(index) }
        style(index, animated: true)
        if haptics { feedback.selectionChanged() }
        onChange?(selected)
    }

    // MARK: 划选

    private let sweepGate = SweepGate()

    /// 划选手势能不能开始：手指走过约 10pt 时看方向，|dy| ≥ 0.6|dx| 偏竖就不开始（交给滚动），起点要在词上。
    /// 方向按「现在的位置减去按下的位置」算，不用 pan.translation：系统报的 translation 不含开头那约 10pt，
    /// 慢慢平着划时这一刻它正好是 (0, 0)，被当成不是横划，一个词都选不上（bug #74，模拟器 12-15 查实）。
    fileprivate func sweepShouldBegin(_ pan: UIPanGestureRecognizer) -> Bool {
        let point = pan.location(in: self)
        let origin = sweepOrigin(pan)
        let dx = point.x - origin.x, dy = point.y - origin.y
        guard abs(dy) < 0.6 * abs(dx) else { return false }
        return index(at: origin) != nil || index(at: point) != nil
    }

    /// 划选的起点：手指按下的位置。没记到（不该发生）才用手势现在的位置减去走过的距离。
    /// 原来只用后者：12-15 真机录屏里按「小」（一个字的窄词）往右划，「小」没选上、从「笼」开始（bug #74），
    /// 系统报的 translation 不含开头那约 10pt，推回去的起点总偏右约 10pt，按在窄词右半边就落到了右边那个词上（模拟器 12-15 查实）。
    /// 按下的位置是 touchesBegan 里现记的，不靠手势的 translation 从哪算起。
    private func sweepOrigin(_ pan: UIPanGestureRecognizer) -> CGPoint {
        if let touchDown { return touchDown }
        let point = pan.location(in: self), t = pan.translation(in: self)
        return CGPoint(x: point.x - t.x, y: point.y - t.y)
    }

    @objc private func handleSweep(_ pan: UIPanGestureRecognizer) {
        let point = pan.location(in: self)
        switch pan.state {
        case .began:
            setPressed(nil)
            guard let start = index(at: sweepOrigin(pan)) ?? index(at: point) else { return }
            sweep = (start, !selected.contains(start), selected, start, frames[start].midY)
            if haptics { feedback.prepare() }
            extendSweep(to: point)
            startAutoScroll()
        case .changed:
            sweepPoint = point
            extendSweep(to: point)
        default:
            stopAutoScroll()
            sweep = nil
            sweepPoint = nil
            onChange?(selected)
        }
        sweepPoint = point
    }

    /// 手指划到了哪个词：手指上下偏一点还算现在这一行，明显进到别的行才换；停在两个词交界处不来回跳（见 WordSweep）。
    private func extendSweep(to point: CGPoint) {
        guard var current = sweep, current.start < frames.count,
              let hit = WordSweep.target(frames: frames, at: point, row: current.row, switchDistance: Self.rowSwitch,
                                         last: current.last) else { return }
        let target = hit.index
        current.row = hit.row
        guard target != current.last else {
            sweep = current
            return
        }
        current.last = target
        sweep = current
        let range = Set(min(current.start, target)...max(current.start, target))
        let next = current.adding ? current.base.union(range) : current.base.subtracting(range)
        let changed = selected.symmetricDifference(next)
        guard !changed.isEmpty else { return }
        selected = next
        for index in changed { style(index, animated: false) }
        if haptics { feedback.selectionChanged() }
        onChange?(selected)
    }

    private func startAutoScroll() {
        guard autoScroll == nil else { return }
        let link = CADisplayLink(target: self, selector: #selector(autoScrollTick(_:)))
        link.add(to: .main, forMode: .common)
        autoScroll = link
    }

    private func stopAutoScroll() {
        autoScroll?.invalidate()
        autoScroll = nil
    }

    /// 划选时自动滚最快多少 pt/秒（手指到了面板边上），大约一秒六行。
    /// 原来每帧固定最多 8pt（60 帧时 480pt/秒，一秒十几行）：模拟器上按住划到下边停住，0.75 秒从 2 个选到 44 个、
    /// 一下滚到底（bug #76，12-16 验证 #75 时发现）；也跟着刷新率变，帧多的屏上更快。现在按时间算。
    private static let autoScrollSpeed: CGFloat = 220

    /// 手指在面板上下边 32pt 以内：越靠边滚得越快。
    @objc private func autoScrollTick(_ link: CADisplayLink) {
        guard let point = sweepPoint else { return }
        let y = point.y - contentOffset.y
        let edge: CGFloat = 32
        var depth: CGFloat = 0
        if y < edge { depth = -(edge - y) / edge } else if y > bounds.height - edge { depth = (y - (bounds.height - edge)) / edge }
        guard depth != 0 else { return }
        // 这一帧多长（卡了一下也最多按 1/30 秒算，不一下跳一大截）。
        let step = min(max(link.targetTimestamp - link.timestamp, 0), 1.0 / 30)
        let speed = max(min(depth, 1), -1) * Self.autoScrollSpeed * CGFloat(step)
        let maxY = max(contentSize.height - bounds.height, 0)
        let newY = min(max(contentOffset.y + speed, 0), maxY)
        guard newY != contentOffset.y else { return }
        let delta = newY - contentOffset.y
        contentOffset.y = newY
        sweepPoint = CGPoint(x: point.x, y: point.y + delta)
        extendSweep(to: sweepPoint!)
    }
}

/// 划选手势的代理：滚动视图自己已经是它自带 pan 的代理，划选另用一个小对象判断。
private final class SweepGate: NSObject, UIGestureRecognizerDelegate {
    weak var view: WordGridView?

    func gestureRecognizerShouldBegin(_ recognizer: UIGestureRecognizer) -> Bool {
        guard let pan = recognizer as? UIPanGestureRecognizer, let view else { return false }
        return view.sweepShouldBegin(pan)
    }
}

private extension UIColor {
    /// 在自己上面叠一层半透明色。
    func blended(with overlay: UIColor) -> UIColor {
        var r1: CGFloat = 0, g1: CGFloat = 0, b1: CGFloat = 0, a1: CGFloat = 0
        var r2: CGFloat = 0, g2: CGFloat = 0, b2: CGFloat = 0, a2: CGFloat = 0
        getRed(&r1, green: &g1, blue: &b1, alpha: &a1)
        overlay.getRed(&r2, green: &g2, blue: &b2, alpha: &a2)
        return UIColor(red: r1 * (1 - a2) + r2 * a2, green: g1 * (1 - a2) + g2 * a2, blue: b1 * (1 - a2) + b2 * a2, alpha: a1)
    }
}
