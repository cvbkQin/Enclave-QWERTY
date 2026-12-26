import Combine
import SwiftUI
import UIKit

/// 入口和上卡只订阅状态变化，避免在每个下载分片或计时刻度上检查磁盘版本。
final class DeploymentStatus: ObservableObject {
    @MainActor static let shared = DeploymentStatus()
    let objectWillChange = ObservableObjectPublisher()
    @MainActor private let deployer = RimeDeployer.shared
    @MainActor private let grammar = GrammarDownloader.shared
    @MainActor private let dictionaries = ExtDictStore.shared
    private var changes: AnyCancellable?

    @MainActor private init() {
        let signals: [AnyPublisher<Void, Never>] = [
            deployer.objectWillChange.eraseToAnyPublisher(),
            grammar.$state.map { _ in () }.eraseToAnyPublisher(),
            grammar.$progress.map { $0 != nil }.removeDuplicates().map { _ in () }.eraseToAnyPublisher(),
            grammar.$installed.map { _ in () }.eraseToAnyPublisher(),
            grammar.$enabled.map { _ in () }.eraseToAnyPublisher(),
            grammar.$installError.map { _ in () }.eraseToAnyPublisher(),
            grammar.$verificationFailed.map { _ in () }.eraseToAnyPublisher(),
            dictionaries.$deployGroups.map { _ in () }.eraseToAnyPublisher(),
            NotificationCenter.default.publisher(for: UIApplication.didBecomeActiveNotification)
                .map { _ in () }.eraseToAnyPublisher()
        ]
        changes = Publishers.MergeMany(signals).sink { [weak self] in self?.objectWillChange.send() }
    }

    @MainActor var snapshot: DeploymentPresentation {
        let dictionary: DeploymentPresentation.DictionaryState
        let queued = !dictionaries.deployGroups.isEmpty
        let missing = RimeStore.paths == nil || RimeDeployer.bundledVersion == nil
        switch deployer.state {
        case .deploying:
            dictionary = DeploymentPresentation.active(trace: deployer.deployment, longWaiting: deployer.isLongWaiting)
        case .failed:
            dictionary = queued ? .waiting : DeploymentPresentation.stopped(trace: deployer.deployment, interruption: deployer.lastInterruption)
        case .idle, .done:
            if missing || deployer.deployment?.running == true {
                dictionary = .checking
            } else {
                dictionary = queued || deployer.needsDeploy ? .waiting : .ready
            }
        }
        let model: DeploymentPresentation.ModelState
        switch grammar.phase {
        case .notDownloaded: model = .absent
        case .downloading: model = .downloading
        case .paused: model = .paused
        case .retrying: model = .retrying
        case .failed: model = grammar.verificationFailed ? .verificationFailed : .downloadFailed
        case .installing where grammar.installationStep == .verifying: model = .verifying
        case .installing, .installed:
            let active = GrammarModel.activeTag
            let published = !active.isEmpty && GrammarModel.tag(in: RimeStore.deployedVersion) == active
            var step = grammar.installationStep
            if deployer.state == .deploying || (!published && step == nil) {
                // 配置重装时，下载器可处于 installed。本轮只认引擎启动时锁定的那一代。
                step = .deployment(active: active, running: deployer.runningModelTag, foreground: deployer.foreground)
            }
            if step == .awaitingForeground && UIApplication.shared.applicationState == .active {
                step = .awaitingDeployment
            }
            model = DeploymentPresentation.savedModel(dictionary: dictionary, enabled: grammar.enabled, step: step,
                                                         matchesPublished: published, installFailed: grammar.installError != nil,
                                                         verified: grammar.hasVerifiedFile)
        }
        return DeploymentPresentation(dictionary: dictionary, model: model,
                                      blocked: (queued && deployer.state != .deploying) || missing || !deployer.foreground)
    }

    /// 同一主线程上重新读取，过期按钮不能在下一轮触发新任务。
    @MainActor func start(ifShowing state: DeploymentPresentation.DictionaryState) {
        let live = snapshot
        guard live.dictionary == state, live.canRetry || live.canMaintain else { return }
        deployer.deploy()
    }
}
