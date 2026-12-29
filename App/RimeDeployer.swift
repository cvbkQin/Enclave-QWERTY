import Foundation
import SwiftUI
import UIKit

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

    /// 上次进程在部署途中退出，保留当时的阶段，和本次记录分开。均仅存主 App 本机。
    private static let traceKey = "rime.deploymentTrace"
    private static let interruptionKey = "rime.interruptedDeployment"
    @Published private(set) var deployment: RimeDeployment?
    @Published private(set) var isLongWaiting = false
    private(set) var lastInterruption: RimeDeployment?
    private var interrupted = false
    private(set) var foreground: Bool
    // 本轮快照，不跟随途中到达的模型改变。只供本机状态判断，不记入诊断。
    private(set) var runningModelTag: String?
    /// 供卡片区分连续应用新目标与手动重装。round 只表示进程内序号。
    private(set) var applyingLatestSettings = false
    private var round = 0
    private static let worker = DispatchQueue(label: "enclave.rime.deployment", qos: .userInitiated)

    private init() {
        foreground = UIApplication.shared.applicationState != .background
        let defaults = UserDefaults.standard
        func load(_ key: String) -> RimeDeployment? {
            defaults.data(forKey: key).flatMap { try? JSONDecoder().decode(RimeDeployment.self, from: $0) }
        }
        deployment = load(Self.traceKey)
        lastInterruption = load(Self.interruptionKey)
        if let previous = deployment, previous.running {
            interrupted = true
            lastInterruption = previous
            defaults.set(try? JSONEncoder().encode(previous), forKey: Self.interruptionKey)
        }
    }

    func applicationActive(_ active: Bool) {
        foreground = active
        guard state == .deploying, let current = deployment else { return }
        record(current.stage)
        isLongWaiting = current.isLongWait()
    }

    private func record(_ stage: RimeDeployment.Stage, at date: Date = Date()) {
        guard var current = deployment, current.running else { return }
        current.record(stage, foreground: foreground, at: date)
        deployment = current
        UserDefaults.standard.set(try? JSONEncoder().encode(current), forKey: Self.traceKey)
    }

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
                + GrammarModel.activeTag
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
        guard let paths = RimeStore.paths else { return true }
        return interrupted || RimeStore.deployedVersion != Self.targetVersion || !RimeStore.isDeployed
            || RimeBuild(shared: paths.shared, user: paths.user).pending
    }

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
        guard foreground, state != .deploying else { return }
        if interrupted && lastInterruption?.recovering == true {
            // 连续两次中断不在每次唤醒时自动重跑，保留可用方案，允许手动重新部署。
            state = .failed(L("上次部署中断，请重新部署词库。", "Installation was interrupted. Reinstall the dictionary.",
                              "前回のインストールが中断されました。辞書を再インストールしてください。"))
            return
        }
        if needsDeploy {
            start(recovering: interrupted)
        } else if let paths = RimeStore.paths,
                  !RimeBuild(shared: paths.shared, user: paths.user).valid(grammar: GrammarModel.isActive, language: GrammarModel.language) {
            start(recovering: false)
        }
    }

    func deploy() { start(recovering: false) }

    private func start(recovering: Bool, continuing: Bool = false) {
        guard continuing || state != .deploying else { return }
        guard let paths = RimeStore.paths else {
            state = .failed(L("App Group 没有生效，键盘读不到词库。请检查签名里的 App Group。", "The App Group isn't working, so the keyboard can't read the dictionary. Check the App Group in signing.", "App Group が有効でないため、キーボードが辞書を読み込めません。署名の App Group を確認してください。"))
            return
        }
        guard let source = Self.bundledData, let version = Self.targetVersion else {
            state = .failed(L("App 里没有词库。构建前需要运行 scripts/fetch-rime.sh。", "The app has no dictionary. Run scripts/fetch-rime.sh before building.", "アプリに辞書がありません。ビルド前に scripts/fetch-rime.sh を実行してください。"))
            return
        }
        let settings = SettingsStore.load()
        let modelTag = GrammarModel.tag(in: version)
        let grammar = !modelTag.isEmpty
        let ext = ExtDict.active.map { (id: $0.id, url: $0.url) }
        let live = RimeBuild(shared: paths.shared, user: paths.user)
        let old = interrupted || live.pending ? nil : RimeStore.deployedVersion
        let canReuse = GrammarModel.onlyModelReplaced(from: old, to: version)
        let addingModel = GrammarModel.addingModel(from: old, to: version)
        interrupted = false
        round += 1
        let number = round
        let start = Date()
        startedAt = start
        isLongWaiting = false
        applyingLatestSettings = continuing
        deployment = RimeDeployment(round: number, foreground: foreground, recovering: recovering, at: start)
        record(.preparing)
        runningModelTag = grammar ? modelTag : nil
        state = .deploying
        DispatchQueue.main.asyncAfter(deadline: .now() + RimeDeployment.longWait) { [weak self] in
            guard let self, self.round == number, self.state == .deploying else { return }
            self.isLongWaiting = true
        }
        // 等锁和 join 都是阻塞调用，放在专用队列，不占用 Swift 并发池。
        let report: @Sendable (RimeDeployment.Stage) -> Void = { stage in
            let date = Date()
            DispatchQueue.main.async {
                guard self.round == number, self.state == .deploying else { return }
                self.record(stage, at: date)
            }
        }
        let fuzzy = settings.fuzzyPinyin, doublePinyin = settings.doublePinyin, mixFull = settings.doublePinyinMixFull
        Self.worker.async {
            let result = Self.run(source: source, live: live, fuzzy: fuzzy, doublePinyin: doublePinyin, mixFull: mixFull,
                                  grammar: grammar, ext: ext, canReuse: canReuse, addingModel: addingModel, report: report)
            report(.finishing)
            DispatchQueue.main.async {
                self.runningModelTag = nil
                self.startedAt = nil
                self.isLongWaiting = false
                switch result {
                case .success(let compiled):
                    RimeStore.deployedVersion = version
                    Self.deployedAt = Date()
                    if compiled { Self.lastSeconds = Date().timeIntervalSince(start) }
                    self.record(.done)
                    // 只在最后一次发 done。中途模型到达、配置变更时按最新目标补一轮。
                    if version != Self.targetVersion {
                        if self.foreground { self.start(recovering: false, continuing: true) }
                        else { self.state = .idle }
                    } else {
                        self.state = .done
                    }
                case .failure(let error):
                    self.record(.failed)
                    self.state = .failed(errorText(error) {
                        L("部署出错了（错误 \($0)）。\(DeviceName.checkStorageZh)，再部署一次。",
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

    /// 同步 C 调用返回之前已 join；通知只异步投递阶段，不能持引擎锁等主线程。
    private final class Observer {
        let report: @Sendable (RimeDeployment.Stage) -> Void
        init(_ report: @escaping @Sendable (RimeDeployment.Stage) -> Void) { self.report = report }
    }

    nonisolated private static func run(source: URL, live: RimeBuild, fuzzy: Set<FuzzyPinyin>,
                                       doublePinyin: DoublePinyin?, mixFull: Bool, grammar: Bool,
                                       ext: [(id: String, url: URL)], canReuse: Bool, addingModel: Bool,
                                       report: @escaping @Sendable (RimeDeployment.Stage) -> Void) -> Result<Bool, Error> {
        let fm = FileManager.default
        let paths = live.candidate
        do {
            // 锁外只操作暂存目录。上次发布若被中断，先持锁恢复，避免备份读到正在换名的目录。
            if live.pending {
                try withEngine(report) { try live.recover() }
            } else {
                try live.recover()
            }
            defer { if !live.pending { live.discardWork() } }
            if canReuse {
                report(.validating)
                if GrammarModel.isActive, live.valid(grammar: true, language: GrammarModel.language) {
                    return .success(false)
                }
            }
            try fm.createDirectory(at: paths.user, withIntermediateDirectories: true)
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
            report(.dictionaries)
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
            if addingModel, live.valid(grammar: false, language: GrammarModel.language) {
                try live.seedTables()
            }
            try withEngine(report) {
                report(.startingEngine)
                let observer = Observer(report)
                let ok = withExtendedLifetime(observer) {
                    enclave_rime_deploy_observed(paths.shared.path, paths.user.path, nil, { context, finished in
                        guard let context else { return }
                        let observer = Unmanaged<Observer>.fromOpaque(context).takeUnretainedValue()
                        observer.report(finished ? .finishingEngine : .compiling)
                    }, Unmanaged.passUnretained(observer).toOpaque())
                }
                guard ok else {
                    throw DeployError(errorDescription: L("词库编译失败。", "Couldn't build the dictionary.", "辞書の作成に失敗しました。"))
                }
                report(.validating)
                guard paths.valid(grammar: grammar, language: GrammarModel.language),
                      !grammar || GrammarModel.fileURL.map(GrammarModel.isValid) == true else {
                    throw DeployError(errorDescription: L("词库校验失败，请重新部署。", "Dictionary verification failed. Reinstall it.",
                                                          "辞書の検証に失敗しました。再インストールしてください。"))
                }
                report(.publishing)
                try live.publish()
            }
            live.discardWork()
            return .success(true)
        } catch {
            return .failure(error)
        }
    }

    nonisolated private static func withEngine(_ report: (RimeDeployment.Stage) -> Void, _ body: () throws -> Void) throws {
        report(.waitingForEngine)
        guard try RimeStore.withAppEngine(waitingUntil: Date().addingTimeInterval(30), body) != nil else {
            throw DeployError(errorDescription: L("词库正在使用中，请稍后重新部署。", "The dictionary is busy. Try installing it again later.",
                                                  "辞書が使用中です。後でもう一度インストールしてください。"))
        }
    }
}
