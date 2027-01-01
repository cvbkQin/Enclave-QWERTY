import SwiftUI

extension FeatureBadges {
    @MainActor static func current(verifiedProduction: Bool) -> FeatureBadges {
        #if DEBUG || targetEnvironment(simulator)
        let testBuild = true
        #else
        let testBuild = BuiltinAPI.isDevBuild || BuiltinAPI.isInternalBuild || BuiltinAPI.isPublicBuild
        #endif
        let bundle = Bundle.main
        let build: Build?
        if let version = bundle.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String,
           let number = bundle.object(forInfoDictionaryKey: "CFBundleVersion") as? String,
           !version.isEmpty, !number.isEmpty {
            build = Build(version: version, number: number)
        } else {
            build = nil
        }
        let device: Device
        switch UIDevice.current.userInterfaceIdiom {
        case .phone: device = .phone
        case .pad: device = .pad
        default: device = .other
        }
        let features = included(device: device, handPickedEmoji: hasHandPickedEmoji)
        return schedule.badges(included: features, build: build, verifiedProduction: verifiedProduction,
                               testBuild: testBuild)
    }

    var phraseShortcutNote: FeatureNote.Kind? {
        if visible.contains(.padPhraseShortcut) { return .padPhraseShortcut }
        if visible.contains(.phraseShortcut) { return .phraseShortcut }
        return nil
    }
}

private struct FeatureBadgesKey: EnvironmentKey {
    static let defaultValue = FeatureBadges(visible: [])
}

extension EnvironmentValues {
    var featureBadges: FeatureBadges {
        get { self[FeatureBadgesKey.self] }
        set { self[FeatureBadgesKey.self] = newValue }
    }
}

/// 功能与内容只共用外观。内容提示有固定高度，继续使用原来的尺寸。
struct NewBadge: View {
    var scales = false
    @ScaledMetric(relativeTo: .caption2) private var size: CGFloat = 11

    static var title: String { L("新", "New", "新") }

    var body: some View {
        Text(Self.title)
            .font(.system(size: scales ? size : 11, weight: .semibold))
            .foregroundStyle(Color(UIColor { $0.userInterfaceStyle == .dark
                ? UIColor(red: 0xB4 / 255, green: 0xA9 / 255, blue: 0xFF / 255, alpha: 1)
                : UIColor(red: 0x4A / 255, green: 0x3B / 255, blue: 0xD6 / 255, alpha: 1) }))
            .padding(.horizontal, 6)
            .frame(minHeight: scales ? size + 7 : 18, maxHeight: scales ? nil : 18)
            .background(Capsule().fill(Color(UIColor { $0.userInterfaceStyle == .dark
                ? UIColor(red: 0x2E / 255, green: 0x27 / 255, blue: 0x66 / 255, alpha: 1)
                : UIColor(red: 0xEC / 255, green: 0xEA / 255, blue: 0xFD / 255, alpha: 1) })))
            .allowsHitTesting(false)
    }
}

/// 不挤压开关或箭头。放不下一整行时，标记移到标题下方的说明区。
struct FeatureTitle: View {
    let title: String
    let isNew: Bool

    init(_ title: String, isNew: Bool) {
        self.title = title
        self.isNew = isNew
    }

    var spokenLabel: String { isNew ? title + " · " + NewBadge.title : title }

    var body: some View {
        if isNew {
            ViewThatFits(in: .horizontal) {
                HStack(spacing: 6) {
                    Text(title)
                    NewBadge(scales: true)
                }
                .fixedSize()
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).fixedSize(horizontal: false, vertical: true)
                    NewBadge(scales: true).fixedSize()
                }
            }
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(Text(spokenLabel))
        } else {
            Text(title)
        }
    }
}

/// 说明跟随所属入口，不另设可点击的控件。
struct FeatureNote: View {
    enum Kind: CaseIterable {
        case phraseShortcut, dictionarySearch, handPickedEmoji
        case padLetterHold, padPhraseShortcut

        var text: String {
            switch self {
            case .phraseShortcut:
                return L("用 26 键时，点撤销键左侧的按钮，就能打开常用语和剪贴板。",
                         "On the 26-key keyboard, tap the button to the left of Undo for phrases and the clipboard.",
                         "26キーでは「取り消す」の左のボタンで定型文とクリップボードを開けます。")
            case .dictionarySearch:
                return L("可跨分类搜索。下载前点词库名，可查看来源和许可。",
                         "Search all categories. Tap a dictionary name to see its source and license before downloading.",
                         "全カテゴリを検索できます。ダウンロード前に辞書名をタップすると、出典とライセンスを確認できます。")
            case .handPickedEmoji:
                return L("九宫格手动选定单个读音后，更容易找到匹配的表情。",
                         "On the 9-key keyboard, choosing a single syllable helps find a matching emoji.",
                         "9キーで音節を1つ選ぶと、対応する絵文字が見つかりやすくなります。")
            case .padLetterHold:
                return L("长按字母键，松手输入上方的数字或符号。左右滑动可改选。",
                         "Hold a letter and release to type the number or symbol above it. Slide left or right to choose another option.",
                         "文字キーを長押しして指を離すと、上の数字や記号を入力できます。左右にスライドすると別の候補を選べます。")
            case .padPhraseShortcut:
                return L("26 键没有专键时，点撤销左侧的按钮打开常用语和剪贴板。",
                         "On a 26-key layout without a dedicated key, tap the button to the left of Undo to open phrases and the clipboard.",
                         "26キーに専用キーがない場合は、「取り消す」の左のボタンで定型文とクリップボードを開けます。")
            }
        }
    }

    let kind: Kind

    var spokenLabel: String { NewBadge.title + " · " + kind.text }

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 6) {
            NewBadge(scales: true).fixedSize()
            Text(kind.text)
                .font(.footnote).foregroundStyle(.secondary)
                .multilineTextAlignment(.leading)
                .fixedSize(horizontal: false, vertical: true)
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(Text(spokenLabel))
    }
}

/// 留出右侧条数和系统导航箭头。超大字号下条数单独换行，说明从图标右侧起排。
struct PhraseShortcutLabel: View {
    let count: String
    var note: FeatureNote.Kind = .phraseShortcut

    var body: some View {
        let title = Text(L("键盘常用语", "Keyboard Phrases", "キーボードの定型文"))
        let value = Text(count).foregroundStyle(.secondary).fixedSize()
        VStack(alignment: .leading, spacing: 4) {
            ViewThatFits(in: .horizontal) {
                HStack(spacing: 8) {
                    title.fixedSize()
                    Spacer(minLength: 0)
                    value
                }
                VStack(alignment: .leading, spacing: 2) {
                    title.fixedSize(horizontal: false, vertical: true)
                    value
                }
            }
            FeatureNote(kind: note)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}
