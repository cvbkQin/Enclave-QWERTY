import Foundation

/// 隐私政策同意情况（大陆上架合规，CP1–CP7）：存在 App Group 里，键盘读它决定能不能用 AI。
/// 和 ConsentStore（按接口地址的发送确认）是两层：这里先同意隐私政策，发送前再确认地址。
enum PrivacyConsent {
    /// 隐私政策有实质更新时加 1，所有人重新看一次说明页。
    static let currentVersion = 9

    private static let agreedVersionKey = "privacy.agreedVersion"
    private static let agreedDateKey = "privacy.agreedAt"
    /// 看过哪一版的说明页（同意或选了「仅使用基础功能」都算），比 currentVersion 小就再弹。
    private static let seenVersionKey = "privacy.seenVersion"

    static var agreedVersion: Int { SharedPrivacyLock.field(agreedVersionKey) as? Int ?? 0 }
    static var agreedDate: Date? { SharedStorage.defaults.object(forKey: agreedDateKey) as? Date }

    /// 同意了当前这一版。App Group 不可用时键盘读不到 App 里的选择，只能放行（免费签名的开发版才会这样）。
    static var isAgreed: Bool {
        if !SharedStorage.isShared && Bundle.main.bundlePath.hasSuffix(".appex") { return true }
        // 键盘还没看到主 App 最近一次改动时不算同意，出原有的「先同意」卡，打开 App 后恢复。
        return agreedVersion >= currentVersion && SharedPrivacyLock.history.isCurrent
    }

    // 仅限制 AI。词库和基础功能仍按原政策同意处理。
    static var permitsAI: Bool {
        agreedVersion >= currentVersion && SharedPrivacyLock.history.verification == .ready
    }

    /// 请求发出前留一份。撤回后即使又同意了，也不能把新授权套在旧回调上。
    static var authorizationID: String? {
        SharedPrivacyLock.history.withLock(or: nil) { authorizationIDLocked }
    }

    /// 仅在 history 锁内读。旧版已同意但还没有代号的，第一次撤回前属于同一批。
    static var authorizationIDLocked: String? {
        guard permitsAI else { return nil }
        guard let state = AIWithdrawal.stateLocked, state.block == nil else { return nil }
        return state.generation
    }

    /// 修改发送配置使旧任务失效。两个暂停操作也都会使旧任务失效。
    static func invalidateRequestsLocked() {
        guard var state = AIWithdrawal.stateLocked else { return }
        state.generation = UUID().uuidString
        AIWithdrawal.saveLocked(state)
    }

    /// 打开 App 时要不要整页显示隐私说明。
    static var needsPrompt: Bool {
        SharedStorage.defaults.integer(forKey: seenVersionKey) < currentVersion
    }

    /// 以前看过（同意或选了基础功能）旧版说明，这次是因为政策更新才再弹：说明页顶上显示更新了什么。首次安装为 false。
    static var isUpdate: Bool {
        let seen = SharedStorage.defaults.integer(forKey: seenVersionKey)
        return seen > 0 && seen < currentVersion
    }

    static func agree() {
        SharedPrivacyLock.history.change {
            guard var state = AIWithdrawal.stateLocked, state.global?.phase.paused != true else { return }
            if state.global?.phase == .withdrawn {
                state.global = nil
                state.generation = UUID().uuidString
                guard AIWithdrawal.saveLocked(state) else { return }
            }
            let defaults = SharedStorage.defaults
            defaults.set(currentVersion, forKey: agreedVersionKey)
            defaults.set(Date(), forKey: agreedDateKey)
            defaults.set(currentVersion, forKey: seenVersionKey)
        }
    }

    /// 「仅使用基础功能」：记下看过，不再每次弹；AI 关着。
    static func useBasicOnly() {
        revoke()
        SharedStorage.defaults.set(currentVersion, forKey: seenVersionKey)
    }

    /// 撤回同意：回到基础功能，设置、常用词和接口都留着。
    static func revoke() {
        // 与两端的标记创建、更新互斥。共享容器暂时不可用时，仍优先撤回本地授权。
        SharedPrivacyLock.history.enforce { withdrawLocked() }
    }

    private static func withdrawLocked() {
        removeAgreementLocked()
        var state = AIWithdrawal.stateLocked ?? AIWithdrawal.State()
        state.generation = UUID().uuidString
        state.global = AIWithdrawal.Entry(phase: .withdrawn)
        AIWithdrawal.saveLocked(state)
    }

    static func removeAgreementLocked() {
        let defaults = SharedStorage.defaults
        defaults.removeObject(forKey: agreedVersionKey)
        defaults.removeObject(forKey: agreedDateKey)
        ReplyTyping.clearLocked()
    }

    /// 不知道上次撤回有没有写进去：当作没同意过，打开 App 时重新显示说明页。
    static func resetLocked() {
        withdrawLocked()
        SharedStorage.defaults.removeObject(forKey: seenVersionKey)
    }

    #if DEBUG
    static func resetForTesting() {
        revoke()
        SharedStorage.defaults.removeObject(forKey: seenVersionKey)
    }
    #endif
}
