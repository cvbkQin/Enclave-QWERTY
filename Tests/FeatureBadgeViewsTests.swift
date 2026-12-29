import SwiftUI
import XCTest

final class FeatureBadgeViewsTests: XCTestCase {
    // 与剪贴板三语用例相同，使用无宿主的测试目标，结束后恢复测试容器的语言。
    @MainActor private func localized(_ check: (AppLanguage) -> Void) {
        let old = Loc.setting, system = Loc.followSystemOnly
        defer { Loc.setting = old; Loc.followSystemOnly = system }
        Loc.followSystemOnly = false
        for language in [AppLanguage.zh, .en, .ja] {
            Loc.setting = language
            check(language)
        }
    }

    @MainActor func testBadgesAndVoiceOverLabelsUseCurrentLanguageOnce() {
        localized { language in
            let mark = language == .en ? "New" : "新"
            XCTAssertEqual(NewBadge.title, mark)
            let expected: [String]
            switch language {
            case .zh, .system: expected = ["撤销键左侧", "来源和许可", "单个读音"]
            case .en: expected = ["left of Undo", "source and license", "single syllable"]
            case .ja: expected = ["「取り消す」の左", "出典とライセンス", "音節を1つ"]
            }
            XCTAssertEqual(FeatureNote.Kind.allCases.count, expected.count)
            for (kind, phrase) in zip(FeatureNote.Kind.allCases, expected) {
                let note = FeatureNote(kind: kind)
                XCTAssertTrue(kind.text.contains(phrase))
                XCTAssertEqual(note.spokenLabel, mark + " · " + kind.text)
            }
            for title in [L("按键气泡", "Key pop-ups", "キーポップアップ"),
                          L("查看详情", "View details", "詳細を見る"), L("收起详情", "Hide details", "詳細を閉じる")] {
                XCTAssertEqual(FeatureTitle(title, isNew: true).spokenLabel, title + " · " + mark)
                XCTAssertEqual(FeatureTitle(title, isNew: false).spokenLabel, title)
            }
        }
    }

    @MainActor func testPhoneLabelsFitAfterReservingControlsAndGrowAtLargeType() {
        localized { _ in
            // 预留两侧边距、开关、图标、导航箭头。用原生 iOS 排版测量，不启动 App 或连接账户。
            for width in [CGFloat(320), 375] {
                let column = width - 144
                let title = L("按键气泡", "Key pop-ups", "キーポップアップ")
                let content = VStack(alignment: .leading, spacing: 8) {
                    FeatureTitle(title, isNew: true)
                    PhraseShortcutLabel(count: "123")
                    FeatureNote(kind: .dictionarySearch)
                    FeatureNote(kind: .handPickedEmoji)
                    FeatureTitle(L("收起详情", "Hide details", "詳細を閉じる"), isNew: true)
                }
                var previous: CGFloat = 0
                for size in [DynamicTypeSize.large, .accessibility3] {
                    let host = UIHostingController(rootView: content.dynamicTypeSize(size)
                        .environment(\.colorScheme, size == .large ? .light : .dark))
                    let measured = host.sizeThatFits(in: CGSize(width: column, height: 6000))
                    XCTAssertLessThanOrEqual(measured.width, column + 1)
                    XCTAssertGreaterThan(measured.height, previous)
                    XCTAssertLessThan(measured.height, 6000)
                    previous = measured.height
                }
            }
        }
    }
}
