// T144 · 这里只登记功能。词库未查看、刚更新、剪贴板新记录仍由各自的内容状态决定。
enum AppFeature: CaseIterable {
    case qwertyCorrection, nineKeyCorrection, traditionalOutput, clipboardAutoSave, backup
    case iCloudSync, answerOptimization
    case keyPopups, phraseShortcut, dictionarySearch, handPickedEmoji, deploymentDetails
    // iPad 的两项操作单独记批次，不能随 iPhone 的入口说明一起撤标。
    case padLetterHold, padPhraseShortcut
}

struct FeatureBadges: Equatable {
    let visible: Set<AppFeature>

    func showsCloudSync(accountAvailable: Bool, enabled: Bool) -> Bool {
        visible.contains(.iCloudSync) && accountAvailable && !enabled
    }

    func showsAnswerOptimization(answer: Bool, seen: Bool, running: Bool) -> Bool {
        visible.contains(.answerOptimization) && answer && !seen && !running
    }

    struct Build: Equatable {
        let version: String
        let number: String
    }

    struct Schedule {
        // 每次正式更新生效后追加一批，只记首次随这次上线的功能。没有新增也要追加空集。
        // 缺席的功能不写入该批，下一次包含它的测试版仍可显示。
        let released: [Set<AppFeature>]
        // 只有用户指定的版本和构建才能填在这里。改选、撤回或确认上线后清空。
        let nominated: Build?

        func badges(included: Set<AppFeature>, build: Build?, verifiedProduction: Bool,
                    testBuild: Bool) -> FeatureBadges {
            let store = nominated != nil && nominated == build && !testBuild && verifiedProduction
            var visible = included
            // 测试保留最近一批；同一二进制经验证的商店发行才撤掉这一批。
            for batch in released.dropLast(store ? 0 : 1) { visible.subtract(batch) }
            return FeatureBadges(visible: visible)
        }
    }

    static let schedule = Schedule(
        released: [
            // 0.99（99）沿用的五个固定旧标和两个有条件的旧标。
            [.qwertyCorrection, .nineKeyCorrection, .traditionalOutput, .clipboardAutoSave,
             .backup, .iCloudSync, .answerOptimization]
        ],
        nominated: Build(version: "0.99.1", number: "991")
    )

    enum Device { case phone, pad, other }

    static func included(device: Device, handPickedEmoji: Bool) -> Set<AppFeature> {
        var features = Set(AppFeature.allCases)
        // T144 按实际设备分别筛选，iPad 分屏时仍保留自己的两处说明。
        if device != .phone {
            features.subtract([.keyPopups, .phraseShortcut, .dictionarySearch, .handPickedEmoji, .deploymentDetails])
        }
        if device != .pad { features.subtract([.padLetterHold, .padPhraseShortcut]) }
        if !handPickedEmoji { features.remove(.handPickedEmoji) }
        return features
    }

    // #331 与本 PR 可独立合入。用固定样例询问随包编译的纯函数，不启动键盘或读取词库。
    static let hasHandPickedEmoji = EmojiCandidate.isFullChoice("yu", replacing: "98")
}

// 旧引擎没有完整单音判定，默认隐藏说明。#331 的同签名实现优先，进入公共基线后可移除兼容层。
private protocol HandPickedEmojiSupport {
    static func isFullChoice(_ syllable: String, replacing raw: String) -> Bool
}

private extension HandPickedEmojiSupport {
    static func isFullChoice(_ syllable: String, replacing raw: String) -> Bool { false }
}

extension EmojiCandidate: HandPickedEmojiSupport {}
