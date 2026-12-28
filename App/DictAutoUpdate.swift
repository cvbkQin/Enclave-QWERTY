import BackgroundTasks
import Combine
import Foundation
import Network
import SwiftUI
import UIKit

/// 热门词库自动更新（对齐清单第 99 条，specs/整句模型下载与热门词库自动更新-方案.md 第三节，design/dict-update DU2）。
/// - 「自动更新词库」默认开：打开 App、回到前台时距上次成功检查满 7 天就查一次；系统后台刷新也会查（DictUpdateScheduler）。
///   同意隐私政策以前不自动查、不排后台任务（bug #56）；同意时到期就马上查一次，撤回同意后又停下。
///   检查失败不算一次检查，过 1 天再试。关掉后不自动查、不排后台任务，打开热门词库页也不拉清单（复审 AM1），只能手动「检查更新」。
/// - 以词库线路（DictLine，一边不行自动换另一边）上的 catalog.json 为清单，内容变了、版本更新的才算有更新：下载过的（关着的也更新文件，保持关着）和内置的都更新；
///   服务器新加的不自动装（「可以下载」里标「新」），撤掉的不删。
/// - 低数据模式下不自动下载（手动「检查更新」照常）。请求里没有设备、用户编号（05 合规条件 4）。
/// - 在前台下完合并成一次部署；在后台只换文件，回到前台时 EnclaveApp 调 deployIfNeeded 部署。不发系统通知。
@MainActor
final class DictAutoUpdate: ObservableObject {
    static let shared = DictAutoUpdate()

    /// 「上次检查」一行的样子（DU2 ⑤）。
    enum Status: Equatable {
        case idle
        case checking
        /// 刚查过、没有新版：绿勾「刚刚 · 已是最新」，3 秒后回到 idle。
        case upToDate
        /// 「发现 N 个更新，正在下载」，done 是下完了几个。
        case downloading(count: Int, done: Int)
        /// 「没连上服务器 / 明天再自动试」+「重试」。
        case failed
    }

    /// 页面最上面的「11 月 26 日自动更新了 …」（DU2 ①②）：离开热门词库页后清掉。跨 App 重启保留，直到看过。
    struct Recent: Codable, Equatable {
        struct Item: Codable, Equatable, Identifiable {
            var id: String
            var name: String
            var version: String
            /// 多了多少词（新的减旧的，可能是负数）。
            var added: Int
            var builtin: Bool
        }

        var date: Date
        var items: [Item]
    }

    @Published var enabled = UserDefaults.standard.object(forKey: DictAutoUpdate.enabledKey) as? Bool ?? true {
        didSet {
            UserDefaults.standard.set(enabled, forKey: Self.enabledKey)
            DictUpdateScheduler.schedule()
            if enabled { checkIfDue() }
        }
    }

    @Published private(set) var status: Status = .idle
    @Published private(set) var lastCheck = UserDefaults.standard.object(forKey: DictAutoUpdate.lastCheckKey) as? Date {
        didSet { UserDefaults.standard.set(lastCheck, forKey: Self.lastCheckKey) }
    }
    private var lastFailure = UserDefaults.standard.object(forKey: DictAutoUpdate.lastFailureKey) as? Date {
        didSet { UserDefaults.standard.set(lastFailure, forKey: Self.lastFailureKey) }
    }
    @Published private(set) var recent = DictAutoUpdate.loadRecent() {
        didSet { Self.saveRecent(recent) }
    }
    /// 看过的在线词库：「可以下载」里没看过的标「新」。nil 表示还没看过这页（第一次不标）。
    @Published private(set) var seenIDs = UserDefaults.standard.stringArray(forKey: DictAutoUpdate.seenKey).map { Set($0) }
    /// 低数据模式开着：不自动下载，第二行换成橙字。
    @Published private(set) var isConstrained = false

    nonisolated private static let enabledKey = "dicts.autoUpdate"
    nonisolated private static let lastCheckKey = "dicts.lastCheck"
    nonisolated private static let lastFailureKey = "dicts.lastFailure"
    nonisolated private static let recentKey = "dicts.recentUpdate"
    nonisolated private static let seenKey = "dicts.seenCatalog"

    private let monitor = NWPathMonitor()
    /// 一次检查的结果。
    enum Outcome: Sendable {
        /// 拉到了清单，要下的都下好了（或者没有要下的）。
        case done
        /// 拉到了清单，有更新，但低数据模式下自动的不下：手动的要自己再跑一次（bug #50）。
        case deferred
        /// 前面有一项没下成、后面又碰上低数据模式：记了失败，排着的手动请求也照样重跑；run 返回 false（PR #153 复审小问题 5）。
        case deferredAfterFailure
        /// 没拉到清单、有的没下成，或者被取消了。
        case failed
    }

    /// 同一时间只跑一次；手动点的碰上在跑的自动检查，只有自动那次因为低数据模式没下（deferred），才等它跑完再按手动跑一次（bug #50）。
    private let runs = SingleRun<Outcome>()
    private var resetStatus: Task<Void, Never>?

    init() {
        monitor.pathUpdateHandler = { [weak self] path in
            let constrained = path.isConstrained
            Task { @MainActor in
                if self?.isConstrained != constrained { self?.isConstrained = constrained }
            }
        }
        monitor.start(queue: DispatchQueue(label: "enclave.dicts.path"))
    }

    /// 打开 App、回到前台时调：同意了隐私政策、开着、到期了才查（bug #56）。
    func checkIfDue() {
        guard DictUpdatePolicy.isDue(now: Date(), lastCheck: lastCheck, lastFailure: lastFailure, enabled: enabled,
                                     agreed: PrivacyConsent.isAgreed) else { return }
        Task { await run(manual: false) }
    }

    /// 同意、撤回隐私政策，或者选了「仅使用基础功能」以后调（bug #56）：同意了就开始定期检查（到期马上查一次）、排后台刷新；
    /// 没同意就取消排着的后台刷新，之后打开 App、后台刷新、打开热门词库页都不自动查。「检查更新」先弹「先同意」。
    /// 没同意时正在跑的那次（到期的自动检查、手动「检查更新」）也停下，剩下的词库不再下（0.99 审查 B1）。
    func privacyChanged() {
        DictUpdateScheduler.schedule()
        guard PrivacyConsent.isAgreed else {
            cancel()
            return
        }
        checkIfDue()
    }

    /// 「检查更新」「重试」：随时能点，开关关着也能点，低数据模式下也照常下载。没同意隐私政策时不查（bug #56）：
    /// 页面上的按钮先弹「先同意」，这里兜底。
    func checkNow() {
        guard PrivacyConsent.isAgreed else { return }
        Task { await run(manual: true) }
    }

    /// 查一次、有新版就下。返回 true 表示拉到了清单并且要下的都下好了（低数据模式下自动的不下也算，但这次有一项没下成就不算）。同时只跑一次（SingleRun）：
    /// 手动的碰上在跑的自动检查，自动那次因为低数据模式没下，就等它跑完再按手动跑一次。原来直接拿自动那次的结果，
    /// 这时点「检查更新」「重试」什么都不下（bug #50，0.98 审查 R2）。自动那次下完了或者失败了，就用它的结果（PR #151 复核第 5 条）。
    @discardableResult
    func run(manual: Bool) async -> Bool {
        let outcome = await runs.run(manual: manual, rerunForManual: { $0 == .deferred || $0 == .deferredAfterFailure }) { [weak self] in
            await self?.perform(manual: manual) ?? .failed
        }
        return outcome == .done || outcome == .deferred
    }

    private func perform(manual: Bool) async -> Outcome {
        // 排着的手动请求在撤回同意以后才轮到（SingleRun 重跑）：不查（0.99 审查 B1）。
        guard PrivacyConsent.isAgreed else { return .failed }
        resetStatus?.cancel()
        status = .checking
        let store = ExtDictStore.shared
        let lines = ExtDictCatalog.lineOrder(byUser: manual)
        let fetchedCatalog = await ExtDictCatalog.fetch(from: lines)
        // 拉清单的时候撤回了同意：停在这里，不算失败（0.99 审查 B1）。
        guard PrivacyConsent.isAgreed else {
            status = .idle
            return .failed
        }
        guard let fresh = fetchedCatalog else {
            fail()
            return .failed
        }
        ExtDictCatalog.remember(fresh.line)
        store.reloadCatalog()
        let pending = store.pendingUpdates
        let count = pending.dicts.count + pending.builtins.count
        guard count > 0 else {
            lastCheck = Date()
            lastFailure = nil
            showUpToDate()
            return .done
        }
        // 低数据模式：自动的不下，那几行标「有更新」，等用户手动点。
        if !manual && isConstrained {
            lastCheck = Date()
            status = .idle
            return .deferred
        }
        status = .downloading(count: count, done: 0)
        var items: [Recent.Item] = []
        var failed = false
        // 自动的下到一半碰上低数据模式（刚打开、NWPathMonitor 还没回调，上面 isConstrained 还是 false）：
        // 按低数据模式下自动的不下处理，排着的手动请求照样重跑（PR #151 复审第 3 条）。
        var deferred = false
        // 下到一半撤回了隐私同意（privacyChanged 取消了这次）：剩下的不再连网，撤回之后才下完的那个也不装；
        // 已经装好的照旧部署（不连网）。不算失败：不记失败、不显示「没连上服务器」（0.99 审查 B1）。
        var stopped = false
        // 清单和词库从同一条线路拿：刚拉到清单的那条先用；换过去以后先拉那边的清单（这次只拉一次）。
        var run = DictLineRun(startingWith: fresh.line, lines: lines)
        var catalogs = [fresh.line: fresh.value]
        /// 每下一个之前看一次：没同意了就停（stopped），被取消了（后台刷新时间到了）算失败。
        /// 先看同意：撤回同意时 privacyChanged 也取消了这次，不能算成失败。
        func mayGoOn() -> Bool {
            switch DictUpdatePolicy.step(agreed: PrivacyConsent.isAgreed, cancelled: Task.isCancelled) {
            case .go: return true
            case .stopWithoutConsent: stopped = true
            case .cancelled: failed = true
            }
            return false
        }
        for item in pending.dicts {
            guard mayGoOn() else { break }
            let fetched = await Self.fetch(item, in: { $0.dicts }, run: &run, catalogs: &catalogs, constrained: manual)
            // 下的时候撤回了同意：这个也不装。只是被取消的，下面按没下成算（和原来一样）。
            guard PrivacyConsent.isAgreed else { stopped = true; break }
            if case .constrained = fetched { deferred = true; break }
            guard case .success(let file, let data) = fetched else { failed = true; continue }
            do {
                let result = try store.install(file, data: data, keepOff: true)
                let name = store.installed.first { $0.id == item.id }.map(store.displayName) ?? item.displayName
                items.append(Recent.Item(id: item.id, name: name, version: file.version, added: result.new - (result.old ?? result.new), builtin: false))
            } catch {
                failed = true
            }
            status = .downloading(count: count, done: items.count)
        }
        for update in pending.builtins where !deferred && !stopped {
            guard mayGoOn() else { break }
            let fetched = await Self.fetch(update, in: { $0.builtinUpdates ?? [] }, run: &run, catalogs: &catalogs, constrained: manual)
            guard PrivacyConsent.isAgreed else { stopped = true; break }
            if case .constrained = fetched { deferred = true; break }
            guard case .success(let file, let data) = fetched else { failed = true; continue }
            do {
                let result = try store.installBuiltin(file, data: data)
                let name = ExtDict.builtins.first { $0.id == update.id }?.name ?? update.id
                items.append(Recent.Item(id: update.id, name: name, version: file.version, added: result.new - (result.old ?? result.new), builtin: true))
            } catch {
                failed = true
            }
            status = .downloading(count: count, done: items.count)
        }
        if !items.isEmpty {
            // 同一天又更新了几个：并进同一条提示。
            var merged = recent.flatMap { Calendar.current.isDateInToday($0.date) ? $0.items : nil } ?? []
            for item in items {
                if let index = merged.firstIndex(where: { $0.id == item.id }) {
                    merged[index].version = item.version
                    merged[index].added += item.added
                } else {
                    merged.append(item)
                }
            }
            recent = Recent(date: Date(), items: merged)
            // App 在前台：合并成一次部署。不在前台：只换文件，回到前台时 deployIfNeeded 部署（后台刷新只给 30 秒左右）。
            // 看下完时 App 在不在前台，不看是不是后台刷新发起的：后台刷新下到一半用户打开了 App，回到前台时的 deployIfNeeded
            // 已经跑过了，这里不部署的话要等下次回到前台才用上（PR #151 复核第 2 条）。
            // 只认 .active：.inactive 可能正在上滑回桌面，部署会在后台开始、做到一半被挂起（PR #151 复审第 2 条）。
            if UIApplication.shared.applicationState == .active {
                store.deploySoon()
            }
        }
        if stopped {
            // 撤回同意前已经有没下成的：也不记失败，之后不自动查，同意后到期再查。
            status = .idle
            return .failed
        }
        if failed {
            fail()
            // 前面有一项没下成、后面又碰上低数据模式：失败照记（有「重试」，1 天后再自动试，不藏起来等 7 天），
            // 排着的手动请求照样重跑（PR #153 复核小问题 3）；后台任务报告没成功（复审小问题 5）。
            return deferred ? .deferredAfterFailure : .failed
        }
        if deferred {
            lastCheck = Date()
            status = .idle
            return .deferred
        }
        lastCheck = Date()
        lastFailure = nil
        status = .idle
        return .done
    }

    private func fail() {
        lastFailure = Date()
        status = .failed
    }

    private func showUpToDate() {
        status = .upToDate
        resetStatus = Task {
            try? await Task.sleep(nanoseconds: 3_000_000_000)
            guard !Task.isCancelled, status == .upToDate else { return }
            status = .idle
        }
    }

    private enum Fetched<File> {
        /// 下好、校验过的，file 是下它的那条线路清单里的那一份。
        case success(File, Data)
        /// 低数据模式下不让下（只有自动的会碰上）。
        case constrained
        case failed
    }

    /// 下一个词库文件，这边不行就换另一边（两边的清单、文件不混用），每边最多试一次。constrained：低数据模式下能不能下（手动的能）。
    private static func fetch<File: ExtDictCatalogFile>(_ wanted: File, in files: (ExtDictCatalog) -> [File], run: inout DictLineRun,
                                                        catalogs: inout [DictLine: ExtDictCatalog], constrained: Bool) async -> Fetched<File> {
        var next = run
        var known = catalogs
        var blocked = false
        let result = await DictLine.firstSuccess(run.candidates, mayGoOn: {
            DictUpdatePolicy.step(agreed: PrivacyConsent.isAgreed, cancelled: Task.isCancelled) == .go
        }, attempt: { line, hasOther -> DictLine.Attempt<(File, Data)> in
            if known[line] == nil {
                guard let catalog = await ExtDictCatalog.load(line, timeout: hasOther ? DictLine.stallTimeout : 10) else {
                    next.markUnreachable(line)
                    return .tryOther
                }
                known[line] = catalog
                ExtDictStore.shared.reloadCatalog()
                guard PrivacyConsent.isAgreed, !Task.isCancelled else { return .stop }
            }
            guard let file = known[line].flatMap({ files($0).first { $0.id == wanted.id } }),
                  DictUpdatePolicy.canReplace(version: file.version, wanted: wanted.version),
                  let url = ExtDictCatalog.resolve(file.url, line: line) else { return .tryOther }
            var request = URLRequest(url: url)
            request.timeoutInterval = hasOther ? DictLine.stallTimeout : 30
            request.cachePolicy = .reloadIgnoringLocalCacheData
            request.allowsConstrainedNetworkAccess = constrained
            do {
                let (data, response) = try await URLSession.shared.data(for: request)
                guard (response as? HTTPURLResponse)?.statusCode == 200 else { return .tryOther }
                _ = try ExtDictStore.verified(data, id: file.id, sha256: file.sha256)
                return .success((file, data))
            } catch let error as URLError where error.networkUnavailableReason == .constrained {
                blocked = true
                return .stop
            } catch is URLError {
                if Task.isCancelled { return .stop }
                next.markUnreachable(line)
                return .tryOther
            } catch {
                return .tryOther
            }
        })
        if let result { next.succeeded(result.line) }
        run = next
        catalogs = known
        if blocked { return .constrained }
        guard let result else { return .failed }
        ExtDictCatalog.remember(result.line)
        return .success(result.value.0, result.value.1)
    }

    /// 后台刷新时间到了：停下（下了一半的不换，下次再来）。
    func cancel() {
        runs.cancel()
    }

    // MARK: 热门词库页

    /// 刚更新的词库（「刚更新」绿标）。
    var recentIDs: Set<String> { Set(recent?.items.map(\.id) ?? []) }

    /// 离开热门词库页：去掉提示和「刚更新」，记下看过的在线词库（「新」去掉）。
    func pageLeft(catalog: [String]) {
        recent = nil
        seenIDs = (seenIDs ?? []).union(catalog)
        UserDefaults.standard.set(seenIDs?.sorted(), forKey: Self.seenKey)
    }

    /// 下次自动检查的时间：失败后 1 天，平时上次成功检查后 7 天。
    var nextDue: Date {
        if let lastFailure, lastCheck.map({ lastFailure.isAfter($0) }) ?? true {
            return lastFailure.addingTimeInterval(DictUpdatePolicy.retryAfterFailure)
        }
        return (lastCheck ?? Date()).addingTimeInterval(DictUpdatePolicy.interval)
    }

    nonisolated private static func loadRecent() -> Recent? {
        guard let data = UserDefaults.standard.data(forKey: recentKey) else { return nil }
        return try? JSONDecoder().decode(Recent.self, from: data)
    }

    nonisolated private static func saveRecent(_ recent: Recent?) {
        if let recent, let data = try? JSONEncoder().encode(recent) {
            UserDefaults.standard.set(data, forKey: recentKey)
        } else {
            UserDefaults.standard.removeObject(forKey: recentKey)
        }
    }
}

/// 后台刷新（BGAppRefreshTask）：用户很久不打开 App 也能更新词库。系统什么时候真跑由它定；
/// 关了「后台 App 刷新」或开了低电量模式时不跑，只靠打开 App 时检查。照 ICloudSyncScheduler 的写法。
enum DictUpdateScheduler {
    /// 和 Info.plist 的 BGTaskSchedulerPermittedIdentifiers 对应（scripts/icloud-background-modes.py 每个包都加上）。
    static var refreshID: String { (Bundle.main.bundleIdentifier ?? "enclave") + ".dicts.refresh" }

    /// App 启动时（didFinishLaunching 返回前）注册。
    static func register() {
        _ = BGTaskScheduler.shared.register(forTaskWithIdentifier: refreshID, using: nil) { handle($0) }
    }

    /// 退到后台、开关改了、同意或撤回隐私政策时排下一次；关着、还没同意隐私政策时取消已经排上的（bug #56）。
    @MainActor
    static func schedule() {
        guard DictAutoUpdate.shared.enabled, PrivacyConsent.isAgreed else {
            BGTaskScheduler.shared.cancel(taskRequestWithIdentifier: refreshID)
            return
        }
        let request = BGAppRefreshTaskRequest(identifier: refreshID)
        request.earliestBeginDate = Date.later(DictAutoUpdate.shared.nextDue, Date(timeIntervalSinceNow: 15 * 60))
        try? BGTaskScheduler.shared.submit(request)
    }

    private static func handle(_ task: BGTask) {
        let finish = Once { task.setTaskCompleted(success: $0) }
        let work = Task { @MainActor in
            let auto = DictAutoUpdate.shared
            // 排上以后才撤回同意的：系统照样会叫醒，这里再看一次，不查（bug #56）。
            let ok = DictUpdatePolicy.isDue(now: Date(), lastCheck: auto.lastCheck, lastFailure: nil, enabled: auto.enabled,
                                            agreed: PrivacyConsent.isAgreed)
                ? await auto.run(manual: false) : true
            schedule()
            finish(ok)
        }
        task.expirationHandler = {
            work.cancel()
            Task { @MainActor in DictAutoUpdate.shared.cancel() }
            finish(false)
        }
    }

    /// 后台任务的完成只能报一次（时间到和做完可能一前一后）。
    private final class Once: @unchecked Sendable {
        private let lock = NSLock()
        private var done = false
        private let body: (Bool) -> Void

        init(_ body: @escaping (Bool) -> Void) { self.body = body }

        func callAsFunction(_ success: Bool) {
            lock.lock()
            let first = !done
            done = true
            lock.unlock()
            if first { body(success) }
        }
    }
}
