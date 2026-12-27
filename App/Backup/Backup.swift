import Foundation
import UIKit
import UniformTypeIdentifiers

// 备份与恢复第一步（B3，对齐清单第 55 条，设计 design/backup/v2/BV0、BV2–BV4、design/backup/BK1、BK7）：
// 本地导出成 .enclave 文件、从文件恢复。不做 iCloud 同步（换机靠系统的 iCloud 整机备份，或导出 / 恢复）。
// 备份文件是 zip 包：manifest.json（格式版本、App 版本、设备、导出时间、各项数量）和每项一个文件；只有 Key 加密。
// 永远不备份：剪贴板记录、购买状态、试用日期、统计和诊断记录、下载的词库文件。

/// 「备份内容」里的几项（Key 不在这里，导出时单独选）。
enum BackupItem: String, CaseIterable, Codable, Identifiable {
    case settings, styles, commonWords, learnedWords, history

    var id: String { rawValue }

    var fileName: String {
        switch self {
        case .settings: return "settings.json"
        case .styles: return "styles.json"
        case .commonWords: return "common-words.json"
        case .learnedWords: return "learned-words.txt"
        case .history: return "ai-history.json"
        }
    }

    var title: String {
        switch self {
        case .settings: return L("设置", "Settings", "設定")
        case .styles: return L("润色风格 · 问答风格", "Polish · Answer styles", "整える・回答スタイル")
        case .commonWords: return L("常用词", "My words", "ユーザ辞書")
        case .learnedWords: return L("学到的词", "Learned words", "学習した語")
        case .history: return L("AI 历史", "AI history", "AI 履歴")
        }
    }

    var detail: String? {
        switch self {
        case .settings: return L("键盘、AI 接口（不含 Key）、通用", "Keyboard, AI API (no keys), General", "キーボード・AI API（キーなし）・一般")
        case .learnedWords: return L("打字时记住的词和顺序", "Words and order remembered as you type", "入力で覚えた語と順番")
        case .history: return L("原文和结果都在里面", "Includes your text and the results", "原文と結果を含みます")
        default: return nil
        }
    }

    /// AI 历史默认不带，其他默认带。
    static let defaultOn: Set<BackupItem> = [.settings, .styles, .commonWords, .learnedWords]
}

/// 备份页记住的东西：备份内容选了哪几项、上次导出的时间和位置。
enum BackupPrefs {
    private static let itemsKey = "backup.items"
    private static let lastExportKey = "backup.lastExport"
    private static let lastPlaceKey = "backup.lastExportPlace"

    static var items: Set<BackupItem> {
        get {
            guard let raw = SharedStorage.defaults.stringArray(forKey: itemsKey) else { return BackupItem.defaultOn }
            return Set(raw.compactMap(BackupItem.init(rawValue:)))
        }
        set { SharedStorage.defaults.set(newValue.map(\.rawValue).sorted(), forKey: itemsKey) }
    }

    static var lastExport: Date? {
        get { SharedStorage.defaults.object(forKey: lastExportKey) as? Date }
        set { SharedStorage.defaults.set(newValue, forKey: lastExportKey) }
    }

    /// 存到哪里：「文件」、隔空投送……认不出来时为 nil。
    static var lastExportPlace: String? {
        get { SharedStorage.defaults.string(forKey: lastPlaceKey) }
        set { SharedStorage.defaults.set(newValue, forKey: lastPlaceKey) }
    }
}

struct BackupManifest: Codable {
    struct KeyInfo: Codable {
        var count: Int
        var salt: String
        var iterations: Int
    }

    static let currentFormat = 1

    var format = BackupManifest.currentFormat
    var app: String
    var device: String
    var exportedAt: Date
    /// 每项的数量（BackupItem.rawValue → 数量；风格写 polishStyles、answerStyles 两项）。
    var counts: [String: Int]
    var items: [String]
    var keys: KeyInfo?
}

/// 各项现在有多少（备份页右边的数字、导出摘要）。
struct BackupCounts: Equatable {
    var polishStyles = 0
    var answerStyles = 0
    var commonWords = 0
    /// 要问拼音引擎，算好之前是 nil。
    var learnedWords: Int?
    var history = 0

    var styles: Int { polishStyles + answerStyles }

    static func current() -> BackupCounts {
        let settings = SettingsStore.load()
        return BackupCounts(polishStyles: settings.styles.count, answerStyles: settings.answerStyles.count,
                            commonWords: CommonWordStore.load().count, learnedWords: nil, history: AIHistory.load().count)
    }
}

/// 打开的备份文件：读出来、校验过，还没恢复。
struct BackupFile {
    var name: String
    var manifest: BackupManifest
    var files: [String: Data]

    /// 文件里实际有的项目，按页面顺序。
    var items: [BackupItem] { BackupItem.allCases.filter { manifest.items.contains($0.rawValue) && files[$0.fileName] != nil } }
    var keyCount: Int { files[BackupService.keysFile] == nil ? 0 : manifest.keys?.count ?? 0 }

    func count(_ item: BackupItem) -> Int? {
        item == .styles ? nil : manifest.counts[item.rawValue]
    }

    var polishStyles: Int { manifest.counts["polishStyles"] ?? 0 }
    var answerStyles: Int { manifest.counts["answerStyles"] ?? 0 }
}

/// 恢复完的结果（BK7）：每一行右边写什么。
struct BackupReport {
    struct Row: Identifiable {
        var id: String { title }
        var title: String
        var value: String
    }

    var rows: [Row] = []
    var keysRestored: Bool?
}

enum BackupError: AppError {
    case notBackup, tooNew, damaged, wrongPassword, learnedWords, learnedWordsBusy, noAppGroup

    var errorDescription: String? {
        switch self {
        case .notBackup: return L("这不是飞地输入法的备份文件。", "This isn't an Enclave backup file.", "Enclave のバックアップファイルではありません。")
        case .tooNew: return L("这个备份来自更新版本的飞地输入法，请先更新 App。", "This backup is from a newer version of Enclave. Update the app first.", "新しいバージョンの Enclave で作られたバックアップです。先にアプリを更新してください。")
        case .damaged: return L("文件损坏了，读不出来。", "The file is damaged and can't be read.", "ファイルが壊れていて読み込めません。")
        case .wrongPassword: return L("密码不对", "Wrong password", "パスワードが違います")
        case .learnedWords: return L("拼音词库这会儿打不开，学到的词没能读写。稍后再试一次。", "Couldn't open the pinyin dictionary, so learned words couldn't be read or written. Try again later.", "ピンイン辞書を開けず、学習した語を読み書きできませんでした。あとでもう一度お試しください。")
        case .learnedWordsBusy: return L("键盘还在用拼音词库，学到的词这会儿读写不了。先把键盘收起来（离开正在打字的地方），再试一次。", "The keyboard is still using the pinyin dictionary, so learned words can't be read or written right now. Close the keyboard and try again.", "キーボードがピンイン辞書を使用中のため、学習した語を今は読み書きできません。キーボードを閉じてからもう一度お試しください。")
        case .noAppGroup: return L("App 和键盘的共享存储没有生效，读写不了键盘的数据。", "Shared storage between the app and keyboard isn't working.", "アプリとキーボードの共有ストレージが有効ではありません。")
        }
    }
}

enum BackupService {
    static let fileExtension = "enclave"
    static let manifestFile = "manifest.json"
    static let keysFile = "keys.enc"

    /// 在 Info.plist 里注册的文件类型（UTExportedTypeDeclarations），id 跟着 App 的 Bundle ID 走。
    static var contentType: UTType {
        let id = (Bundle.main.bundleIdentifier ?? "com.example.enclave") + ".backup"
        return UTType(id) ?? UTType(filenameExtension: fileExtension, conformingTo: .data) ?? .data
    }

    /// 设置一项里除了 EnclaveSettings 还带上的开关（都在 App Group 的 UserDefaults 里）。
    /// 不带：购买、试用、次数、统计、诊断、隐私同意、引导看过没有、剪贴板、下载的词库。
    static let settingsDefaultsKeys = [
        "prediction.enabled", "prediction.english", "prediction.spaceChain", "emojiSuggestions.enabled",
        "correction.qwerty", "correction.nineKey", "touch.calibration.enabled", "pick.autoClose",
        "history.enabled", "history.retentionDays", "appLanguage",
        "commonWords.useTextReplacement", "commonWords.useContacts", "grammar.enabled",
    ]

    /// 钥匙串里的 Key：润色、问答、「我的预设」每条一个。
    static func keyAccounts(savedAPIs: [SavedAPI] = SavedAPIStore.all) -> [String] {
        ["apiKey", "apiKey.answer"] + savedAPIs.map { "apiKey.saved.\($0.id.uuidString)" }
    }

    /// 现在钥匙串里有的 Key（导出面板副标题用：「润色 DeepSeek · 问答 Kimi」）。
    static func keySummary(settings: EnclaveSettings) -> (count: Int, text: String) {
        var parts: [String] = []
        if let key = SettingsStore.apiKey, !key.isEmpty {
            parts.append(L("润色", "Polish", "整える") + " " + ProviderName.of(settings.baseURL))
        }
        if let key = SettingsStore.answerApiKey, !key.isEmpty, settings.usesAnswerEndpoint {
            parts.append(L("问答", "Answer", "回答") + " " + ProviderName.of(settings.answerBaseURL))
        }
        let saved = SavedAPIStore.all.filter { ($0.apiKey ?? "").isEmpty == false }.count
        if saved > 0 { parts.append(L("我的预设 \(saved) 个", "\(saved) saved", "保存済み \(saved) 件")) }
        let count = keyAccounts().filter { !(Keychain.get($0) ?? "").isEmpty }.count
        return (count, parts.joined(separator: " · "))
    }

    // MARK: - 导出

    /// 做一个备份文件，写到临时目录，返回文件地址（系统分享面板用）。在后台线程调（学到的词、Key 加密都要一会儿）。
    static func export(items: Set<BackupItem>, keysPassword: String?, origin: Origin) throws -> URL {
        let data = try makeArchive(items: items, keysPassword: keysPassword, origin: origin)
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent("backup-export", isDirectory: true)
        try? FileManager.default.removeItem(at: folder)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        let url = folder.appendingPathComponent(defaultFileName())
        try data.write(to: url, options: .atomic)
        return url
    }

    static func defaultFileName(_ date: Date = Date()) -> String {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.dateFormat = "yyyy-MM-dd"
        return L("飞地输入法备份", "Enclave Backup", "Enclave バックアップ") + " " + formatter.string(from: date) + "." + fileExtension
    }

    /// 写进 manifest 的 App 版本和设备名：在主线程取好再传进来（导出、恢复都在后台线程做）。
    struct Origin {
        var app: String
        var device: String

        @MainActor static func current() -> Origin {
            Origin(app: AboutView.devLabel ?? AboutView.version, device: UIDevice.current.name)
        }
    }

    /// learnedSnapshot：已经导出好的学到的词（恢复前的安全备份用，省得再整库复制一遍）。
    static func makeArchive(items: Set<BackupItem>, keysPassword: String?, origin: Origin, learnedSnapshot: String? = nil) throws -> Data {
        var files: [(name: String, data: Data)] = []
        var counts: [String: Int] = [:]
        let settings = SettingsStore.load()
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.prettyPrinted, .sortedKeys]
        encoder.dateEncodingStrategy = .secondsSince1970

        for item in BackupItem.allCases where items.contains(item) {
            switch item {
            case .settings:
                var defaults: [String: Any] = [:]
                for key in settingsDefaultsKeys {
                    if let value = SharedStorage.defaults.object(forKey: key), JSONSerialization.isValidJSONObject([value]) {
                        defaults[key] = value
                    }
                }
                let saved = try JSONSerialization.jsonObject(with: encoder.encode(SavedAPIStore.all))
                let object: [String: Any] = ["settings": try BackupMerge.settingsObject(settings), "defaults": defaults, "savedAPIs": saved]
                files.append((item.fileName, try JSONSerialization.data(withJSONObject: object, options: [.prettyPrinted, .sortedKeys])))
                counts[item.rawValue] = 1
            case .styles:
                let styles = StylesFile(polish: BackupMerge.Styles(list: settings.styles, selectedID: settings.selectedStyleID),
                                        answer: BackupMerge.Styles(list: settings.answerStyles, selectedID: settings.selectedAnswerStyleID))
                files.append((item.fileName, try encoder.encode(styles)))
                counts["polishStyles"] = settings.styles.count
                counts["answerStyles"] = settings.answerStyles.count
            case .commonWords:
                let phrases = CommonWordStore.keyboardPhrases
                let words = CommonWordsFile(words: CommonWordStore.load(), keyboardTexts: phrases.map(\.text), keyboardPhrases: phrases)
                files.append((item.fileName, try encoder.encode(words)))
                counts[item.rawValue] = words.words.count
            case .learnedWords:
                let snapshot: String
                if let learnedSnapshot {
                    snapshot = learnedSnapshot
                } else {
                    guard !LearnedWords.isBusy else { throw BackupError.learnedWordsBusy }
                    guard let exported = LearnedWords.snapshot() else { throw BackupError.learnedWords }
                    snapshot = exported
                }
                files.append((item.fileName, Data(snapshot.utf8)))
                counts[item.rawValue] = BackupMerge.learnedCount(snapshot)
            case .history:
                let entries = AIHistory.load()
                files.append((item.fileName, try encoder.encode(entries)))
                counts[item.rawValue] = entries.count
            }
        }

        var keyInfo: BackupManifest.KeyInfo?
        if let password = keysPassword, !password.isEmpty {
            var keys: [String: String] = [:]
            for account in keyAccounts() {
                if let value = Keychain.get(account), !value.isEmpty { keys[account] = value }
            }
            if !keys.isEmpty, let sealed = BackupCrypto.seal(try JSONEncoder().encode(keys), password: password) {
                files.append((keysFile, sealed.data))
                keyInfo = .init(count: keys.count, salt: sealed.salt.base64EncodedString(), iterations: sealed.iterations)
            }
        }

        let manifest = BackupManifest(app: origin.app, device: origin.device,
                                      exportedAt: Date(), counts: counts,
                                      items: BackupItem.allCases.filter { items.contains($0) }.map(\.rawValue), keys: keyInfo)
        files.insert((manifestFile, try encoder.encode(manifest)), at: 0)
        return BackupArchive.write(files)
    }

    // MARK: - 打开

    static func open(_ data: Data, name: String) throws -> BackupFile {
        guard let files = try? BackupArchive.read(data) else { throw BackupError.notBackup }
        guard let manifestData = files[manifestFile] else { throw BackupError.notBackup }
        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .secondsSince1970
        guard let manifest = try? decoder.decode(BackupManifest.self, from: manifestData) else { throw BackupError.damaged }
        guard manifest.format <= BackupManifest.currentFormat else { throw BackupError.tooNew }
        let title = (name as NSString).deletingPathExtension
        return BackupFile(name: title, manifest: manifest, files: files)
    }

    /// 试一下密码对不对（恢复前）。
    static func decryptKeys(_ file: BackupFile, password: String) -> [String: String]? {
        guard let info = file.manifest.keys, let data = file.files[keysFile], let salt = Data(base64Encoded: info.salt),
              let plain = BackupCrypto.open(.init(data: data, salt: salt, iterations: info.iterations), password: password)
        else { return nil }
        return try? JSONDecoder().decode([String: String].self, from: plain)
    }

    // MARK: - 恢复

    /// 恢复选中的几项（BV4）。先把要用的内容全部读出来、校验过，再动现有数据；动之前在 App Group 里留一份当前数据的备份，
    /// 学到的词合并失败时用它退回去。在后台线程调。
    static func restore(_ file: BackupFile, items: Set<BackupItem>, keysPassword: String?, mode: BackupMerge.Mode, origin: Origin) throws -> (BackupReport, RestoredState) {
        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .secondsSince1970
        func data(_ item: BackupItem) throws -> Data {
            guard let data = file.files[item.fileName] else { throw BackupError.damaged }
            return data
        }

        // 1. 全部读出来。
        var settingsObject: [String: Any]?
        if items.contains(.settings) {
            guard let object = try JSONSerialization.jsonObject(with: data(.settings)) as? [String: Any] else { throw BackupError.damaged }
            settingsObject = object
        }
        let styles = items.contains(.styles) ? try decoder.decode(StylesFile.self, from: data(.styles)) : nil
        let words = items.contains(.commonWords) ? try decoder.decode(CommonWordsFile.self, from: data(.commonWords)) : nil
        let learned = items.contains(.learnedWords) ? String(decoding: try data(.learnedWords), as: UTF8.self) : nil
        let history = items.contains(.history) ? try decoder.decode([AIHistoryEntry].self, from: data(.history)) : nil
        // 键盘还开着词库：什么都先别动。现在的词先导出一份，下面的安全备份和数词都用它。
        var learnedBefore: String?
        if learned != nil {
            guard !LearnedWords.isBusy else { throw BackupError.learnedWordsBusy }
            guard let before = LearnedWords.snapshot() else {
                throw LearnedWords.isBusy ? BackupError.learnedWordsBusy : BackupError.learnedWords
            }
            learnedBefore = before
        }
        var keys: [String: String]?
        if let password = keysPassword {
            guard let decrypted = decryptKeys(file, password: password) else { throw BackupError.wrongPassword }
            keys = decrypted
        }

        // 2. 留一份当前数据（不含 Key），出问题时能找回来。
        if let folder = safetyFolder {
            try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            let all = Set(BackupItem.allCases).subtracting(learned == nil ? [.learnedWords] : [])
            if let archive = try? makeArchive(items: all, keysPassword: nil, origin: origin, learnedSnapshot: learnedBefore) {
                let stamp = Int(Date().timeIntervalSince1970)
                try? archive.write(to: folder.appendingPathComponent("before-restore-\(stamp).\(fileExtension)"), options: .atomic)
            }
            // 只留最近 3 份。
            let fm = FileManager.default
            let old = ((try? fm.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil)) ?? [])
                .filter { $0.lastPathComponent.hasPrefix("before-restore-") }
                .sorted { $0.lastPathComponent > $1.lastPathComponent }
                .dropFirst(3)
            for url in old { try? fm.removeItem(at: url) }
        }

        var report = BackupReport()
        var state = RestoredState()

        // 3. 学到的词先做：交给拼音引擎合并，失败了别的都还没动。
        if let learned, let before = learnedBefore {
            let beforeCount = BackupMerge.learnedCount(before)
            // 在副本上合并、数过词、确认后原子换上（bug #29）：没成功时正式词库一点没动，不用退回。
            guard let merged = LearnedWords.importSnapshot(learned, replace: mode == .replace,
                                                           existingCount: mode == .replace ? 0 : beforeCount) else {
                throw LearnedWords.isBusy ? BackupError.learnedWordsBusy : BackupError.learnedWords
            }
            let delta = BackupMerge.learnedCount(merged) - (mode == .replace ? 0 : beforeCount)
            report.rows.append(.init(title: BackupItem.learnedWords.title,
                                     value: L("+\(max(0, delta)) 个", "+\(max(0, delta))", "+\(max(0, delta)) 語")))
            if LearnedWords.swapIssue != nil {
                report.rows.append(.init(title: BackupItem.learnedWords.title,
                                         value: L("已换上，但换的时候键盘刚好碰了词库。学到的词不对的话再恢复一次", "Restored, but the keyboard touched the dictionary during the swap. Restore again if learned words look wrong", "復元しましたが、入れ替え中にキーボードが辞書に触れました。学習語がおかしい場合はもう一度復元してください")))
            }
        }

        // 4. 设置：总是直接用备份里的。
        var settings = SettingsStore.load()
        if let settingsObject {
            if let object = settingsObject["settings"] as? [String: Any] {
                settings = try BackupMerge.restoreSettings(object, keepingStylesOf: settings)
            }
            if let defaults = settingsObject["defaults"] as? [String: Any] {
                // 恢复设置也走词源开关的撤销路径，旧备份缺少某项时沿用关闭的默认值。
                CommonWordStore.usesContacts = defaults["commonWords.useContacts"] as? Bool ?? false
                CommonWordStore.usesTextReplacement = defaults["commonWords.useTextReplacement"] as? Bool ?? false
                for key in settingsDefaultsKeys where key != "commonWords.useContacts" && key != "commonWords.useTextReplacement" {
                    if key == "history.enabled" || key == "history.retentionDays" {
                        SharedStorage.defaults.saveAI(defaults[key], forKey: key)
                    } else if let value = defaults[key] { SharedStorage.defaults.set(value, forKey: key) } else { SharedStorage.defaults.removeObject(forKey: key) }
                }
            }
            if let saved = settingsObject["savedAPIs"],
               let list = try? decoder.decode([SavedAPI].self, from: JSONSerialization.data(withJSONObject: saved)) {
                let kept = Set(list.map(\.id))
                for old in SavedAPIStore.all where !kept.contains(old.id) { old.deleteKey() }
                SavedAPIStore.replaceAll(list)
            }
            report.rows.append(.init(title: BackupItem.settings.title, value: L("已更新", "Updated", "更新しました")))
            state.settingsChanged = true
        }

        // 5. 风格。
        if let styles {
            let polish = BackupMerge.styles(current: .init(list: settings.styles, selectedID: settings.selectedStyleID), backup: styles.polish, mode: mode)
            let answer = BackupMerge.styles(current: .init(list: settings.answerStyles, selectedID: settings.selectedAnswerStyleID), backup: styles.answer, mode: mode)
            settings.styles = polish.styles.list
            settings.selectedStyleID = polish.styles.selectedID
            settings.answerStyles = answer.styles.list
            settings.selectedAnswerStyleID = answer.styles.selectedID
            report.rows.append(.init(title: L("润色风格", "Polish styles", "整えるスタイル"), value: L("+\(polish.added) 条", "+\(polish.added)", "+\(polish.added) 件")))
            report.rows.append(.init(title: L("问答风格", "Answer styles", "回答スタイル"), value: L("+\(answer.added) 条", "+\(answer.added)", "+\(answer.added) 件")))
            state.settingsChanged = true
        }
        if state.settingsChanged { SettingsStore.save(settings) }
        state.settings = settings

        // 6. 常用词和键盘常用语。
        if let words {
            let result = BackupMerge.commonWords(current: CommonWordStore.load(), backup: words.words, mode: mode)
            CommonWordStore.save(result.words)
            // 新备份带标题和简码（keyboardPhrases）；老备份只有内容。
            CommonWordStore.keyboardPhrases = BackupMerge.keyboardPhrases(current: CommonWordStore.keyboardPhrases,
                                                                          backup: words.keyboardPhrases ?? words.keyboardTexts.map { KeyboardPhrase(text: $0) },
                                                                          mode: mode)
            let value = result.existing > 0
                ? L("+\(result.added) 个，\(result.existing) 个已有", "+\(result.added), \(result.existing) already here", "+\(result.added) 語、\(result.existing) 語は登録済み")
                : L("+\(result.added) 个", "+\(result.added)", "+\(result.added) 語")
            report.rows.append(.init(title: BackupItem.commonWords.title, value: value))
        }

        // 7. AI 历史。
        if let history {
            let added = AIHistory.restore { local in
                let merged = BackupMerge.history(current: local, backup: history, mode: mode)
                return (merged.entries, merged.added)
            }
            report.rows.append(.init(title: BackupItem.history.title, value: L("+\(added) 条", "+\(added)", "+\(added) 件")))
        }

        // 8. Key：「我的预设」的 Key 只给现在还在的那几条。
        if file.keyCount > 0 {
            if let keys {
                let accounts = Set(keyAccounts())
                var restored = 0
                for (account, value) in keys where accounts.contains(account) {
                    if Keychain.set(value, for: account) { restored += 1 }
                }
                state.keysChanged = restored > 0
                report.rows.append(.init(title: L("接口 Key", "API keys", "API キー"), value: L("已恢复 \(restored) 个", "\(restored) restored", "\(restored) 件復元")))
                report.keysRestored = true
            } else {
                report.rows.append(.init(title: L("接口 Key", "API keys", "API キー"), value: L("没有恢复", "Not restored", "復元していません")))
                report.keysRestored = false
            }
        }
        return (report, state)
    }

    /// 恢复前自动留的那份：App Group 里的 Backup/。
    static var safetyFolder: URL? {
        guard SharedStorage.isShared, let id = SharedStorage.appGroupID,
              let container = FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: id) else { return nil }
        return container.appendingPathComponent("Backup", isDirectory: true)
    }

    /// 恢复完 App 这边要跟着更新的东西（AppStore 里的设置、Key）。
    struct RestoredState {
        var settingsChanged = false
        var keysChanged = false
        var settings: EnclaveSettings?
    }

    struct StylesFile: Codable {
        var polish: BackupMerge.Styles
        var answer: BackupMerge.Styles
    }

    struct CommonWordsFile: Codable {
        var words: [CommonWord]
        var keyboardTexts: [String]
        /// 0.96 起：常用语带标题和简码。老备份没有这一项。
        var keyboardPhrases: [KeyboardPhrase]?
    }
}

/// 学到的词（拼音学习记录，librime 的用户词库 enclave.userdb）：借 librime 的同步功能导出、导入。
/// 同步目录（用户目录下 sync/）每次用前清空、用完删掉，只放这一次要合并的快照：
/// 留着旧快照的话，下次同步会把删掉的词又合并回来。
enum LearnedWords {
    static let dictName = "enclave"
    private static let lock = NSLock()

    private static var paths: RimeStore.Paths? {
        guard let paths = RimeStore.paths, RimeStore.isDeployed else { return nil }
        return paths
    }

    private static func userdb(_ paths: RimeStore.Paths) -> URL {
        paths.user.appendingPathComponent("\(dictName).userdb", isDirectory: true)
    }

    /// 键盘正开着会话、拿着用户词库的锁。这时 librime 打不开库，同步还是返回成功，只是导出空的、合并不进去，所以先查。
    /// 要拿 lock：查的时候会在本进程里开关正式库的 LOCK，fcntl 锁按进程算，一 close 就会把 install 拿着的锁放掉。
    /// 会等正在做的导出、恢复做完，只在后台线程调。已经拿着 lock 的地方用 busyLocked。
    static var isBusy: Bool {
        lock.lock()
        defer { lock.unlock() }
        return busyLocked
    }

    /// 也要拿引擎锁：App 自己部署时 librime 开着正式库、拿着 LOCK，同一进程里的 fcntl 锁不算冲突，这时查会判成「不忙」，
    /// 而且查完一 close 就把部署拿着的锁放掉，键盘能趁机打开同一份库。加锁顺序和别处一样：先 lock，再引擎锁。
    /// 别在 withAppEngine 里面调（NSLock 不可重入）。
    private static var busyLocked: Bool {
        RimeStore.withAppEngine { busyInEngine }
    }

    /// 已经在 withAppEngine 里面时用这个。
    private static var busyInEngine: Bool {
        guard let paths else { return false }
        let lockFile = userdb(paths).appendingPathComponent("LOCK")
        return FileManager.default.fileExists(atPath: lockFile.path) && enclave_userdb_locked(lockFile.path)
    }

    // MARK: 副本做法（bug #29）
    //
    // App 不再直接打开键盘在用的那份词库（App Group 里的 Rime/user/enclave.userdb）。
    // 以前导出、恢复时 App 的 librime 开着正式词库；这时键盘弹出打不开词库，librime 会在键盘进程里排「词库修复」
    // （UserDictionary::Load → userdb_recovery_task → leveldb::RepairDB）。RepairDB 不检查锁，会在 App 还开着的时候
    // 重写词库的目录文件；修不好就把整个词库改名 .old、新建空库。反过来 App 开库时撞上键盘也一样（恢复时建会话会走 Load）。
    // 现在：键盘没开着时把词库复制到 App 自己的目录，在副本上导出 / 合并；要写回时先放到共享目录里的暂存名，
    // 确认键盘还没开着、原库从复制以后没变过，再用 renamex_np 原子交换，中间没有空档。

    /// 副本所在的 App 私有目录（Caches）：librime 在这里拿锁，App 被挂起也不会因为 App Group 里的锁被杀（0xDEAD10CC）。
    private static var workRoot: URL? {
        FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask).first?
            .appendingPathComponent("LearnedWordsWork", isDirectory: true)
    }

    /// 词库文件夹里每个文件的大小和修改时间；文件夹不在时为空。键盘一打开词库，LOG、MANIFEST、日志文件就会变。
    /// 不算 LOCK：它是空文件，install 拿锁时可能新建它，内容永远不变。
    private static func fingerprint(_ dir: URL) -> [String: String] {
        let fm = FileManager.default
        let names = (try? fm.contentsOfDirectory(atPath: dir.path)) ?? []
        var result: [String: String] = [:]
        for name in names where name != "LOCK" {
            let attributes = try? fm.attributesOfItem(atPath: dir.appendingPathComponent(name).path)
            let size = (attributes?[.size] as? NSNumber)?.int64Value ?? -1
            let modified = (attributes?[.modificationDate] as? Date)?.timeIntervalSince1970 ?? -1
            result[name] = "\(size)@\(modified)"
        }
        return result
    }

    private struct Work {
        let user: URL
        /// 复制时原库的指纹：写回前要还是这样。替换时为 nil，不比。
        let before: [String: String]?
    }

    /// 建副本的用户目录：编译好的词库（build）和整句模型链接过去（只读），设备号复制一份，
    /// includeExisting 时把现在的词库复制进来（「替换」恢复时不带）。键盘开着、或者复制途中原库变了，返回 nil。
    private static func prepareWork(_ paths: RimeStore.Paths, includeExisting: Bool) -> Work? {
        guard !busyLocked, let root = workRoot else { return nil }
        let fm = FileManager.default
        try? fm.removeItem(at: root)
        let user = root.appendingPathComponent("user", isDirectory: true)
        do {
            try fm.createDirectory(at: user, withIntermediateDirectories: true)
            let items = (try? fm.contentsOfDirectory(atPath: paths.user.path)) ?? []
            for name in items where name == "build" || name.hasSuffix(".gram") {
                try fm.createSymbolicLink(at: user.appendingPathComponent(name),
                                          withDestinationURL: paths.user.appendingPathComponent(name).resolvingSymlinksInPath())
            }
            let installation = paths.user.appendingPathComponent("installation.yaml")
            if fm.fileExists(atPath: installation.path) {
                try fm.copyItem(at: installation, to: user.appendingPathComponent("installation.yaml"))
            }
            let source = userdb(paths)
            // 复制放在引擎锁里：App 自己部署时 librime 开着正式库，别在它写的时候复制。
            // 一个个文件复制、跳过 LOCK：复制 LOCK 会在本进程里开关它，fcntl 锁按进程算，一 close 就把部署拿着的锁放掉。
            // 副本里没有 LOCK 无妨，librime 打开副本时会自己建。复制途中键盘开了库，副本可能不完整，放弃。
            let copied: [String: String]? = try RimeStore.withAppEngine {
                let stamp = fingerprint(source)
                guard includeExisting, fm.fileExists(atPath: source.path) else { return stamp }
                let copy = user.appendingPathComponent(source.lastPathComponent, isDirectory: true)
                try fm.createDirectory(at: copy, withIntermediateDirectories: true)
                for name in try fm.contentsOfDirectory(atPath: source.path) where name != "LOCK" {
                    try fm.copyItem(at: source.appendingPathComponent(name), to: copy.appendingPathComponent(name))
                }
                guard fingerprint(source) == stamp, !busyInEngine else { return nil }
                return stamp
            }
            guard let before = copied else {
                try? fm.removeItem(at: root)
                return nil
            }
            // 替换时用不到原来的内容，换上前不用比原库变没变（键盘这期间开关过一次库也照样换）。
            return Work(user: user, before: includeExisting ? before : nil)
        } catch {
            try? fm.removeItem(at: root)
            return nil
        }
    }

    private static func cleanUp() {
        if let root = workRoot { try? FileManager.default.removeItem(at: root) }
    }

    private static func stagingURL(_ paths: RimeStore.Paths) -> URL {
        paths.user.appendingPathComponent(".\(dictName).userdb.incoming", isDirectory: true)
    }

    /// App 启动时清一次：上次导出、恢复做到一半被杀，Caches 里会留着一整份学到的词，共享目录里可能留着暂存的词库。
    static func cleanUpLeftovers() {
        DispatchQueue.global(qos: .utility).async {
            lock.lock()
            defer { lock.unlock() }
            cleanUp()
            if let paths = RimeStore.paths { try? FileManager.default.removeItem(at: stagingURL(paths)) }
        }
    }

    /// 最近一次换上新词库时，新旧两边在交换前后被别人动过。nil 是正常。
    private(set) static var swapIssue: String?
    static let swapIssueKey = "debug.learnedWordsSwapIssue"

    /// 把副本里合并好的词库换成正式的。先复制到共享目录里的暂存名（同一个卷，才能原子交换），确认原库从复制以后没变过，
    /// 再拿住正式库的 LOCK（和 leveldb 同一把锁）、renamex_np 交换、马上放开：锁只包住交换这一下。
    /// 锁拿不到（键盘开着）就不换。不拿锁的话，键盘可能在检查和交换之间打开旧库，拿着旧目录往新目录写文件，把词库写坏。
    /// 拿锁的这一瞬间键盘要是正好弹出，它这一次打不开词库，librime 会在键盘进程里排一次修复（RepairDB，不拿锁）；
    /// 修复正常是在交换之后跑，修的是换上的完好词库，不丢词。交换后再查一次新旧两边，变了就记下来、在恢复结果里报出来。
    /// 没有原库时直接改名（RENAME_EXCL，键盘刚好建了库就不换）。调用方要拿着 lock。
    private static func install(_ work: Work, _ paths: RimeStore.Paths) -> Bool {
        let fm = FileManager.default
        let merged = work.user.appendingPathComponent("\(dictName).userdb", isDirectory: true)
        let target = userdb(paths)
        let staging = stagingURL(paths)
        swapIssue = nil
        try? fm.removeItem(at: staging)
        guard fm.fileExists(atPath: merged.path) else { return false }
        do {
            try fm.copyItem(at: merged, to: staging)
        } catch {
            try? fm.removeItem(at: staging)
            return false
        }
        // 交换成功时暂存名下是换下来的旧库；失败时是没用上的副本。都删掉。
        defer { try? fm.removeItem(at: staging) }
        let incoming = fingerprint(staging)
        // App 自己的 librime（部署时 user_dict_upgrade 会开正式库）也别在这时开关 LOCK：一 close 锁就没了。
        let swapped: Bool = RimeStore.withAppEngine {
            if let before = work.before, fingerprint(target) != before { return false }
            if fm.fileExists(atPath: target.path) {
                let lockFD = enclave_userdb_lock(target.appendingPathComponent("LOCK").path)
                guard lockFD >= 0 else { return false }
                // RENAME_SWAP（0x2）：两个路径互换，正式词库这个名字一直有东西。
                let ok = renamex_np(staging.path, target.path, 0x2) == 0
                enclave_userdb_unlock(lockFD)
                return ok
            }
            // RENAME_EXCL（0x4）：目标已经有了就失败，不覆盖。
            return renamex_np(staging.path, target.path, 0x4) == 0
        }
        guard swapped else { return false }
        // 换下来的旧库从复制起应该没变：变了说明拿锁前那一下键盘开关过库，那几秒学到的词没带上。
        // 换上的新库应该和暂存时一样：变了说明交换前后有人（比如键盘的修复任务，或者刚好弹出的键盘）动过它。
        var issues: [String] = []
        if let before = work.before, fingerprint(staging) != before { issues.append("old userdb changed before swap") }
        if fingerprint(target) != incoming { issues.append("new userdb changed right after swap") }
        if !issues.isEmpty {
            let issue = issues.joined(separator: "; ")
            swapIssue = issue
            SharedStorage.defaults.set("\(Date()) \(issue)", forKey: swapIssueKey)
            NSLog("LearnedWords: %@", issue)
        }
        return true
    }

    /// 副本同步完以后，librime 导出的本机快照（sync/<installation_id>/enclave.userdb.txt）；放进去合并的 skip 文件夹不算。
    private static func ownSnapshot(_ user: URL, skip: String) -> String? {
        let fm = FileManager.default
        let sync = user.appendingPathComponent("sync", isDirectory: true)
        let file = ((try? fm.contentsOfDirectory(at: sync, includingPropertiesForKeys: nil)) ?? [])
            .filter { $0.lastPathComponent != skip }
            .map { $0.appendingPathComponent("\(dictName).userdb.txt") }
            .first { fm.fileExists(atPath: $0.path) }
        return file.flatMap { try? String(contentsOf: $0, encoding: .utf8) }
    }

    /// 导出当前学到的词（*.userdb.txt 的文本）；没打过字是空字符串，引擎打不开（包括键盘占着）时为 nil。
    static func snapshot() -> String? {
        guard let paths else { return nil }
        lock.lock()
        defer { lock.unlock() }
        defer { cleanUp() }
        let fm = FileManager.default
        let hadUserdb = fm.fileExists(atPath: userdb(paths).path)
        guard let work = prepareWork(paths, includeExisting: true) else { return nil }
        guard RimeStore.withAppEngine({ enclave_rime_sync_user_data(paths.shared.path, work.user.path, nil, nil) }) else { return nil }
        let sync = work.user.appendingPathComponent("sync", isDirectory: true)
        guard let found = fm.enumerator(at: sync, includingPropertiesForKeys: nil)?
            .compactMap({ $0 as? URL }).first(where: { $0.lastPathComponent == "\(dictName).userdb.txt" }) else {
            // 没打过字（没有用户词库）是空的；有词库却没导出来，说明没打开。
            return hadUserdb ? nil : ""
        }
        return try? String(contentsOf: found, encoding: .utf8)
    }

    /// 把备份里的快照合并进来（两边都有的词取权重大的）；replace 时从空库开始，合并完整个换掉现有的。
    /// 返回换上的词库导出的快照（用来数词）。任何一步不成（键盘开着、原库中途变了、合并完一个词都没有），
    /// 正式词库都不动，返回 nil。existingCount：合并时原来有几个词（替换时传 0）。
    static func importSnapshot(_ text: String, replace: Bool, existingCount: Int = 0) -> String? {
        guard let paths else { return nil }
        lock.lock()
        defer { lock.unlock() }
        defer { cleanUp() }
        guard let work = prepareWork(paths, includeExisting: !replace) else { return nil }
        let fm = FileManager.default
        let folder = work.user.appendingPathComponent("sync/backup", isDirectory: true)
        do {
            try fm.createDirectory(at: folder, withIntermediateDirectories: true)
            try text.write(to: folder.appendingPathComponent("\(dictName).userdb.txt"), atomically: true, encoding: .utf8)
        } catch {
            return nil
        }
        guard RimeStore.withAppEngine({
            enclave_rime_sync_user_data(paths.shared.path, work.user.path, nil, RimeStore.schemaID)
        }) else { return nil }
        // 同步合并完会把副本导出到本机的文件夹，在换上之前先数：备份里有词、或原来有词，合并完却一个都没有，
        // 说明没合并进去（同步照样返回成功），不换上。这样不用事后再换回去。
        guard let merged = ownSnapshot(work.user, skip: "backup") else { return nil }
        if BackupMerge.learnedCount(merged) == 0, BackupMerge.learnedCount(text) > 0 || existingCount > 0 { return nil }
        return install(work, paths) ? merged : nil
    }

    // MARK: iCloud 同步（specs/icloud-sync/iCloud同步方案.md 3.3）

    enum SyncOutcome: Equatable {
        /// 合并好了（没有别的设备时不动正式词库），附本机合并后的快照（没打过字是空字符串）。
        case merged(snapshot: String)
        /// 键盘开着、或者原库中途变了：正式词库没动，下次再来。
        case busy
        case failed
    }

    /// 把其他设备的快照（设备编号 → *.userdb.txt 的文本）合并进来，导出本机合并后的快照。和备份一样在副本上做，
    /// 正式词库只在最后原子交换时碰一下。同步目录里只放别的设备的快照，不放本机上次传的：留着的话删掉的词会被合并回来。
    static func sync(peers: [String: String]) -> SyncOutcome {
        guard let paths else { return .failed }
        lock.lock()
        defer { lock.unlock() }
        defer { cleanUp() }
        guard let work = prepareWork(paths, includeExisting: true) else { return .busy }
        let fm = FileManager.default
        let sync = work.user.appendingPathComponent("sync", isDirectory: true)
        let snapshotName = "\(dictName).userdb.txt"
        do {
            for (device, text) in peers where !text.isEmpty {
                // 加前缀，和 librime 自己导出本机快照的文件夹（installation_id）分开。
                let folder = sync.appendingPathComponent("peer-\(device)", isDirectory: true)
                try fm.createDirectory(at: folder, withIntermediateDirectories: true)
                try text.write(to: folder.appendingPathComponent(snapshotName), atomically: true, encoding: .utf8)
            }
        } catch {
            return .failed
        }
        let merging = peers.values.contains { !$0.isEmpty }
        let hadUserdb = fm.fileExists(atPath: work.user.appendingPathComponent("\(dictName).userdb").path)
        // 没打过字的新设备：librime 只同步已经有的用户词库，先用方案建一个空的。
        let ensure = merging && !hadUserdb ? RimeStore.schemaID : nil
        guard RimeStore.withAppEngine({
            enclave_rime_sync_user_data(paths.shared.path, work.user.path, nil, ensure)
        }) else { return .failed }
        let own = ((try? fm.contentsOfDirectory(at: sync, includingPropertiesForKeys: nil)) ?? [])
            .filter { !$0.lastPathComponent.hasPrefix("peer-") }
            .map { $0.appendingPathComponent(snapshotName) }
            .first { fm.fileExists(atPath: $0.path) }
        let snapshot: String
        if let own {
            guard let text = try? String(contentsOf: own, encoding: .utf8) else { return .failed }
            snapshot = text
        } else {
            // 没有用户词库是空的；有词库却没导出来，说明没打开。
            guard !hadUserdb && !merging else { return .failed }
            snapshot = ""
        }
        if merging {
            guard install(work, paths) else { return .busy }
        }
        return .merged(snapshot: snapshot)
    }

    /// 别的设备清除过学到的词（清除代数变大了）：本机也换上一个空词库。键盘开着时返回 false，下次再来。
    static func clearForSync() -> Bool {
        guard let paths else { return false }
        lock.lock()
        defer { lock.unlock() }
        defer { cleanUp() }
        guard let work = prepareWork(paths, includeExisting: false) else { return false }
        guard RimeStore.withAppEngine({
            enclave_rime_sync_user_data(paths.shared.path, work.user.path, nil, RimeStore.schemaID)
        }) else { return false }
        return install(work, paths)
    }
}

extension RimeStore {
    /// App 里用拼音引擎（部署、备份时导出导入学到的词）一次只做一件：librime 在一个进程里只有一份。
    private static let appEngineLock = NSLock()

    /// 仅等待占用中的引擎有时限，拿到锁之后一定等到编译真正结束。
    static func withAppEngine<T>(waitingUntil deadline: Date, _ body: () throws -> T) rethrows -> T? {
        guard appEngineLock.lock(before: deadline) else { return nil }
        defer { appEngineLock.unlock() }
        return try body()
    }

    static func withAppEngine<T>(_ body: () throws -> T) rethrows -> T {
        appEngineLock.lock()
        defer { appEngineLock.unlock() }
        return try body()
    }
}
