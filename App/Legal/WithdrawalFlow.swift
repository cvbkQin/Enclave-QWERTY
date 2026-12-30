import SwiftUI

/// 跨页面保留本进程尚未写入的选择。重启只信共享记录，不根据页面是否关闭推断取消。
@MainActor
final class WithdrawalFlow: ObservableObject {
    typealias Scope = AIWithdrawal.Scope
    typealias Choice = AIWithdrawal.Choice
    typealias Copy = WithdrawalCopy
    static let shared = WithdrawalFlow()

    struct Sheet: Identifiable {
        let id = UUID()
        let choice: Choice
    }
    enum Action: Equatable {
        case pause, finish(Choice, Bool), check
    }
    enum Problem: Equatable {
        case unsaved, unknown(Action), changed, incomplete(Choice, Bool)
    }

    @Published private(set) var state: AIWithdrawal.State?
    @Published private(set) var records: [ConsentStore.Record] = []
    @Published private(set) var issues: [Scope: Problem] = [:]
    @Published private(set) var busy: Scope?
    @Published private(set) var status = ""
    @Published private(set) var result: (scope: Scope, withdrawn: Bool)?
    @Published var sheet: Sheet?
    private var active = false
    // 仅比较同一范围的操作编号。状态不可读时不能用旧快照显示或执行操作。
    private var lastReadable: AIWithdrawal.State?

    func enter() {
        active = true
        refresh()
    }

    func leave() {
        active = false
        sheet = nil
        result = nil
    }

    private func refresh() {
        let snapshot = SharedPrivacyLock.history.withFileLock(or: nil as (AIWithdrawal.State, [ConsentStore.Record], Scope?)?) {
            SharedStorage.defaults.synchronize()
            let status = SharedPrivacyLock.history.verification
            guard status != .unavailable, let current = AIWithdrawal.stateLocked else { return nil }
            if case .paused(let scope, _) = status, current[scope]?.phase.paused != true,
               PrivacyConsent.agreedVersion >= PrivacyConsent.currentVersion {
                return (current, ConsentStore.records, scope)
            }
            return (current, ConsentStore.records, nil)
        }
        state = snapshot?.0
        if let snapshot {
            records = snapshot.1
            // 已有暂停或新决定时按新记录处理。原来的终态仍在，不能据此撤掉本次重试。
            for scope in [Scope.all, .interfaces] where issues[scope] == .unsaved {
                if let entry = snapshot.0[scope], entry.phase.paused || entry.id != lastReadable?[scope]?.id {
                    issues[scope] = nil
                }
            }
            lastReadable = snapshot.0
        }
        // 重开后仅见备用保护：保留重试暂停入口，不显示已经撤回或推断取消。
        if let scope = snapshot?.2 { issues[scope] = .unsaved }
        if let sheet, state == nil {
            self.sheet = nil
            issues[sheet.choice.scope] = .changed
        }
        if let sheet, currentChoice(sheet.choice.scope) != sheet.choice { self.sheet = nil }
    }

    func currentChoice(_ scope: Scope) -> Choice? {
        guard let state else { return nil }
        return Choice(scope, in: state)
    }

    /// 取消政策撤回只解除了政策这一层。接口仍待核对或没有有效地址时，
    /// 由原接口分组显示重试、核对或空列表，不能宣告已恢复发送。
    var policyOutcome: String? {
        guard let result, result.scope == .all, let state, issues[.all] == nil else { return nil }
        if result.withdrawn { return state.global?.phase == .withdrawn ? Copy.withdrawn : nil }
        // 接口分组有待核对或重试的事项时，只显示该分组的提示和操作。
        guard state.global?.phase == .restored, issues[.interfaces] == nil else { return nil }
        if currentChoice(.interfaces) != nil { return Copy.paused }
        guard !records.isEmpty, !AIWithdrawal.locallyStopped else { return nil }
        return Copy.restoredAll
    }

    func summary(agreed: Bool) -> String {
        guard let state, issues[.all] == nil else { return Copy.needsCheck }
        switch state.global?.phase {
        case .choosing: return Copy.awaiting
        case .withdrawing, .restoring: return Copy.unfinishedTitle
        default: return agreed ? L("已同意", "Agreed", "同意済み") : Copy.basic
        }
    }

    func review(_ scope: Scope) {
        let previous = currentChoice(scope)
        refresh()
        guard let previous, previous == currentChoice(scope),
              state?[scope]?.phase == .choosing, issues[scope] == nil else {
            issues[scope] = .changed
            return
        }
        sheet = Sheet(choice: previous)
    }

    func validate(_ shown: Sheet) {
        guard sheet?.id == shown.id else { return }
        guard let current = AIWithdrawal.read(), Choice(shown.choice.scope, in: current) == shown.choice else {
            sheet = nil
            issues[shown.choice.scope] = .changed
            return
        }
    }

    func decide(_ shown: Sheet, withdraw: Bool, router: AppRouter) {
        validate(shown)
        guard sheet?.id == shown.id, busy == nil else { return }
        sheet = nil
        perform(.finish(shown.choice, withdraw), scope: shown.choice.scope, router: router)
    }

    func perform(_ action: Action, scope: Scope, router: AppRouter) {
        guard busy == nil, sheet == nil else { return }
        let original = state
        result = nil
        busy = scope
        switch action {
        case .pause:
            AIWithdrawal.hold(scope)
            status = Copy.pausing
        case .finish(_, let withdraw): status = withdraw ? Copy.withdrawing : Copy.restoring
        case .check: status = Copy.checking
        }
        Task {
            // 锁只保护本地核验及发布。在后台执行，列表保留等待状态。
            let outcome: AIWithdrawal.Result = await Task.detached(priority: .userInitiated) {
                switch action {
                case .pause:
                    guard let original else { return .unknown }
                    return AIWithdrawal.pause(scope, expected: original)
                case .finish(let choice, let withdraw):
                    return AIWithdrawal.finish(choice, withdraw: withdraw)
                case .check: return .unknown // 仅由 refresh 读当前状态
                }
            }.value
            // 若授权记录已经移除但回执丢失，仍需在原地址显示“重新核对状态”。
            refresh()
            busy = nil
            if action == .check {
                reconcile(scope, router: router)
                return
            }
            switch outcome {
            case .verified(let verified):
                guard state == verified else { issues[scope] = .unknown(action); return }
                issues[scope] = nil
                if action == .pause, let choice = currentChoice(scope) {
                    if active { sheet = Sheet(choice: choice) }
                } else if case let .finish(_, withdraw) = action {
                    complete(scope, withdrawn: withdraw, router: router)
                }
            case .changed: issues[scope] = .changed
            case .unknown: issues[scope] = .unknown(action)
            case .notSaved:
                if case let .finish(choice, withdraw) = action, choice == currentChoice(scope) {
                    issues[scope] = .incomplete(choice, withdraw)
                } else {
                    issues[scope] = action == .pause ? .unsaved : .unknown(action)
                }
            }
        }
    }

    private func reconcile(_ scope: Scope, router: AppRouter) {
        guard let state else { return }
        if issues[scope] == .unsaved { return }
        if case let .unknown(.finish(choice, withdraw)) = issues[scope] {
            if currentChoice(scope) == choice {
                issues[scope] = .incomplete(choice, withdraw)
                return
            }
            if state[scope]?.id == choice.id, state[scope]?.phase == (withdraw ? .withdrawn : .restored) {
                guard AIWithdrawal.verify(scope, expected: state) else { return }
                complete(scope, withdrawn: withdraw, router: router)
            }
        }
        if case .unknown(.pause) = issues[scope], state[scope]?.phase.paused != true {
            issues[scope] = .unsaved
            return
        }
        issues[scope] = nil
        AIWithdrawal.release(scope)
    }

    private func complete(_ scope: Scope, withdrawn: Bool, router: AppRouter) {
        if scope == .all, withdrawn { router.finishWithdrawal() }
        result = (scope, withdrawn)
        let current = state?[scope]?.id
        Task {
            try? await Task.sleep(nanoseconds: 6_000_000_000)
            if result?.scope == scope, state?[scope]?.id == current { result = nil }
        }
    }
}
