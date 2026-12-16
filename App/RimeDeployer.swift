import Foundation
import SwiftUI

/// 在主 App 里部署拼音词库：把 App 自带的词库复制到共享目录，再编译。
@MainActor
final class RimeDeployer: ObservableObject {
    static let shared = RimeDeployer()

    enum State: Equatable {
        case idle, deploying, done, failed(String)
    }

    @Published private(set) var state: State = .idle
    /// 这次部署开始的时间，用来画大概的进度。
    @Published private(set) var startedAt: Date?

    /// App 自带词库的版本（由 scripts/fetch-rime.sh 写入）。
    static var bundledVersion: String? {
        guard let url = bundledData?.appendingPathComponent("data_version.txt"),
              let text = try? String(contentsOf: url, encoding: .utf8) else { return nil }
        return text.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private static var bundledData: URL? {
        Bundle.main.url(forResource: "RimeData", withExtension: nil)
    }

    /// 应该部署成的版本：自带词库版本 + 当前的模糊拼音 + 有没有整句模型 + 打开的扩展词库。
    static var targetVersion: String? {
        bundledVersion.map {
            $0 + schemaPatchTag + FuzzyPinyin.versionTag(SettingsStore.load().fuzzyPinyin)
                + DoublePinyin.versionTag(SettingsStore.load().doublePinyin, mixFull: SettingsStore.load().doublePinyinMixFull)
                + GrammarModel.versionTag(installed: GrammarModel.isActive)
                + ExtDict.versionTag(ExtDict.active)
        }
    }

    /// 部署时对方案文件的固定改动；改了这里就换个编号，让已装的词库重新部署。
    private static let schemaPatchTag = "+t9delim"

    /// 九宫格方案没有设音节分隔符。选拼音栏会把「qin」写成字母再用 ' 隔开后面的数字，
    /// 没有分隔符时 ' 把输入切成两段，前一段「qin」上屏时原样变成英文。补上和全键盘一样的分隔符。
    nonisolated static func patchNineKeyDelimiter(_ text: String) -> String {
        guard let speller = text.range(of: "\nspeller:\n") else { return text }
        let rest = text[speller.upperBound...]
        let end = rest.range(of: "\n[a-z_]+:", options: .regularExpression)?.lowerBound ?? rest.endIndex
        if rest[..<end].contains("delimiter:") { return text }
        var patched = text
        patched.insert(contentsOf: "  delimiter: \" '\"\n", at: speller.upperBound)
        return patched
    }

    /// 还没部署过，或者 App 自带的词库、模糊拼音变了。
    var needsDeploy: Bool {
        RimeStore.deployedVersion != Self.targetVersion || !RimeStore.isDeployed
    }

    /// 上次部署完成的时间。
    /// 上次部署实际用了多少秒，提示「约多久」和画进度条用。
    static var lastSeconds: Double? {
        get { (SharedStorage.defaults.object(forKey: "rime.deploySeconds") as? Double).flatMap { $0 > 0 ? $0 : nil } }
        set { SharedStorage.defaults.set(newValue, forKey: "rime.deploySeconds") }
    }

    /// 这次大概要多久（秒）：按上次实际用的时间，没部署过按 60 秒。
    static var expectedSeconds: Double { max(5, lastSeconds ?? 60) }

    /// 「约 40 秒」「约 2 分钟」，按上次实际用的时间。
    static var durationText: String { durationText(expectedSeconds) }

    static func durationText(_ seconds: Double) -> String {
        if seconds < 90 {
            let s = max(5, Int((seconds / 5).rounded()) * 5)
            return L("约 \(s) 秒", "about \(s) s", "約 \(s) 秒")
        }
        let m = Int((seconds / 60).rounded())
        return L("约 \(m) 分钟", "about \(m) min", "約 \(m) 分")
    }

    static var deployedAt: Date? {
        get { SharedStorage.defaults.object(forKey: "rime.deployedAt") as? Date }
        set { SharedStorage.defaults.set(newValue, forKey: "rime.deployedAt") }
    }

    /// 词库占用的空间（共享数据 + 编译结果），字节。
    nonisolated static func diskSize() -> Int64? {
        guard let paths = RimeStore.paths else { return nil }
        var total: Int64 = 0
        for root in [paths.shared, paths.user] {
            guard let walker = FileManager.default.enumerator(at: root, includingPropertiesForKeys: [.fileSizeKey]) else { continue }
            for case let url as URL in walker {
                total += Int64((try? url.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0)
            }
        }
        return total
    }

    func deployIfNeeded() {
        if needsDeploy { deploy() }
    }

    func deploy() {
        guard state != .deploying else { return }
        guard let paths = RimeStore.paths else {
            state = .failed(L("App Group 没有生效，键盘读不到词库。请检查签名里的 App Group。", "The App Group isn't working, so the keyboard can't read the dictionary. Check the App Group in signing.", "App Group が有効でないため、キーボードが辞書を読み込めません。署名の App Group を確認してください。"))
            return
        }
        guard let source = Self.bundledData, let version = Self.targetVersion else {
            state = .failed(L("App 里没有词库。构建前需要运行 scripts/fetch-rime.sh。", "The app has no dictionary. Run scripts/fetch-rime.sh before building.", "アプリに辞書がありません。ビルド前に scripts/fetch-rime.sh を実行してください。"))
            return
        }
        let fuzzy = SettingsStore.load().fuzzyPinyin
        let doublePinyin = SettingsStore.load().doublePinyin
        let mixFull = SettingsStore.load().doublePinyinMixFull
        let grammar = GrammarModel.isActive
        let ext = ExtDict.active.map { (id: $0.id, url: $0.url) }
        state = .deploying
        let start = Date()
        startedAt = start
        Task.detached(priority: .userInitiated) {
            let result = Self.run(source: source, paths: paths, fuzzy: fuzzy, doublePinyin: doublePinyin, mixFull: mixFull, grammar: grammar, ext: ext)
            await MainActor.run {
                self.startedAt = nil
                switch result {
                case .success:
                    RimeStore.deployedVersion = version
                    Self.deployedAt = Date()
                    Self.lastSeconds = Date().timeIntervalSince(start)
                    self.state = .done
                    // 部署途中又装上或删掉了整句模型、改了模糊拼音、开关了扩展词库：再部署一次。
                    if version != Self.targetVersion { self.deploy() }
                case .failure(let error):
                    self.state = .failed(errorText(error) {
                        L("部署出错了（错误 \($0)）。检查一下手机剩余空间，再部署一次。",
                          "Deployment failed (error \($0)). Check your free storage and deploy again.",
                          "デプロイに失敗しました（エラー \($0)）。空き容量を確認して、もう一度デプロイしてください。")
                    })
                }
            }
        }
    }

    private struct DeployError: AppError {
        let errorDescription: String?
    }

    nonisolated private static func run(source: URL, paths: RimeStore.Paths, fuzzy: Set<FuzzyPinyin>,
                                       doublePinyin: DoublePinyin?, mixFull: Bool, grammar: Bool,
                                       ext: [(id: String, url: URL)]) -> Result<Void, Error> {
        let fm = FileManager.default
        do {
            // 共享数据整份替换；用户目录保留（里面有学习到的词频），只删掉旧的编译结果。
            if fm.fileExists(atPath: paths.shared.path) {
                try fm.removeItem(at: paths.shared)
            }
            try fm.createDirectory(at: paths.shared.deletingLastPathComponent(), withIntermediateDirectories: true)
            try fm.copyItem(at: source, to: paths.shared)
            let nineKey = paths.shared.appendingPathComponent("\(RimeStore.nineKeySchemaID).schema.yaml")
            let nineKeyText = try String(contentsOf: nineKey, encoding: .utf8)
            try patchNineKeyDelimiter(nineKeyText).write(to: nineKey, atomically: true, encoding: .utf8)
            // 双拼：全键盘方案的拼写规则整段换掉（九宫格不动）。要在模糊拼音之前：模糊拼音插在规则最前，先派生全拼再换成双拼编码。
            if let doublePinyin {
                let url = paths.shared.appendingPathComponent("\(RimeStore.schemaID).schema.yaml")
                let text = try String(contentsOf: url, encoding: .utf8)
                try doublePinyin.patchSchema(text, mixFull: mixFull).write(to: url, atomically: true, encoding: .utf8)
            }
            // 模糊拼音写进共享副本里的方案文件，App 自带的那份不动。
            for schema in [RimeStore.schemaID, RimeStore.nineKeySchemaID] where !fuzzy.isEmpty {
                let url = paths.shared.appendingPathComponent("\(schema).schema.yaml")
                let text = try String(contentsOf: url, encoding: .utf8)
                try FuzzyPinyin.patchSchema(text, groups: fuzzy).write(to: url, atomically: true, encoding: .utf8)
            }
            // 下载了整句模型：两个方案都用上（模型文件在用户目录，引擎会在那里找）。
            if grammar { GrammarModel.linkBundled() }
            for schema in [RimeStore.schemaID, RimeStore.nineKeySchemaID] where grammar {
                let url = paths.shared.appendingPathComponent("\(schema).schema.yaml")
                let text = try String(contentsOf: url, encoding: .utf8)
                try GrammarModel.patchSchema(text).write(to: url, atomically: true, encoding: .utf8)
            }
            // 扩展词库：去重以后写进共享副本的 ext_dicts/，加到 enclave.dict.yaml 的 import_tables 最后。
            // 去重时百科排最后：和专业词库重复的词留在专业词库里（候选和排序不变，见 ExtDictFormat.deduplicate）。
            if !ext.isEmpty {
                let folder = paths.shared.appendingPathComponent("ext_dicts", isDirectory: true)
                try fm.createDirectory(at: folder, withIntermediateDirectories: true)
                let order = ext.filter { $0.id != "baike" } + ext.filter { $0.id == "baike" }
                let readable = order.compactMap { dict in
                    (try? String(contentsOf: dict.url, encoding: .utf8)).map { (id: dict.id, text: $0) }
                }
                let deduped = ExtDictFormat.deduplicate(readable.map { $0.text }).texts
                for (dict, text) in zip(readable, deduped) {
                    try text.write(to: folder.appendingPathComponent("ext_\(dict.id).dict.yaml"), atomically: true, encoding: .utf8)
                }
                // 读不成文本的照原样拷，交给引擎判断。
                for dict in order where !readable.contains(where: { $0.id == dict.id }) {
                    try fm.copyItem(at: dict.url, to: folder.appendingPathComponent("ext_\(dict.id).dict.yaml"))
                }
                let url = paths.shared.appendingPathComponent("\(RimeStore.schemaID).dict.yaml")
                let text = try String(contentsOf: url, encoding: .utf8)
                try ExtDictFormat.patchImportTables(text, tables: ext.map { "ext_dicts/ext_\($0.id)" })
                    .write(to: url, atomically: true, encoding: .utf8)
            }
            try fm.createDirectory(at: paths.user, withIntermediateDirectories: true)
            let build = paths.user.appendingPathComponent("build", isDirectory: true)
            if fm.fileExists(atPath: build.path) {
                try fm.removeItem(at: build)
            }
        } catch {
            return .failure(error)
        }
        let ok = RimeStore.withAppEngine { enclave_rime_deploy(paths.shared.path, paths.user.path, nil) }
        let schema = paths.user.appendingPathComponent("build/\(RimeStore.schemaID).schema.yaml")
        guard ok, fm.fileExists(atPath: schema.path) else {
            return .failure(DeployError(errorDescription: L("词库编译失败。", "Couldn't build the dictionary.", "辞書の作成に失敗しました。")))
        }
        return .success(())
    }
}

