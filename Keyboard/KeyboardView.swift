import SwiftUI

/// 键盘主体。
/// AI 栏永远紧贴按键上方，收起和展开是同一条：[抽屉] [✨] [改写风格 ▾] [问答风格 ▾] … [撤销|重做]；打拼音时这一行换成候选。
/// 展开抽屉时 AI 栏上面是回答卡和识意框一整块，左边一颗替换 / 插入键（MG2）；风格键在展开时换掉识意框，收着时往上浮起一行。
struct KeyboardView: View {
    @ObservedObject var model: KeyboardModel
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var lastNineToEnglishSwitch: UInt?

    private var inset: CGFloat { KeyboardMetrics.sidePadding + KeyboardMetrics.keyInsetX }
    private static let candidateActionWidth: CGFloat = 54
    private var quickEntryTrailing: CGFloat { inset + UndoRedoPair.width + QuickPanelEntry.gap }

    var body: some View {
        VStack(spacing: 0) {
            // 横屏九宫格（LN1）：提示卡、回答卡、AI 栏、候选都在按键中间那块里（LandscapeNineMiddle），上面什么都不加。
            let split = model.landscapeSplit
            // iPad 全宽 9 键（PK3）：AI 键、联想、候选、拼音都在按键旁边，没有拼音行和整行顶栏；回答卡、提示卡照样在上面。
            let padNine = model.padNine
            let _ = model.syncPadMetrics()
            if !split, let gate = model.gate {
                // 提示卡单独占上方，结果卡片和展开的一行先让开。
                GateCard(model: model, gate: gate)
                    .frame(height: KeyboardMetrics.gateHeight(gate))
                    .padding(.horizontal, inset)
                    .padding(.top, KeyboardMetrics.panelTop)
            } else if !split, model.aiExpanded {
                // 替换 / 插入键在结果卡左边，和卡片一样高；弹出方式的另一个按钮浮在下面一行上，所以这一块叠在最上层。
                // 自由编辑时左边的键收起，编辑框占满整行、连识意框那块一起用（FE3）。
                let freeEdit = model.target == .card
                // AI 帮回（帮回并入润色）也是这一张回答卡和替换键，颜色跟着功能走：帮回绿、问答天蓝、润色紫（cvbk 11-26）。
                HStack(spacing: KeyboardMetrics.resultKeyGap) {
                    if !freeEdit {
                        ResultKey(model: model)
                            .frame(width: KeyboardMetrics.resultKeyWidth)
                    }
                    ResultCard(model: model)
                }
                .frame(height: KeyboardMetrics.panelCardHeight(tall: freeEdit ? model.freeEditTall : model.cardTall,
                                                               freeEdit: freeEdit, aiLabel: model.showsAILabel))
                .overlay(alignment: .top) {
                    if model.freeEditToast {
                        FreeEditToast().offset(y: -2).transition(.opacity).allowsHitTesting(false)
                    }
                }
                .padding(.horizontal, inset)
                .padding(.top, KeyboardMetrics.panelTop)
                .zIndex(2)
            }
            if model.showsTrialReminder {
                TrialReminderStrip(model: model)
                    .frame(height: KeyboardMetrics.trialReminderHeight)
                    .padding(.horizontal, inset)
                    .padding(.top, KeyboardMetrics.panelTop)
            }
            // 拼音行一直占位，平时空着；打字时出拼音和细线，键盘高度不变（PY7）。
            // 拼音显示在侧边（F12）时没有这一行，拼音在九宫格左列 / 全键盘候选栏左边的拼音键里。
            // iPad 选了 9 键、切到英文全键盘时也没有这一行（PK19：和 9 键同高，高度里不算拼音行）。
            if !model.pinyinSide && !padNine && !model.padNineEnglish {
                // 拼音行压在候选栏上面一点：点击区往下伸 touchExtra（只伸点击区，显示和占的高度都不变），
                // 点在拼音和候选中间偏上的地方算拼音。分栏（横屏九宫格）时下面不是候选栏，不伸。
                let extra = split ? 0 : KeyboardMetrics.pinyinRowTouchExtra
                ZStack(alignment: .top) {
                    if let query = model.parts, query.dedicated {
                        PartsSpelling(model: model, query: query)
                    } else if model.pinyinRowShown {
                        HStack(spacing: 3) {
                            PinyinRow(model: model, touchExtra: extra)
                            if let query = model.parallelParts {
                                PartsEntry(model: model, revision: query.revision)
                                    .padding(.trailing, 8).padding(.bottom, extra)
                            }
                        }
                    }
                }
                .frame(maxWidth: .infinity)
                .frame(height: KeyboardMetrics.pinyinRowHeight + extra, alignment: .top)
                .padding(.bottom, -extra)
                .zIndex(1.5)
            }
            if !split && !padNine {
                let entry = model.visibleQuickPanelEntry
                ZStack {
                    // 候选栏一直留着、不打字时藏起来：放在 if 里的话每打完一个词它就被拆掉，下一个字母再整个重建（连同里面的滚动视图）。
                    candidateBar(reservingEntry: entry != nil && model.showsPredictions)
                        .opacity(showsCandidateBar ? 1 : 0)
                        .allowsHitTesting(showsCandidateBar)
                        .accessibilityHidden(!showsCandidateBar)
                    if !showsCandidateBar {
                        if model.target == .card {
                            CardEditHint(model: model, inset: inset)
                        } else {
                            AIBar(model: model, inset: inset, reservingEntry: entry != nil)
                        }
                    }
                }
                .frame(height: KeyboardMetrics.topRow)
                // 入口固定在横滑区外。出现候选时与撤销一起移除，不留触摸区或旁白焦点。
                .overlay(alignment: .trailing) {
                    if let entry {
                        let button = QuickPanelButton(entry: entry, fading: QuickPanelEntry.shouldFade(
                            lastSwitch: lastNineToEnglishSwitch, currentSwitch: model.nineToEnglishSwitches,
                            reduceMotion: reduceMotion
                        )) {
                            model.tapQuickPanelEntry(entry)
                        }
                        .id(entry.generation)
                        .padding(.trailing, quickEntryTrailing)
                        .transition(.identity)
                        if entry.placement == .phone {
                            button
                        } else {
                            // 分屏拖宽时即使仍是同一布局，也不把旧触点交给移动后的按钮。
                            GeometryReader { bar in
                                button.id(entry.placement).id(bar.size.width)
                                    .frame(maxWidth: .infinity, alignment: .trailing)
                            }
                        }
                    }
                }
                // 长按候选的小气泡朝下，盖在按键上（键盘画不到候选栏上面）。
                .overlay(alignment: .topLeading) {
                    if let menu = model.candidateMenu {
                        GeometryReader { geo in
                            CandidateMenuBubble(model: model, menu: menu, barWidth: geo.size.width)
                        }
                    }
                }
                // 拼音键的弹框（F12）：往下盖在按键上（键盘收着时上面没有地方可画），选完或点框外收起。
                .overlay(alignment: .topLeading) {
                    if model.pinyinPopoverOpen, model.pinyinKeyTitle != nil {
                        PinyinKeyPopover(model: model)
                            .padding(.leading, 4)
                            .offset(y: KeyboardMetrics.topRow + 4)
                    }
                }
                // 按住 ✨ 弹出的「问答」盖在按键上面；弹出时「改写」还要盖在回答卡（zIndex 2）上面。
                .zIndex(model.askHoldShowing || model.pinyinPopoverOpen ? 3 : 1)
            }
            KeysView(model: model)
                .padding(.horizontal, KeyboardMetrics.sidePadding)
                .layoutPriority(1)
                // 气泡开着时点按键区别处只关气泡，不打字。
                .overlay {
                    if model.candidateMenu != nil {
                        Color.black.opacity(0.001).onTapGesture { model.dismissCandidateMenu() }
                    }
                    if model.pinyinPopoverOpen {
                        Color.black.opacity(0.001).onTapGesture { model.pinyinPopoverOpen = false }
                    }
                }
                // 长按弹出的十字 / 备选 / 布局菜单会伸到上面一排：这时按键区整块盖在 AI 栏和回答卡上面，不被 ✨、风格键压住。
                // 剪贴板的长按菜单也一样（往上可以盖到 AI 栏）。
                // 按住字符键时，第一排的放大气泡会伸到 AI 栏、候选栏上面：这时按键区也要盖在上面，不然气泡里的字母被润色键、候选词挡住。
                // 单独看 keyPresses（PressedKeysZ），按下松开不让整个键盘重画。
                .modifier(PressedKeysZ(presses: model.keyPresses,
                                       base: model.cross != nil || model.enterCross != nil || model.alternates != nil || model.layoutMenu != nil || model.clipMenu != nil ? 4 : 0,
                                       raises: model.keyPopupPolicy.showsPopups && model.candidateMenu == nil && !model.askHoldShowing && !model.pinyinPopoverOpen))
        }
        // 横屏第一行离键盘上边 7（LN1、LN2）。左右不再另外留：系统横屏给键盘的宽已经让开了地球、话筒那两块。
        .padding(.top, KeyboardMetrics.boardTop)
        // 横屏九宫格和全键盘高度不一样（九宫格不带 AI 栏那一行）：中 / 英、换布局时跟着改高度。
        .onChange(of: model.landscapeSplit) { _ in model.heightMayChange?() }
        // iPad 9 键没有顶栏，切到符号页（全宽 26 键那种）、换布局时高度跟着变。
        .onChange(of: model.padNine) { _ in model.heightMayChange?() }
        // 系统给的高度不够时从顶上裁，按键始终完整贴在底部。
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottom)
        .background(boardBackground)
        // 使用指引「一键应用」后的小手指，画在键盘里面。
        .coachHandOverlay(model)
        // 润色风格 / 问答风格的下拉框（KB1、KB2）：从被点的那颗键下面往下弹，盖在按键上；点框外收起，被盖住的键不响应。
        .overlay(alignment: .topLeading) {
            if let row = model.aiRow, let chip = chipFrames[row] {
                GeometryReader { geo in
                    // iPad 9 键（PK3）：风格键竖排在一边，下拉框挨着那颗键往中间弹。
                    let sideways = model.padNine
                    let toLeft = model.settings.nineKeySide == .left
                    // 宽按内容（SD1 ②）：左边对着被点的键，靠右时往里挪，离键盘边至少 4；往旁边弹也用实际宽度算。
                    let width = StyleDropdown.width(model: model, row: row)
                    let rawX = sideways ? (toLeft ? chip.minX - width - 6 : chip.maxX + 6) : chip.minX
                    let x = min(max(rawX, 4), geo.size.width - width - 4)
                    // 9 键整个键盘只有按键那么高：往下放不下最矮的框（帮回 + 一条风格）时整个往上挪，不被键盘底边裁掉。
                    let lowest = geo.size.height - StyleDropdown.minimumHeight(model: model, row: row) - 6
                    let y = sideways ? max(min(chip.minY, lowest), 4) : chip.maxY + 4
                    ZStack(alignment: .topLeading) {
                        Color.black.opacity(0.001)
                            .onTapGesture { model.aiRow = nil }
                        StyleDropdown(model: model, row: row, width: width, maxHeight: geo.size.height - y - 6)
                            .offset(x: x, y: y)
                    }
                }
            }
        }
        // 长按固定键弹的「取消固定」（AK5）：从那颗键下面弹出，点框外收起。
        .overlay(alignment: .topLeading) {
            if model.pinMenu == KeyboardModel.helpPinID, let frame = pinFrames[KeyboardModel.helpPinID] {
                // 长按 AI 栏上的帮回键（11.4）：同样弹「取消固定」。
                GeometryReader { geo in
                    ZStack(alignment: .topLeading) {
                        Color.black.opacity(0.001)
                            .onTapGesture { model.pinMenu = nil }
                        UnpinBubble(model: model, style: nil)
                            .fixedSize()
                            .offset(x: min(max(frame.minX, 4), geo.size.width - 130), y: frame.maxY + 4)
                    }
                }
            } else if let id = model.pinMenu, let pin = model.settings.pinnedStyles.first(where: { $0.style.id == id }), let frame = pinFrames[id] {
                GeometryReader { geo in
                    ZStack(alignment: .topLeading) {
                        Color.black.opacity(0.001)
                            .onTapGesture { model.pinMenu = nil }
                        UnpinBubble(model: model, style: pin.style)
                            .fixedSize()
                            .offset(x: min(max(frame.minX, 4), geo.size.width - 130), y: frame.maxY + 4)
                    }
                }
            }
        }
        // 键盘不能打开 App（4.4.1）：要去 App 里设置的地方，写明去哪一页，请人自己打开。
        .overlay(alignment: .top) {
            if let place = model.appHint {
                Text(place.hint)
                    .font(.system(size: 12.5, weight: .semibold))
                    .multilineTextAlignment(.center)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 7)
                    .foregroundStyle(.white)
                    .background(RoundedRectangle(cornerRadius: 10, style: .continuous).fill(Color.black.opacity(0.78)))
                    .padding(.top, 6)
                    .padding(.horizontal, 12)
                    .transition(.opacity)
                    .allowsHitTesting(false)
            }
        }
        .coordinateSpace(name: "keyboard")
        // 挂在键盘根视图上，横屏九宫格没有顶栏也能记住切换。只让按钮图案淡入，触摸区立即就位。
        .onAppear { lastNineToEnglishSwitch = model.nineToEnglishSwitches }
        .onChange(of: model.nineToEnglishSwitches) { value in
            withAnimation(reduceMotion ? nil : .easeOut(duration: QuickPanelEntry.fadeDuration)) {
                lastNineToEnglishSwitch = value
            }
        }
        // 识意框的长按菜单（bug #73，AF1）：盖在整个键盘最上面。
        .overlayPreferenceValue(AskMenuSourceKey.self) { source in askMenu(source) }
        .onPreferenceChange(PinFrameKey.self) { frames in
            if frames != pinFrames { pinFrames = frames }
        }
        .onPreferenceChange(RowChipFrameKey.self) { frames in
            // 打拼音时 AI 栏换成候选栏、按钮不在了，沿用上次的位置。
            if !frames.isEmpty, frames != chipFrames { chipFrames = frames }
        }
        .clipped()
    }

    /// 键盘底色。拼音行在最上面时，键盘最顶上一截（拼音行那么高）从上往下由透明渐变到不透明，
    /// 接上系统键盘顶上那截液态玻璃，不留硬边；再往下全是不透明底色，盖住 Chrome 切回时系统按键的残影（GL1）。
    /// 系统给的高度比 keyboardHeight 多时，渐变不跟着拉长：多出来的那截和拼音行一样是不透明底色，不露一截渐变空白。
    /// 回答卡、风格一排、提示卡在最上面时整块不透明。
    @ViewBuilder
    private var boardBackground: some View {
        // #19（对齐清单 53）：键盘自己不画底色，露出系统给键盘的毛玻璃（和顶上 17 的系统条、地球键那条是同一块），
        // 顶边、底边都没有线，也不用渐变。按键、回答卡、识意框、拼音列、下拉框、菜单和面板各自的底色照旧。
        // 测试开关关掉时（Chrome 切回有系统按键残影）退回原来的不透明底色。
        // 不能用 .clear：完全透明的地方系统不把触摸交给键盘（同 KeyTouchView），候选栏 ⌄ 只有箭头线条点得中，
        // 整页候选只有按在字上才滑得动。垫一层 0.001 透明度的底，看起来照样透出毛玻璃，整块键盘都接触摸。
        if model.settings.keyboardGlass {
            Color.black.opacity(0.001)
        } else {
            opaqueBackground
        }
    }

    private var opaqueBackground: some View {
        let fades = model.gate == nil && !model.aiExpanded && model.aiRow == nil && !model.showsTrialReminder && !model.pinyinSide && !model.padNineEnglish
        return VStack(spacing: 0) {
            LinearGradient(stops: [
                .init(color: Brand.keyboardBack.opacity(0), location: 0),
                .init(color: Brand.keyboardBack.opacity(0.28), location: 0.30),
                .init(color: Brand.keyboardBack.opacity(0.72), location: 0.65),
                .init(color: Brand.keyboardBack, location: 1),
            ], startPoint: .top, endPoint: .bottom)
            .opacity(fades ? 1 : 0)
            .background(fades ? Color.clear : Brand.keyboardBack)
            .frame(height: KeyboardMetrics.pinyinRowHeight)
            Brand.keyboardBack
        }
        .ignoresSafeArea()
    }

    /// 识意框的长按菜单（bug #73，design/ask-field-edit AF1）：「全选 / 粘贴」或「剪切 / 拷贝 / 粘贴」，和修改结果时的 CardEditMenu（ES1）
    /// 是同一个气泡。弹在识意框下面，箭头对着光标或选中那段的中间（AskMenuPlacement）。画在整个键盘最上面：
    /// iPhone 盖在拼音行、AI 栏上，iPad 盖在卡片下沿和按键上，横屏九宫格放不下就贴着那一行字下面。
    private func askMenu(_ source: AskMenuSource?) -> some View {
        ZStack(alignment: .topLeading) {
            if let source, model.askEditing, !model.askMenuItems.isEmpty {
                let items = model.askMenuItems
                GeometryReader { geo in
                    let placed = AskMenuPlacement.frame(source, width: CardEditMenu.width(items), keyboard: geo.size)
                    CardEditMenu(items: items, arrowX: placed.arrowX) { model.performAskMenu($0) }
                        .offset(x: placed.frame.minX, y: placed.frame.minY)
                }
                .transition(.opacity)
            }
        }
        .animation(.easeOut(duration: 0.12), value: model.askMenu)
    }

    /// 两颗风格键在键盘里的位置，下拉框从它下面弹出。
    @State private var chipFrames: [KeyboardModel.AIRow: CGRect] = [:]
    /// 固定键在键盘里的位置，「取消固定」从它下面弹出。
    @State private var pinFrames: [UUID: CGRect] = [:]

    // MARK: - AI 栏

    /// 打拼音、或者上屏后有联想时显示候选栏。
    private var showsCandidateBar: Bool { model.inParts || model.isComposing || model.showsPredictions }

    /// 「✓ 已删除「xx」」+ 右边「撤销」胶囊。
    private func candidateUndoBar(_ undo: KeyboardModel.CandidateUndo) -> some View {
        let word = model.outputText(undo.word)
        return HStack(spacing: 8) {
            Image(systemName: "checkmark").font(.system(size: 13, weight: .bold)).foregroundStyle(Brand.success)
            Text(undo.restored
                 ? L("已恢复默认位置「\(word)」", "“\(word)” back to its default spot", "「\(word)」を元の位置に戻しました")
                 : L("已删除「\(word)」", "Deleted “\(word)”", "「\(word)」を削除しました"))
                .font(.system(size: 15))
                .foregroundStyle(Color.primary)
                .lineLimit(1)
                .truncationMode(.middle)
            Spacer(minLength: 8)
            Button { model.undoCandidateDelete() } label: {
                Text(L("撤销", "Undo", "取り消す"))
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundStyle(Brand.deepPurple)
                    .padding(.horizontal, 14)
                    .frame(height: 28)
                    .background(Capsule().fill(Brand.returnSoftFill))
            }
            .buttonStyle(KeyPressStyle())
        }
        .padding(.horizontal, 12)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .transition(.opacity)
    }

    /// 打拼音时的候选栏，右边的箭头展开整页候选；显示联想时箭头换成关闭。
    private func candidateBar(reservingEntry: Bool) -> some View {
        let predicting = !model.isComposing && !model.inParts
        return HStack(spacing: 0) {
            // 全键盘拼音在侧边（F12）：最左边一颗拼音键显示现在的切法，点开选切法 / 纠正读法。
            if model.inParts && model.pinyinSide, let query = model.parts {
                PartsSideCode(query: query)
            } else if let title = model.pinyinKeyTitle {
                PinyinKey(model: model, title: title)
                Rectangle().fill(Color(UIColor.separator)).frame(width: 1, height: 22)
            } else if model.pinyinSide, model.showsNineKey, let pinyin = model.offFieldPinyin {
                // 侧边九宫格、输入框不认标记文字（NM2）：整串拼音放在候选栏最左边，后面一条竖线再接候选。
                OffFieldPinyinText(text: pinyin, size: 16)
                    .padding(.leading, KeyboardMetrics.nineSideMargin + 10)
                    .padding(.trailing, 10)
                    .frame(maxWidth: 170, alignment: .leading)
                    .layoutPriority(1)
                Rectangle().fill(Color(UIColor.separator)).frame(width: 1, height: 22)
            }
            // 点击判定在 UIKit 里做，见 CandidateStrip。删了候选后 3 秒内换成撤销条（CL4）。
            ZStack {
                if let query = model.parts, query.dedicated {
                    PartsResults(model: model, query: query).padding(.leading, 6)
                } else if let query = model.parallelParts, !query.visible.isEmpty, model.candidateUndo == nil {
                    GeometryReader { area in
                        HStack(spacing: 4) {
                            if !model.candidates.isEmpty {
                                // 原栏保留滚动、读屏、长按和学习，拆字不占普通词下标。
                                CandidateStrip(model: model).frame(width: area.size.width * 0.43)
                                Divider().frame(height: 21)
                            }
                            PartsResults(model: model, query: query)
                        }
                        .id(query.revision)
                    }
                } else {
                    CandidateStrip(model: model)
                        .opacity(model.candidateUndo == nil ? 1 : 0)
                        .allowsHitTesting(model.candidateUndo == nil)
                }
                if let undo = model.candidateUndo {
                    candidateUndoBar(undo)
                }
            }
            .padding(.trailing, reservingEntry ? QuickPanelEntry.predictionPadding(
                inset: inset, undoWidth: UndoRedoPair.width, closeWidth: Self.candidateActionWidth
            ) : 0)
            if !model.inParts || (model.parts?.visible.count ?? 0) > 1 || model.candidatesExpanded {
                Divider().frame(height: 22)
                Button {
                    if predicting {
                        model.dismissPredictions()
                    } else {
                        // 照系统键盘：展开从候选栏下面往下拉开，收起往上卷回，弹性很小、不拖泥带水；动画中途再点立刻反向。
                        withAnimation(.spring(response: 0.26, dampingFraction: 0.92)) { model.candidatesExpanded.toggle() }
                    }
                } label: {
                    // 展开、收起是同一个箭头转半圈，不换图。
                    Image(systemName: predicting ? "xmark" : "chevron.down")
                        .rotationEffect(.degrees(!predicting && model.candidatesExpanded ? 180 : 0))
                        // 联想时的关闭键小一号、灰色：联想只是建议，关闭键不和字抢眼（UI 稿 KP1）。
                        .font(.system(size: predicting ? 15 : 17, weight: predicting ? .medium : .regular))
                        .foregroundStyle(predicting ? Color.secondary : Color.primary)
                        // 放宽到 54pt，靠右边缘也好按。
                        .frame(width: Self.candidateActionWidth)
                        .frame(maxHeight: .infinity)
                        .contentShape(Rectangle())
                }
                .buttonStyle(KeyPressStyle())
            }
        }
    }
}

/// 在卡片里改结果时 AI 栏换成提示。
/// 自由编辑中（FE3）：左边「✎ 正在修改 AI 结果」，右边「取消修改」「✓ 完成修改」，完成在最右。
/// 横屏九宫格放在按键中间那块的第一行（LN1），inset 传 0。
struct CardEditHint: View {
    @ObservedObject var model: KeyboardModel
    var inset: CGFloat

    var body: some View {
        HStack(spacing: 8) {
            Label(L("正在修改 AI 结果", "Editing AI result", "AI の結果を編集中"), systemImage: "pencil")
                .font(.system(size: 13, weight: .semibold))
                .foregroundStyle(Brand.modeRewriteText)
                .lineLimit(1)
                .minimumScaleFactor(0.7)
                .padding(.horizontal, 10)
                .frame(height: 30)
                .background(Capsule().fill(Brand.modeRewriteFill))
            Spacer(minLength: 0)
            Button { model.cancelCardEdit() } label: {
                Text(L("取消修改", "Cancel", "キャンセル"))
                    .font(.system(size: 14, weight: .semibold))
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)
                    .foregroundStyle(Color.primary)
                    .frame(width: 84, height: KeyboardMetrics.chipHeight)
                    .background(Capsule().fill(KeyStyle.charKey))
            }
            .buttonStyle(KeyPressStyle())
            Button { model.finishCardEdit() } label: {
                Label(L("完成修改", "Done", "完了"), systemImage: "checkmark")
                    .font(.system(size: 14, weight: .semibold))
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)
                    .foregroundStyle(.white)
                    .frame(width: 104, height: KeyboardMetrics.chipHeight)
                    .background(Capsule().fill(LinearGradient(colors: Brand.insertGradient, startPoint: .leading, endPoint: .trailing)))
            }
            .buttonStyle(KeyPressStyle())
        }
        .padding(.horizontal, inset)
    }

}

/// 收起和展开同一排（AK4、AK5）：▭ 抽屉（固定）｜ 中间滑动区：润色键、问答键、1×20 竖线、固定的风格键 ｜ 撤销 / 重做（固定）。
/// 放不下就左右滑，哪边还有被遮住的内容哪边渐隐（AIKeyStrip）。没固定任何风格时不显示竖线。
/// 方案 A（v309）：间距 5、▭ 宽 36、撤销重做小胶囊约 64，402 宽的屏上至少完整露出一颗两字固定键。
/// 滑动区自带左右 5 的内边（给亮边留地方），所以它和 ▭、撤销重做之间不再加间距，看上去也是 5。
/// 横屏九宫格放在按键中间那块的第一行（LN1），inset 传 0。
struct AIBar: View {
    @ObservedObject var model: KeyboardModel
    var inset: CGFloat
    var reservingEntry = false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        // 功能关掉或不能用时，它固定的风格键也不显示（QE）。
        let pins = model.settings.pinnedStyles.filter {
            model.debugUnblocked || ($0.answer ? model.settings.showsAnswerKey : model.settings.showsPolishKey)
        }
        return HStack(spacing: 0) {
            PanelToggleButton(expanded: model.aiExpanded, hasNew: model.showsNewResult) {
                model.endCoach()
                model.setAIExpanded(!model.aiExpanded)
            }
            let helpShown = model.helpKeyShown
            AIKeyStrip(reveal: helpShown ? HelpPopKey.revealID : nil) {
                HStack(spacing: 5) {
                    // AI 页关掉了、或配置不能用（没配、测试没通过）：这颗键不显示，后面的往左补位（QE）。
                    if model.settings.showsPolishKey || model.debugUnblocked { StyleKey(model: model, row: .prompts) }
                    if model.settings.showsAnswerKey || model.debugUnblocked { StyleKey(model: model, row: .answerStyles) }
                    // 刚复制别人的话：问答键右边弹出帮回键（T96），后面的键往右让；用完或 1 分钟缩回去，后面的往左补位。不占「N / 5」。
                    if helpShown {
                        HelpPopKey(model: model)
                            .id(HelpPopKey.revealID)
                            .transition(HelpKeyPop.transition(reduceMotion: reduceMotion))
                    }
                    if !pins.isEmpty {
                        if model.settings.showsPolishKey || model.settings.showsAnswerKey || model.debugUnblocked || helpShown {
                            Rectangle().fill(Color(UIColor.separator)).frame(width: 1, height: 20)
                                .padding(.horizontal, -1)
                        }
                        ForEach(pins, id: \.style.id) { pin in
                            PinnedStyleKey(model: model, style: pin.style, answer: pin.answer)
                        }
                    }
                }
                .animation(HelpKeyPop.layout(showing: helpShown, reduceMotion: reduceMotion), value: helpShown)
            }
            .frame(height: KeyboardMetrics.topRow)
            UndoRedoPair(model: model)
                .padding(.leading, reservingEntry ? QuickPanelEntry.reservedWidth : 0)
        }
        .padding(.horizontal, inset)
    }
}

// MARK: - AI 栏的按钮

private struct QuickPanelButton: View {
    let entry: QuickPanelEntry
    let fading: Bool
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            VStack(spacing: 0) {
                Text("常用语").fixedSize().frame(height: 13.6)
                Text("剪贴板").fixedSize().frame(height: 13.6)
            }
            .font(.system(size: KeyboardMetrics.landscape ? 11.5 : 12, weight: .medium))
            .foregroundStyle(entry.expanded ? Brand.toggleOpenIcon : Color.primary)
            .frame(width: QuickPanelEntry.width, height: KeyboardMetrics.chipHeight)
            .background(Capsule().fill(entry.expanded ? Brand.toggleOpenFill : KeyStyle.charKey))
            .overlay(Capsule().strokeBorder(Brand.toggleOpenStroke, lineWidth: entry.expanded ? 1.5 : 0))
            .opacity(fading ? 0 : 1)
            .frame(height: KeyboardMetrics.topRow)
            .contentShape(Rectangle())
        }
        .buttonStyle(KeyPressStyle())
        .accessibilityLabel(L("常用语和剪贴板", "Phrases and clipboard", "定型文とクリップボード"))
        .accessibilityAddTraits(entry.expanded ? .isSelected : [])
    }
}

/// 展开/收起 AI 面板（回答卡和识意框一整块 + 替换 / 插入），AI 栏最左边 44×34 的面板图标胶囊（方案 B）。
/// 收起时有没看过的新结果：图标变紫、右上角紫点；展开时浅紫底紫描边，和选择器打开时一样。
struct PanelToggleButton: View {
    var expanded: Bool
    var hasNew: Bool
    var action: () -> Void

    var body: some View {
        Button(action: action) {
            Image(systemName: "rectangle.tophalf.inset.filled")
                .font(.system(size: 18, weight: .medium))
                .foregroundStyle(expanded ? Brand.toggleOpenIcon : (hasNew ? Brand.newResultIcon : Color.primary))
                .frame(width: 36, height: KeyboardMetrics.chipHeight)
                .background(Capsule().fill(expanded ? Brand.toggleOpenFill : KeyStyle.charKey))
                .overlay(Capsule().strokeBorder(Brand.toggleOpenStroke, lineWidth: expanded ? 1.5 : 0))
                .overlay(alignment: .topTrailing) {
                    if hasNew {
                        Circle().fill(Brand.newResultDot)
                            .frame(width: 10, height: 10)
                            .padding(2)
                            .background(Circle().fill(Brand.keyboardBack))
                            .offset(x: 3, y: -3)
                    }
                }
                // 点按区上下各扩 5pt，至少 44×44。
                .padding(.vertical, 5)
                .contentShape(Rectangle())
                .padding(.vertical, -5)
        }
        .buttonStyle(KeyPressStyle())
        .accessibilityLabel(accessibilityText)
    }

    private var accessibilityText: String {
        let base = expanded ? L("收起结果", "Hide result", "結果を隠す") : L("展开结果", "Show result", "結果を表示")
        return hasNew ? base + L("，有新结果", ", new result", "、新しい結果あり") : base
    }
}

/// 撤销和重做拼成一个胶囊，中间一条细线。AI 栏最右边，收起和展开都在。
struct UndoRedoPair: View {
    @ObservedObject var model: KeyboardModel
    /// iPad 9 键功能键一列：撑满这一列（竖屏 86、横屏 94），两个箭头各占一半。
    var fillWidth: CGFloat?

    /// 高 34、圆角 17（和栏里别的键一样高，v307）。方案 A（v309）缩成小胶囊：左右内边 9、16pt 箭头、中间 1×16 细竖线，总宽 64。
    static let halfWidth: CGFloat = 31.5
    static var width: CGFloat { halfWidth * 2 + 1 }
    /// iPad 9 键功能键一列最下面（16:01 重定）：竖屏 26、横屏 30 高。
    static var height: CGFloat {
        if let pad = KeyboardMetrics.pad, KeyboardMetrics.padNine { return pad.landscape ? 30 : 26 }
        return KeyboardMetrics.chipHeight
    }

    var body: some View {
        HStack(spacing: 0) {
            half("arrow.uturn.backward", enabled: model.canUndo, leading: true) { model.undo() }
            Rectangle().fill(Color(UIColor.separator)).frame(width: 1, height: 16)
            half("arrow.uturn.forward", enabled: model.canRedo, leading: false) { model.redo() }
        }
        .frame(width: fillWidth ?? Self.width, height: Self.height)
        .background(Capsule().fill(KeyStyle.charKey))
    }

    private var arrowWidth: CGFloat { fillWidth.map { ($0 - 1) / 2 } ?? Self.halfWidth }

    private func half(_ systemImage: String, enabled: Bool, leading: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: systemImage)
                .font(.system(size: 16, weight: .medium))
                // 箭头离外边 9，两个箭头靠向中间的竖线。
                .padding(leading ? .leading : .trailing, 9)
                .frame(width: arrowWidth, height: Self.height, alignment: leading ? .leading : .trailing)
                .foregroundStyle(enabled ? Color.primary : Color.secondary.opacity(0.6))
                .contentShape(Rectangle())
        }
        .buttonStyle(KeyPressStyle())
        .disabled(!enabled)
        .accessibilityLabel(leading ? L("撤销", "Undo", "取り消す") : L("重做", "Redo", "やり直す"))
    }
}

/// 点「润色」时 AI 栏上方的提示卡。
/// 没开完全访问（P02）：说明打字不受影响，「去开启」打开 App 再跳到系统设置。
/// 首次发送前确认（P03/P04）：写明发到哪个地址、发什么，「同意并润色」记下地址并开始。
struct GateCard: View {
    @ObservedObject var model: KeyboardModel
    let gate: KeyboardModel.AIGate

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            switch gate {
            case .fullAccess: if pad { padFullAccess } else { fullAccess }
            case .privacy:
                if let block = model.withdrawalBlock { WithdrawalHint(block: block) { model.dismissGate() } }
                else { privacy }
            case .noKey: noKey
            case .keyPending: keyPending
            case .consent(let endpoint, let previous, let actualPurpose):
                let purpose: KeyboardModel.GatePurpose = model.directQuestionConsent ? .answer : actualPurpose
                let note = displayNote(purpose)
                let scrolling = ScrollView {
                    VStack(alignment: .leading, spacing: 8) {
                        consent(endpoint, previous: previous, purpose: purpose, note: note)
                    }.frame(maxWidth: .infinity, alignment: .leading)
                }
                if pad && endpoint.utf8.count < 22 && !model.smartConsent && !model.handoffConsent {
                    PadConsentLayout { noteSize in
                        padConsent(endpoint, previous: previous, purpose: purpose, note: note, noteSize: noteSize)
                    } scrolling: {
                        scrolling
                    }
                } else {
                    scrolling
                }
            case .quotaUsed: if pad { padQuotaUsed } else { quotaUsed }
            }
        }
        .padding(12)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(Brand.panelFill)
            .shadow(color: .black.opacity(0.06), radius: 0.5)
            .shadow(color: Color(red: 30 / 255, green: 40 / 255, blue: 80 / 255).opacity(0.10), radius: 10, y: 6))
    }

    @ViewBuilder
    private var fullAccess: some View {
        HStack(spacing: 7) {
            Image(systemName: "lock.fill")
                .font(.system(size: 10, weight: .bold))
                .foregroundStyle(Brand.deepPurple)
                .frame(width: 22, height: 22)
                .background(Circle().fill(Brand.returnSoftFill))
            Text(L("AI 润色需要开启「允许完全访问」", "AI Polish needs Allow Full Access", "AI 機能には「フルアクセスを許可」が必要です")).font(.system(size: 14, weight: .semibold))
        }
        Text(L("打字不受影响。开启后才能用 AI 润色，App 里的键盘设置也会同步过来。", "Typing still works. Turn it on to use AI Polish and to sync keyboard settings from the app.", "入力はそのまま使えます。オンにすると AI 機能が使え、アプリのキーボード設定も同期されます。"))
            .font(.system(size: 13))
            .foregroundStyle(Brand.cardBody)
            .fixedSize(horizontal: false, vertical: true)
        // 没开完全访问时 iOS 不让键盘打开任何 App，只能把路径写出来。
        VStack(alignment: .leading, spacing: 3) {
            Text(L("在系统设置里开启", "Turn it on in Settings", "設定でオンにする")).font(.system(size: 11.5)).foregroundStyle(Brand.disabledText)
            settingsPath.font(.system(size: 13)).fixedSize(horizontal: false, vertical: true)
        }
        .padding(.vertical, 9)
        .padding(.horizontal, 11)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(RoundedRectangle(cornerRadius: 10, style: .continuous).fill(Brand.tagFill))
        Spacer(minLength: 0)
        HStack(spacing: 8) {
            Text(L("也可以打开\(Loc.nameInSettingsAfterHan) App 按指引开启", "Or open the \(Loc.nameInSettings) app for a guide",
                   "\(Loc.nameInSettings) アプリの案内からも設定できます"))
                .font(.system(size: 12))
                .foregroundStyle(Brand.disabledText)
                .lineLimit(1)
                .minimumScaleFactor(0.8)
            Spacer(minLength: 4)
            GateButton(title: L("知道了", "Got it", "OK"), primary: true) { model.dismissGate() }
        }
    }

    // MARK: iPad 横排（PK12，11-22 14:41 cvbk「pk12的提示卡要重新适配，不用搞的这么高」）
    // 左边图标、标题和说明，中间灰底框写路径（横屏 330 宽、竖屏 230 宽），右边按钮，铺满键盘宽。
    // 卡高由 KeyboardMetrics.gateHeight 决定，发送确认卡放不下时只滚动卡内内容。
    // 没同意隐私、没填接口、Key 在同步这三张本来就是横排，iPad 上照用。

    private var pad: Bool { KeyboardMetrics.pad != nil }
    private var padPathWidth: CGFloat { KeyboardMetrics.pad?.landscape == true ? 330 : 230 }

    private func lockBadge() -> some View {
        Image(systemName: "lock.fill")
            .font(.system(size: 10, weight: .bold))
            .foregroundStyle(Brand.deepPurple)
            .frame(width: 22, height: 22)
            .background(Circle().fill(Brand.returnSoftFill))
    }

    private func padRow<Middle: View, Trailing: View>(title: String, detail: String,
                                                      @ViewBuilder middle: () -> Middle,
                                                      @ViewBuilder trailing: () -> Trailing) -> some View {
        HStack(alignment: .center, spacing: 14) {
            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 7) {
                    lockBadge()
                    Text(title).font(.system(size: 14, weight: .semibold)).lineLimit(1).minimumScaleFactor(0.8)
                }
                Text(detail)
                    .font(.system(size: 13))
                    .foregroundStyle(Brand.cardBody)
                    .lineLimit(2)
                    .minimumScaleFactor(0.85)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            middle()
            trailing()
        }
        .frame(maxHeight: .infinity)
    }

    private func padPathBox<Path: View>(label: String, @ViewBuilder path: () -> Path) -> some View {
        VStack(alignment: .leading, spacing: 3) {
            Text(label).font(.system(size: 11.5)).foregroundStyle(Brand.disabledText)
            path().font(.system(size: 13)).lineLimit(2).fixedSize(horizontal: false, vertical: true)
        }
        .padding(.vertical, 8)
        .padding(.horizontal, 11)
        .frame(width: padPathWidth, alignment: .leading)
        .background(RoundedRectangle(cornerRadius: 10, style: .continuous).fill(Brand.tagFill))
    }

    private var padFullAccess: some View {
        // 文字照 iPhone（PK12 ①）。
        padRow(title: L("AI 润色需要开启「允许完全访问」", "AI Polish needs Allow Full Access", "AI 機能には「フルアクセスを許可」が必要です"),
               detail: L("打字不受影响。开启后才能用 AI 润色，App 里的键盘设置也会同步过来。", "Typing still works. Turn it on to use AI Polish and to sync keyboard settings from the app.", "入力はそのまま使えます。オンにすると AI 機能が使え、アプリのキーボード設定も同期されます。")) {
            padPathBox(label: L("在系统设置里开启", "Turn it on in Settings", "設定でオンにする")) { settingsPath }
        } trailing: {
            GateButton(title: L("知道了", "Got it", "OK"), primary: true) { model.dismissGate() }
        }
    }

    private var padQuotaUsed: some View {
        let uses = AIAccess.dailyFreeUses
        return padRow(title: L("今天的 \(uses) 次用完了", "You’ve used today’s \(uses) free uses", "今日の無料分（\(uses) 回）を使い切りました"),
                      detail: L("AI 每天可以免费用 \(uses) 次，明天 0 点恢复。打字、拼音、常用词一直可以用，不受影响。",
                                "AI has \(uses) free uses a day, reset at midnight. Typing, pinyin and My Words keep working as usual.",
                                "AI は 1 日 \(uses) 回まで無料で使えます（0 時にリセット）。入力・ピンイン・ユーザ辞書はそのまま使えます。")) {
            padPathBox(label: L("详细说明", "Details", "詳しくは")) {
                Text(L("打开\(Loc.nameInSettingsAfterHan)", "Open \(Loc.nameInSettings)", "\(Loc.nameInSettings) を開く")).foregroundColor(Brand.cardBody)
                    + Text(" › ").foregroundColor(Brand.pathSeparator)
                    + Text(L("设置", "Settings", "設定")).foregroundColor(Brand.cardBody)
                    + Text(" › ").foregroundColor(Brand.pathSeparator)
                    + Text("AI").fontWeight(.semibold).foregroundColor(Brand.deepPurple)
            }
        } trailing: {
            GateButton(title: L("知道了", "Got it", "OK"), primary: true) { model.dismissGate() }
        }
    }

    /// 标题和收件地址保持一行，换址时原地址独占一行。整行宽度和说明的完整高度参与选择布局。
    private func padConsent(_ endpoint: String, previous: String?, purpose: KeyboardModel.GatePurpose,
                            note: String, noteSize: CGFloat) -> some View {
        HStack(alignment: .center, spacing: 14) {
            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 8) {
                    SparkleMark(size: 14, color: Brand.tagSelectedText)
                    Text(previous == nil ? displayTitle(purpose) : L("接口地址变了，再确认一次", "The API URL changed. Please confirm again", "API の URL が変わりました。もう一度確認してください"))
                        .font(.system(size: 14, weight: .semibold))
                    Text(L("文字会发送到", "Text will be sent to", "文章の送信先")).font(.system(size: 13)).foregroundStyle(Brand.cardBody)
                    HStack(spacing: 4) {
                        Image(systemName: "globe").font(.system(size: 11, weight: .semibold))
                        Text(endpoint).font(.system(size: 12.5, weight: .semibold, design: .monospaced))
                    }
                    .foregroundStyle(Brand.deepPurple)
                    .padding(.horizontal, 9)
                    .frame(minHeight: 24)
                    .background(Capsule().fill(Brand.returnSoftFill))
                }
                .fixedSize()
                if let previous {
                    (Text(L("原来是 ", "Was ", "以前は ")) + Text(previous).strikethrough())
                        .font(.system(size: 12))
                        .foregroundStyle(Brand.panelLabel.opacity(0.7))
                        .fixedSize()
                }
                Text(note)
                    .font(.system(size: noteSize))
                    .foregroundStyle(Brand.cardNote)
                    .lineLimit(nil)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            VStack(alignment: .trailing, spacing: 8) {
                HStack(spacing: 8) {
                    GateButton(title: L("取消", "Cancel", "キャンセル"), primary: false) { model.dismissGate() }
                    GateButton(title: model.smartConsent ? SendingCopy.continueAction : Self.consentAgree(purpose), primary: true) { model.acceptConsent() }
                }
                Button { model.showAppHint(.privacyPolicy) } label: {
                    Text(L("隐私政策", "Privacy Policy", "プライバシーポリシー")).font(.system(size: 12))
                        .foregroundStyle(Brand.tagSelectedText)
                }
                .buttonStyle(.plain)
            }
            .fixedSize()
        }
        .frame(maxHeight: .infinity)
    }

    /// 仅基础功能时点 ✨ /「执行」（CP7）：不发请求，说明去 App 里同意。点卡片或开始打字就收起。
    private var privacy: some View {
        HStack(alignment: .top, spacing: 10) {
            Image(systemName: "lock")
                .font(.system(size: 14, weight: .semibold))
                .foregroundStyle(Brand.deepPurple)
                .frame(width: 30, height: 30)
                .background(RoundedRectangle(cornerRadius: 8, style: .continuous).fill(Brand.returnSoftFill))
            VStack(alignment: .leading, spacing: 2) {
                Text(L("用 AI 之前，先同意隐私政策", "Agree to the Privacy Policy to use AI", "AI を使う前にプライバシーポリシーに同意してください"))
                    .font(.system(size: 14, weight: .semibold))
                    .lineLimit(1)
                    .minimumScaleFactor(0.8)
                // App 名写主屏幕上显示的名字，跟 iPhone 的语言（bug #58，和 #36 同一个办法）；其余跟 App 语言。
                Text(L("打开「\(Loc.nameInSettings)」App，在「设置 › 隐私」里点「阅读并同意」。拼音输入不受影响。",
                       "Open the \(Loc.nameInSettings) app and tap Read and Agree in Settings › Privacy. Pinyin input still works.",
                       "\(Loc.nameInSettings) アプリの「設定 › プライバシー」で「読んで同意する」をタップしてください。ピンイン入力はそのまま使えます。"))
                    .font(.system(size: 12.5))
                    .foregroundStyle(Brand.cardBody)
                    .lineLimit(2)
                    .minimumScaleFactor(0.85)
                    .fixedSize(horizontal: false, vertical: true)
            }
            Spacer(minLength: 0)
        }
        .contentShape(Rectangle())
        .onTapGesture { model.dismissGate() }
    }

    /// 还没填 API Key 时点 ✨ /「执行」（OB9）：不发请求，引导去 App 首页跟着教程设置。点卡片或开始打字就收起。
    private var noKey: some View {
        keyCard(title: L("AI 要先填你自己的 API Key", "Add your own API key to use AI", "AI を使うには自分の API キーが必要です"),
                detail: L("打开「\(Loc.nameInSettings)」App，首页点「跟着教程设置」，大约 3 分钟。拼音输入不受影响。",
                        "Open the \(Loc.nameInSettings) app and tap Follow the Guide on Home. About 3 minutes. Pinyin input still works.",
                        "\(Loc.nameInSettings) アプリのホームで「ガイドで設定」をタップ。約 3 分です。ピンイン入力はそのまま使えます。"))
    }

    /// Key 还在从 iCloud 钥匙串同步过来（02 复审第二轮）：和没填 Key 同一张卡，换一句话。
    private var keyPending: some View {
        keyCard(title: L("Key 还在从 iCloud 同步", "Your key is still syncing from iCloud", "キーはまだ iCloud から同期中です"),
                detail: L("稍等几分钟再试，或者去 App 里填上。", "Try again in a few minutes, or enter it in the app.",
                        "数分待ってからもう一度試すか、アプリで入力してください。"))
    }

    private func keyCard(title: String, detail: String) -> some View {
        HStack(alignment: .top, spacing: 10) {
            Image(systemName: "sparkle")
                .font(.system(size: 14, weight: .semibold))
                .foregroundStyle(Color(red: 1, green: 0xE9 / 255, blue: 0xA8 / 255))
                .frame(width: 30, height: 30)
                .background(RoundedRectangle(cornerRadius: 8, style: .continuous).fill(LinearGradient(
                    colors: [Color(red: 0x8A / 255, green: 0x7B / 255, blue: 1), Brand.purple],
                    startPoint: .topLeading, endPoint: .bottomTrailing)))
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                    .font(.system(size: 14, weight: .semibold))
                    .lineLimit(1)
                    .minimumScaleFactor(0.8)
                Text(detail)
                    .font(.system(size: 12.5))
                    .foregroundStyle(Brand.cardBody)
                    .lineLimit(2)
                    .minimumScaleFactor(0.85)
                    .fixedSize(horizontal: false, vertical: true)
            }
            Spacer(minLength: 0)
        }
        .contentShape(Rectangle())
        .onTapGesture { model.dismissGate() }
    }

    /// 今天的免费次数用完（K2，没开始试用或试用结束时）：打字照常，明天 0 点恢复。
    /// 审核 4.4.1：键盘里不提购买、不引导去买，只说明情况和在 App 哪里能看到详情。
    @ViewBuilder
    private var quotaUsed: some View {
        let uses = AIAccess.dailyFreeUses
        HStack(spacing: 7) {
            Image(systemName: "lock.fill")
                .font(.system(size: 10, weight: .bold))
                .foregroundStyle(Brand.deepPurple)
                .frame(width: 22, height: 22)
                .background(Circle().fill(Brand.returnSoftFill))
            Text(L("今天的 \(uses) 次用完了", "You’ve used today’s \(uses) free uses", "今日の無料分（\(uses) 回）を使い切りました"))
                .font(.system(size: 14, weight: .semibold))
        }
        Text(L("AI 每天可以免费用 \(uses) 次，明天 0 点恢复。打字、拼音、常用词一直可以用，不受影响。",
               "AI has \(uses) free uses a day, reset at midnight. Typing, pinyin and My Words keep working as usual.",
               "AI は 1 日 \(uses) 回まで無料で使えます（0 時にリセット）。入力・ピンイン・ユーザ辞書はそのまま使えます。"))
            .font(.system(size: 13))
            .foregroundStyle(Brand.cardBody)
            .fixedSize(horizontal: false, vertical: true)
        VStack(alignment: .leading, spacing: 3) {
            Text(L("详细说明", "Details", "詳しくは")).font(.system(size: 11.5)).foregroundStyle(Brand.disabledText)
            (Text(L("打开\(Loc.nameInSettingsAfterHan)", "Open \(Loc.nameInSettings)", "\(Loc.nameInSettings) を開く")).foregroundColor(Brand.cardBody)
                + Text(" › ").foregroundColor(Brand.pathSeparator)
                + Text(L("设置", "Settings", "設定")).foregroundColor(Brand.cardBody)
                + Text(" › ").foregroundColor(Brand.pathSeparator)
                + Text("AI").fontWeight(.semibold).foregroundColor(Brand.deepPurple))
                .font(.system(size: 13))
        }
        .padding(.vertical, 9)
        .padding(.horizontal, 11)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(RoundedRectangle(cornerRadius: 10, style: .continuous).fill(Brand.tagFill))
        Spacer(minLength: 0)
        HStack(spacing: 8) {
            Spacer(minLength: 4)
            GateButton(title: L("知道了", "Got it", "OK"), primary: true) { model.dismissGate() }
        }
    }

    /// 设置 › 通用 › 键盘 › 键盘 › 飞地输入法 › 允许完全访问：分隔符浅灰，最后一项深紫加粗。
    /// 键盘那一项写系统设置键盘列表里显示的名字（Loc.nameInSettings，跟 iPhone 的语言：中文系统是「飞地输入法」，不是「Enclave」）；
    /// 其他几段照旧跟 App 的语言（02 定，design/fix/系统设置里的键盘名.md）。
    private var settingsPath: Text {
        let steps = [L("设置", "Settings", "設定"), L("通用", "General", "一般"), L("键盘", "Keyboard", "キーボード"), L("键盘", "Keyboards", "キーボード"), Loc.nameInSettings]
        var text = Text("")
        for step in steps {
            text = text + Text(step).foregroundColor(Brand.cardBody) + Text(" > ").foregroundColor(Brand.pathSeparator)
        }
        return text + Text(L("允许完全访问", "Allow Full Access", "フルアクセスを許可")).fontWeight(.semibold).foregroundColor(Brand.deepPurple)
    }

    /// 第一次发送前确认（RG9）：润色（帮回也用这张）、问答各一张，标题、说明、按钮跟着换。
    @ViewBuilder
    private func consent(_ endpoint: String, previous: String?, purpose: KeyboardModel.GatePurpose, note: String) -> some View {
        let accent = Brand.deepPurple
        HStack(spacing: 6) {
            SparkleMark(size: 14, color: Brand.tagSelectedText)
            Text(previous == nil ? displayTitle(purpose) : L("接口地址变了，再确认一次", "The API URL changed. Please confirm again", "API の URL が変わりました。もう一度確認してください")).font(.system(size: 14, weight: .semibold))
        }
        HStack(spacing: 6) {
            Text(L("文字会发送到", "Text will be sent to", "文章の送信先")).font(.system(size: 13)).foregroundStyle(Brand.cardBody)
            HStack(spacing: 4) {
                Image(systemName: "globe").font(.system(size: 11, weight: .semibold))
                Text(verbatim: endpoint).font(.system(size: 12.5, weight: .semibold, design: .monospaced))
                    .lineLimit(nil).fixedSize(horizontal: false, vertical: true)
            }
            .foregroundStyle(accent)
            .padding(.horizontal, 9).padding(.vertical, 4)
            .frame(minHeight: 26)
            .background(RoundedRectangle(cornerRadius: 12).fill(Brand.returnSoftFill))
        }
        if let previous {
            (Text(L("原来是 ", "Was ", "以前は ")) + Text(previous).strikethrough())
                .font(.system(size: 12))
                .foregroundStyle(Brand.panelLabel.opacity(0.7))
        }
        Text(note)
            .font(.system(size: 12))
            .foregroundStyle(Brand.cardNote)
            .fixedSize(horizontal: false, vertical: true)
        Spacer(minLength: 0)
        HStack(spacing: 8) {
            Button { model.showAppHint(.privacyPolicy) } label: {
                Text(L("隐私政策", "Privacy Policy", "プライバシーポリシー")).font(.system(size: 12))
                    .foregroundStyle(Brand.tagSelectedText)
            }
            .buttonStyle(.plain)
            Spacer()
            GateButton(title: L("取消", "Cancel", "キャンセル"), primary: false) { model.dismissGate() }
            GateButton(title: model.smartConsent ? SendingCopy.continueAction : Self.consentAgree(purpose), primary: true) { model.acceptConsent() }
        }
    }

    private func displayTitle(_ purpose: KeyboardModel.GatePurpose) -> String {
        if model.handoffConsent { return SendingCopy.answerTitle }
        return model.smartConsent ? SendingCopy.primaryTitle : Self.consentTitle(purpose)
    }

    private func displayNote(_ purpose: KeyboardModel.GatePurpose) -> String {
        let selection = model.proxy?.selectedText?.isEmpty == false
        let note: String
        if model.handoffConsent {
            note = selection ? SendingCopy.answerSelection :
                L("主接口已完成识意。继续会将问题和本次相关内容发往这个问答地址。取消后不会向它发送，也不会改发其他地址。",
                  "The main API identified a question. Continue to send it and its context to this Q&A address. Canceling stops the handoff without rerouting.",
                  "メイン API が質問と判断しました。質問と関連する内容をこの送信先に送ります。キャンセルすると転送を中止し、別の送信先にも送りません。")
        } else if model.smartConsent {
            note = selection ? SendingCopy.primarySelection :
                L("会把你的要求和本次相关的输入框文字或当前回复发往这个地址，判断是改写还是问答。若需转交未授权的地址，会另行询问。",
                  "Your instructions and relevant text or reply go here to decide whether to rewrite or answer. We’ll ask before forwarding to another unapproved address.",
                  "指示と関連する入力文や返信を送り、書き換えか質問かを判断します。未許可の送信先に転送する前に別途確認します。")
        } else { note = Self.consentNote(purpose) }
        return note + " " + SendingCopy.persistent
    }

    private static func consentTitle(_ purpose: KeyboardModel.GatePurpose) -> String {
        switch purpose {
        case .polish: return L("润色前确认一下", "Before you polish", "整える前に確認")
        case .answer: return L("问答前确认一下", "Before you ask", "質問の前に確認")
        }
    }

    /// 说明文字 05 审过（11-08）：飞地输入法「收不到」你的文字（AI 历史、剪贴板记录存在本机，不能说「不保存」）。
    private static func consentNote(_ purpose: KeyboardModel.GatePurpose) -> String {
        switch purpose {
        case .polish:
            // 帮回并入润色（05 定稿，11-14）：帮回也用这张，说明里写上复制的那段文字。
            return L("只在你点「润色」、润色风格或「帮回」时发送：输入框里的文字（选中时只发选中的部分）和你写的要求；帮回时还会发送你复制的那段文字。由这个接口处理后返回结果；无第三方中转，飞地输入法收不到你的文字。", "Sent only when you tap Polish, a polish style or Help Reply: the text in the field (just the selection, if any) and your prompt; Help Reply also sends the text you copied. This API processes it and returns the result. No third-party relay; Enclave never receives your text.", "「整える」、スタイル、「返信アシスト」をタップしたときだけ、入力欄の文章（選択時はその部分だけ）と指示を送ります。返信アシストではコピーした文章も送ります。この API が処理して結果を返します。第三者の中継はなく、Enclave が文章を受け取ることはありません。")
        case .answer:
            return L("只在你提问时发送：你写的问题和输入框里的文字（选中时只发选中的部分）。由这个接口处理后返回回答；无第三方中转，飞地输入法收不到你的文字。联网搜索会另外问你。", "Sent only when you ask: your question and the text in the field (just the selection, if any). This API processes it and returns the answer. No third-party relay; Enclave never receives your text. Web search asks you separately.", "質問したときだけ、質問と入力欄の文章（選択時はその部分だけ）を送ります。この API が処理して回答を返します。第三者の中継はなく、Enclave が文章を受け取ることはありません。ウェブ検索は別に確認します。")
        }
    }

    private static func consentAgree(_ purpose: KeyboardModel.GatePurpose) -> String {
        switch purpose {
        case .polish: return L("同意并润色", "Agree and Polish", "同意して整える")
        case .answer: return L("同意并提问", "Agree and Ask", "同意して質問")
        }
    }
}

/// 试用最后 3 天 AI 栏上方的白条（K3）：一句提示 + ✕，每天最多出现一次。
struct TrialReminderStrip: View {
    @ObservedObject var model: KeyboardModel

    var body: some View {
        HStack(spacing: 6) {
            Image(systemName: "clock")
                .font(.system(size: 12, weight: .semibold))
                .foregroundStyle(Brand.deepPurple)
            Text(text)
                .font(.system(size: 12.5))
                .foregroundStyle(Brand.cardBody)
                .lineLimit(1)
                .minimumScaleFactor(0.8)
            Spacer(minLength: 4)
            Button { model.dismissTrialReminder() } label: {
                Image(systemName: "xmark")
                    .font(.system(size: 11, weight: .semibold))
                    .foregroundStyle(Brand.disabledText)
                    .frame(width: 28, height: 28)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(L("关闭", "Close", "閉じる"))
        }
        .padding(.leading, 12)
        .padding(.trailing, 4)
        .frame(maxHeight: .infinity)
        .background(RoundedRectangle(cornerRadius: 10, style: .continuous).fill(Brand.panelFill))
    }

    private var text: String {
        let days: Int
        if case .trial(let left, _) = AIAccess.current { days = left } else { days = 0 }
        let uses = AIAccess.dailyFreeUses
        return L("AI 试用还剩 \(days) 天，之后每天免费 \(uses) 次", "\(days) days left in your trial, then \(uses) free uses a day",
                 "無料体験は残り \(days) 日。その後は 1 日 \(uses) 回まで無料")
    }
}

/// 提示卡右下的按钮：高 30、圆角 15，主按钮用润色的蓝紫渐变。
struct GateButton: View {
    let title: String
    let primary: Bool
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Text(title)
                .font(.system(size: 13, weight: .semibold))
                .foregroundStyle(primary ? Color.white : Brand.cardBody)
                .padding(.horizontal, 14)
                .frame(height: 30)
                .background {
                    if primary {
                        Capsule().fill(LinearGradient(colors: [Brand.gradient[0], Brand.gradient[1]],
                                                      startPoint: .leading, endPoint: .trailing))
                    } else {
                        Capsule().fill(Brand.tagFill)
                    }
                }
        }
        .buttonStyle(KeyPressStyle())
    }
}

/// 结果卡片里点到第几个字，以及修改时的光标图形。和卡片文字一样用 15pt 系统字体排版。
enum CardTextHit {
    /// 2pt 宽的光标，模板图，颜色跟着文字前景色。
    static let caret: UIImage = UIGraphicsImageRenderer(size: CGSize(width: 2, height: 18)).image { context in
        UIColor.black.setFill()
        context.fill(CGRect(x: 0, y: 0, width: 2, height: 18))
    }.withRenderingMode(.alwaysTemplate)

    static func index(at point: CGPoint, in text: String, width: CGFloat) -> Int {
        guard !text.isEmpty, width > 0 else { return 0 }
        let storage = NSTextStorage(string: text, attributes: [.font: UIFont.systemFont(ofSize: 15)])
        let layout = NSLayoutManager()
        storage.addLayoutManager(layout)
        let container = NSTextContainer(size: CGSize(width: width, height: .greatestFiniteMagnitude))
        container.lineFragmentPadding = 0
        layout.addTextContainer(container)
        layout.ensureLayout(for: container)
        if point.y > layout.usedRect(for: container).maxY { return text.count }
        var fraction: CGFloat = 0
        let glyph = layout.glyphIndex(for: point, in: container, fractionOfDistanceThroughGlyph: &fraction)
        var utf16 = layout.characterIndexForGlyph(at: glyph)
        if fraction > 0.5 { utf16 += 1 }
        // UTF-16 位置换成第几个字（表情等占两个单位）。
        var count = 0
        var offset = 0
        for character in text {
            if offset >= utf16 { break }
            offset += character.utf16.count
            count += 1
        }
        return count
    }
}

// MARK: - 结果卡片

/// 结果卡片：提示、出错、首次使用清单也都显示在这个位置。
/// 有结果时右边一列是 ✦ 状态、复制、展开，多个版本时再加一列 ▲ 2/3 ▼。
struct ResultCard: View {
    @ObservedObject var model: KeyboardModel
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.colorScheme) private var colorScheme
    /// 横屏九宫格（LN1 ④）：卡片放在按键中间那块，不带下半格的识意框，左边一条 34 宽的模式列（LandscapeModeColumn），
    /// 点里面的「切换」换成识意框。
    var compact = false
    /// 文字区宽度，点文字时换算成第几个字。
    @State private var textWidth: CGFloat = 200

    private enum Look { case checklist, error(String), hint(String?), running, fresh, faded, editing, search(KeyboardModel.SearchPrompt), partial, waiting(HelpWait) }

    private var look: Look {
        if model.aiBlocked { return .checklist }
        if model.target == .card { return .editing }
        // 帮回开始前等着、或停下来等要求（HW1）：卡上是要回的那句原话。
        if let wait = model.helpWait { return .waiting(wait) }
        if model.partialResult != nil, !model.isRunning { return .partial }
        if let error = model.errorMessage { return .error(error) }
        if let prompt = model.searchPrompt { return .search(prompt) }
        if model.isRunning { return .running }
        if model.stoppedAnswer != nil { return .fresh }
        if model.session?.current != nil {
            // 用过了就变灰：替换、插入过（键盘重新弹出也算），用卡上的复制图标复制过也算（用户 12-14 定 W5：复制了多半是拿去别处粘贴）。
            // 和识意、润色怎么接着走（currentResultUsed）一致，原来复制过、重新弹出后卡还是亮的，看着还能接着改。
            return model.shownResultUsed || model.resultStale ? .faded : .fresh
        }
        return .hint(model.notice)
    }

    private var shape: RoundedRectangle { RoundedRectangle(cornerRadius: 12, style: .continuous) }

    /// 只在生成中播放；App 里关了动画或系统开了「减弱动态效果」就不播。
    /// 帮回等待条走满（二之三，HW4）：流光边框马上在底下转，卡边的绿（helpWaitFlash）淡掉就露出来；卡里扫光晚 0.16 秒淡入。
    private var animating: Bool {
        model.isRunning && model.searchPrompt == nil && model.settings.polishAnimation && !reduceMotion
    }

    var body: some View {
        let look = look
        if KeyboardMetrics.pad != nil, !compact {
            padBody(look)
        } else {
            phoneBody(look)
        }
    }

    /// iPad 宽版（PK7、PK15）：正文在左，识意区在右约四成宽（PadAskArea），中间一条细线；没有下半格。
    /// 自由编辑时编辑框占满整张卡。
    private func padBody(_ look: Look) -> some View {
        GeometryReader { geo in
            let showsAsk = model.target != .card
            let active = askActive
            let askWidth = showsAsk ? (geo.size.width * 0.38).rounded() : 0
            HStack(spacing: 0) {
                content(look)
                if showsAsk {
                    Rectangle().fill(active ? Brand.askActiveLine : Brand.blockHair)
                        .frame(width: active ? 1 : 0.5)
                    PadAskArea(model: model, tall: model.cardTall)
                        .frame(width: askWidth - (active ? 1 : 0.5))
                }
            }
            .background {
                if case .editing = look { shape.inset(by: -4).fill(editStroke.opacity(0.15)) }
                shape.fill(KeyStyle.charKey)
                if showsAsk, !active {
                    Brand.askInactiveFill
                        .frame(width: askWidth)
                        .frame(maxWidth: .infinity, alignment: .trailing)
                        .clipShape(shape)
                }
                if case .error = look, model.failure == nil { shape.fill(Color.red.opacity(0.07)) }
            }
            .overlay {
                if animating { SweepBand(since: model.helpWaitLanded).clipShape(shape).allowsHitTesting(false) }
            }
            .overlay {
                border(look).allowsHitTesting(false)
            }
            .helpWaitFlash(model: model, shape: shape)
            .overlay(alignment: .topLeading) { editMenu(look) }
        }
    }

    private func phoneBody(_ look: Look) -> some View {
        VStack(spacing: 0) {
            if compact, model.target != .card {
                HStack(spacing: 0) {
                    LandscapeModeColumn(model: model, ask: false)
                    content(look)
                }
            } else {
                content(look)
            }
            // 下半格是识意框（MG3）；自由编辑时整块变成编辑框。
            if model.target != .card, !compact {
                // 激活（打字进识意框）：顶上 1pt 紫线；未激活：0.5pt 细线，下半格浅灰底（FC1–FC4）。
                let active = askActive
                Rectangle().fill(active ? Brand.askActiveLine : Brand.blockHair)
                    .frame(height: active ? 1 : 0.5)
                lowerHalf.frame(height: KeyboardMetrics.askBoxHeight - (active ? 1 : 0.5))
            }
        }
        .background {
            // 修改中：外面一圈 4pt 淡紫光。
            if case .editing = look { shape.inset(by: -4).fill(editStroke.opacity(0.15)) }
            shape.fill(KeyStyle.charKey)
            if model.target != .card, !askActive, !compact {
                Brand.askInactiveFill
                    .frame(height: KeyboardMetrics.askBoxHeight)
                    .frame(maxHeight: .infinity, alignment: .bottom)
                    .clipShape(shape)
            }
            if case .error = look, model.failure == nil { shape.fill(Color.red.opacity(0.07)) }
        }
        .overlay {
            if animating { SweepBand(since: model.helpWaitLanded).clipShape(shape).allowsHitTesting(false) }
        }
        .overlay {
            border(look).allowsHitTesting(false)
        }
        .helpWaitFlash(model: model, shape: shape)
        .overlay(alignment: .topLeading) { editMenu(look) }
    }

    /// 识意框激活：打字进识意框。选风格改成下拉框（KB2）后下半格一直是识意框。
    /// 帮回等着的时候不算（HW1 ①）：点一下才停下来进编辑。
    private var askActive: Bool { model.target == .instruction && !model.helpWaiting }

    private var lowerHalf: some View {
        AskField(model: model)
    }

    #if ENCLAVE_AI_TRACE
    private func tracePhase(_ look: Look) -> AITrace {
        switch look {
        case .hint: return .placeholder
        case .waiting: return .waiting
        case .running: return .running
        case .fresh, .faded: return .card
        default: return .other
        }
    }
    #endif

    /// 上半格：回答卡。
    private func content(_ look: Look) -> some View {
        Group {
            switch look {
            case .checklist: checklist
            case .error(let message): errorView(message)
            case .partial: partialView
            case .hint(let notice): hintView(notice)
            case .running, .fresh, .faded: resultView(faded: { if case .faded = look { return true } else { return false } }())
            case .editing: editView
            case .search(let prompt): searchPromptView(prompt)
            case .waiting(let wait): HelpWaitCardBody(model: model, wait: wait, leading: textLeading)
            }
        }
        #if ENCLAVE_AI_TRACE
        .onAppear { [phase = tracePhase(look)] in phase.emit() }
        .onChange(of: tracePhase(look)) { $0.emit() }
        #endif
        // 帮回等待条到位（二之三第 4 条）：卡头 0.2 秒换成「AI 正在帮回…」，原话虚掉，不是一下跳过去。
        .animation(.easeOut(duration: 0.2), value: model.helpWait == nil)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        // 帮回等待条（HW1–HW3）：绿色笔刷画在这一块（iPhone 上半格、iPad 左边结果区、横屏九宫格右边）后面。
        .background { HelpWaitBrush(model: model, openEdge: brushOpenEdge) }
        .overlay(alignment: .bottom) {
            if let note = model.replaceNote {
                Text(note.text)
                    .font(.system(size: 12, weight: .semibold))
                    .lineLimit(1)
                    .minimumScaleFactor(0.8)
                    .multilineTextAlignment(.center)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 5)
                    .foregroundStyle(.white)
                    .background(RoundedRectangle(cornerRadius: 8, style: .continuous).fill(Color.black.opacity(0.75)))
                    .padding(6)
                    .transition(.opacity)
                    .allowsHitTesting(false)
            }
        }
        .overlay {
            if model.copied {
                Label(L("已复制", "Copied", "コピーしました"), systemImage: "checkmark")
                    .font(.system(size: 12, weight: .semibold))
                    .padding(.horizontal, 10)
                    .padding(.vertical, 5)
                    .foregroundStyle(.white)
                    .background(Capsule().fill(Brand.purple))
                    .transition(.opacity)
                    .allowsHitTesting(false)
            }
        }
    }

    // MARK: 结果

    /// 自由编辑框描边：当前这一版的功能色（问答天蓝，帮回绿，其余紫）。
    private var editStroke: Color {
        switch model.cardTint {
        case .answer: return Brand.answerBorder
        case .help: return HelpStyle.ring
        case .polish: return Brand.tagSelectedText
        }
    }

    /// 正文左边距 14（AK2：左边模式格去掉，正文往左占满）。
    private var textLeading: CGFloat { 14 }

    private func resultView(faded: Bool) -> some View {
        HStack(alignment: .top, spacing: 2) {
            VStack(alignment: .leading, spacing: 0) {
            // 出结果后正文上面一行标题（AK2）：改写「✨ AI 改写 · 正式」主色，问答「[问答图标] AI 回答 · 直击要害」蓝色 + 联网标签。
            if !model.isRunning, model.stoppedAnswer != nil {
                // 问答中途停了（PS6）：「AI 回答 · 已停止」。
                ResultHeader(answer: true, style: nil, searched: false, stopped: true)
                    .padding(.leading, textLeading)
                    .padding(.top, KeyboardMetrics.headerTop)
            } else if !model.isRunning, let session = model.session, session.current != nil {
                ResultHeader(answer: session.currentIsAnswer,
                             style: session.versionInfo?[String(session.currentIndex)]?.style,
                             searched: session.currentSearchedBy != nil,
                             reply: session.currentReplySource?.message)
                    .padding(.leading, textLeading)
                    .padding(.top, KeyboardMetrics.headerTop)
                    .opacity(faded ? 0.6 : 1)
            }
            // 生成中第一行是流光小字「AI 正在改写… / 正在回答…」（QA10），出结果后这行字消失，
            // 「AI 生成」标签（CP8）放在正文第一行开头，只在界面上标，不往正文里插任何标记。
            if model.isRunning {
                HStack(spacing: 6) {
                    RunningLabel(text: runningTitle, color: runningColor, animating: animating,
                                 icon: model.askRunning && model.askAuto ? "magnifyingglass" : "sparkle")
                    // 8 秒还没出第一个字（ER4）：后面加灰字「模型响应较慢」，右边小「取消」。
                    if model.responseSlow {
                        Text(L("模型响应较慢", "Slow to respond", "応答が遅れています"))
                            .font(.system(size: KeyboardMetrics.headerFont))
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                        Spacer(minLength: 4)
                        Button { model.stop() } label: {
                            Text(L("取消", "Cancel", "キャンセル"))
                                .font(.system(size: 12.5, weight: .semibold))
                                .foregroundStyle(Color.primary)
                                .padding(.horizontal, 10)
                                .frame(height: KeyboardMetrics.compactCard ? 18 : 22)
                                .background(Capsule().fill(Brand.searchDeclineFill))
                        }
                        .buttonStyle(KeyPressStyle())
                    }
                }
                .frame(height: KeyboardMetrics.headerHeight)
                .padding(.leading, textLeading)
                .padding(.top, KeyboardMetrics.headerTop)
            }
            // 紧凑版（T104）：正文贴到卡片底边，最下面 7pt 渐隐成卡片底色（resultText 里），不露半截字。
            resultText(faded: faded)
                .padding(.leading, textLeading)
                .padding(.top, model.isRunning || model.session?.current != nil ? KeyboardMetrics.headerGap : 8)
                .padding(.bottom, KeyboardMetrics.compactCard ? 0 : 8)
                .contentShape(Rectangle())
                // 文字区上下滑留给滚动（展开、收起都一样），翻版本在右边的 ▲▼ 上滑；只有收起时生成中整块滑动翻版本。长按复制。
                // 滑动放在主手势、长按放在同时识别，onLongPressGesture 会把拖动吞掉。
                .gesture(swipeToTurn, including: model.cardTall || !model.isRunning ? .subviews : .all)
                // 长按打开分词面板（BB1），复制全文用右边的小复制按钮。
                .simultaneousGesture(LongPressGesture(minimumDuration: 0.45).onEnded { _ in model.openWordPanel() })
                // 连点 3 下进自由编辑（FE1），光标放在第三下点的位置；点一下、两下都不进。
                .simultaneousGesture(SpatialTapGesture(count: 3).onEnded { value in
                    guard model.hasResult, let text = model.session?.current else { return }
                    // 减掉文字区的内边距；展开卡片滚动过时按未滚动估算，进入后可以再点一次调整。
                    let point = CGPoint(x: value.location.x - textLeading, y: value.location.y - KeyboardMetrics.headerGap)
                    model.beginFreeEdit(caret: CardTextHit.index(at: point, in: text, width: textWidth))
                })
                // VoiceOver 用不了滑动、长按、连点三下：上下轻扫（可调整）翻版本，「操作」里有分词和修改。
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(resultAccessibilityLabel)
                .accessibilityAdjustableAction { direction in
                    switch direction {
                    case .increment: turn(1)
                    case .decrement: turn(-1)
                    @unknown default: break
                    }
                }
                .accessibilityAction(named: L("分词", "Split into words", "単語に分ける")) { model.openWordPanel() }
                .accessibilityAction(named: L("修改", "Edit", "編集")) {
                    if model.hasResult, let text = model.session?.current { model.beginFreeEdit(caret: text.count) }
                }
            }
            iconColumn(faded: faded)
                .padding(.vertical, 5)
            if let session = model.session, session.versions.count > 1, !model.isRunning {
                pager(index: session.currentIndex, count: session.versions.count)
                    .coachTarget(.versions, active: model.coachDisplay?.target == .versions)
                    .contentShape(Rectangle())
                    // 优先于 ▲▼ 按钮：手指在按钮里滑一下松开，按钮也会算一次点击，就翻了两页。
                    .highPriorityGesture(swipeToTurn)
            }
        }
        .padding(.trailing, 4)
    }

    // MARK: 要联网时（WB1–WB3）

    /// 和结果卡一样大的选择卡：左边 🌐 标题 + 灰字说明，右边两颗按钮；没有右边修改 / 复制 / 展开三个图标。
    private func searchPromptView(_ prompt: KeyboardModel.SearchPrompt) -> some View {
        let name = prompt.provider.name
        let firstTime = !prompt.disabled && model.settings.webSearchMode == .on
        let title: String, detail: String, decline: String, accept: String
        if prompt.disabled {
            title = L("要联网才答得准", "Needs the web to answer well", "ウェブ検索が必要です")
            detail = L("联网调用已禁止", "Web search is off", "ウェブ検索はオフ")
            decline = L("直接回答", "Answer anyway", "そのまま回答")
            accept = L("去开启", "Turn on", "オンにする")
        } else if firstTime {
            title = L("第一次用 \(name) 联网", "Use \(name) web search?", "\(name) のウェブ検索を使いますか？")
            detail = L("约 ¥0.01 一次 · 允许后不再问", "First time only · won't ask again once allowed", "初回のみ確認 · 許可すると次から聞きません")
            decline = L("拒绝", "Don't allow", "許可しない")
            accept = L("允许", "Allow", "許可")
        } else {
            title = L("要联网搜索吗？", "Search the web?", "ウェブで検索しますか？")
            let modelName = model.settings.forAnswers.searchModelLabel
            detail = L("调用 \(modelName) 联网搜索 · 约 ¥0.01", "Searches with \(modelName)", "\(modelName) でウェブ検索")
            decline = L("拒绝", "Don't allow", "許可しない")
            accept = L("允许", "Allow", "許可")
        }
        return HStack(spacing: 8) {
            VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 5) {
                    // 禁止时地球上加一道斜线（WB3）。
                    Image(systemName: "globe")
                        .font(.system(size: 14, weight: .semibold))
                        .overlay {
                            if prompt.disabled {
                                Capsule().frame(width: 1.8, height: 19).rotationEffect(.degrees(-45))
                            }
                        }
                        .foregroundStyle(Brand.answerText)
                    // 标题不截断（太长就缩小一点），副标题放不下截断加省略号。
                    Text(title).font(.system(size: 15, weight: .semibold)).lineLimit(1).minimumScaleFactor(0.7)
                }
                .layoutPriority(1)
                Text(detail).font(.system(size: 12)).foregroundStyle(.secondary).lineLimit(1).truncationMode(.tail)
            }
            Spacer(minLength: 4)
            Button { model.resolveSearchPrompt(allow: false) } label: {
                Text(decline)
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundStyle(Color.primary)
                    .lineLimit(1)
                    .padding(.horizontal, 11)
                    .frame(height: 32)
                    .background(RoundedRectangle(cornerRadius: 9, style: .continuous).fill(Brand.searchDeclineFill))
            }
            .buttonStyle(.plain)
            Button {
                if prompt.disabled { model.showAppHint(.webSearch) } else { model.resolveSearchPrompt(allow: true) }
            } label: {
                Text(accept)
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundStyle(.white)
                    .lineLimit(1)
                    .padding(.horizontal, 11)
                    .frame(height: 32)
                    .background(RoundedRectangle(cornerRadius: 9, style: .continuous)
                        .fill(LinearGradient(colors: Brand.insertGradient, startPoint: .topLeading, endPoint: .bottomTrailing)))
            }
            .buttonStyle(.plain)
        }
        .padding(.leading, 12)
        .padding(.trailing, 8)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    private var runningTitle: String {
        if model.replyRunning { return L("AI 正在帮回…", "AI is writing a reply…", "AI が返信を作成しています…") }
        guard model.askRunning else { return L("AI 正在润色…", "AI is polishing…", "AI が整えています…") }
        if model.askSearching {
            let name = model.settings.answerSearch?.name ?? ""
            return L("正在用 \(name) 联网搜索…", "Searching the web with \(name)…", "\(name) でウェブを検索しています…")
        }
        // 回车里的识意（第 70 条）：AI 自己判断，先「识意 · 判断中」，判断出来后写判断结果。
        if model.askAuto {
            switch model.askKind {
            case .answer: return L("识意 · 判断为回答", "Smart Ask · Answering", "意図を読む・回答")
            case .rewrite: return L("识意 · 判断为改写", "Smart Ask · Rewriting", "意図を読む・書き換え")
            case nil: return L("识意 · 判断中", "Smart Ask · Deciding…", "意図を読む・判断中")
            }
        }
        switch model.askKind {
        case .answer: return L("AI 正在回答…", "AI is answering…", "AI が回答しています…")
        case .rewrite: return L("AI 正在改写…", "AI is rewriting…", "AI が書き換えています…")
        case nil: return L("AI 正在理解…", "AI is reading…", "AI が考えています…")
        }
    }

    private var runningColor: Color {
        switch model.cardTint {
        case .answer: return Brand.answerText
        case .help: return HelpStyle.title
        case .polish: return Brand.purpleText
        }
    }

    @ViewBuilder
    private func resultText(faded: Bool) -> some View {
        // 「AI 生成」小标签不再放正文开头：出结果后正文上面有标题行（ResultHeader）。
        let text = Text(model.displayText) + Text(model.isRunning ? "▍" : "").foregroundColor(runningColor)
        Group {
            if model.isRunning && model.displayText.isEmpty {
                // 还没出字：灰条占位，两行高的卡片里一条，展开时两条。
                VStack(alignment: .leading, spacing: 10) {
                    Capsule().fill(Brand.skeleton).frame(height: 12).frame(maxWidth: .infinity)
                        .padding(.trailing, 30)
                    if model.cardTall {
                        Capsule().fill(Brand.skeleton).frame(height: 12).frame(maxWidth: .infinity)
                            .padding(.trailing, 110)
                    }
                }
                .padding(.top, 6)
            } else if model.cardTall || !model.isRunning {
                // 展开的四行和收起的两行都能上下滚着看全文（收起时翻版本靠右边的 ▲▼）。
                // 紧凑版（T104）多留 7pt 空白在最下面，滚到底时最后一行不被渐隐盖住。
                // 长按打开大爆炸时正文后面闪的那层底比正文往左、往上各多出一点（flashBleed）：滚动区往外扩这么多、正文往里缩回来，
                // 正文位置不变，闪的底不被滚动区切掉。
                ScrollView {
                    text.frame(maxWidth: .infinity, alignment: .leading)
                        .background { wordFlash }
                        .padding(.leading, Self.flashBleed.leading)
                        .padding(.top, Self.flashBleed.top)
                        .padding(.bottom, KeyboardMetrics.compactCard ? Self.bottomFade : 0)
                }
                .hidingScrollEdgeEffect()
                .mask(fadeMask)
                .padding(.leading, -Self.flashBleed.leading)
                .padding(.top, -Self.flashBleed.top)
            } else {
                // 两行高、生成中：第一行是「AI 正在…」，正文只露最新的一行；紧凑版（T104）露最新的两行。
                text.lineLimit(KeyboardMetrics.compactCard ? 2 : 1).truncationMode(.head)
            }
        }
        .font(.system(size: 15))
        .foregroundStyle(faded ? Color.secondary : Color.primary)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .background(GeometryReader { proxy in
            Color.clear.onAppear { textWidth = proxy.size.width }
                .onChange(of: proxy.size.width) { textWidth = $0 }
        })
    }

    /// 紧凑版（T104）正文最下面渐隐成卡片底色的高度。
    private static let bottomFade: CGFloat = 7

    /// 长按成立、打开大爆炸（02 定稿，design/bigbang-anim/说明.md）：正文后面垫一层圆角 6 的功能色底
    /// （问答天蓝、帮回绿、润色和改写紫，跟 cardTint），透明度 0 → 22% → 0（0.1 秒升、0.25 秒落），说明词是从这里拆出来的。
    /// 比正文往左宽 4、上下各高 2（右边贴着滚动区的边，不往外伸）。减弱动态效果时不闪（openWordPanel 不置 wordFlash）。
    private var wordFlash: some View {
        RoundedRectangle(cornerRadius: 6, style: .continuous)
            .fill(resultRing.opacity(WordPanelMotion.flashOpacity))
            .padding(EdgeInsets(top: -Self.flashBleed.top, leading: -Self.flashBleed.leading, bottom: -Self.flashBleed.top, trailing: 0))
            .opacity(model.wordFlash ? 1 : 0)
            .animation(model.wordFlash ? WordPanelMotion.flashUp : WordPanelMotion.flashDown, value: model.wordFlash)
            .allowsHitTesting(false)
    }

    private static let flashBleed = (leading: CGFloat(4), top: CGFloat(2))

    /// 紧凑版正文底下 7pt 渐隐；横屏、iPad 不渐隐（底下本来就留 8 的边）。
    private var fadeMask: some View {
        VStack(spacing: 0) {
            Color.black
            LinearGradient(colors: [.black, .black.opacity(0)], startPoint: .top, endPoint: .bottom)
                .frame(height: KeyboardMetrics.compactCard ? Self.bottomFade : 0)
        }
    }

    // MARK: 修改中

    /// 卡片里的文字可以直接改：光标、正在拼的拼音（紫色下划线）、选中、拖柄（CardEditText）。
    /// 内边（左右 12、上下 8）在 CardEditText 里面，拖柄的圆点画在内边里不被切掉。
    /// 选中的底色和拖柄跟卡片功能色（T105 ES1）；编辑菜单不在这里画，见 editMenu。
    private var editView: some View {
        let colors = CardEditMenu.selectionColors(model.cardTint)
        return CardEditText(model: model, caretColor: Brand.tagSelectedText, selectionFill: colors.fill, handleColor: colors.handle)
    }

    /// 编辑菜单（CardEditMenu，T105 ES1）：弹在选中文字下面，盖在卡片下沿、拼音行和按键上（回答卡这一块 zIndex 2，在下面几行之上）。
    /// 叠在整张卡最上面（卡片边框之后）：原来画在 editView 里，卡片 2pt 的编辑边框压在菜单上（06 12-02 iPad 发现）。
    /// 锚点是 CardEditText 自己的坐标；修改中正文那块占满整张卡、从卡片左上角起（padBody、phoneBody 修改中都只有 content），
    /// 和卡片的坐标一样。靠边时整个菜单往里挪，离卡片左右边各留 8，箭头还对着字。
    private func editMenu(_ look: Look) -> some View {
        ZStack(alignment: .topLeading) {
            if case .editing = look, model.cardMenu != nil, let anchor = model.cardMenuAnchor, !model.cardMenuItems.isEmpty {
                let items = model.cardMenuItems
                GeometryReader { geo in
                    let width = CardEditMenu.width(items)
                    let margin = CardEditMenu.edgeMargin
                    let x = min(max(anchor.x - width / 2, margin), max(margin, geo.size.width - width - margin))
                    CardEditMenu(items: items, arrowX: anchor.x - x) { model.performCardMenu($0) }
                        .offset(x: x, y: anchor.y + 2)
                }
                .transition(.opacity)
            }
        }
        .animation(.easeOut(duration: 0.12), value: model.cardMenu)
    }

    /// ✦ 状态、复制、展开：15pt 线性图标，24×18 点击区，上中下对齐。
    private func iconColumn(faded: Bool) -> some View {
        VStack(spacing: 0) {
            if model.isRunning {
                SparkleMark(size: 15, color: Brand.purpleText, animating: animating)
                    .frame(width: 24, height: 18)
                    .background(Capsule().fill(Brand.softFill))
                Spacer(minLength: 0)
            }
            // 编辑笔去掉了（FE1）：图标列只剩复制、展开，上下两端对齐；连点 3 下正文进自由编辑。
            iconButton(model.copied ? "doc.on.doc.fill" : "doc.on.doc", tint: model.copied ? Brand.purpleText : .secondary) {
                model.copy()
            }
            .disabled(!model.hasResult)
            .accessibilityLabel(model.copied ? L("已复制", "Copied", "コピーしました") : L("复制结果", "Copy result", "結果をコピー"))
            Spacer(minLength: 0)
            iconButton(model.cardExpanded ? "arrow.down.right.and.arrow.up.left" : "arrow.up.left.and.arrow.down.right",
                       tint: .secondary) {
                withAnimation(.easeOut(duration: 0.2)) { model.cardExpanded.toggle() }
            }
            .accessibilityLabel(model.cardExpanded ? L("缩小结果卡", "Shrink result card", "結果カードを縮小") : L("放大结果卡", "Enlarge result card", "結果カードを拡大"))
            .accessibilityHidden(model.landscape)
            // 横屏结果卡固定 2 行，不能展开。
            .opacity(model.landscape ? 0 : 1)
            // 分词面板开着时结果卡固定 2 行。
            .disabled(model.landscape || model.keysPanel == .words)
        }
        .frame(width: 24)
    }

    private func iconButton(_ systemImage: String, tint: Color, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: systemImage)
                .font(.system(size: 13, weight: .regular))
                .foregroundStyle(tint)
                .frame(width: 24, height: 18)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    /// 结果正文读成「AI 生成的结果，第 2 版，共 3 版：正文」。
    private var resultAccessibilityLabel: String {
        guard let session = model.session, let text = session.current, !model.isRunning else {
            return model.isRunning ? runningTitle : ""
        }
        let head = session.currentIsAnswer ? L("AI 的回答", "AI answer", "AI の回答") : L("AI 生成的结果", "AI result", "AI の結果")
        let page = session.versions.count > 1
            ? L("，第 \(session.currentIndex + 1) 版，共 \(session.versions.count) 版", ", version \(session.currentIndex + 1) of \(session.versions.count)",
                "、\(session.versions.count) 件中 \(session.currentIndex + 1) 件目")
            : ""
        return head + page + "：" + text
    }

    /// 多个版本：▲ 2/3 ▼。
    private func pager(index: Int, count: Int) -> some View {
        VStack(spacing: 0) {
            Button { turn(-1) } label: {
                Image(systemName: "chevron.up").frame(maxWidth: .infinity, maxHeight: .infinity)
            }
            .accessibilityLabel(L("上一版", "Previous version", "前のバージョン"))
            .disabled(index == 0)
            pageNumber(index: index, count: count)
            if model.session?.currentIsEdited == true {
                Text(L("已改", "Edited", "編集済み")).font(.system(size: 9.5, weight: .semibold)).foregroundStyle(Brand.deepPurple)
            }
            Button { turn(1) } label: {
                Image(systemName: "chevron.down").frame(maxWidth: .infinity, maxHeight: .infinity)
            }
            .accessibilityLabel(L("下一版", "Next version", "次のバージョン"))
            .disabled(index >= count - 1)
        }
        .font(.system(size: 10, weight: .semibold))
        .foregroundStyle(Color.secondary)
        .buttonStyle(.plain)
        .frame(width: 22)
        .padding(.vertical, 2)
    }

    /// 页码（PG1）：总数 1–9 横排「2/2」；总数 ≥10 上下两行，当前页 / 12 宽细线 / 总数，超过 99 写 99。
    /// 按总数切换版式，从第 9 翻到第 10 条时不跳。
    @ViewBuilder
    private func pageNumber(index: Int, count: Int) -> some View {
        if count < 10 {
            Text("\(index + 1)/\(count)")
                .font(.system(size: 10, weight: .bold).monospacedDigit())
                .foregroundStyle(Color.primary)
        } else {
            VStack(spacing: 1) {
                Text("\(min(index + 1, 99))").foregroundStyle(Color.primary).frame(height: 11)
                Rectangle().fill(Color.secondary.opacity(0.35)).frame(width: 12, height: 1)
                Text("\(min(count, 99))").foregroundStyle(Color.secondary).frame(height: 11)
            }
            .font(.system(size: 10, weight: .bold).monospacedDigit())
            .accessibilityElement(children: .ignore)
            .accessibilityLabel("\(index + 1)/\(count)")
        }
    }

    /// 上滑看下一版，下滑看上一版。
    private var swipeToTurn: some Gesture {
        DragGesture(minimumDistance: 12).onEnded { value in
            // 快速轻扫移动距离短，用预测的终点算。
            let dy = abs(value.predictedEndTranslation.height) > abs(value.translation.height)
                ? value.predictedEndTranslation.height : value.translation.height
            guard abs(dy) > abs(value.translation.width) else { return }
            if dy < -20 { turn(1) } else if dy > 20 { turn(-1) }
        }
    }

    private func turn(_ offset: Int) {
        model.keyFeedback(for: .space)
        withAnimation(.easeOut(duration: 0.2)) { model.showVersion(offset: offset) }
    }

    // MARK: 边框

    @ViewBuilder
    private func border(_ look: Look) -> some View {
        switch look {
        case .running:
            if animating {
                FlowingBorder(shape: shape, colors: runningRing)
            } else {
                shape.strokeBorder(runningColor.opacity(0.5), lineWidth: 1)
            }
        case .fresh:
            // 整块描边跟着结果：问答天蓝，帮回绿，改写（润色也算）紫（MG3、MG4；帮回 cvbk 11-26）。
            shape.strokeBorder(resultRing, lineWidth: 1.5)
        case .faded:
            shape.strokeBorder(resultRing.opacity(0.45), lineWidth: 1.5)
        case .error:
            if model.failure != nil {
                shape.strokeBorder(Brand.rowStroke, lineWidth: 1.5)
            } else {
                shape.strokeBorder(Color.red.opacity(0.35), lineWidth: 0.8)
            }
        case .partial:
            shape.strokeBorder(Brand.rowStroke, lineWidth: 1.5)
        case .editing:
            shape.strokeBorder(editStroke, lineWidth: 2)
        case .search:
            shape.strokeBorder(Brand.answerBorder, lineWidth: 1.5)
        case .waiting:
            // 帮回开始前等着（HW1）：帮回绿。
            shape.strokeBorder(HelpStyle.ring, lineWidth: 1.5)
        case .checklist, .hint:
            shape.strokeBorder(Brand.rewriteRing, lineWidth: 1.5)
        }
    }

    /// 结果区哪一边和卡片别的部分相接：iPhone 下边接识意框，iPad 右边接识意区，横屏九宫格左边接模式列。
    private var brushOpenEdge: Edge {
        if compact { return .leading }
        return KeyboardMetrics.pad != nil ? .trailing : .bottom
    }

    private var resultRing: Color {
        switch model.cardTint {
        case .answer: return Brand.answerBorder
        case .help: return HelpStyle.ring
        case .polish: return Brand.rewriteRing
        }
    }

    /// 生成中边框的流光：问答天蓝、帮回绿、其余紫。
    private var runningRing: [Color] {
        switch model.cardTint {
        case .answer: return Brand.answerRing
        case .help: return HelpStyle.flowRing
        case .polish: return Brand.gradient
        }
    }

    // MARK: 提示、出错、检查清单

    private func hintView(_ notice: String?) -> some View {
        VStack(alignment: .leading, spacing: 3) {
            if let notice {
                Text(notice).font(.system(size: 13)).foregroundStyle(Color.primary)
            } else if model.helpReplyHint {
                // 弹出了帮回键、输入框空（帮回并入润色 UI2 ②，T96 起按钮在 AI 栏上）：说说帮回怎么用。
                Text(L("刚复制了一句话。点「帮回」写回复；想怎么回可以先写在下面，也可以留空",
                       "You just copied a message. Tap Reply to write a reply; say how to reply below, or leave it blank",
                       "メッセージをコピーしました。「返信」で返信を作成。どう返すかは下に書いても、空欄でも OK"))
                    .font(.system(size: 13.5))
                    .foregroundStyle(Brand.askPlaceholder)
            } else {
                // 还没结果（MG2）：灰字说明，结果出来后整块高度不变。
                Text(L("点润色键，按当前风格改输入框里的话；点「问答」，回答下面写的问题。结果出现在这里",
                     "Tap the polish key to edit your text in the current style; tap Ask to answer the question below. The result shows here",
                     "整えるキーで入力欄の文章を今のスタイルで直し、「質問」で下に書いた質問に答えます。結果はここに表示されます"))
                    .font(.system(size: 13.5))
                    .foregroundStyle(Brand.askPlaceholder)
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
    }

    // MARK: 出错（ER0–ER5）

    @ViewBuilder
    private func errorView(_ message: String) -> some View {
        if let failure = model.failure {
            failureCard(failure)
        } else {
            plainErrorView(message)
        }
    }

    /// 和结果卡一样大的出错卡：⚠ 标题 + 灰字说明「· 详情」，右边「去设置」「重试」。
    /// 点「· 详情」卡片展开到 4 行高，下面灰底框里是服务商原文（11pt 等宽，可长按复制）。
    private func failureCard(_ failure: LLMFailure) -> some View {
        let provider = model.failureProvider
        let header = HStack(spacing: 8) {
            VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 5) {
                    Image(systemName: "exclamationmark.triangle")
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundStyle(Brand.warning)
                    Text(failure.title(provider: provider))
                        .font(.system(size: 15, weight: .semibold))
                        .lineLimit(1)
                        .minimumScaleFactor(0.75)
                }
                if !model.failureDetailShown {
                    (Text(failure.note(provider: provider))
                     + Text(model.failureDetail == nil ? "" : L(" · 详情", " · Details", "・詳細")))
                        .font(.system(size: 12))
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                        .truncationMode(.head)
                        .onTapGesture {
                            guard model.failureDetail != nil else { return }
                            withAnimation(.easeOut(duration: 0.2)) { model.failureDetailShown = true }
                        }
                }
            }
            .layoutPriority(1)
            Spacer(minLength: 4)
            if failure.needsSettings {
                cardButton(L("去设置", "Settings", "設定"), primary: false) { model.openAPISettings() }
            }
            cardButton(L("重试", "Retry", "再試行"), primary: true) { model.retryLastRun() }
        }
        return VStack(alignment: .leading, spacing: 8) {
            header
            if model.failureDetailShown, let detail = model.failureDetail {
                ScrollView {
                    Text(detail)
                        .font(.system(size: 11, design: .monospaced))
                        .foregroundStyle(.secondary)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .textSelection(.enabled)
                }
                .hidingScrollEdgeEffect()
                .padding(.horizontal, 8)
                .padding(.vertical, 6)
                .background(RoundedRectangle(cornerRadius: 8, style: .continuous).fill(Brand.aiTagFill))
                .contextMenu {
                    Button(L("复制", "Copy", "コピー")) {
                        UIPasteboard.general.string = detail
                        // 自己写进去的不算新复制的，不进剪贴板记录。
                        model.noteOwnCopy()
                    }
                }
            }
        }
        .padding(.leading, 12)
        .padding(.trailing, 8)
        .padding(.vertical, 8)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: model.failureDetailShown ? .topLeading : .leading)
    }

    /// 出了一半断了（ER3）：第一行保留已出的字（带模式标签），第二行橙字 ⚠「没写完，连接断了」+ 右边小「重试」。
    private var partialView: some View {
        let partial = model.partialResult
        return HStack(alignment: .top, spacing: 2) {
            HStack(alignment: .top, spacing: 8) {
                VStack(alignment: .leading, spacing: 4) {
                    Group {
                        if partial?.answer == nil {
                            Text(Image(uiImage: AIGeneratedTag.image(dark: colorScheme == .dark))) + Text(partial?.text ?? "")
                        } else {
                            Text(partial?.text ?? "")
                        }
                    }
                    .font(.system(size: 15))
                    .lineLimit(1)
                    HStack(spacing: 5) {
                        Image(systemName: "exclamationmark.triangle").font(.system(size: 12, weight: .semibold))
                        Text(L("没写完，连接断了", "Cut off before finishing", "途中で接続が切れました"))
                            .font(.system(size: 12.5, weight: .semibold))
                            .lineLimit(1)
                        Spacer(minLength: 4)
                        Button { model.retryLastRun() } label: {
                            Text(L("重试", "Retry", "再試行"))
                                .font(.system(size: 13, weight: .semibold))
                                .foregroundStyle(.white)
                                .padding(.horizontal, 12)
                                .frame(height: 24)
                                .background(Capsule().fill(LinearGradient(colors: Brand.insertGradient, startPoint: .topLeading, endPoint: .bottomTrailing)))
                        }
                        .buttonStyle(KeyPressStyle())
                    }
                    .foregroundStyle(Brand.warning)
                }
            }
            .padding(.leading, partial?.answer == nil ? 10 : 6)
            .padding(.vertical, 7)
            .frame(maxWidth: .infinity, alignment: .topLeading)
            iconColumn(faded: false)
                .padding(.vertical, 5)
        }
        .padding(.trailing, 4)
    }

    /// 出错卡右边的按钮：高 32、圆角 9、14pt semibold；主按钮紫色渐变白字，次按钮灰底。
    private func cardButton(_ title: String, primary: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .font(.system(size: 14, weight: .semibold))
                .foregroundStyle(primary ? Color.white : Color.primary)
                .lineLimit(1)
                .padding(.horizontal, 11)
                .frame(height: 32)
                .background(RoundedRectangle(cornerRadius: 9, style: .continuous)
                    .fill(primary ? AnyShapeStyle(LinearGradient(colors: Brand.insertGradient, startPoint: .topLeading, endPoint: .bottomTrailing))
                          : AnyShapeStyle(Brand.searchDeclineFill)))
        }
        .buttonStyle(.plain)
    }

    private func plainErrorView(_ message: String) -> some View {
        VStack(alignment: .leading, spacing: 3) {
            Label(L("出错了", "Something went wrong", "エラーが発生しました"), systemImage: "exclamationmark.circle")
                .font(.system(size: 12, weight: .semibold))
                .foregroundStyle(Color.red)
            Text(message)
                .font(.system(size: 12))
                .foregroundStyle(Color.primary)
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 8)
    }

    /// 首次使用：没开完全访问或没配置 API 时，卡片位置列出还差的几步，✨ 置灰，打字不受影响。
    private var checklist: some View {
        let configured = model.settings.isConfigured || model.settings.usesAnswerEndpoint
        return VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 5) {
                SparkleMark(size: 12, color: Brand.purpleText)
                Text(L("还差几步就能用 AI，打字不受影响", "A few steps to use AI. Typing works now", "あと数ステップで AI が使えます。入力はすぐに使えます")).font(.system(size: 13, weight: .semibold))
            }
            checkRow(1, L("打开「允许完全访问」", "Turn on Allow Full Access", "「フルアクセスを許可」をオン"), done: model.hasFullAccess)
            HStack {
                checkRow(2, L("配置模型 API", "Set up a model API", "モデル API を設定"), done: configured)
                Spacer(minLength: 0)
                if !configured && SharedStorage.usesClipboardConfig {
                    Button { model.importConfigFromPasteboard() } label: {
                        Text(L("从剪贴板导入", "Import from clipboard", "クリップボードから読み込む"))
                            .font(.system(size: 12, weight: .semibold))
                            .foregroundStyle(Brand.purpleText)
                            .padding(.horizontal, 10)
                            .frame(height: 24)
                            .background(Capsule().fill(Brand.softFill))
                    }
                    .buttonStyle(KeyPressStyle())
                }
            }
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 9)
    }

    private func checkRow(_ number: Int, _ title: String, done: Bool) -> some View {
        HStack(spacing: 6) {
            if done {
                Image(systemName: "checkmark.circle.fill")
                    .font(.system(size: 14))
                    .foregroundStyle(Color.green)
            } else {
                Text("\(number)")
                    .font(.system(size: 10, weight: .bold))
                    .foregroundStyle(.white)
                    .frame(width: 14, height: 14)
                    .background(Circle().fill(Brand.purple))
            }
            Text(title).font(.system(size: 13)).foregroundStyle(done ? Color.secondary : Color.primary)
        }
    }
}

// MARK: - 润色动画（方案 A）

/// 生成中的边框：品牌渐变沿边框转一圈，周期 1.6 秒；外圈淡紫光晕轻微明暗。
struct FlowingBorder: View {
    var shape: RoundedRectangle
    var lineWidth: CGFloat = 1.6
    /// 问答时换成天蓝一圈。
    var colors: [Color] = Brand.gradient

    var body: some View {
        TimelineView(.animation) { context in
            let phase = context.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 1.6) / 1.6
            let wave = (1 - cos(2 * .pi * phase)) / 2
            ZStack {
                shape.stroke(colors[1].opacity(0.18 + 0.14 * wave), lineWidth: 4).blur(radius: 3)
                shape.strokeBorder(AngularGradient(colors: colors + [colors[0]], center: .center,
                                                   angle: .degrees(phase * 360)),
                                   lineWidth: lineWidth)
            }
        }
        .allowsHitTesting(false)
    }
}

/// 卡片里的扫光：约 300pt 宽的斜向光带从左往右匀速扫过，中间最深（#7C3AED 16%），一趟 1.6 秒，和边框同步。
/// since：帮回等待条走满的那一刻（二之三第 4 条）：晚 0.16 秒再 0.2 秒淡入，不和整卡闪光挤在一起；平时是 nil，直接画。
struct SweepBand: View {
    var since: Date? = nil

    var body: some View {
        GeometryReader { geo in
            TimelineView(.animation) { context in
                let phase = context.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 1.6) / 1.6
                let band: CGFloat = 300
                let fade = since.map { min(max((context.date.timeIntervalSince($0) - 0.16) / 0.2, 0), 1) } ?? 1
                LinearGradient(colors: [Brand.violet.opacity(0), Brand.violet.opacity(0.16 * fade), Brand.violet.opacity(0)],
                               startPoint: .leading, endPoint: .trailing)
                    .frame(width: band, height: geo.size.height * 2)
                    .rotationEffect(.degrees(18))
                    .offset(x: -band + (geo.size.width + band) * phase, y: -geo.size.height / 2)
            }
        }
        .allowsHitTesting(false)
    }
}

extension View {
    /// iOS 26 会在滚动区顶部加一层渐变模糊，盖住预览区的第一行，这里关掉它。
    @ViewBuilder
    func hidingScrollEdgeEffect() -> some View {
        #if compiler(>=6.2)
        if #available(iOS 26.0, *) {
            scrollEdgeEffectHidden(true, for: .all)
        } else {
            self
        }
        #else
        self
        #endif
    }
}


/// 结果正文第一行开头的「AI 生成」标签（CP8，TG3、TG4）：高 15、圆角 4、左右内边距 5，字 10pt semibold，灰底灰字，没有星星。
/// Text 里只能嵌图片，嵌不了视图，所以画成图片拼进正文。
enum AIGeneratedTag {
    private static var images: [String: UIImage] = [:]

    /// 对齐（TG4）：标签上下中线 = 第一行汉字的中线 = 基线 + 正文字体 capHeight / 2。
    /// 和 NSTextAttachment 的 bounds.origin.y = capHeight/2 − 15/2 一样：用图片自己的基线（withBaselineOffset），
    /// 让标签往基线下面伸约 2.2pt，落在正文的下行空间里，第一行不会被撑高（不用 baselineOffset 往上抬）。
    /// 图片右边多画 6pt 透明，就是标签和正文的间距。
    static func image(dark: Bool, bodySize: CGFloat = 15) -> UIImage {
        let label = L("AI 生成", "AI-generated", "AI 生成")
        let key = "\(dark)\(label)\(bodySize)"
        if let image = images[key] { return image }
        let fill = dark ? UIColor(red: 0x3A / 255, green: 0x3A / 255, blue: 0x3C / 255, alpha: 1)
            : UIColor(red: 0xF2 / 255, green: 0xF2 / 255, blue: 0xF7 / 255, alpha: 1)
        let ink = dark ? UIColor(red: 0xAE / 255, green: 0xAE / 255, blue: 0xB2 / 255, alpha: 1)
            : UIColor(red: 0x6B / 255, green: 0x6B / 255, blue: 0x73 / 255, alpha: 1)
        let font = UIFont.systemFont(ofSize: 10, weight: .semibold)
        let textSize = (label as NSString).size(withAttributes: [.font: font])
        let height: CGFloat = 15
        let tagWidth = ceil(5 + textSize.width + 5)
        let size = CGSize(width: tagWidth + 6, height: height)
        let rendered = UIGraphicsImageRenderer(size: size).image { _ in
            fill.setFill()
            UIBezierPath(roundedRect: CGRect(x: 0, y: 0, width: tagWidth, height: height), cornerRadius: 4).fill()
            (label as NSString).draw(at: CGPoint(x: 5, y: (height - textSize.height) / 2),
                                     withAttributes: [.font: font, .foregroundColor: ink])
        }
        let capHeight = UIFont.systemFont(ofSize: bodySize).capHeight
        let below = max(0, height / 2 - capHeight / 2)
        let image = rendered.withBaselineOffset(fromBottom: below)
        images[key] = image
        return image
    }
}

/// 进自由编辑时结果卡上方浮出的深色小胶囊（FE2）：32 高、圆角 16，1.5 秒后淡掉。
struct FreeEditToast: View {
    var body: some View {
        Label(L("已开启自由编辑", "Free editing on", "自由編集をオン"), systemImage: "pencil")
            .font(.system(size: 14, weight: .semibold))
            .foregroundStyle(Brand.candidateMenuText)
            .padding(.horizontal, 14)
            .frame(height: 32)
            .background(Capsule().fill(Brand.candidateMenuFill))
            .shadow(color: .black.opacity(0.22), radius: 9, y: 6)
    }
}

/// 回答卡正文上面一行标题（AK2，取代左边的模式格）：13pt 粗体；iPhone 竖屏 12pt（T104，尺寸见 KeyboardMetrics.header*）。
/// 改写「✨ AI 改写 · 正式」主色；问答「[问答图标] AI 回答 · 直击要害」蓝色，后面跟联网标签（只是状态，不能点）。
/// 手改的那版没有风格名，只写「AI 改写」。
struct ResultHeader: View {
    var answer: Bool
    var style: String?
    var searched: Bool
    var stopped = false
    /// 帮回写的一版（帮回并入润色 §4）：对方的话。卡头换成「回」小标 +「AI 帮回 · 正式」+ 灰色「原话」，点卡头展开整句。
    var reply: String? = nil

    var body: some View {
        if let reply {
            ReplyResultHeader(style: style, message: reply)
        } else {
            plain
        }
    }

    @ViewBuilder
    private var plain: some View {
        let color = answer ? Brand.answerText : Brand.purpleText
        let head = answer ? L("AI 回答", "AI answer", "AI の回答") : L("AI 改写", "AI rewrite", "AI 書き換え")
        HStack(spacing: 0) {
            Group {
                if answer {
                    AskIcon(size: KeyboardMetrics.headerIcon)
                } else {
                    PolishStars(size: KeyboardMetrics.headerIcon, running: false, glowing: false, doneAt: nil, tint: color)
                        .frame(width: KeyboardMetrics.headerIcon, height: KeyboardMetrics.headerIcon)
                }
            }
            .padding(.trailing, 4)
            Text((style.map { "\(head) · \($0)" } ?? head) + (stopped ? L(" · 已停止", " · Stopped", "・停止") : ""))
                .font(.system(size: KeyboardMetrics.headerFont, weight: .bold))
                .lineLimit(1)
                .truncationMode(.tail)
            // 紧凑版（T104）去掉联网标签：联网过的回答识意行右边已经有「🌐 已联网 · Kimi」。
            if answer, !stopped, !KeyboardMetrics.compactCard {
                WebTag(on: searched).padding(.leading, 6).fixedSize()
            }
        }
        .foregroundStyle(color)
        .frame(height: KeyboardMetrics.headerHeight)
        .accessibilityElement(children: .combine)
    }
}

/// 问答标题后面的联网标签：高 18、圆角 9、11pt 600、前面 11pt 地球线框。
/// 已联网浅蓝底蓝字（深色 #1d2a44 / #5EA0FF），未联网浅灰底灰字（深色 #2c2c30 / #98989d）。
struct WebTag: View {
    var on: Bool

    private static func dynamic(_ light: UInt32, _ dark: UInt32) -> Color {
        func color(_ hex: UInt32) -> UIColor {
            UIColor(red: CGFloat(hex >> 16 & 0xFF) / 255, green: CGFloat(hex >> 8 & 0xFF) / 255, blue: CGFloat(hex & 0xFF) / 255, alpha: 1)
        }
        return Color(UIColor { $0.userInterfaceStyle == .dark ? color(dark) : color(light) })
    }
    static let onFill = dynamic(0xE3EEFE, 0x1D2A44)
    static let onText = dynamic(0x2F7BF6, 0x5EA0FF)
    static let offFill = dynamic(0xEEEEF1, 0x2C2C30)
    static let offText = dynamic(0x8A8A8E, 0x98989D)

    var body: some View {
        HStack(spacing: 3) {
            Image(systemName: "globe").font(.system(size: 11, weight: .regular))
            Text(on ? L("已联网", "Web", "ウェブ検索済み") : L("未联网", "No web", "ウェブなし"))
                .font(.system(size: 11, weight: .semibold))
                .lineLimit(1)
        }
        .foregroundStyle(on ? Self.onText : Self.offText)
        .padding(.horizontal, 7)
        .frame(height: 18)
        .background(Capsule().fill(on ? Self.onFill : Self.offFill))
    }
}

/// 生成中卡片第一行的流光小字（QA10）：星星 +「AI 正在改写… / 正在回答…」，一道亮光从左扫到右。
struct RunningLabel: View {
    var text: String
    var color: Color
    var animating: Bool
    /// 识意判断时是放大镜（第 70 条）。
    var icon = "sparkle"

    var body: some View {
        let label = HStack(spacing: 5) {
            Image(systemName: icon).font(.system(size: KeyboardMetrics.compactCard ? 10 : 11, weight: .semibold))
            Text(text).font(.system(size: KeyboardMetrics.headerFont, weight: .semibold)).lineLimit(1)
        }
        .foregroundStyle(color)
        .frame(height: KeyboardMetrics.headerHeight)
        if animating {
            label.overlay {
                GeometryReader { geo in
                    TimelineView(.animation) { context in
                        let phase = context.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 1.6) / 1.6
                        LinearGradient(colors: [.white.opacity(0), .white.opacity(0.75), .white.opacity(0)],
                                       startPoint: .leading, endPoint: .trailing)
                            .frame(width: 40)
                            .offset(x: -40 + (geo.size.width + 40) * phase)
                    }
                }
                .mask(label)
                .allowsHitTesting(false)
            }
        } else {
            label
        }
    }
}

/// 没字时点 ✨、快速模式失败时被点那颗键的动效（NC2、对齐清单第 61 条）：按下缩到 96%，60 ms 后回弹，同时左右 ±3pt 晃两下共 240 ms。减弱动态效果时不动。
struct EmptyTapShake: ViewModifier {
    var trigger: Int
    @State private var scale: CGFloat = 1
    @State private var offset: CGFloat = 0
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func body(content: Content) -> some View {
        content
            .scaleEffect(scale)
            .offset(x: offset)
            .onChange(of: trigger) { _ in
                guard !reduceMotion else { return }
                withAnimation(.easeOut(duration: 0.06)) { scale = 0.96 }
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.06) {
                    withAnimation(.spring(response: 0.25, dampingFraction: 0.7)) { scale = 1 }
                }
                // 240 ms 里 +3、−3、+3、−3、0 五段，每段 48 ms。
                for (k, x) in [3, -3, 3, -3, 0].enumerated() {
                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.06 + 0.048 * Double(k)) {
                        withAnimation(.easeInOut(duration: 0.048)) { offset = CGFloat(x) }
                    }
                }
            }
    }
}

/// 有键按着时把按键区抬到 AI 栏、候选栏上面（zIndex 2），让放大气泡完整露出来；长按菜单那几种照旧用更高的 4。
/// 只改 zIndex 的值、不换视图结构，按键区不会因为按下松开被重建。
private struct PressedKeysZ: ViewModifier {
    @ObservedObject var presses: KeyPresses
    let base: Double
    let raises: Bool

    func body(content: Content) -> some View {
        content.zIndex(raises && !presses.pressed.isEmpty ? max(base, 2) : base)
    }
}
