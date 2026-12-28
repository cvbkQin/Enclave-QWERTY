import SwiftUI

// MARK: - AI 栏的润色键、问答键（AK1–AK5）

/// AI 栏的两颗主键：润色键「✨ 正式 ｜ ⌄」、问答键「? 问答 ｜ ⌄」，紫色 / 蓝色柔和混色底、白字白图标。
/// 收起和展开是同一排键（AK4）。按内容宽，放不下时整排左右滑（AIKeyStrip），不截断。
/// 竖线左边（图标 + 名字）点了就执行：润色键收着时快速润色、展开时按当前风格改输入框里的话（识意框里的要求一起带上）；
/// 问答键展开时回答识意框里的问题，收着时展开回答卡、回答输入框里的话。
/// 竖线右边 ⌄ 那块（28pt，整块都算）弹风格下拉框，选完收起、不执行。生成中点名字是停止。
/// 执行中、成功、失败的动效见 Shared/AIKeyEffects.swift（对齐清单第 61 条）：执行中键下同色投影、logo 动；
/// 成功时文字隐去、绿勾画出停约 1 秒后文字回来，扫光 5 次、logo 一直动，18.2 秒一起结束；快速模式失败时晃一下、红底「↻ 重试」，点它重试。
struct StyleKey: View {
    @ObservedObject var model: KeyboardModel
    let row: KeyboardModel.AIRow
    /// 至少这么宽：iPad 9 键功能键那一列要和别的键一样宽（竖屏 86、横屏 94）；nil 按内容宽（iPhone AI 栏）。
    var minWidth: CGFloat? = nil
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private var answer: Bool { row == .answerStyles }
    private var key: KeyboardModel.AIKey { answer ? .ask : .polish }

    var body: some View {
        let locked = !model.hasFullAccess
        let open = !locked && model.aiRow == row
        let running = model.isRunning && model.lastRunPin == nil
            && model.runOrigin == (answer ? KeyboardModel.RunOrigin.ask : KeyboardModel.RunOrigin.polish)
            || !answer && model.quickLanding && model.lastRunPin == nil
        let failed = !answer && !running && model.quickStatus == .failed && model.lastRunPin == nil
        let success = model.keySuccess?.key == key ? model.keySuccess?.at : nil
        // 「复制后弹出帮回键」关着、有待回的复制（T96 图 ⑤⑥）：只把 ✨ 换成彩色帮回 logo，底色、字都不变。
        let helpLogo = !answer && model.polishKeyHelpLogo
        let title = Self.title(model, answer: answer)
        let layout = Self.layout(title: title, minWidth: minWidth)
        ZStack(alignment: .leading) {
            KeySuccessClock(since: running ? nil : success, reduced: !fullMotion) { fx in
                Self.face(answer: answer, title: title, open: open, running: running, glowing: fullMotion,
                          fx: fx, failed: failed, faded: !answer && (model.aiBlocked || model.aiQuotaUsed), helpLogo: helpLogo,
                          doneAt: success, minWidth: minWidth)
            }
            .overlay {
                // 执行中文字周围闪 7 颗小星（对齐清单第 63 条）；减弱动态效果、关了发光动画时不放。
                if fullMotion {
                    KeySparkles(running: running, successAt: success, textX: layout.textX, textWidth: layout.textWidth,
                                seed: answer ? 2 : 1)
                }
            }
            .overlay {
                if open {
                    Capsule().strokeBorder(answer ? Self.answerBorder : Self.rewriteBorder, lineWidth: 1.5)
                }
            }
            .opacity(locked ? 0.45 : 1)
            .allowsHitTesting(false)
            HStack(spacing: 0) {
                Button {
                    answer ? model.askKeyTapped() : model.polishKeyTapped()
                } label: {
                    // 几乎透明的底：完全透明的地方系统不把触摸交给键盘（混色底不接触摸）。
                    Self.touchFill.frame(width: layout.dividerX)
                }
                .accessibilityLabel(running ? (answer ? L("停止问答", "Stop answering", "質問を停止") : L("停止润色", "Stop polishing", "整えるのを停止"))
                                    : failed ? L("润色失败，轻点重试", "Polish failed. Tap to retry", "失敗しました。タップで再試行")
                                    : (answer ? L("问答", "Ask", "質問") : L("润色：\(title)", "Polish: \(title)", "整える：\(title)")))
                .accessibilityHint(!helpLogo ? ""
                                   : model.polishKeyHelps ? L("输入框是空的，轻点帮回刚复制的那句话", "The text field is empty: tap to Help Reply to what you copied", "入力欄が空なので、タップでコピーした内容に返信")
                                   : L("刚复制的可以帮回：打开润色风格，点最上面的「帮回」", "You can reply to what you copied: open the polish styles and tap Help Reply at the top", "コピーした内容に返信できます：スタイルを開いて一番上の「返信アシスト」をタップ"))
                .modifier(CoachKeyTarget(model: model, answer: answer))
                Button {
                    locked ? model.showFullAccessTip() : model.toggleRow(row)
                } label: {
                    Self.touchFill
                }
                .accessibilityLabel((answer ? L("问答风格", "Answer style", "回答スタイル") : L("润色风格", "Polish style", "整えるスタイル")) + "：" + title)
                .accessibilityValue(open ? L("已展开", "Expanded", "展開中") : L("已收起", "Collapsed", "折りたたみ"))
            }
            .buttonStyle(KeyPressStyle())
        }
        .frame(width: layout.width, height: KeyboardMetrics.chipHeight)
        .modifier(AIKeyBadges(model: model, enabled: !answer))
        .modifier(EmptyTapShake(trigger: model.keyShakes[key] ?? 0))
        .background(GeometryReader { geometry in
            Color.clear.preference(key: RowChipFrameKey.self, value: [row: geometry.frame(in: .named("keyboard"))])
        })
    }

    /// 关了发光动画或开了减弱动态效果：只留星星轻微闪动。
    private var fullMotion: Bool { model.settings.polishAnimation && !reduceMotion }

    /// 几乎透明、但系统认得的点按底。
    static let touchFill = Color.black.opacity(0.001)

    static let rewriteBorder = NebulaFill.color(0xC4B5FD)
    static let answerBorder = NebulaFill.color(0x7DD3FC)

    static let fontSize: CGFloat = 14
    static let chevronSize: CGFloat = 11
    /// ⌄ 那块（竖线右边）的宽，整块都点得中。AI 栏收紧（方案 A，v309）：28 → 24。
    static let chevronZone: CGFloat = 24

    struct Layout {
        var iconX: CGFloat
        var textX: CGFloat
        var textWidth: CGFloat
        var dividerX: CGFloat
        var chevronX: CGFloat
        var width: CGFloat
    }

    /// 按内容宽（AK4，v309 收紧）：左内边 9、图标 16、间距 3、名字 14pt、竖线左边 5、竖线 1、⌄ 区 24。
    /// minWidth 比内容宽时（iPad 9 键横屏那一列 94）：多出来的加在竖线左边，图标和名字在左边那段里居中，⌄ 区宽度不变。
    static func layout(title: String, minWidth: CGFloat? = nil) -> Layout {
        let textWidth = keyTextWidth(title)
        let natural = 9 + 16 + 3 + textWidth + 5
        let extra = max((minWidth ?? 0) - (natural + 1 + chevronZone), 0)
        let dividerX = natural + extra
        return Layout(iconX: 17 + extra / 2, textX: 28 + extra / 2, textWidth: textWidth, dividerX: dividerX,
                      chevronX: dividerX + 1 + chevronZone / 2 - 1, width: dividerX + 1 + chevronZone)
    }

    /// 柔和混色底、白字白图标。润色键的图标收起、展开都是金色 ✨（13:20 cvbk），问答键是问答图标（AskIcon，v306）。
    /// 执行中 logo 动、键下同色投影（不再换成白色方块）；fx 是成功动效这一刻的样子；failed：红底「↻ 重试」。
    static func face(answer: Bool, title: String, open: Bool = false, running: Bool = false, glowing: Bool = false,
                     fx: KeySuccessFrame? = nil, failed: Bool = false, faded: Bool = false, helpLogo: Bool = false,
                     doneAt: Date? = nil, minWidth: CGFloat? = nil) -> some View {
        let h = KeyboardMetrics.chipHeight
        let layout = Self.layout(title: title, minWidth: minWidth)
        let animating = running || fx?.logoAnimating == true
        let bounce = fx?.logoScale ?? 1
        return ZStack(alignment: .topLeading) {
            Group {
                if failed {
                    Image(systemName: "arrow.clockwise").font(.system(size: 13, weight: .bold))
                } else if answer {
                    AskIcon(size: 17, running: animating, glowing: glowing, bounce: bounce)
                } else {
                    // 关着时换图标（T96）：✦ 和帮回 logo 交叉淡化、轻微缩放 0.25 秒（减弱动态效果只淡化）。
                    ZStack {
                        PolishStars(size: 17, running: animating && !helpLogo, glowing: glowing, doneAt: nil, tint: Brand.gold)
                            .frame(width: 17, height: 17)
                            .scaleEffect(helpLogo && glowing ? 0.6 : 1)
                            .opacity(helpLogo ? 0 : 1)
                        HelpIcon(size: 17, running: animating && helpLogo, bounce: 1, doneAt: helpLogo ? doneAt : nil)
                            .scaleEffect(helpLogo || !glowing ? 1 : 0.6)
                            .opacity(helpLogo ? 1 : 0)
                    }
                    .scaleEffect(bounce)
                    .animation(glowing ? .easeInOut(duration: 0.25) : .linear(duration: 0.25), value: helpLogo)
                }
            }
            .position(x: layout.iconX, y: h / 2)
            Text(failed ? L("重试", "Retry", "再試行") : title)
                .font(.system(size: fontSize, weight: .semibold))
                .lineLimit(1)
                .fixedSize()
                .successText(fx)
                .runningFade(running)
                .position(x: layout.textX + layout.textWidth / 2, y: h / 2)
            // 执行中文字换成停止图标（PS6），点一下就停。
            AIStopIcon(running: running, moving: glowing, tint: .white)
                .position(x: layout.textX + layout.textWidth / 2, y: h / 2)
            chevronDivider
                .position(x: layout.dividerX + 0.5, y: h / 2)
            Image(systemName: open ? "chevron.up" : "chevron.down")
                .font(.system(size: chevronSize, weight: .semibold))
                .position(x: layout.chevronX, y: h / 2)
        }
        .foregroundStyle(.white)
        .frame(width: layout.width, height: h, alignment: .topLeading)
        .overlay {
            if let fx { KeySuccessOverlay(frame: fx, checkCenter: CGPoint(x: layout.textX + layout.textWidth / 2, y: h / 2)) }
        }
        .background {
            Group {
                if failed {
                    Capsule().fill(AIKeyFX.failFill)
                } else {
                    NebulaFill(palette: answer ? .answer : .rewrite).clipShape(Capsule()).opacity(faded ? 0.35 : 1)
                }
            }
            .runningShadow(running, answer: answer, room: KeyboardMetrics.chipRoom)
        }
    }

    /// 名字的宽（14pt 600）。
    static func keyTextWidth(_ title: String) -> CGFloat {
        let font = UIFont.systemFont(ofSize: fontSize, weight: .semibold)
        return ceil((title as NSString).size(withAttributes: [.font: font]).width)
    }

    /// 名字和 ⌄ 之间的竖线：1×14、白 45%（FB）。
    static var chevronDivider: some View {
        Rectangle().fill(Color.white.opacity(0.45)).frame(width: 1, height: 14)
    }

    /// 润色键写当前润色风格的名字；问答键固定写「问答」，不写风格名（KB1）。
    static func title(_ model: KeyboardModel, answer: Bool) -> String {
        if answer { return L("问答", "Ask", "質問") }
        return model.settings.selectedStyle?.displayName ?? L("润色", "Polish", "整える")
    }
}

/// 使用指引里点 ✨（收着）/ 「执行」（展开）那一步指着润色键的名字，点「问答」那一步指着问答键的名字。
private struct CoachKeyTarget: ViewModifier {
    @ObservedObject var model: KeyboardModel
    var answer: Bool

    func body(content: Content) -> some View {
        if answer {
            content.coachTarget(.ask, active: model.coachDisplay?.target == .ask)
        } else {
            content
                .coachTarget(.sparkle, active: !model.aiExpanded && model.coachDisplay?.target == .sparkle)
                .coachTarget(.run, active: model.aiExpanded && model.coachDisplay?.target == .run)
        }
    }
}

/// 润色键右上角：没开完全访问、今天的次数用完时一个小锁（P01）；试用结束、今天还有次数时剩几次（K4）。
private struct AIKeyBadges: ViewModifier {
    @ObservedObject var model: KeyboardModel
    var enabled: Bool

    func body(content: Content) -> some View {
        content.overlay(alignment: .topTrailing) {
            if enabled {
                if !model.hasFullAccess || model.aiQuotaUsed {
                    Image(systemName: "lock.fill")
                        .font(.system(size: 9, weight: .bold))
                        .foregroundStyle(.white)
                        .frame(width: 18, height: 18)
                        .background(Circle().fill(Brand.lockFill))
                        .overlay(Circle().strokeBorder(Brand.lockRing, lineWidth: 2))
                        .offset(x: 4, y: -4)
                        .accessibilityLabel(model.aiQuotaUsed
                            ? L("今天的免费次数用完了", "No free uses left today", "今日の無料分は終了")
                            : L("需要允许完全访问", "Needs Allow Full Access", "フルアクセスの許可が必要"))
                        .allowsHitTesting(false)
                } else if model.hasFullAccess, !model.debugUnblocked, let left = model.aiUsesLeft, left > 0 {
                    Text("\(left)")
                        .font(.system(size: 12, weight: .bold))
                        .foregroundStyle(Color(red: 0x4A / 255, green: 0x3B / 255, blue: 0xD6 / 255))
                        .padding(.horizontal, 6)
                        .frame(minWidth: 20, minHeight: 20)
                        .background(Capsule().fill(Color.white))
                        .overlay(Capsule().strokeBorder(Brand.lockRing, lineWidth: 2))
                        .offset(x: 6, y: -6)
                        .accessibilityLabel(L("今天还剩 \(left) 次", "\(left) free uses left today", "今日あと \(left) 回"))
                        .allowsHitTesting(false)
                }
            }
        }
    }
}

// MARK: - 固定的风格键（AK5）

/// 固定在 AI 栏上的风格：高 34、圆角 17、左右内边 12、14.5pt 600；改写类浅紫底主色字「✨ 简短」，问答类浅蓝底蓝字「[问答图标] 列要点」；没有 ⌄。
/// 点一下按这个风格执行（不改当前选的风格），长按弹「取消固定」。外面不再加亮边（cvbk 11-02）。
struct PinnedStyleKey: View {
    @ObservedObject var model: KeyboardModel
    let style: StylePreset
    let answer: Bool

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        let running = (model.isRunning || !answer && model.quickLanding) && model.lastRunPin == style.id
        let locked = !model.hasFullAccess
        let key = KeyboardModel.AIKey.pin(style.id)
        // 快速模式失败（只有改写类会走快速模式）：晃一下、红底「↻ 重试」，点它照常重来（对齐清单第 61 条）。
        let failed = !answer && !running && model.quickStatus == .failed && model.lastRunPin == style.id
        let success = model.keySuccess?.key == key ? model.keySuccess?.at : nil
        let glowing = model.settings.polishAnimation && !reduceMotion
        KeySuccessClock(since: running ? nil : success, reduced: !glowing) { fx in
            face(running: running, glowing: glowing, fx: fx, failed: failed)
        }
        .overlay {
            // 执行中名字周围闪 7 颗小星（对齐清单第 63 条）：名字从左内边 12 + 图标 16 + 间距 4 开始。
            if glowing {
                KeySparkles(running: running, successAt: success, textX: 32, textWidth: Self.textWidth(style.displayName),
                            seed: 3 + abs(style.id.uuidString.hashValue % 61))
            }
        }
        .opacity(locked ? 0.45 : 1)
        .modifier(EmptyTapShake(trigger: model.keyShakes[key] ?? 0))
        .contentShape(Capsule())
        .onTapGesture { model.pinTapped(style, answer: answer) }
        .onLongPressGesture(minimumDuration: 0.45) {
            model.keyFeedback(for: .space)
            model.pinMenu = style.id
        }
        .background(GeometryReader { geometry in
            Color.clear.preference(key: PinFrameKey.self, value: [style.id: geometry.frame(in: .named("keyboard"))])
        })
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(running ? (answer ? L("停止问答", "Stop answering", "質問を停止") : L("停止润色", "Stop polishing", "整えるのを停止")) + "：" + style.displayName
                            : (answer ? L("固定的问答风格：", "Pinned answer style: ", "固定した回答スタイル：") : L("固定的润色风格：", "Pinned polish style: ", "固定した整えるスタイル："))
                            + style.displayName
                            + (failed ? L("，失败，轻点重试", ". Failed, tap to retry", "、失敗・タップで再試行") : ""))
        .accessibilityAddTraits(.isButton)
        .accessibilityAction { model.pinTapped(style, answer: answer) }
        .accessibilityAction(named: L("取消固定", "Unpin", "固定を解除")) { model.togglePin(style) }
    }

    /// 浅色底、主色字「✨ 简短」；执行中 logo 动、键下同色投影；成功时文字隐去、绿勾、扫光；失败红底白字「↻ 重试」（宽度不变）。
    private func face(running: Bool, glowing: Bool, fx: KeySuccessFrame?, failed: Bool) -> some View {
        let animating = running || fx?.logoAnimating == true
        let bounce = fx?.logoScale ?? 1
        let textWidth = Self.textWidth(style.displayName)
        return HStack(spacing: 4) {
            Group {
                if failed {
                    Image(systemName: "arrow.clockwise").font(.system(size: 12, weight: .bold))
                } else if answer {
                    AskIcon(size: 16, running: animating, glowing: glowing, bounce: bounce)
                } else {
                    // 改写类和润色键同一组 ✨（13:20 cvbk），浅紫底上用主色。
                    PolishStars(size: 15, running: animating, glowing: glowing, doneAt: nil, tint: Self.rewriteText)
                        .frame(width: 15, height: 15)
                        .scaleEffect(bounce)
                }
            }
            .frame(width: 16)
            Text(style.displayName)
                .font(.system(size: 14.5, weight: .semibold))
                .lineLimit(1)
                .fixedSize()
                .opacity(failed ? 0 : 1)
                .overlay {
                    if failed {
                        Text(L("重试", "Retry", "再試行")).font(.system(size: 14.5, weight: .semibold))
                            .lineLimit(1).fixedSize()
                    }
                }
                .successText(fx)
                .runningFade(running)
                .overlay { AIStopIcon(running: running, moving: glowing, tint: answer ? Self.answerText : Self.rewriteText) }
        }
        .foregroundStyle(failed ? Color.white : answer ? Self.answerText : Self.rewriteText)
        .padding(.horizontal, 12)
        .frame(height: KeyboardMetrics.chipHeight)
        .overlay {
            // 绿勾在名字那块正中：左内边 12 + 图标 16 + 间距 4。
            if let fx { KeySuccessOverlay(frame: fx, checkCenter: CGPoint(x: 32 + textWidth / 2, y: KeyboardMetrics.chipHeight / 2)) }
        }
        .background {
            Group {
                if failed {
                    Capsule().fill(AIKeyFX.failFill)
                } else {
                    Capsule().fill(answer ? Self.answerFill : Self.rewriteFill)
                }
            }
            .runningShadow(running, answer: answer, room: KeyboardMetrics.chipRoom)
        }
    }

    /// 名字的宽（14.5pt 600）。
    static func textWidth(_ name: String) -> CGFloat {
        ceil((name as NSString).size(withAttributes: [.font: UIFont.systemFont(ofSize: 14.5, weight: .semibold)]).width)
    }

    private static func dynamic(_ light: UInt32, _ dark: UInt32) -> Color {
        func color(_ hex: UInt32) -> UIColor {
            UIColor(red: CGFloat(hex >> 16 & 0xFF) / 255, green: CGFloat(hex >> 8 & 0xFF) / 255, blue: CGFloat(hex & 0xFF) / 255, alpha: 1)
        }
        return Color(UIColor { $0.userInterfaceStyle == .dark ? color(dark) : color(light) })
    }
    static let rewriteFill = dynamic(0xECEAFD, 0x2E2766)
    static let rewriteText = dynamic(0x5B4BE8, 0xC9C1FF)
    static let answerFill = dynamic(0xE3EEFE, 0x1D2A44)
    static let answerText = dynamic(0x2F7BF6, 0x8DBBFF)
}

/// 固定键在键盘里的位置，「取消固定」从它下面弹出。
struct PinFrameKey: PreferenceKey {
    static var defaultValue: [UUID: CGRect] = [:]
    static func reduce(value: inout [UUID: CGRect], nextValue: () -> [UUID: CGRect]) {
        value.merge(nextValue()) { $1 }
    }
}

/// 长按固定键弹出的小框：「取消固定」。
struct UnpinBubble: View {
    @ObservedObject var model: KeyboardModel
    /// nil：AI 栏上的帮回键（11.4）。
    let style: StylePreset?

    var body: some View {
        Button { if let style { model.togglePin(style) } else { model.toggleHelpPopup() } } label: {
            Label(L("取消固定", "Unpin", "固定を解除"), systemImage: "pin.slash")
                .font(.system(size: 15))
                .foregroundStyle(Color.primary)
                .padding(.horizontal, 14)
                .frame(height: 40)
                .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(KeyStyle.charKey)
                    .shadow(color: Color(red: 30 / 255, green: 40 / 255, blue: 80 / 255).opacity(0.22), radius: 12, y: 8))
        }
        .buttonStyle(KeyPressStyle())
    }
}

// MARK: - 中间滑动区（AK5）

/// AI 栏中间一段：两颗主键、竖线、固定的风格键，放不下就左右滑；▭ 和撤销重做不动。
/// 哪边还有被遮住的内容，哪边就有约 9% 宽的渐隐（遮罩），滑动中实时跟着，滑到头那边才收掉（cvbk 13:14）。
struct AIKeyStrip<Content: View>: View {
    /// 两头渐隐多宽；nil 是 AI 栏的约 9%。表情面板底栏的分类条用 22（EP1）。
    var fadeWidth: CGFloat? = nil
    /// 要滚到看得见的那一项（它的 .id）；变了就 0.2 秒滚过去（表情面板分类条跟着选中项，EP1）。
    /// 滚动代理要在 GeometryReader 里面、直接包着 ScrollView：原来从外面用 ScrollViewReader 叫 scrollTo，
    /// onChange 每次都到了，分类条却一动不动（11-24 模拟器打日志确认，0.97_7 起就这样）。
    var reveal: AnyHashable? = nil
    @ViewBuilder var content: Content
    @State private var offset: CGFloat = 0
    @State private var contentWidth: CGFloat = 0
    /// 只有手指滑动（内容宽不变、位置变了）时两头渐隐才做 0.15 秒动画。内容宽变了（冷启动读进设置、键变多变少）不动画：
    /// 冷启动时这次动画期间带动画的遮罩整块不出内容，润色、问答、帮回键会消失约 0.1 秒再出来（0.96_3 起就有）。
    @State private var animateFade = false

    var body: some View {
        GeometryReader { geo in
            let width = geo.size.width
            let fade = fadeWidth ?? max(12, width * 0.09)
            let left = offset > 0.5
            let right = offset + width < contentWidth - 0.5
            ScrollViewReader { proxy in
                ScrollView(.horizontal, showsIndicators: false) {
                    content
                        // 小锁、执行中投影伸出键外 4–6pt：两头各留一点，不被裁掉。
                        .padding(.horizontal, 5)
                        .frame(height: geo.size.height)
                        // 直接读内容在滚动区里的位置，不走 preference：ScrollView 里别的子视图会带默认值把它冲掉，渐隐就一直不出（0.95_14 验证）。
                        .background(GeometryReader { inner in
                            let frame = inner.frame(in: .named("aiStrip"))
                            Color.clear
                                .onAppear { track(frame) }
                                .onChange(of: frame) { track($0) }
                        })
                }
                // iOS 26 给滚动区边缘加的渐变模糊：这条只有 34 高，会整排糊掉、发暗（真机 0.95_14），关掉，渐隐只用下面的遮罩。
                .hidingScrollEdgeEffect()
                .coordinateSpace(name: "aiStrip")
                .onChange(of: reveal) { target in
                    guard let target else { return }
                    withAnimation(.easeOut(duration: 0.2)) { proxy.scrollTo(target) }
                }
            }
            .mask(HStack(spacing: 0) {
                LinearGradient(colors: [.black.opacity(0), .black], startPoint: .leading, endPoint: .trailing)
                    .frame(width: left ? fade : 0)
                Color.black
                LinearGradient(colors: [.black, .black.opacity(0)], startPoint: .leading, endPoint: .trailing)
                    .frame(width: right ? fade : 0)
            }
            .animation(animateFade ? .easeOut(duration: 0.15) : nil, value: left)
            .animation(animateFade ? .easeOut(duration: 0.15) : nil, value: right))
        }
    }

    private func track(_ frame: CGRect) {
        let widthChanged = abs(contentWidth - frame.width) > 0.25
        let moved = abs(offset + frame.minX) > 0.25
        guard widthChanged || moved else { return }
        if animateFade == widthChanged { animateFade = !widthChanged }
        if moved { offset = -frame.minX }
        if widthChanged { contentWidth = frame.width }
    }
}


/// 两颗风格键在键盘里的位置（键盘坐标），下拉框从它下面弹出。
struct RowChipFrameKey: PreferenceKey {
    static var defaultValue: [KeyboardModel.AIRow: CGRect] = [:]
    static func reduce(value: inout [KeyboardModel.AIRow: CGRect], nextValue: () -> [KeyboardModel.AIRow: CGRect]) {
        value.merge(nextValue()) { $1 }
    }
}

// MARK: - 风格下拉框（KB1、KB2）

/// 点润色键或问答键的 ⌄：往下弹的下拉框，盖在按键上。圆角 12、卡片底色、阴影 0 8 24 rgba(30,40,80,.22)。
/// SD1（12-16）：不再有上面的小标题和底下「已固定 N / 5」两行；宽按最宽那一行走（最多 224）；
/// 列表放不下时两头渐隐、右边一条细滚动条；满 5 个再点空心图钉，被点的那一行变红 1.5 秒。
/// 每项高 36、字 15，当前那条浅紫底 + 主色 600 + ✓，最右一颗图钉（AK5）。顺序就是 App 列表里的顺序。
/// 回答卡收起和展开都一样；点一条就换、框收起；点图钉固定 / 取消，框不收。
struct StyleDropdown: View {
    @ObservedObject var model: KeyboardModel
    let row: KeyboardModel.AIRow
    /// 框宽：KeyboardView 摆位置时已经用 `width(model:row:)` 算过，传进来，不再量一遍。
    var width: CGFloat
    /// 键盘里往下还剩多高，放不下时里面滚动。
    var maxHeight: CGFloat

    /// 列表往上滚了多少：两头渐隐和滚动条跟着它。
    @State private var listOffset: CGFloat = 0
    /// 直接量的列表可见高、整个列表高（复审 PR #306：按常数算会差半个点、再加取整，滑到底还判成下面有东西）。
    /// 还没量到时按 DropdownMetrics 算。
    @State private var listRegion: CGFloat?
    @State private var listContent: CGFloat?
    /// 只有手指滑动（尺寸没变、位置变了）时渐隐才做 0.15 秒动画；可见高或列表高刚变过（打开、键盘高度变了、
    /// 换了问答 / 润色）的那一下不动画，同 AIKeyStrip（尺寸变化时带动画的遮罩会让列表空白一下）。
    @State private var animateFade = false
    @State private var sizeChangedAt = Date.distantPast

    private var answer: Bool { row == .answerStyles }

    private static func help(model: KeyboardModel, row: KeyboardModel.AIRow) -> Bool {
        row != .answerStyles && model.helpReplyAvailable
    }

    /// 最矮能缩到多高：帮回一行（有的话）、一条风格；「添加」不算，滑到底能看到。再矮就要被裁了。
    static func minimumHeight(model: KeyboardModel, row: KeyboardModel.AIRow) -> CGFloat {
        DropdownMetrics.minimumHeight(help: help(model: model, row: row))
    }

    /// 框宽 = 最宽那一行 + 左右各 6，最多 224（SD1 ②）。名字按半粗量（选中时变半粗，宽度不跳）；
    /// 「最多固定 5 个」也算一行，提示出来时不被截。
    static func width(model: KeyboardModel, row: KeyboardModel.AIRow) -> CGFloat {
        let answer = row == .answerStyles
        let styles = answer ? model.settings.answerStyles : model.settings.styles
        var rows = styles.map { DropdownMetrics.itemWidth(name: textWidth($0.displayName, size: 15, weight: .semibold)) }
        rows.append(DropdownMetrics.itemWidth(name: textWidth(KeyboardModel.pinLimitText, size: 13, weight: .semibold)))
        rows.append(DropdownMetrics.addWidth(text: textWidth(addTitle(answer: answer), size: 15, weight: .regular)))
        if help(model: model, row: row) {
            rows.append(DropdownMetrics.helpWidth(title: textWidth(helpTitle, size: 15, weight: .semibold),
                                                  hint: textWidth(helpHint(model), size: 12.5, weight: .regular)))
        }
        return DropdownMetrics.boxWidth(rows: rows)
    }

    /// 一段字一行排开多宽（和 SwiftUI .system(size:weight:) 同一个字体），多留 1 防止取整后被截成「…」。
    private static func textWidth(_ text: String, size: CGFloat, weight: UIFont.Weight) -> CGFloat {
        let font = UIFont.systemFont(ofSize: size, weight: weight)
        return ((text as NSString).size(withAttributes: [.font: font]).width).rounded(.up) + 1
    }

    private static func addTitle(answer: Bool) -> String {
        answer ? L("添加问答风格", "Add answer style", "回答スタイルを追加") : L("添加润色风格", "Add polish style", "整えるスタイルを追加")
    }
    private static var helpTitle: String { L("帮回", "Help Reply", "返信アシスト") }
    private static func helpHint(_ model: KeyboardModel) -> String {
        let styleName = model.settings.selectedStyle?.displayName ?? L("润色", "Polish", "整える")
        return L("用「\(styleName)」", "in \"\(styleName)\"", "「\(styleName)」で")
    }

    var body: some View {
        let styles = answer ? model.settings.answerStyles : model.settings.styles
        let selectedID = answer ? model.settings.selectedAnswerStyle?.id : model.settings.selectedStyle?.id
        // 润色风格框最上面一行「帮回」（帮回并入润色）：点了就帮回，图钉钉到 AI 栏或取消。
        let helpSection = Self.help(model: model, row: row)
        let natural = DropdownMetrics.naturalHeight(count: styles.count, help: helpSection)
        let height = max(Self.minimumHeight(model: model, row: row), min(natural, maxHeight))
        // 列表那一块（帮回一行不算）能看到多高、整个多高：量到了用量的。
        let region = listRegion ?? height - DropdownMetrics.inset * 2 - (helpSection ? DropdownMetrics.helpHeight : 0)
        let content = listContent ?? CGFloat(styles.count) * DropdownMetrics.itemHeight + DropdownMetrics.addHeight
        let fades = DropdownMetrics.fades(region: region, content: content, offset: listOffset)
        let bar = DropdownMetrics.scrollBar(region: region, content: content, offset: listOffset)
        let shape = RoundedRectangle(cornerRadius: 12, style: .continuous)
        VStack(alignment: .leading, spacing: 0) {
            if helpSection {
                helpRow
                Rectangle().fill(DropdownStyle.hint.opacity(0.25)).frame(height: 0.5).padding(.vertical, 3)
            }
            ScrollViewReader { reader in
                ScrollView(.vertical, showsIndicators: false) {
                    VStack(spacing: 0) {
                        ForEach(styles) { style in
                            item(style, selected: style.id == selectedID).id(style.id)
                        }
                        addRow
                    }
                    // 直接读列表在滚动区里的位置和高（同 AIKeyStrip，不走 preference）。
                    .background(GeometryReader { inner in
                        let frame = inner.frame(in: .named("styleDropdownList"))
                        Color.clear
                            .onAppear { trackList(frame) }
                            .onChange(of: frame) { trackList($0) }
                    })
                }
                // 滚动区自己多高（列表能看到的那一块）。
                .background(GeometryReader { outer in
                    Color.clear
                        .onAppear { trackRegion(outer.size.height) }
                        .onChange(of: outer.size.height) { trackRegion($0) }
                })
                // 渐隐只用下面的遮罩，不要 iOS 26 滚动区边缘的渐变模糊（同 AI 栏）。
                .hidingScrollEdgeEffect()
                .coordinateSpace(name: "styleDropdownList")
                .scrollDisabled(natural <= maxHeight)
                .onAppear { if let selectedID, natural > maxHeight { reader.scrollTo(selectedID, anchor: .center) } }
            }
            // 上面还有被遮住的就上面 28 渐隐，下面还有就下面渐隐；滑到头那边收掉，0.15 秒（SD1 ③，做法同 AIKeyStrip）。
            .mask {
                VStack(spacing: 0) {
                    LinearGradient(colors: [.black.opacity(0), .black], startPoint: .top, endPoint: .bottom)
                        .frame(height: fades.top ? DropdownMetrics.fade : 0)
                    Color.black
                    LinearGradient(colors: [.black, .black.opacity(0)], startPoint: .top, endPoint: .bottom)
                        .frame(height: fades.bottom ? DropdownMetrics.fade : 0)
                }
                .animation(animateFade ? .easeOut(duration: 0.15) : nil, value: fades.top)
                .animation(animateFade ? .easeOut(duration: 0.15) : nil, value: fades.bottom)
            }
            // 右边一条 3 宽的细滚动条（SD1 ④）：放不下时一直在，离框右边 2（在图钉点按区外面），不接点按。
            .overlay(alignment: .topTrailing) {
                if let bar {
                    Capsule()
                        .fill(DropdownStyle.scrollBar)
                        .frame(width: 3, height: bar.height)
                        .offset(x: DropdownMetrics.inset - 2, y: bar.y)
                        .allowsHitTesting(false)
                        .accessibilityHidden(true)
                }
            }
        }
        .padding(DropdownMetrics.inset)
        .frame(width: width, height: height, alignment: .top)
        .background(shape.fill(DropdownStyle.fill)
            .shadow(color: Color(red: 30 / 255, green: 40 / 255, blue: 80 / 255).opacity(0.22), radius: 12, y: 8))
        // 深色下和按键颜色接近：加一圈细边（和拼音键弹框一样）。
        .overlay(shape.strokeBorder(DropdownStyle.stroke, lineWidth: 0.5))
        .accessibilityElement(children: .contain)
        .accessibilityLabel(answer ? L("问答风格", "Answer style", "回答スタイル") : L("润色风格", "Polish style", "整えるスタイル"))
    }

    /// 列表滑动、或者列表高变了。高变了（换了问答 / 润色、风格增减）那一下渐隐不动画。
    private func trackList(_ frame: CGRect) {
        let heightChanged = listContent.map { abs($0 - frame.height) > 0.25 } ?? true
        let moved = abs(listOffset + frame.minY) > 0.25
        guard heightChanged || moved else { return }
        if heightChanged {
            listContent = frame.height
            sizeChangedAt = Date()
        }
        if moved { listOffset = -frame.minY }
        // 刚变过尺寸（0.3 秒内）时的位置变化多半是跟着尺寸变的（打开时滚到当前那条、高度变了停在两头），也不动画。
        let animate = !heightChanged && Date().timeIntervalSince(sizeChangedAt) > 0.3
        if animateFade != animate { animateFade = animate }
    }

    /// 滚动区高变了（打开、键盘高度变了）：那一下渐隐不动画。
    private func trackRegion(_ height: CGFloat) {
        guard listRegion.map({ abs($0 - height) > 0.25 }) ?? true else { return }
        listRegion = height
        sizeChangedAt = Date()
        if animateFade { animateFade = false }
    }

    /// 最上面一行「↩ 帮回 · 用『正式』 📌」（帮回并入润色 §2 入口①）：点这一行 = 用当前润色风格帮回，框收起；
    /// 图钉就是「复制后弹出帮回键」开关（T96，和 App 里的同步），框不收，不占 N / 5。有待回的复制时行底浅绿，不再有红点。
    private var helpRow: some View {
        let pinned = model.helpPopupOn
        let pending = model.helpShowsPending
        let hint = Self.helpHint(model)
        return HStack(spacing: 0) {
            Button { model.helpRowTapped() } label: {
                // 字和图标之间 6，后面至少空 4 再到图钉（宽度按 DropdownMetrics.helpWidth 算）。
                HStack(spacing: 0) {
                    HStack(spacing: 6) {
                        HelpIcon(size: 16)
                        Text(Self.helpTitle)
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundStyle(HelpStyle.title)
                            .lineLimit(1)
                            .fixedSize()
                        Text(hint)
                            .font(.system(size: 12.5))
                            .foregroundStyle(DropdownStyle.hint)
                            .lineLimit(1)
                            .truncationMode(.tail)
                            .padding(.leading, 2)
                    }
                    Spacer(minLength: 4)
                }
                .padding(.leading, 10)
                .frame(height: DropdownMetrics.itemHeight)
                .contentShape(Rectangle())
            }
            .buttonStyle(KeyPressStyle())
            .accessibilityLabel(Self.helpTitle + "，" + hint)
            .accessibilityHint(pending ? L("回复刚复制的那句话", "Reply to what you just copied", "コピーした内容に返信")
                               : L("回复剪贴板里的那句话", "Reply to the text on the clipboard", "クリップボードの内容に返信"))
            Button { model.toggleHelpPopup() } label: {
                Image(systemName: pinned ? "pin.fill" : "pin")
                    .font(.system(size: 13, weight: .semibold))
                    .rotationEffect(.degrees(45))
                    .foregroundStyle(pinned ? HelpStyle.title : DropdownStyle.hint)
                    .frame(width: 36, height: DropdownMetrics.itemHeight)
                    .contentShape(Rectangle())
            }
            .buttonStyle(KeyPressStyle())
            .accessibilityLabel(L("复制后弹出帮回键", "Show Help Reply key after copying", "コピー後に返信アシストキーを表示"))
            .accessibilityValue(pinned ? L("开", "On", "オン") : L("关", "Off", "オフ"))
        }
        .background(RoundedRectangle(cornerRadius: 8, style: .continuous).fill(pending ? HelpStyle.doneFill : Color.clear))
    }

    /// 最后一行「＋ 添加润色风格 / 问答风格」（v308）：打开 App 里对应的风格列表。
    private var addRow: some View {
        Button {
            model.aiRow = nil
            model.showAppHint(.prompts)
        } label: {
            // ＋ 占 18 宽、和字之间 6（宽度按 DropdownMetrics.addWidth 算）。
            HStack(spacing: 6) {
                Image(systemName: "plus")
                    .font(.system(size: 15))
                    .frame(width: 18)
                Text(Self.addTitle(answer: answer))
                    .font(.system(size: 15))
                    .lineLimit(1)
                    .minimumScaleFactor(0.8)
            }
            .foregroundStyle(DropdownStyle.selectedText)
            .padding(.horizontal, 10)
            .frame(maxWidth: .infinity, minHeight: DropdownMetrics.addHeight, alignment: .leading)
            .contentShape(Rectangle())
        }
        .buttonStyle(KeyPressStyle())
    }

    private func item(_ style: StylePreset, selected: Bool) -> some View {
        let pinned = model.settings.isPinned(style.id)
        // 满 5 个再点这一行的空心图钉（SD1 ⑤）：行底浅红、名字换成红字「最多固定 5 个」、图钉变红抖一下，1.5 秒后变回。
        let limit = model.pinLimitHit == style.id
        return HStack(spacing: 0) {
            Button {
                answer ? model.selectAnswerStyle(style) : model.selectStyle(style)
            } label: {
                // 名字后面至少空 4，✓ 13（没选中也留着）、再 4 到图钉（宽度按 DropdownMetrics.itemWidth 算）。
                HStack(spacing: 0) {
                    Group {
                        if limit {
                            Text(KeyboardModel.pinLimitText)
                                .font(.system(size: 13, weight: .semibold))
                                .foregroundStyle(DropdownStyle.limitText)
                        } else {
                            Text(style.displayName)
                                .font(.system(size: 15, weight: selected ? .semibold : .regular))
                                .foregroundStyle(selected ? DropdownStyle.selectedText : DropdownStyle.text)
                        }
                    }
                    .lineLimit(1)
                    .truncationMode(.tail)
                    Spacer(minLength: 4)
                    Image(systemName: "checkmark")
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundStyle(DropdownStyle.selectedText)
                        .frame(width: 13)
                        .opacity(selected ? 1 : 0)
                        .padding(.trailing, 4)
                }
                .padding(.leading, 10)
                .frame(height: DropdownMetrics.itemHeight)
                .contentShape(Rectangle())
            }
            .buttonStyle(KeyPressStyle())
            .accessibilityLabel(style.displayName)
            .accessibilityAddTraits(selected ? .isSelected : [])
            // 图钉：空心没固定，实心主色已固定。点按区 36×36。
            Button { model.togglePin(style) } label: {
                Image(systemName: pinned ? "pin.fill" : "pin")
                    .font(.system(size: 13, weight: .semibold))
                    .rotationEffect(.degrees(45))
                    .foregroundStyle(limit ? DropdownStyle.limitText : pinned ? DropdownStyle.selectedText : DropdownStyle.hint)
                    .modifier(EmptyTapShake(trigger: model.pinLimitShakes[style.id] ?? 0))
                    .frame(width: 36, height: DropdownMetrics.itemHeight)
                    .contentShape(Rectangle())
            }
            .buttonStyle(KeyPressStyle())
            .accessibilityLabel(pinned ? L("取消固定", "Unpin", "固定を解除") : L("固定到 AI 栏", "Pin to AI bar", "AI バーに固定"))
        }
        .background(RoundedRectangle(cornerRadius: 8, style: .continuous)
            .fill(limit ? DropdownStyle.limitFill : selected ? DropdownStyle.selectedFill : Color.clear))
    }
}

private enum DropdownStyle {
    static func dynamic(_ light: UInt32, _ dark: UInt32) -> Color {
        func color(_ hex: UInt32) -> UIColor {
            UIColor(red: CGFloat(hex >> 16 & 0xFF) / 255, green: CGFloat(hex >> 8 & 0xFF) / 255, blue: CGFloat(hex & 0xFF) / 255, alpha: 1)
        }
        return Color(UIColor { $0.userInterfaceStyle == .dark ? color(dark) : color(light) })
    }
    /// 浅色白底；深色 #5C5C60，比按键（#474749）亮一档，盖在按键上分得清（同拼音键弹框）。
    static let fill = dynamic(0xFFFFFF, 0x5C5C60)
    static let stroke = Color(UIColor { $0.userInterfaceStyle == .dark ? UIColor(white: 1, alpha: 0.12) : .clear })
    static let selectedFill = dynamic(0xECEAFD, 0x2E2766)
    static let selectedText = dynamic(0x5B4BE8, 0xC9C1FF)
    static let text = dynamic(0x1C1C1E, 0xFFFFFF)
    static let hint = dynamic(0x8E8E93, 0xAEAEB2)
    /// 细滚动条（SD1 ④）：浅色 rgba(60,60,67,.32)，深色 rgba(255,255,255,.38)。
    static let scrollBar = Color(UIColor {
        $0.userInterfaceStyle == .dark ? UIColor(white: 1, alpha: 0.38) : UIColor(red: 60 / 255, green: 60 / 255, blue: 67 / 255, alpha: 0.32)
    })
    /// 满 5 个再点空心图钉那一行（SD1 ⑤）：浅红底、红字。
    static let limitFill = dynamic(0xFDE8E8, 0x4A1F1F)
    static let limitText = dynamic(0xD92D20, 0xFF8A80)
}

// MARK: - 识意框：问问题或提要求

/// 识意框（MG2）：回答卡下半格，左右内边 12、15pt 字，一行；问题太长从开头省略，不挤右边的联网按钮。
/// 抽屉展开时键盘打的字进这里，打拼音时候选栏照常出在 AI 栏；重新展开时整段全选，直接打字覆盖。
struct AskField: View {
    @ObservedObject var model: KeyboardModel
    /// iPad 回答卡右边的识意框（PadAskArea）：字从左上角起、最多两行；「点这里输入」和联网键不放在框里（联网在框右边）。
    var boxed = false

    private static func makeCaret(height: CGFloat) -> UIImage {
        UIGraphicsImageRenderer(size: CGSize(width: 2, height: height)).image { _ in
            UIBezierPath(roundedRect: CGRect(x: 0, y: 0, width: 2, height: height), cornerRadius: 1).fill()
        }.withRenderingMode(.alwaysTemplate)
    }
    private static let tallCaret = makeCaret(height: 19)
    /// 紧凑版（T104）光标 16 高。
    private static let shortCaret = makeCaret(height: 16)

    /// iPhone 竖屏回答卡下半格（T104，AC3 定稿 A）：识意行 30 高，打的字 13.5、占位灰字 13、右边小字 11.5、
    /// 「使用联网查询」22 高 12pt。横屏、iPad 照旧。
    private var compact: Bool { !boxed && KeyboardMetrics.compactCard }
    private var caret: UIImage { compact ? Self.shortCaret : Self.tallCaret }
    /// 框里打的字的字号（和 body 里的 .font 一样），量字用。
    private var textFont: UIFont { .systemFont(ofSize: compact ? 13.5 : 15) }
    /// 夹在字中间的光标图多大、往下挪多少（和 line(caretVisible:) 里画的一样）：两行框排字时垫一样大的占位（AJ1）。
    private var caretBounds: CGRect {
        CGRect(x: 0, y: compact ? -3 : -4, width: caret.size.width, height: caret.size.height)
    }

    /// 框里那一行字在键盘里的框（按它量点在第几个字上、箭头对着哪；bug #73）。
    @State private var lineFrame: CGRect = .zero
    /// 整个识意框在键盘里的框（菜单从它下沿弹）：交给点按层算菜单在哪，和 KeyboardView 画的是同一个（0.99 复审 AI1）。
    @State private var fieldFrame: CGRect = .zero
    /// 点框之前露着的那截从第几个字起：点完光标还在这截里就不换，框里不跳（见 AskFieldLayout.Line 的 keep）。
    @State private var kept: Kept?

    /// 记下的起点连同它前面那些字：前面的字改了（删了、粘了、换了一段）就不算数，免得记的第几个字对不上、换一截显示
    /// （0.99 复审 #302）。在光标处打字、删字、拿空格拖光标，前面的字不变，照旧不跳。
    private struct Kept: Equatable {
        var start: Int
        var prefix: String

        /// 照这串字排时还算不算数：开头还是记下时那些字。
        func keep<S: Sequence>(in text: S) -> Int? where S.Element == Character {
            text.starts(with: prefix) ? start : nil
        }
    }

    var body: some View {
        // 帮回等着的时候（HW1 ①）识意框不算在编辑：灰字「先说要求？点这里…」，点一下才停下来进编辑。
        let editing = model.askEditing
        HStack(alignment: boxed ? .top : .center, spacing: 8) {
            Group {
                if editing {
                    TimelineView(.periodic(from: .now, by: 0.5)) { context in
                        let on = Int(context.date.timeIntervalSinceReferenceDate * 2) % 2 == 0 || model.isComposing
                        line(caretVisible: on)
                    }
                } else {
                    line(caretVisible: nil)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .contentShape(Rectangle())
            .background {
                GeometryReader { geo in
                    Color.clear.preference(key: AskLineFrameKey.self, value: geo.frame(in: .named("keyboard")))
                }
            }
            // 点一下进编辑、挪光标，按住弹菜单（bug #73，AF1）。盖满整个识意框（见 touchOutset）。
            .overlay {
                let outset = touchOutset
                AskFieldTouch(onTap: { touched(at: $0, long: false) },
                              onLongPress: { touched(at: $0, long: true) },
                              menu: menuSource(field: fieldFrame).map { (source: $0, width: CardEditMenu.width(model.askMenuItems)) },
                              lineOrigin: CGPoint(x: outset.leading, y: outset.top),
                              onOutside: { model.showAskMenu(nil) })
                    .padding(EdgeInsets(top: -outset.top, leading: -outset.leading, bottom: -outset.bottom, trailing: -outset.trailing))
            }
            // VoiceOver：整行读成一个输入框，读出框里的字；轻点两下开始在这里打字。
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(L("识意输入框", "Ask field", "たずねる入力欄"))
            .accessibilityValue(model.instruction.isEmpty ? placeholder : model.instruction + model.composition)
            .accessibilityHint(editing ? L("正在输入", "Typing here", "入力中") : L("轻点两下在这里输入", "Double-tap to type here", "ダブルタップしてここに入力"))
            .accessibilityAddTraits(editing ? [.isButton, .isSelected] : .isButton)
            .accessibilityAction { model.focusAsk() }
            // 识意框的编辑动作（AF1）：按当时能用的列出来。剪贴板有没有字只在开着 VoiceOver 时看（每次重画都问一次系统不值得）。
            .accessibilityActions {
                if UIAccessibility.isVoiceOverRunning, UIPasteboard.general.hasStrings {
                    Button(KeyboardModel.CardMenuItem.paste.title) { model.pasteInAsk() }
                }
                // 没开完全访问写不进系统剪贴板：不给全选、剪切、拷贝（0.99 复审 #302、#303，和长按菜单一样）。
                if !model.instruction.isEmpty, !(editing && model.askSelected), model.hasFullAccess {
                    Button(KeyboardModel.CardMenuItem.selectAll.title) { model.selectAllInAsk(showingMenu: false) }
                }
                if editing, model.askSelected, !model.instruction.isEmpty, model.hasFullAccess {
                    Button(KeyboardModel.CardMenuItem.copy.title) { model.copyAskText() }
                    Button(KeyboardModel.CardMenuItem.cut.title) { model.cutAskText() }
                }
            }
            // 未激活、空着：右边 12pt「点这里输入」。
            if !boxed, !editing, model.instruction.isEmpty {
                Text(L("点这里输入", "Tap to type", "タップして入力"))
                    .font(.system(size: compact ? 11.5 : 12))
                    .foregroundStyle(Brand.askFaint)
                    .lineLimit(1)
                    .fixedSize()
                    .onTapGesture { model.focusAsk() }
                    .accessibilityHidden(true)
            }
            // 识意框右边不再放帮回按钮（T96）：开着时 AI 栏上有弹出的帮回键，关着时有润色键。
            if !boxed { searchButton }
        }
        .padding(.leading, boxed ? 10 : 12)
        .padding(.trailing, boxed ? 10 : 12)
        .padding(.vertical, boxed ? 7 : 0)
        .font(.system(size: compact ? 13.5 : 15))
        .frame(maxHeight: .infinity, alignment: boxed ? .top : .center)
        .onPreferenceChange(AskLineFrameKey.self) { frame in
            if frame != lineFrame { lineFrame = frame }
        }
        // 菜单开着：把从哪里弹交给 KeyboardView，盖在整个键盘最上面画；整个框记下来交给点按层（AI1）。
        .background {
            GeometryReader { geo in
                let field = geo.frame(in: .named("keyboard"))
                Color.clear
                    .preference(key: AskFieldFrameKey.self, value: field)
                    .preference(key: AskMenuSourceKey.self, value: menuSource(field: field))
            }
        }
        .onPreferenceChange(AskFieldFrameKey.self) { frame in
            if frame != fieldFrame { fieldFrame = frame }
        }
    }

    // MARK: 长按菜单（bug #73，design/ask-field-edit AF1）

    /// 点按层从那一行字往外伸多少，盖满整个识意框（0.99 复审 #303 AJ2：原来只盖那一行字，iPad 框里只有一行字时，
    /// 框的下半截点、按住都没反应）。iPad 框四边都伸；iPhone 只伸上下和左边，右边是「点这里输入」和联网键。
    /// 点在字上面、下面按第一行、最后一行算，点在左边按开头算。
    private var touchOutset: EdgeInsets {
        guard fieldFrame.width > 0, lineFrame.width > 0 else { return EdgeInsets() }
        return EdgeInsets(top: max(lineFrame.minY - fieldFrame.minY, 0),
                          leading: max(lineFrame.minX - fieldFrame.minX, 0),
                          bottom: max(fieldFrame.maxY - lineFrame.maxY, 0),
                          trailing: boxed ? max(fieldFrame.maxX - lineFrame.maxX, 0) : 0)
    }

    /// 菜单开着时从哪里弹：箭头对着光标（②），全选着对着整段字的中间（③）。field 是整个识意框（还没量到时用那一行字的框）。
    private func menuSource(field: CGRect) -> AskMenuSource? {
        guard let menu = model.askMenu, model.askEditing, lineFrame.width > 0 else { return nil }
        let text = AskFieldLayout.display(model.instruction)
        var anchor: CGFloat = 0
        if !text.isEmpty {
            if menu == .selection {
                anchor = lineLayout(text).drawnWidth / 2
            } else if boxed, !model.askSelected {
                let characters = Array(text)
                let window = boxLayout(characters)
                let caretAt = window.shownIndex(model.instructionCaret)
                anchor = AskFieldLayout.boxedX(caretAt, shown: window.shown(characters), font: textFont, width: lineFrame.width,
                                               caret: AskFieldLayout.BoxCaret(at: caretAt, bounds: caretBounds))
            } else {
                // 光标图 2pt 宽，箭头对着它的中间。
                anchor = lineLayout(text).x(model.instructionCaret) + 1
            }
        }
        return AskMenuSource(field: field.width > 0 ? field : lineFrame, line: lineFrame, anchorX: lineFrame.minX + anchor)
    }

    /// 这一行现在怎么画的（line(caretVisible:) 就照它画）：打字时字中间插着光标图，光标一直露着；全选着露末尾那截。
    private func lineLayout(_ text: String) -> AskFieldLayout.Line {
        let selected = model.askSelected
        let caret = min(model.instructionCaret, text.count)
        return lineWindow(text, caretImage: model.askEditing && !selected ? caret : nil, focus: selected ? text.count : caret)
    }

    /// iPad 框里两行现在露哪一截（line(caretVisible:) 就照它画）：光标一直露着；在框里打字时画着光标图。
    private func boxLayout(_ characters: [Character]) -> AskFieldLayout.Window {
        boxWindow(characters, focus: min(model.instructionCaret, characters.count), caret: model.askEditing)
    }

    private func boxWindow(_ characters: [Character], focus: Int, caret: Bool) -> AskFieldLayout.Window {
        AskFieldLayout.boxWindow(characters, font: textFont, width: lineFrame.width, focus: focus,
                                 caret: caret ? caretBounds : nil, keep: kept?.keep(in: characters))
    }

    private func lineWindow(_ text: String, caretImage: Int?, focus: Int) -> AskFieldLayout.Line {
        AskFieldLayout.Line(offsets: AskFieldLayout.offsets(text, font: textFont), caretImage: caretImage,
                            ellipsis: AskFieldLayout.ellipsisWidth(textFont), width: lineFrame.width, focus: focus, keep: kept?.keep(in: text))
    }

    /// 点、按住识意框：先记下现在露着的那截，再按点在第几个字后面挪光标、弹菜单。
    /// 在框里拼着拼音时点了不挪光标，也不记（框里画的连着拼音，和不连拼音算的那截对不上）。
    private func touched(at point: CGPoint, long: Bool) {
        let index = index(at: point)
        let text = AskFieldLayout.display(model.instruction)
        if !text.isEmpty, lineFrame.width > 0, !(model.target == .instruction && model.isComposing) {
            let start = boxed && !model.askSelected ? boxLayout(Array(text)).start : lineLayout(text).start
            let next = Kept(start: start, prefix: String(text.prefix(start)))
            if kept != next { kept = next }
        }
        if long { model.askFieldLongPressed(at: index) } else { model.askFieldTapped(at: index) }
    }

    /// 手指点在这一行的 point 处：是第几个字后面。正在拼拼音时不算（nil）。
    private func index(at point: CGPoint) -> Int? {
        if model.target == .instruction, model.isComposing { return nil }
        let text = AskFieldLayout.display(model.instruction)
        guard !text.isEmpty else { return 0 }
        guard lineFrame.width > 0 else { return nil }
        // iPad 框里两行（全选着照样一行）：按画出来的字（连「…」）排，点在哪个分界再换回原文。
        if boxed, !model.askSelected {
            let characters = Array(text)
            let window = boxLayout(characters)
            // 在框里打字时画着光标图：照画的那样垫占位（AJ1）。
            let mark = model.askEditing
                ? AskFieldLayout.BoxCaret(at: window.shownIndex(min(model.instructionCaret, characters.count)), bounds: caretBounds)
                : nil
            let shown = AskFieldLayout.boxedIndex(at: point, shown: window.shown(characters), font: textFont,
                                                  width: lineFrame.width, caret: mark)
            return window.textIndex(shown: shown)
        }
        return lineLayout(text).index(at: point.x)
    }

    /// 「使用联网查询」（MG6）：28 高、圆角 14，问答浅蓝底、1pt 天蓝 40% 内描边；联网过的回答换成灰字「已联网 · Kimi」（MG7）。
    @ViewBuilder
    private var searchButton: some View {
        if !model.isRunning, model.session?.currentIsAnswer == true, let searchedBy = model.session?.currentSearchedBy {
            Label(L("已联网 · \(searchedBy)", "Searched · \(searchedBy)", "検索済み · \(searchedBy)"), systemImage: "globe")
                .font(.system(size: compact ? 11.5 : 12))
                .foregroundStyle(.secondary)
                .lineLimit(1)
                .fixedSize()
        } else if model.canForceSearch {
            Button { model.forceWebSearch() } label: {
                Label(L("使用联网查询", "Search the web", "ウェブで調べる"), systemImage: "globe")
                    .font(.system(size: compact ? 12 : 13, weight: .semibold))
                    .lineLimit(1)
                    .padding(.leading, 7)
                    .padding(.trailing, 9)
                    .frame(height: compact ? 22 : 28)
                    .foregroundStyle(Brand.modeAnswerText)
                    .background(Capsule().fill(Brand.modeAnswerFill))
                    .overlay(Capsule().strokeBorder(Brand.answerBorder.opacity(0.4), lineWidth: 1))
                    .fixedSize()
            }
            .buttonStyle(KeyPressStyle())
        }
    }

    private var placeholder: String {
        // 帮回开始前等着（HW1 ①）、点识意框停下来以后（HW1 ②）。
        if let wait = model.helpWait {
            return wait.interrupted
                ? L("想怎么回？写好点「帮回」", "How should it reply? Tap Reply when ready", "どう返す？書けたら「返信」")
                : L("先说要求？点这里，不点就自动回", "Add a request first? Tap here, or wait", "指示を書くならタップ。待つと自動で返信。")
        }
        // 弹出了帮回键、输入框空（T96 图 ③）：框里写的是怎么回。
        if model.helpReplyHint {
            return L("想怎么回？可以留空", "How to reply? Can be left blank", "どう返す？空欄でも OK")
        }
        // 帮回出了一版（HR1 第 1 条）：可以补要求再点帮回重写。
        if model.helpAgainHint {
            return L("补充要求，再点「帮回」重写", "Add a request, then tap Reply again", "指示を書いて、もう一度「返信」")
        }
        return L("问个问题，或说说这段话想怎么改", "Ask anything, or say how to change it", "質問するか、どう直すかを書いてください")
    }

    /// 光标前、正在拼的拼音（紫色下划线）、光标、光标后。全选时整段垫浅紫底。写长了从开头省略，光标那头总露着。
    @ViewBuilder
    private func line(caretVisible: Bool?) -> some View {
        // 换行显示成空格，一行放得下（AF1：粘贴的字有换行时按一行显示）。
        let text = AskFieldLayout.display(model.instruction)
        let composing = model.target == .instruction ? model.composition : ""
        if text.isEmpty && composing.isEmpty {
            Text(placeholder)
                .font(.system(size: compact ? 13 : 15))
                .foregroundStyle(caretVisible == nil ? Brand.askFaint : Brand.askPlaceholderActive)
                .lineLimit(boxed ? 2 : 1)
                .minimumScaleFactor(model.helpReplyHint || model.helpWait != nil || model.helpAgainHint ? 0.75 : 1)
                .overlay(alignment: .leading) {
                    if let caretVisible { caretImage(caretVisible).offset(x: -2) }
                }
        } else if model.askSelected {
            HStack(spacing: 0) {
                Text(verbatim: selectedShown(text))
                    .foregroundStyle(Brand.askText)
                    .lineLimit(1)
                    .truncationMode(.head)
                    .background(RoundedRectangle(cornerRadius: 3).fill(Brand.askSelection).padding(.vertical, -2))
                Text(composing).foregroundStyle(Brand.askText).underline(color: Brand.askCaret).lineLimit(1)
            }
        } else if lineFrame.width > 0 {
            // 照算的那一截画（一行 lineWindow、iPad 两行 boxWindow），光标（连正在拼的拼音）一直露着，
            // 点的位置和画的对得上（bug #73）。
            let characters = Array(text)
            let split = min(model.instructionCaret, characters.count)
            let all = Array(String(characters[..<split]) + composing + String(characters[split...]))
            let caretAt = min(split + composing.count, all.count)
            let window = boxed
                ? boxWindow(all, focus: caretAt, caret: caretVisible != nil)
                : lineWindow(String(all), caretImage: caretVisible == nil ? nil : caretAt, focus: caretAt).window
            (Text(verbatim: window.headCut ? "…" : "")
                + Text(verbatim: window.slice(all, 0, split))
                + Text(verbatim: window.slice(all, split, caretAt)).underline(color: Brand.askCaret)
                + (caretVisible.map { Text(Image(uiImage: caret)).foregroundColor(Brand.askCaret.opacity($0 ? 1 : 0)).baselineOffset(compact ? -3 : -4) } ?? Text(""))
                + Text(verbatim: window.slice(all, caretAt, all.count))
                + Text(verbatim: window.tailCut ? "…" : ""))
                // 未激活时留着的字变灰。
                .foregroundStyle(caretVisible == nil ? Brand.askSub : Brand.askText)
                .lineLimit(boxed ? 2 : 1)
                .truncationMode(.tail)
        } else {
            let split = text.index(text.startIndex, offsetBy: min(model.instructionCaret, text.count))
            let atEnd = split == text.endIndex
            (Text(text[..<split])
                + Text(composing).underline(color: Brand.askCaret)
                + (caretVisible.map { Text(Image(uiImage: caret)).foregroundColor(Brand.askCaret.opacity($0 ? 1 : 0)).baselineOffset(compact ? -3 : -4) } ?? Text(""))
                + Text(text[split...]))
                // 未激活时留着的字变灰。
                .foregroundStyle(caretVisible == nil ? Brand.askSub : Brand.askText)
                .lineLimit(boxed ? 2 : 1)
                .truncationMode(atEnd ? .head : .tail)
        }
    }

    /// 全选着露出来的字：放不下时是「…」加末尾那截（和 lineLayout 一样算）。
    private func selectedShown(_ text: String) -> String {
        guard lineFrame.width > 0 else { return text }
        let window = lineWindow(text, caretImage: nil, focus: text.count)
        return (window.headCut ? "…" : "") + window.slice(Array(text), 0, text.count)
    }

    private func caretImage(_ visible: Bool) -> some View {
        Image(uiImage: caret).foregroundStyle(Brand.askCaret.opacity(visible ? 1 : 0))
    }
}


/// iPad 回答卡右边的识意区（PK7 ②、PK15，16:01）：约四成宽。识意框两行高、填满卡片，白底圆角，打字时紫框；
/// 「🌐 联网」「✓ 确认」收起（卡高 80）时上下叠在最右边，展开（120）时并排放在识意框下面，不留空白。
/// 确认 = 点回车的识意（交给 AI 判断改写还是回答，执行中点了是停止；11-23 cvbk「再改按钮改成确认按钮」，原来写「✨ 再改」）；联网 = 识意框右边那颗「使用联网查询」（MG6），
/// 不能用时变淡，联网过的回答写「已联网」。
struct PadAskArea: View {
    @ObservedObject var model: KeyboardModel
    let tall: Bool

    private var box: RoundedRectangle { RoundedRectangle(cornerRadius: 9, style: .continuous) }

    var body: some View {
        let active = model.target == .instruction && !model.helpWaiting
        let field = AskField(model: model, boxed: true)
            .background(box.fill(KeyStyle.charKey))
            .overlay(box.strokeBorder(active ? Brand.askCaret : Brand.blockHair, lineWidth: active ? 1.5 : 0.5))
        Group {
            if tall {
                VStack(spacing: 6) {
                    field
                    HStack(spacing: 6) {
                        searchButton
                        rerunButton
                    }
                    .frame(height: 30)
                }
            } else {
                HStack(spacing: 6) {
                    field
                    VStack(spacing: 6) {
                        searchButton
                        rerunButton
                    }
                    .frame(width: 66)
                }
            }
        }
        .padding(8)
    }

    private var searchButton: some View {
        let searched = model.session?.currentIsAnswer == true && model.session?.currentSearchedBy != nil && !model.isRunning
        let enabled = model.canForceSearch
        return Button { model.forceWebSearch() } label: {
            Label(searched ? L("已联网", "Searched", "検索済み") : L("联网", "Web", "ウェブ"), systemImage: "globe")
                .font(.system(size: 12.5, weight: .semibold))
                .lineLimit(1)
                .minimumScaleFactor(0.7)
                .foregroundStyle(searched ? Color.secondary : Brand.modeAnswerText)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(RoundedRectangle(cornerRadius: 8, style: .continuous).fill(Brand.modeAnswerFill))
                .overlay(RoundedRectangle(cornerRadius: 8, style: .continuous)
                    .strokeBorder(Brand.answerBorder.opacity(0.4), lineWidth: 1))
                .contentShape(Rectangle())
        }
        .buttonStyle(KeyPressStyle())
        .disabled(!enabled)
        .opacity(enabled || searched ? 1 : 0.4)
        .accessibilityLabel(searched ? L("已联网", "Searched the web", "検索済み") : L("使用联网查询", "Search the web", "ウェブで調べる"))
    }

    private var rerunButton: some View {
        let running = model.isRunning
        return Button { model.enterAskTapped() } label: {
            HStack(spacing: 3) {
                Image(systemName: running ? "stop.fill" : "checkmark")
                    .font(.system(size: 11, weight: .semibold))
                Text(running ? L("停止", "Stop", "停止") : L("确认", "Confirm", "確定"))
                    .font(.system(size: 13, weight: .semibold))
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)
            }
            .foregroundStyle(Color.white)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(RoundedRectangle(cornerRadius: 8, style: .continuous).fill(Brand.purple))
            .contentShape(Rectangle())
        }
        .buttonStyle(KeyPressStyle())
        .accessibilityLabel(running ? L("停止", "Stop", "停止") : L("确认：按框里写的改写或回答", "Confirm: rewrite or answer with what you typed", "確定：入力内容で書き直すか回答"))
    }
}

// MARK: - 停止图标（PS6）

/// 执行中按键上的停止图标：26×15 胶囊（两端半圆），白 18% 底、白 38% 细边；中间 6.4pt 白色圆角方块；
/// 一段白色高光沿边每 1.2 秒绕一圈。开始生成时淡入（略放大），停止 / 完成后淡回文字。logo 和小星照常动。
struct AIStopIcon: View {
    var running: Bool
    /// 关了发光动画或减弱动态效果：高光不绕圈，停在上边。
    var moving: Bool
    var tint: Color

    var body: some View {
        Group {
            if moving {
                // 不在执行时暂停逐帧重画：那时图标透明度是 0，但没暂停的 TimelineView(.animation) 照样每帧刷新，
                // 每颗 AI 键一个，键盘一显示主线程就一直被占（0.96 真机上弹键盘发卡）。暂停后停在最后一帧，淡出时不跳。
                TimelineView(.animation(minimumInterval: nil, paused: !running)) { context in
                    icon(phase: context.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 1.2) / 1.2)
                }
            } else {
                icon(phase: 0)
            }
        }
        .frame(width: 26, height: 15)
        .opacity(running ? 1 : 0)
        .scaleEffect(running ? 1 : 0.85)
        .animation(.easeInOut(duration: 0.25), value: running)
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }

    private func icon(phase: Double) -> some View {
        let length = 0.22
        let start = phase, end = phase + length
        return ZStack {
            Capsule().fill(tint.opacity(0.18))
            Capsule().strokeBorder(tint.opacity(0.38), lineWidth: 1.4)
            // 高光一段占周长 22%，绕到起点时分两截画。
            Capsule().inset(by: 0.8).trim(from: start, to: min(end, 1))
                .stroke(tint, style: StrokeStyle(lineWidth: 1.6, lineCap: .round))
            if end > 1 {
                Capsule().inset(by: 0.8).trim(from: 0, to: end - 1)
                    .stroke(tint, style: StrokeStyle(lineWidth: 1.6, lineCap: .round))
            }
            RoundedRectangle(cornerRadius: 1.5, style: .continuous).fill(tint).frame(width: 6.4, height: 6.4)
        }
    }
}

extension View {
    /// 执行中文字淡出（带一点模糊），停止后淡回来，和停止图标交叉淡变。
    func runningFade(_ running: Bool) -> some View {
        opacity(running ? 0 : 1)
            .blur(radius: running ? 2 : 0)
            .animation(.easeInOut(duration: 0.25), value: running)
    }
}
