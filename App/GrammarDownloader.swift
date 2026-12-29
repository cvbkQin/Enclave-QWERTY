import Combine
import CryptoKit
import Foundation
import StoreKit
import SwiftUI
import UIKit

/// 下载、删除整句模型。下载完校验文件头（中国大陆线路再校验 sha256），放进 Rime 用户目录后重新部署词库。
/// 11-26 对齐清单第 99 条（design/dict-update DU1，specs/整句模型下载与热门词库自动更新-方案.md 第二节）：
/// - 七种状态：未下载、下载中、已暂停、重试中、下载失败、安装中、已下载。已下 / 总共和线路记下来，App 重开后照样显示「45% · 已暂停」。
/// - 两条预置线路（GrammarLine），不能再手填地址；下载中、暂停、重试、失败时换线路，旧进度丢掉从头下，不弹确认。
/// - 用系统的后台下载：切到别的 App、App 被系统收回也接着下，下完叫醒 App 收尾（EnclaveAppDelegate 接回调）。
/// - 断了自动重试 3 次（2、4、8 秒后），能续传就从断的地方接着下；三次都不行算下载失败，进度留着。
/// - 服务器清单（dicts/catalog.json 的 grammar 段）有新版本时只提示，不自动下（391 MB 太大）。
@MainActor
final class GrammarDownloader: NSObject, ObservableObject {
    static let shared = GrammarDownloader()

    /// 后台下载会话的编号：App 被系统叫醒收尾时按它找回会话。
    nonisolated static var sessionID: String { (Bundle.main.bundleIdentifier ?? "enclave") + ".grammar" }

    enum State: Equatable {
        /// 没在下：有进度就是「已暂停」，装了就是「已下载」，不然「未下载」（见 Phase）。
        case idle
        case downloading
        /// 网断了，at 那一刻自动再试；attempt 是第几次（共 maxRetries 次）。
        case retrying(attempt: Int, at: Date)
        case failed(String)
        /// 下完了，正在校验、放进 Rime 用户目录（之后部署进词库时 phase 也是 installing，见 awaitingDeploy）。
        case installing
    }

    /// 卡片上显示哪一种（DU1 ①–⑦）。
    enum Phase: Equatable {
        case notDownloaded, downloading, paused, retrying(attempt: Int, at: Date), failed(String), installing, installed
    }

    /// 已下 / 总共、用的哪条线路，和开始下载时清单里的 sha256、版本：跨 App 重启保留（Shared/DictUpdatePolicy.swift）。
    typealias Progress = GrammarProgress

    @Published private(set) var state: State = .idle
    /// 界面每个包都更新；UserDefaults 只在开始、换线路、清掉和每多 2 MB 时写（见 setProgress）。
    @Published private(set) var progress: Progress?
    @Published private(set) var installed = GrammarModel.isInstalled
    @Published private(set) var enabled = GrammarModel.isEnabled
    /// 装进词库失败：回到「已下载」，下面一行红字。
    @Published private(set) var installError: String?
    /// 用户点过的线路；没点过按 App Store 地区（Storefront 启动后才读到，所以不在这里定死）。
    @Published private var chosenLine = UserDefaults.standard.string(forKey: GrammarDownloader.lineKey).flatMap(GrammarLine.init(rawValue:))

    static let maxRetries = 3
    nonisolated private static let lineKey = "grammar.line"
    nonisolated private static let progressKey = "grammar.progress"

    private var task: URLSessionDownloadTask? {
        didSet { reportedTotal = nil }
    }
    /// 仅用于本次下载的显示。持久化进度的 expected 可能来自清单估值，不能用于百分比。
    private(set) var reportedTotal: Int64?
    /// 这一轮自动重试了几次；人点下载、继续、重试或成功后清零。
    private var retries = 0
    /// 每次开始、暂停加一：从头下之前要先拉清单，拉回来时对不上就是中途被暂停或换了线路，不再开任务。
    private var startToken = 0
    /// 这一轮 404 以后已经重拉清单、从头试过一次：再 404 就报失败，不来回试。人点下载、换线路、成功后清掉。
    /// 只在 App 不在后台时自动重试（后台不拉清单，重试也是同一个地址），所以不用跨进程存。
    private var retriedAfter404 = false
    /// 暂停时等系统交回续传数据：每次暂停、换线路加一，晚到的回调对不上就丢掉。
    private var pauseID = 0
    /// 暂停取续传数据的回调还没回来。
    private var cancelPending = false
    /// 回调还没回来时又点了继续：等它回来再走续传，不从头下（PR #154 复核 7）。
    private var resumeAfterCancel = false
    /// 这个下载任务可能被系统推迟：App 在后台时建的（系统按 discretionary 处理，可能等连上 Wi-Fi、插电才开始）；
    /// App 重开时接管的任务，只有 id 对上 UserDefaults 里记着的 grammar.backgroundTaskID（被收回前在后台建的）才算。留到任务结束（暂停、下完、出错、换线路）才清：中途也可能被系统停下（比如从 Wi-Fi 换到蜂窝网）。回到前台 3 秒里一个字节都没多，就在前台重建（0.98 复审 #154 小问题 2，#159 复审 2、3，收尾 3）。
    private var launchedInBackground = false
    /// App 进后台的次数：回前台排的卡住检查执行时次数变了（中途又切走过），那次不算（0.99 复审 N4）。
    private var backgroundEntries = 0
    private var backgroundObserver: NSObjectProtocol?
    /// 为什么取消的任务：暂停的那一刻刚好下完（200/206）照样收下；换线路、被顶替的，回调一律不算（#159 复审 1、5）。
    private enum CancelReason { case pause, discard }
    /// 我们自己取消掉的任务、原因和取消那一刻的进度（暂停那一刻刚好下完时拿它校验：这期间可能已经按新清单从头开始，
    /// 现在的进度记的是新清单的 sha256，#159 复审 E）。它们晚到的回调不当成现在这个任务的（等清单的时候 task 是 nil）。
    private var cancelledTasks: [Int: (reason: CancelReason, progress: Progress?)] = [:]
    /// 在后台建的那个任务的 id（存进 UserDefaults）：App 重开接管任务时，只有它才当作可能被推迟（#159 复审 D）。
    nonisolated private static let backgroundTaskKey = "grammar.backgroundTaskID"

    /// 任务暂停了、下完了、出错了、换线路了：不再当作可能被推迟，UserDefaults 里的记录一起清掉
    /// （不然 App 被收回再打开，接管时又会当成在后台建的，#159 再看 2）。
    private func clearBackgroundMark() {
        launchedInBackground = false
        UserDefaults.standard.removeObject(forKey: Self.backgroundTaskKey)
    }

    /// 任务结束时怎么处理续传数据：规则在 GrammarResume.settle（Shared/DictUpdatePolicy.swift，有单测）。
    private func settleResumeData(_ data: Data?, started: Bool, keepUnstarted: Bool) {
        switch GrammarResume.settle(hasData: data != nil, started: started, keepUnstarted: keepUnstarted) {
        case .store: resumeData = data
        case .clear: resumeData = nil
        case .keep: break
        }
    }

    /// 从续传数据建的那个任务的 id：它没收到回应就出了别的错，续传数据清掉以后自动从头再试一次（#159 三看 1）。
    private var resumedTaskID: Int?
    /// 上次存进度时的字节数：每多 2 MB 存一次，不每个包都写。
    private var savedReceived: Int64 = 0
    /// 后台下载收尾时系统给的回调：事件都处理完后调一次。
    var backgroundCompletion: (() -> Void)?
    private var deployWatch: AnyCancellable?
    private var backgroundEventsFinished = false
    private struct Verification: Codable {
        let generation: UInt64
        let progress: Progress
    }

    typealias InstallationStep = GrammarModel.InstallationStep
    @Published private(set) var verificationFailed = false
    private static let proofKey = "grammar.verifiedFile"

    var hasVerifiedFile: Bool {
        guard installed, !GrammarModel.isBundled, let file = GrammarModel.fileURL,
              let data = UserDefaults.standard.data(forKey: Self.proofKey),
              let proof = try? JSONDecoder().decode(GrammarModel.VerifiedFile.self, from: data) else { return false }
        return proof.matches(file)
    }

    var installationStep: InstallationStep? {
        if state == .installing { return .verifying }
        guard awaitingDeploy else { return nil }
        let deployer = RimeDeployer.shared
        return .deployment(active: GrammarModel.activeTag, running: deployer.runningModelTag, foreground: deployer.foreground)
    }

    /// 模型放好了、等部署进词库（DU1 ⑥ 安装中的后半段）。
    @Published private var awaitingDeploy = false

    private static var resumeFile: URL {
        FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0].appendingPathComponent("grammar.resume")
    }

    private var resumeData: Data? {
        get { try? Data(contentsOf: Self.resumeFile) }
        set {
            if let newValue { try? newValue.write(to: Self.resumeFile) } else { try? FileManager.default.removeItem(at: Self.resumeFile) }
        }
    }

    private lazy var session: URLSession = {
        let config = URLSessionConfiguration.background(withIdentifier: Self.sessionID)
        config.sessionSendsLaunchEvents = true
        config.isDiscretionary = false
        return URLSession(configuration: config, delegate: self, delegateQueue: .main)
    }()

    override init() {
        super.init()
        // 以前手填过地址的：升级后回到默认线路（用户 11-26 定）。
        SharedStorage.defaults.removeObject(forKey: GrammarModel.legacyDownloadURLKey)
        progress = Self.loadProgress()  // 读出来的不用再写回
        backgroundObserver = NotificationCenter.default.addObserver(forName: UIApplication.didEnterBackgroundNotification,
                                                                    object: nil, queue: .main) { [weak self] _ in
            guard let self else { return }
            MainActor.assumeIsolated { self.backgroundEntries += 1 }
        }
        savedReceived = progress?.received ?? 0
        resumeVerificationIfNeeded()
        // 上次 App 被收回时还在下：找回那个任务接着显示进度。
        session.getAllTasks { tasks in
            Task { @MainActor in
                let candidates = tasks.compactMap { $0 as? URLSessionDownloadTask }.filter { $0.state == .running && $0 !== self.task }
                // 还在空闲（getAllTasks 回来之前没点继续、换线路）才接管，而且只接管这条线路的一个（没记线路的老版本任务也算，
                // GrammarResume.taskMatches）。别的一律取消、回调都不收：冷启动那一瞬间换了线路的旧线路任务（#159 收尾 4），
                // 回来之前点了继续、换了线路时已经有了新任务（或者在拉清单），旧任务不能和它一起下（0.98_1 之后小问题 a）。
                var adopted: URLSessionDownloadTask?
                if self.task == nil, case .idle = self.state {
                    let line = self.progress?.line ?? self.line
                    adopted = candidates.first { GrammarResume.taskMatches($0.taskDescription, line: line) }
                }
                for other in candidates where other !== adopted {
                    self.cancelledTasks[other.taskIdentifier] = (.discard, nil)
                    other.cancel()
                }
                guard let running = adopted else { return }
                self.task = running
                self.state = .downloading
                // 接管的任务是被收回前在后台建的：可能还被系统推迟着、或者中途被停下；
                // App 不在后台就马上看一次（冷启动后第一次 didBecomeActive 时这里可能还没接管完，#159 复审 3、D）。
                self.launchedInBackground = UserDefaults.standard.object(forKey: Self.backgroundTaskKey) as? Int == running.taskIdentifier
                if UIApplication.shared.applicationState != .background { self.resumeInForegroundIfStalled() }
            }
        }
        // 下完还没部署进词库（在后台下完、App 被收回后重开）：接着显示「安装中」，回到前台 deployIfNeeded 会部署。
        reconcileDeployment(RimeDeployer.shared.state)
        deployWatch = RimeDeployer.shared.$state.sink { [weak self] deploy in
            MainActor.assumeIsolated { self?.reconcileDeployment(deploy) }
        }
    }

    /// $state 在属性写入前发送，使用收到的状态。即使错过前一轮通知、或重试时已退出等待，也能收尾。
    private func reconcileDeployment(_ deploy: RimeDeployer.State) {
        guard installed, enabled, !GrammarModel.isBundled else {
            awaitingDeploy = false
            installError = nil
            return
        }
        let pending = GrammarModel.tag(in: RimeStore.deployedVersion) != GrammarModel.activeTag || !RimeStore.isDeployed
        if case .failed(let message) = deploy, pending || awaitingDeploy {
            awaitingDeploy = false
            installError = message
        } else {
            awaitingDeploy = pending
            if !pending || deploy == .deploying { installError = nil }
        }
    }

    // MARK: 线路

    var line: GrammarLine { chosenLine ?? GrammarLine.defaultLine(mainland: Storefront.isMainlandChina) }

    /// 点另一条线路：记住；正在下、暂停、重试、失败时丢掉旧进度，马上从新线路从头下（两边的续传数据不通用）。
    func switchLine(to newLine: GrammarLine) {
        guard newLine != line else { return }
        let busy = switchRestarts
        // 要从头下、又没同意隐私政策：什么都不动（GrammarCard 先弹「先同意」）。原来先清掉续传数据、再被 start() 拦下，
        // 已经下的两百多 MB 无声丢掉（0.99 审查清单 27）。
        if busy, !PrivacyConsent.isAgreed { return }
        chosenLine = newLine
        UserDefaults.standard.set(newLine.rawValue, forKey: Self.lineKey)
        guard busy else { return }
        let old = task
        task = nil
        if let old { cancelledTasks[old.taskIdentifier] = (.discard, nil) }
        // 刚暂停就换线路：那个暂停的任务也不要了（它下完的文件、交回的续传数据都是旧线路的，#159 复审 B）。
        for (id, entry) in cancelledTasks where entry.reason == .pause { cancelledTasks[id] = (.discard, nil) }
        old?.cancel()
        clearBackgroundMark()
        pauseID += 1
        cancelPending = false
        resumeAfterCancel = false
        resumeData = nil
        setProgress(nil)
        retries = 0
        retriedAfter404 = false
        start()
    }

    /// 换线路要不要从头下（下载中、重试中、失败了、暂停着有进度）：要的话会连网，没同意隐私政策时先请用户同意。
    /// 还没开始下、已经装好的，换线路只是改个选择。
    var switchRestarts: Bool {
        switch state {
        case .downloading, .retrying, .failed: return true
        case .idle: return progress != nil
        case .installing: return false
        }
    }

    /// 服务器清单里的地址（以后换 CDN 不用发新版），拉不到清单时用 App 里带的。
    private func url(for line: GrammarLine) -> URL {
        if let text = ExtDictStore.shared.catalog.grammar?.urls?[line.catalogKey], let url = URL(string: text) { return url }
        return line.defaultURL
    }

    /// 清单里的大小，没有时 391 MB。
    var expectedSize: Int64 { ExtDictStore.shared.catalog.grammar?.size ?? GrammarModel.approximateSize }

    // MARK: 状态

    var phase: Phase {
        switch state {
        case .installing: return .installing
        case .downloading: return .downloading
        case .retrying(let attempt, let at): return .retrying(attempt: attempt, at: at)
        case .failed(let message): return .failed(message)
        case .idle:
            if progress != nil { return .paused }
            if installed && awaitingDeploy { return .installing }
            return installed ? .installed : .notDownloaded
        }
    }

    /// 服务器上的模型换了版本（DU1 ⑧）：只提示，点「更新」才下。返回新版本号。
    var updateVersion: String? {
        guard installed, !GrammarModel.isBundled, let grammar = ExtDictStore.shared.catalog.grammar, !grammar.version.isEmpty else { return nil }
        if let local = GrammarModel.downloadedVersion {
            return DictUpdatePolicy.compare(grammar.version, local) == .orderedDescending ? grammar.version : nil
        }
        // 更早下的没记版本：按大小比。
        guard let size = grammar.size, let local = GrammarModel.installedSize else { return nil }
        return size != local ? grammar.version : nil
    }

    func refresh() {
        installed = GrammarModel.isInstalled
        enabled = GrammarModel.isEnabled
        reconcileDeployment(RimeDeployer.shared.state)
    }

    /// 回到前台（EnclaveApp 在 didBecomeActive 时调）：在后台建的下载任务还一个字节都没收到，就暂停再继续，在前台重建
    /// （有续传数据走续传，没有就从头下，大陆线路会先拉清单）。点了下载马上切走时，清单在后台才回来，任务是在后台建的，
    /// 系统可能等连上 Wi-Fi 才开始下（0.98 复审 #154 小问题 2）。
    /// 不只看那一刻的字节数（App 挂起期间计数不一定跟上，夜里已经下完的任务可能读到 0）：等几秒，让积压的回调送到；
    /// 这 3 秒里一个字节都没多、任务还在跑，才算卡住（#159 复审 2）；排完以后 App 又进过后台的那次不算。不再要求服务器没回应：下到一半被系统停下的
    /// （比如从 Wi-Fi 换到蜂窝网）也重建，代价是一次续传（#159 收尾 3）。
    func resumeInForegroundIfStalled() {
        guard launchedInBackground, let task, case .downloading = state else { return }
        let before = task.countOfBytesReceived
        let entries = backgroundEntries
        DispatchQueue.main.asyncAfter(deadline: .now() + GrammarResume.stallCheckDelay) { [weak self] in
            // 排完马上又切走、挂起过才执行的那次不算：积压的回调可能还没送到，下次回到前台会重新排（0.98_1 之后小问题 b）。
            // 按进后台的次数比，不按过了几秒：挂起不久就回来、主线程忙得慢了一点都不会判错（0.99 复审 N4）。
            guard let self, GrammarResume.stallCheckValid(scheduledEntries: entries, currentEntries: self.backgroundEntries),
                  self.launchedInBackground, self.task === task, case .downloading = self.state,
                  task.state == .running, task.countOfBytesReceived == before,
                  UIApplication.shared.applicationState != .background else { return }
            // 不走人点的 download()：自动重试次数、404 重试标记、错误提示都照旧（#159 复审 C）。
            self.pause()
            self.start()
        }
    }

    /// 开关整句模型：文件不动，重新部署一次词库。
    func setEnabled(_ value: Bool) {
        guard value != enabled else { return }
        GrammarModel.isEnabled = value
        enabled = value
        RimeDeployer.shared.deploy()
    }

    // MARK: 下载

    /// 下载、继续下载、重试、更新：人点的，重试次数清零。没同意隐私政策时不下（bug #56）：卡片上的按钮先弹「先同意」，这里兜底。
    func download() {
        guard PrivacyConsent.isAgreed else { return }
        switch state {
        case .downloading, .installing: return
        default: break
        }
        verificationFailed = false
        guard GrammarModel.fileURL != nil else {
            state = .failed(L("App Group 没有生效，放不了模型。", "The App Group isn't working, so the model can't be saved.", "App Group が有効でないため、モデルを保存できません。"))
            return
        }
        installError = nil
        retries = 0
        retriedAfter404 = false
        start()
    }

    /// 有续传数据就接着下，没有（或续传数据坏了）就从头下。line：404 重试时沿用失败那个任务的线路（PR #154 复核 4）。
    private func start(line forcedLine: GrammarLine? = nil) {
        // 下到一半撤回了同意：自动重试、回前台重建、换线路都不再连网，停在暂停的样子，同意后点「继续下载」接着下（bug #56）。
        guard PrivacyConsent.isAgreed else {
            pause()
            return
        }
        verificationFailed = false
        state = .downloading
        startToken += 1
        let line = forcedLine ?? progress?.line ?? self.line
        // 暂停后马上点了继续，这次暂停的续传数据还没交回来：等它回来再走续传，不拿上一次暂停留下的旧数据（PR #154 复核 7、复审 2）。
        if forcedLine == nil, cancelPending, progress != nil {
            resumeAfterCancel = true
            return
        }
        if forcedLine == nil, let data = resumeData, let current = progress {
            let task = session.downloadTask(withResumeData: data)
            resumedTaskID = task.taskIdentifier
            // 0.97 存的进度没记 sha256、版本：从这次续传起记现在清单里的（PR #153 复核小问题 4）。
            let grammar = ExtDictStore.shared.catalog.grammar
            let recorded = current.recordingIfMissing(sha256: grammar?.sha256, version: grammar?.version)
            if recorded != current { setProgress(recorded) }
            launch(task, line: line)
            return
        }
        resumeData = nil
        // 这次从头下：进度先清成 0，拉清单那几秒里不显示旧的百分比，这时暂停也不会显示一个续不上的百分比（PR #154 复核 5）。
        setProgress(Progress(received: 0, expected: expectedSize, line: line))
        // 大陆线路从头下之前先拉一次清单（没变时服务器回 304，很快）：整句模型页面平时不刷新清单，清单旧了两版以上时，
        // 记着的地址对应的文件已经从服务器上清掉，会 404（PR #152 复审 6）。GitHub 线路不拉：那条线路不连我们的服务器
        // （隐私政策，PR #154 复核 2）。App 在后台时（后台自动重试）也不拉，用手上的清单，404 了再报；.inactive（控制中心、来电横幅）照样拉（PR #154 复审 5）。
        guard line.verifiesSHA, UIApplication.shared.applicationState != .background else {
            launchFresh(line: line)
            return
        }
        let token = startToken
        // 申请后台时间：点了下载马上切走，也能等清单回来、把下载任务建好（PR #154 复核 1）。每次各管各的，
        // 两次拉清单重叠时不会结束对方的（PR #154 复审 1）。
        let background = CatalogBackgroundTask()
        Task { [weak self] in
            defer { background.end() }
            _ = await ExtDictStore.shared.refreshCatalog()
            guard let self, self.startToken == token, self.task == nil, case .downloading = self.state else { return }
            self.launchFresh(line: line)
        }
    }

    /// 从头下：下载地址、sha256、版本都取这一刻的清单，下完拿记下的校验（PR #152 复核第 12 条）。
    private func launchFresh(line: GrammarLine) {
        let grammar = ExtDictStore.shared.catalog.grammar
        setProgress(Progress(received: 0, expected: expectedSize, line: line, sha256: grammar?.sha256, version: grammar?.version))
        launch(session.downloadTask(with: url(for: line)), line: line)
    }

    /// 拉清单那一次申请的后台时间：建好就申请，end() 或者时间到了都只结束自己这一份。
    @MainActor private final class CatalogBackgroundTask {
        private var id = UIBackgroundTaskIdentifier.invalid

        init() {
            id = UIApplication.shared.beginBackgroundTask(withName: "grammar.catalog") { [weak self] in
                MainActor.assumeIsolated { self?.end() }
            }
        }

        func end() {
            guard id != .invalid else { return }
            UIApplication.shared.endBackgroundTask(id)
            id = .invalid
        }
    }

    private func launch(_ task: URLSessionDownloadTask, line: GrammarLine) {
        task.taskDescription = line.rawValue
        self.task = task
        launchedInBackground = UIApplication.shared.applicationState == .background
        if launchedInBackground {
            UserDefaults.standard.set(task.taskIdentifier, forKey: Self.backgroundTaskKey)
        } else {
            UserDefaults.standard.removeObject(forKey: Self.backgroundTaskKey)
        }
        task.resume()
    }

    /// 撤回隐私政策同意、选了「仅使用基础功能」时调（bug #56）：正在下就暂停，留着已经下的部分。
    func pauseIfDownloading() {
        if case .downloading = state { pause() }
    }

    /// 暂停：留着已经下的部分，下次接着下。重试等着的时候点暂停，就不再自动试。
    func pause() {
        let current = task
        task = nil
        startToken += 1
        resumeAfterCancel = false
        state = .idle
        if let progress { setProgress(progress) }
        clearBackgroundMark()
        guard let current else { return }
        cancelledTasks[current.taskIdentifier] = (.pause, progress)
        let started = current.response != nil
        pauseID += 1
        let id = pauseID
        cancelPending = true
        current.cancel { [weak self] data in
            Task { @MainActor in
                guard let self, self.pauseID == id else { return }
                self.cancelPending = false
                // 没交回数据、任务又收到过回应时清掉旧的：旧的续传数据对应的临时文件已经被这个任务用掉了（#159 复审 A）；
                // 还没收到回应的（前台重建暂停的那个）旧的还能用，留着（#159 再看 1）。
                self.settleResumeData(data, started: started, keepUnstarted: true)
                // 等回调的时候点了继续：现在接着开始（有续传数据就续传）。
                if self.resumeAfterCancel {
                    self.resumeAfterCancel = false
                    if self.task == nil, case .downloading = self.state { self.start() }
                }
            }
        }
    }

    func delete() {
        // 内测包自带的删不掉。
        guard !GrammarModel.isBundled else { return }
        if let url = GrammarModel.fileURL { try? FileManager.default.removeItem(at: url) }
        UserDefaults.standard.removeObject(forKey: Self.proofKey)
        installed = false
        installError = nil
        awaitingDeploy = false
        GrammarModel.downloadedLine = nil
        GrammarModel.downloadedAt = nil
        GrammarModel.downloadedVersion = nil
        RimeDeployer.shared.deploy()
    }

    /// 下载完成：在下载回调里同步把临时文件挪到旁边（回调返回后系统就删了它），再到后台校验。
    private func finish(with location: URL, line: GrammarLine) {
        guard state != .installing else { return }
        clearBackgroundMark()
        guard let target = GrammarModel.fileURL else { failSaving(CocoaError(.fileNoSuchFile)); return }
        let staging = target.appendingPathExtension("download")
        let fm = FileManager.default
        do {
            try fm.createDirectory(at: target.deletingLastPathComponent(), withIntermediateDirectories: true)
            if fm.fileExists(atPath: staging.path) { try fm.removeItem(at: staging) }
            try fm.moveItem(at: location, to: staging)
        } catch {
            // 下完了，续传数据对应的临时文件已经没了，留着只会白耗一次重试（#159 复审 4）。
            resumeData = nil
            failSaving(error)
            return
        }
        var check = progress ?? Progress(received: 0, expected: 0, line: line)
        check.line = line
        // 只恢复与这次下载的文件号匹配的校验，绝不把旧线路的暂存当成新任务。
        if let id = GrammarModel.generation(of: staging) {
            try? JSONEncoder().encode(Verification(generation: id, progress: check))
                .write(to: staging.appendingPathExtension("json"), options: .atomic)
        }
        verify(staging, target: target, check: check)
    }

    private func resumeVerificationIfNeeded() {
        guard !GrammarModel.isBundled, let target = GrammarModel.fileURL else { return }
        let staging = target.appendingPathExtension("download")
        let receipt = staging.appendingPathExtension("json")
        guard let data = try? Data(contentsOf: receipt),
              let saved = try? JSONDecoder().decode(Verification.self, from: data) else { return }
        if saved.generation == GrammarModel.generation(of: staging) {
            verify(staging, target: target, check: saved.progress)
        } else {
            // 校验后已原子换名，进程在清进度前退出。
            if saved.generation == GrammarModel.generation(of: target) {
                resumeData = nil
                setProgress(nil)
            }
            try? FileManager.default.removeItem(at: receipt)
        }
    }

    private func verify(_ staging: URL, target: URL, check: Progress) {
        let line = check.line
        let grammar = ExtDictStore.shared.catalog.grammar
        let currentSHA = grammar?.sha256, currentVersion = grammar?.version
        let needsSHA = check.needsFileSHA(currentSHA: currentSHA)
        verificationFailed = false
        state = .installing
        Task.detached(priority: .userInitiated) {
            let valid = GrammarModel.isValid(staging)
            let fileSHA = needsSHA ? Self.sha256(of: staging) : nil
            let verdict = check.verdict(fileSHA: fileSHA, currentSHA: currentSHA, currentVersion: currentVersion)
            await MainActor.run {
                self.install(staging: staging, target: target, valid: valid, shaOK: verdict.ok,
                             matchedSHA: needsSHA && fileSHA != nil && verdict.ok, line: line, version: verdict.version)
            }
        }
    }

    /// 下完的文件挪不过去（空间不够等）：说明按 App 里选的语言写，带错误码。
    private func failSaving(_ error: Error) {
        let code = errorCode(error)
        fail(L("没能保存下载的文件（错误 \(code)）。\(DeviceName.checkStorageZh)，再重试。",
               "Couldn't save the downloaded file (error \(code)). Check your free storage and retry.",
               "ダウンロードしたファイルを保存できませんでした（エラー \(code)）。空き容量を確認して、もう一度お試しください。"))
    }

    private func install(staging: URL, target: URL, valid: Bool, shaOK: Bool, matchedSHA: Bool, line: GrammarLine, version: String?) {
        let fm = FileManager.default
        defer {
            try? fm.removeItem(at: staging.appendingPathExtension("json"))
            finishBackgroundEventsIfReady()
        }
        guard valid, shaOK else {
            try? fm.removeItem(at: staging)
            resumeData = nil
            setProgress(nil)
            verificationFailed = true
            fail(valid
                 ? L("下载的文件不完整，请重试。", "The downloaded file is incomplete. Please try again.", "ダウンロードしたファイルが不完全です。もう一度お試しください。")
                 : L("下载的文件不是整句模型。", "The downloaded file isn't a sentence model.", "ダウンロードしたファイルは文章モデルではありません。"))
            return
        }
        do {
            try GrammarModel.replace(target, with: staging)
        } catch {
            resumeData = nil
            failSaving(error)
            return
        }
        // 能重新下载，不进 iCloud 备份。
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        var url = target
        try? url.setResourceValues(values)
        // URL 的 resourceValues 可能缓存旧属性，换名后从新 URL 读取。
        let proof = GrammarModel.VerifiedFile(URL(fileURLWithPath: target.path), matchedSHA: matchedSHA)
        UserDefaults.standard.set(proof.flatMap { try? JSONEncoder().encode($0) }, forKey: Self.proofKey)
        GrammarModel.downloadedLine = line
        GrammarModel.downloadedAt = Date()
        GrammarModel.downloadedVersion = version
        installed = true
        installError = nil
        resumeData = nil
        setProgress(nil)
        retries = 0
        retriedAfter404 = false
        state = .idle
        // 开关关着：放好就算装完，不用部署。
        guard GrammarModel.isEnabled else { return }
        awaitingDeploy = true
        // 在后台收尾的：不在后台部署（要 40 秒以上），回到前台时 EnclaveApp 调 deployIfNeeded，部署完卡片变「已下载」。
        if UIApplication.shared.applicationState == .active {
            RimeDeployer.shared.deployIfNeeded()
            reconcileDeployment(RimeDeployer.shared.state)
        }
    }

    private func fail(_ message: String) {
        task = nil
        state = .failed(message)
    }

    /// 暂停那一刻服务器回了 404 这类（GrammarResume.isHTTPFailure）、人也没再点继续：清掉进度和续传数据、报 HTTP 失败
    /// （人已经暂停了，不自动重下），不停在一个续不上的「已暂停」。暂停以后又点了继续的，新任务自己会碰到、照常处理。返回处理了没有。
    private func failPausedIfHTTPFailure(_ status: Int?) -> Bool {
        guard GrammarResume.isHTTPFailure(status: status), let status, task == nil, state == .idle else { return false }
        resumeData = nil
        setProgress(nil)
        fail(Self.httpFailure(status))
        return true
    }

    /// 服务器回了 200、206 以外的状态。
    static func httpFailure(_ status: Int) -> String {
        L("下载失败（HTTP \(status)）。可以重试，或者换一条线路。",
          "Download failed (HTTP \(status)). Retry or switch to the other source.",
          "ダウンロードに失敗しました（HTTP \(status)）。再試行するか、別のダウンロード元に切り替えてください。")
    }

    /// 线路名（小字、失败原因里用）。
    static func lineName(_ line: GrammarLine) -> String {
        switch line {
        case .global: return L("非中国大陆线路", "Outside Mainland China", "中国本土以外")
        case .cn: return L("中国大陆线路", "Mainland China", "中国本土")
        }
    }

    nonisolated static func sha256(of url: URL) -> String? {
        guard let handle = try? FileHandle(forReadingFrom: url) else { return nil }
        defer { try? handle.close() }
        var hasher = SHA256()
        while let chunk = try? handle.read(upToCount: 4 << 20), !chunk.isEmpty {
            hasher.update(data: chunk)
        }
        return hasher.finalize().map { String(format: "%02x", $0) }.joined()
    }

    // MARK: 进度存取（UserDefaults，跨重启）

    nonisolated private static func loadProgress() -> Progress? {
        guard let data = UserDefaults.standard.data(forKey: progressKey) else { return nil }
        return try? JSONDecoder().decode(Progress.self, from: data)
    }

    nonisolated private static func saveProgress(_ progress: Progress?) {
        if let progress, let data = try? JSONEncoder().encode(progress) {
            UserDefaults.standard.set(data, forKey: progressKey)
        } else {
            UserDefaults.standard.removeObject(forKey: progressKey)
        }
    }
}

extension GrammarDownloader: URLSessionDownloadDelegate {
    nonisolated func urlSession(_ session: URLSession, downloadTask: URLSessionDownloadTask,
                                didWriteData bytesWritten: Int64, totalBytesWritten: Int64, totalBytesExpectedToWrite: Int64) {
        MainActor.assumeIsolated {
            guard downloadTask === task else { return }
            let line = downloadTask.taskDescription.flatMap(GrammarLine.init(rawValue:)) ?? self.line
            reportedTotal = totalBytesExpectedToWrite > 0 ? totalBytesExpectedToWrite : nil
            let expected = totalBytesExpectedToWrite > 0 ? totalBytesExpectedToWrite : expectedSize
            if case .downloading = state {} else { state = .downloading }
            // 每多 2 MB 才写一次 UserDefaults；界面上的进度每次都更新。开始时记下的 sha256、版本照旧带着。
            let next = progress?.updated(received: totalBytesWritten, expected: expected, line: line)
                ?? Progress(received: totalBytesWritten, expected: expected, line: line)
            if totalBytesWritten - savedReceived >= 2_000_000 || progress?.line != line {
                setProgress(next)
            } else {
                progress = next
            }
        }
    }

    nonisolated func urlSession(_ session: URLSession, downloadTask: URLSessionDownloadTask, didFinishDownloadingTo location: URL) {
        MainActor.assumeIsolated {
            let line = downloadTask.taskDescription.flatMap(GrammarLine.init(rawValue:)) ?? self.line
            // 我们自己取消掉的任务晚到的回调（等清单的时候 task 是 nil）：换线路、被顶替的不算；暂停的那一刻刚好下完的（200/206）
            // 照样收下，重新开始的那个任务不要了（#159 复审 1）。
            if let cancelled = cancelledTasks.removeValue(forKey: downloadTask.taskIdentifier) {
                let status = (downloadTask.response as? HTTPURLResponse)?.statusCode
                let ok = status.map { [200, 206].contains($0) } ?? false
                // 暂停那一刻刚好回了 404 这类：和没暂停时 HTTP 失败一样（0.98_1 之后小问题 g）。
                if cancelled.reason == .pause, failPausedIfHTTPFailure(status) { return }
                guard cancelled.reason == .pause, ok else { return }
                if let other = task, other !== downloadTask {
                    cancelledTasks[other.taskIdentifier] = (.discard, nil)
                    other.cancel()
                }
                if let saved = cancelled.progress { setProgress(saved) }
                task = nil
                startToken += 1
                pauseID += 1
                cancelPending = false
                resumeAfterCancel = false
                resumeData = nil
                finish(with: location, line: line)
                return
            }
            // App 被系统收回后在后台下完：task 是 nil，也收下。
            guard downloadTask === task || task == nil else { return }
            // 用户已经暂停（或者是被收回后在后台下完的那次）：404 不自动重下（PR #154 复审 3）。
            let current = downloadTask === task && state == .downloading
            task = nil
            if let response = downloadTask.response as? HTTPURLResponse, ![200, 206].contains(response.statusCode) {
                resumeData = nil
                setProgress(nil)
                // 大陆线路 404：多半是手上的清单旧了，文件已经从服务器上清掉。App 不在后台、也没被暂停时重新开始一次（先拉清单，
                // 按新地址、用失败那个任务的线路从头下，自动重试次数清零）；还是 404、或者在后台，才报失败
                // （PR #152 复审 6，PR #154 复核 1–4、6）。
                if response.statusCode == 404, line.verifiesSHA, !retriedAfter404, current,
                   UIApplication.shared.applicationState != .background {
                    retriedAfter404 = true
                    retries = 0
                    start(line: line)
                    return
                }
                fail(Self.httpFailure(response.statusCode))
                return
            }
            finish(with: location, line: line)
        }
    }

    nonisolated func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        MainActor.assumeIsolated {
            // 任务结束了，取消记录用不着了（完成回调在这之前）。换线路、被顶替的任务交回的续传数据不收：
            // 可能是另一条线路的，拿它续传、卡片上却标着这一条（#159 复审 5）。
            let reason = cancelledTasks.removeValue(forKey: task.taskIdentifier)?.reason
            guard let error, reason != .discard else { return }
            let data = (error as NSError).userInfo[NSURLSessionDownloadTaskResumeData] as? Data
            // 不是正在跟的任务：App 被划掉后系统取消的那次（重开时报上来），留下续传数据，显示「已暂停」。
            guard task === self.task else {
                // 我们自己暂停的：暂停回调已经存过同一份，有数据才写，别把它清掉。没有记录的（重开时才报上来，取消记录只在
                // 内存里）：看任务的线路是不是现在进度的线路。不是的（换了线路 App 马上被收回）交回的是旧线路的数据，不收
                // （#159 再看 3）；是的（被划掉、系统取消、被收回期间超时断线、暂停回调没回来 App 就被收回）按
                // settleResumeData 的规则收（#159 三看 2，收尾 1）。
                // 暂停时响应头已经到了、是 404 这类，正文还没到就被取消（0.99 复审 N1）：和下完了的那种一样报失败。
                if reason == .pause, failPausedIfHTTPFailure((task.response as? HTTPURLResponse)?.statusCode) { return }
                if self.task == nil, state == .idle, let progress {
                    if reason == .pause {
                        if let data { resumeData = data }
                    } else if GrammarResume.taskMatches(task.taskDescription, line: progress.line) {
                        // 没记线路的（0.97 建的）和接管时一样当成这条线路的（0.98_1 之后小问题 d）。
                        settleResumeData(data, started: task.response != nil, keepUnstarted: GrammarResume.keepsUnstarted(after: error))
                    }
                }
                return
            }
            self.task = nil
            clearBackgroundMark()
            if let progress { setProgress(progress) }
            let started = task.response != nil
            let fromResume = task.taskIdentifier == resumedTaskID
            // 正在跟的任务被系统取消了：显示「已暂停」，续传数据按 settleResumeData 的规则（#159 复审 4、6，三看）。
            if (error as? URLError)?.code == .cancelled {
                settleResumeData(data, started: started, keepUnstarted: true)
                state = .idle
                return
            }
            // 出错了：续传数据按 settleResumeData 的规则，等一会儿自动再试（断网的接着续；拿续传数据建的任务还没回应就出了
            // 别的错，续传数据已经清掉，这次从头下，也算一次自动重试，#159 三看 1）。
            let network = GrammarResume.isNetworkError(error)
            settleResumeData(data, started: started, keepUnstarted: network)
            let line = progress?.line ?? self.line
            if GrammarResume.shouldRetry(after: error, retries: retries, maxRetries: Self.maxRetries, fromResume: fromResume, started: started) {
                retries += 1
                let delay = pow(2, Double(retries))
                let attempt = retries
                let at = Date().addingTimeInterval(delay)
                state = .retrying(attempt: attempt, at: at)
                DispatchQueue.main.asyncAfter(deadline: .now() + delay) { [weak self] in
                    // 等的时候点了暂停、换了线路：不再自动试。
                    guard let self, self.task == nil, self.state == .retrying(attempt: attempt, at: at) else { return }
                    self.start()
                }
                return
            }
            let name = line == .global ? L("非中国大陆线路（GitHub）", "the outside-Mainland source (GitHub)", "中国本土以外のダウンロード元（GitHub）")
                                       : L("中国大陆线路（飞地服务器）", "the Mainland China source (Enclave server)", "中国本土のダウンロード元（Enclave サーバー）")
            // 不是断网类的错：不说「试了 3 次还是连不上」（可能一次都没重试，网也是好的，#159 三看）。说明按 App 里选的
            // 语言写，只带错误码，不放系统给的说明（跟系统语言，日文界面会夹中文）。
            guard network else {
                let code = errorCode(error)
                fail(L("下载出错了（错误 \(code)）。可以重试，或者换一条线路。",
                       "Download failed (error \(code)). Retry or switch to the other source.",
                       "ダウンロードに失敗しました（エラー \(code)）。再試行するか、別のダウンロード元に切り替えてください。"))
                return
            }
            fail(L("试了 \(Self.maxRetries) 次还是连不上\(name)。检查网络后重试，或者换一条线路。",
                   "Couldn't reach \(name) after \(Self.maxRetries) tries. Check your connection and retry, or switch sources.",
                   "\(Self.maxRetries) 回試しましたが\(name)に接続できませんでした。ネットワークを確認して再試行するか、別のダウンロード元に切り替えてください。"))
        }
    }

    /// 后台下载的事件都处理完了：告诉系统可以再挂起 App。
    nonisolated func urlSessionDidFinishEvents(forBackgroundURLSession session: URLSession) {
        MainActor.assumeIsolated {
            backgroundEventsFinished = true
            finishBackgroundEventsIfReady()
        }
    }

    private func finishBackgroundEventsIfReady() {
        guard backgroundEventsFinished, state != .installing else { return }
        backgroundEventsFinished = false
        let completion = backgroundCompletion
        backgroundCompletion = nil
        completion?()
    }
}

private extension GrammarDownloader {
    /// 改进度并写进 UserDefaults。
    func setProgress(_ value: Progress?) {
        progress = value
        savedReceived = value?.received ?? 0
        Self.saveProgress(value)
    }
}
