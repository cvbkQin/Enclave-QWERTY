import SwiftUI

enum PartsText {
    static var title: String { L("拆字输入", "Find a character by its parts", "部品の読みで漢字を探す") }
    static var parts: String { L("拆字", "Parts", "部品") }
    static var empty: String { L("依次输入部件拼音", "Type each part in pinyin", "部品のピンインを順に入力") }
    static var example: String { L("例如　金 + 金 + 金 → 鑫　546 546 546", "Try 金 + 金 + 金 → 鑫　546 546 546", "例　金 + 金 + 金 → 鑫　546 546 546") }
    static var choose: String { L("选部件", "Parts", "部品選択") }
    static var split: String { L("分隔", "Split", "区切る") }
    static var reset: String { L("重输", "Reset", "入力し直す") }
    static var exit: String { L("退出", "Exit", "終了") }
    static var clear: String { L("清除筛选", "Clear filters", "絞り込み解除") }
    static var back: String { L("返回键盘", "Keyboard", "キーボード") }
    static var sound: String { L("读音", "Sound", "読み") }
    static var noMatch: String {
        L("暂无匹配字，继续输入或按退格修改", "No match. Keep typing or delete a key.", "該当なし。入力を続けるか、削除して修正")
    }
    static var short: String { L("暂无匹配字", "No match", "該当なし") }
    static var filterHelp: String {
        L("点「选部件」，再选读音和字形。点候选字才会输入。", "Tap Parts to choose the sound and shape. Tap a result to insert it.",
          "「部品選択」で読みと形を選びます。候補の漢字をタップすると入力されます。")
    }
    static var exitHelp: String {
        L("点「退出」放弃这次查字。删空后再按一次退格也可退出。", "Tap Exit to cancel. You can also press delete once more after clearing the code.",
          "「終了」で検索を取り消します。入力を消してから、もう一度削除キーを押しても終了できます。")
    }

    static func help(_ query: CharacterParts) -> String {
        if query.nine {
            return L("在 8（TUV）上向下滑，「拆」亮起后松手。连按 546 三次，点「鑫」。",
                     "Swipe down on 8 (TUV) and release when 拆 lights up. Type 546 three times, then tap 鑫.",
                     "8（TUV）を下にスライドし、「拆」が光ったら離します。546 を 3 回入力し、「鑫」をタップします。")
        }
        if query.scheme != nil {
            return L("长按 U，向右滑过 7，选「拆」。再用当前双拼或全拼输入部件。",
                     "Hold U and slide right past 7 to 拆. Enter the parts in your current double pinyin scheme or full pinyin.",
                     "U を長押しし、7 の右の「拆」までスライドします。部品は現在の双拼または通常のピンインで入力できます。")
        }
        return L("先按小写 u，再打各部件的拼音。例如输入 ujinjinjin，点「鑫」。",
                 "Type lowercase u, then the pinyin of each part. For example, type ujinjinjin and tap 鑫.",
                 "小文字の u に続けて各部品のピンインを入力します。例として ujinjinjin と入力し、「鑫」をタップします。")
    }

    static func label(_ hit: CharacterParts.Hit) -> String {
        let reading = hit.reading
        let sound = reading.isEmpty ? "" : L("，读音 \(reading)", ", pronounced \(reading)", "、読みは \(reading)")
        let joined = hit.forms.joined(separator: "、")
        let same = hit.forms.count == 3 && Set(hit.forms).count == 1
        let form = hit.forms.first ?? ""
        let pieces = same ? L("三个\(form)", "three \(form)", "\(form) が 3 つ") : joined
        return L("\(hit.word)\(sound)，\(pieces)。轻点两下输入。", "\(hit.word)\(sound), made of \(pieces). Double-tap to insert.",
                 "\(hit.word)\(sound)。\(pieces)。ダブルタップで入力します。")
    }
}

struct PartsEntry: View {
    @ObservedObject var model: KeyboardModel
    let revision: UUID
    var body: some View {
        Button { model.startParts(from: revision) } label: {
            HStack(spacing: 4) {
                Text(PartsText.parts)
                Image(systemName: "chevron.right").font(.caption2)
            }
            .font(.system(size: 14, weight: .medium))
            .foregroundStyle(Brand.deepPurple)
            .padding(.horizontal, 11).padding(.vertical, 5)
            .background(Brand.returnSoftFill, in: Capsule())
        }
        .buttonStyle(KeyPressStyle())
        .accessibilityLabel(PartsText.title)
        .id(revision)
    }
}

struct PartsSideCode: View {
    let query: CharacterParts
    @State private var expanded = false

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            Button { expanded.toggle() } label: {
                Text("拆 " + query.raw).font(.subheadline).lineLimit(1)
                    .foregroundStyle(Brand.deepPurple).padding(6)
            }
            .accessibilityLabel(PartsText.parts + " " + query.raw)
            .buttonStyle(KeyPressStyle())
        }
        .frame(width: expanded ? 148 : 73, height: 31)
        .background(Brand.returnSoftFill, in: RoundedRectangle(cornerRadius: 6))
    }
}

struct PartsSpelling: View {
    @ObservedObject var model: KeyboardModel
    let query: CharacterParts

    var body: some View {
        HStack(spacing: 8) {
            Text(PartsText.parts).font(.system(size: 13, weight: .semibold)).foregroundStyle(.white)
                .padding(.horizontal, 8).padding(.vertical, 3)
                .background(Brand.purple, in: RoundedRectangle(cornerRadius: 7))
            if query.raw.isEmpty {
                Text(PartsText.empty).foregroundStyle(.secondary).minimumScaleFactor(0.7)
                Spacer(minLength: 0)
            } else {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 5) {
                        ForEach(Array(query.displayKeys.enumerated()), id: \.offset) { index, key in
                            if index > 0 { Text("·").foregroundStyle(.secondary) }
                            Button { model.changeParts(query.revision) { $0.edit(index) } } label: {
                                Text(key).padding(.horizontal, 6).frame(minHeight: 27)
                                    .foregroundStyle(query.editing == index ? Brand.deepPurple : Color.primary)
                                    .background(query.editing == index ? Brand.returnSoftFill : Color.clear,
                                                in: RoundedRectangle(cornerRadius: 6))
                                    .overlay(RoundedRectangle(cornerRadius: 6).stroke(query.editing == index ? Brand.purple : .clear))
                            }
                            .disabled(query.visible.isEmpty)
                        }
                        if query.nine && !query.canSplit { Text("·").foregroundStyle(.secondary) }
                    }.id(query.revision)
                }
                if let first = query.visible.first {
                    Text(first.sounds.joined(separator: " · ")).font(.caption).foregroundStyle(.secondary)
                        .lineLimit(1).minimumScaleFactor(0.72).frame(maxWidth: 130, alignment: .trailing)
                }
            }
        }
        .font(.system(size: 15)).lineLimit(1).buttonStyle(.plain)
        .padding(.horizontal, 9).frame(height: KeyboardMetrics.pinyinRowHeight)
        .overlay(alignment: .bottom) { Divider() }
        .accessibilityHint(query.raw)
    }
}

struct PartsResults: View {
    @ObservedObject var model: KeyboardModel
    let query: CharacterParts
    var grid = false
    @ScaledMetric(relativeTo: .body) private var cellWidth: CGFloat = 100

    var body: some View {
        Group {
            if query.raw.isEmpty {
                Text(query.nine ? PartsText.example : PartsText.empty)
                    .lineLimit(1).minimumScaleFactor(0.65).padding(.horizontal, 8)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .accessibilityHint(PartsText.help(query))
            } else if query.visible.isEmpty {
                ViewThatFits(in: .horizontal) {
                    Text(PartsText.noMatch).fixedSize()
                    Text(PartsText.short).lineLimit(1)
                }
                .font(.subheadline).foregroundStyle(.secondary)
                .padding(.horizontal, 8).frame(maxWidth: .infinity, alignment: .leading)
                .accessibilityLabel(PartsText.noMatch)
            } else if grid {
                LazyVGrid(columns: [GridItem(.adaptive(minimum: cellWidth), spacing: 3)], spacing: 4) {
                    cells
                }
            } else {
                HStack(spacing: 3) {
                    if !query.dedicated {
                        Text("拆").font(.system(size: 13, weight: .semibold)).foregroundStyle(Brand.deepPurple)
                            .padding(5).background(Brand.returnSoftFill, in: RoundedRectangle(cornerRadius: 6))
                            .accessibilityLabel(PartsText.title)
                    }
                    ScrollView(.horizontal, showsIndicators: false) {
                        LazyHStack(spacing: 5) { cells }
                    }
                }
            }
        }
        .id(query.revision)
    }

    private var cells: some View {
        ForEach(query.visible, id: \.word) { hit in
            let single = query.visible.count == 1 && !grid
            let sound = hit.reading
            Button { model.selectPartHit(hit, revision: query.revision) } label: {
                HStack(spacing: 6) {
                    Text(hit.word).font(.title3.weight(.semibold)).lineLimit(1)
                    if single {
                        if !sound.isEmpty { Text(sound).font(.caption).foregroundStyle(Brand.deepPurple) }
                        Divider().frame(height: 18)
                        shapes(hit)
                    } else {
                        VStack(alignment: .leading, spacing: 1) {
                            if !sound.isEmpty { Text(sound).font(.caption).foregroundStyle(Brand.deepPurple) }
                            shapes(hit)
                        }
                    }
                }
                .lineLimit(1).minimumScaleFactor(0.68)
                .padding(.horizontal, 9).frame(minHeight: 36)
                .background(hit.word == query.visible.first?.word && query.dedicated ? KeyStyle.charKey : .clear,
                            in: RoundedRectangle(cornerRadius: 9))
                .contentShape(Rectangle())
            }
            .buttonStyle(KeyPressStyle())
            .accessibilityLabel(PartsText.label(hit))
        }
    }

    private func shapes(_ hit: CharacterParts.Hit) -> some View {
        Text(hit.forms.joined(separator: " + ")).font(.caption2).foregroundStyle(.secondary)
    }
}

struct PartsChooser: View {
    @ObservedObject var model: KeyboardModel
    let query: CharacterParts
    let index: Int

    var body: some View {
        let sounds = query.visible.isEmpty ? [] : query.options(index)
        let selected = query.choice(index)?.sound ?? sounds.first
        let n = index + 1
        VStack(spacing: 5) {
            if model.pinyinSide { PartsSpelling(model: model, query: query) }
            VStack(spacing: 3) {
                HStack {
                    Text(L("选第 \(n) 个部件", "Choose part \(n)", "\(n) 番目の部品を選択")).font(.subheadline.bold())
                    Spacer()
                    Text(query.visible.first?.keys.dropFirst(index).first ?? "").foregroundStyle(.secondary)
                }.padding(.horizontal, 9)
                Divider()
                HStack(spacing: 8) {
                    ScrollView(showsIndicators: false) {
                        VStack {
                            ForEach(sounds, id: \.self) { sound in
                                Button { model.changeParts(query.revision) { $0.choose(sound) } } label: {
                                    Text(sound).frame(width: 60, height: 30)
                                        .background(sound == selected ? Brand.returnSoftFill : Color.clear, in: RoundedRectangle(cornerRadius: 7))
                                }
                            }
                            Text(PartsText.sound).font(.caption2).foregroundStyle(.secondary)
                        }
                    }.frame(width: 64)
                    Divider()
                    if selected == nil {
                        Text(PartsText.noMatch).font(.footnote).frame(maxWidth: .infinity)
                    } else if let sound = selected {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack {
                                ForEach(query.options(index, sound: sound), id: \.self) { form in
                                    Button { model.changeParts(query.revision) { $0.choose(sound, form: form) } } label: {
                                        VStack(spacing: 2) {
                                            Text(form).font(.title2.bold())
                                            Text(CharacterParts.Hit.tone(form, fallback: sound)).font(.caption)
                                        }.frame(width: 65).frame(maxHeight: 76)
                                        .background(KeyStyle.charKey, in: RoundedRectangle(cornerRadius: 10))
                                        .overlay(RoundedRectangle(cornerRadius: 10).stroke(
                                            query.choice(index)?.form == form ? Brand.purple : Color.secondary.opacity(0.2)))
                                    }.buttonStyle(KeyPressStyle())
                                }
                            }
                        }
                    }
                }
            }
            .padding(6).background(KeyStyle.charKey.opacity(0.8), in: RoundedRectangle(cornerRadius: 13))
            HStack(spacing: 6) {
                action(PartsText.back) { model.changeParts(query.revision) { $0.edit(nil) } }
                action(PartsText.clear) { model.changeParts(query.revision) { $0.clearChoices() } }
                action(PartsText.exit) { if model.parts?.revision == query.revision { model.invalidateParts() } }
            }
        }
        .padding(5).id(query.revision)
    }

    private func action(_ title: String, _ run: @escaping () -> Void) -> some View {
        Button(action: run) {
            Text(title).lineLimit(1).minimumScaleFactor(0.6).frame(maxWidth: .infinity, minHeight: 34)
                .background(title == PartsText.exit ? Brand.returnSoftFill : KeyStyle.charKey, in: RoundedRectangle(cornerRadius: 8))
        }.buttonStyle(KeyPressStyle())
    }
}

/// 普通激活仍是原键，拆字是独立的旁白操作，使用本次布局的触点代次。
struct PartsAccessibility: ViewModifier {
    @ObservedObject var model: KeyboardModel
    let key: KeySpec
    let context: KeyCapContext

    @ViewBuilder func body(content: Content) -> some View {
        let epoch = model.partsEpoch
        if model.partsAction(key.kind) {
            let hints = context.hintScheme?.keyHints["u"]?.joined(separator: " ") ?? ""
            content.accessibilityElement(children: .ignore)
                .accessibilityLabel(key.kind == .nine("8") ? "8，T U V" : "U " + hints)
                .accessibilityAddTraits(.isButton)
                .accessibilityAction { if epoch == model.partsEpoch { model.perform(key.kind) } }
                .accessibilityAction(named: Text(PartsText.title)) {
                    if epoch == model.partsEpoch, model.partsAction(key.kind) { model.startParts() }
                }
        } else if context.parts || model.parallelParts != nil {
            content.accessibilityElement(children: .combine)
                .accessibilityAddTraits(.isButton)
                .accessibilityHint(hint)
                .accessibilityAction {
                    if epoch == model.partsEpoch { model.perform(key.kind) }
                }
        } else {
            content
        }
    }

    private var hint: String {
        guard context.parts else { return "" }
        switch key.kind {
        case .returnKey: return PartsText.exitHelp
        case .space: return PartsText.filterHelp
        default: return ""
        }
    }
}
