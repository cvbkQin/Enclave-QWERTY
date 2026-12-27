import Foundation

/// 主 App 上次改授权、地址或词源时被打断，键盘会一直停着等。打开 App 时在这里收尾。
enum PrivacyRecovery {
    /// 返回 AI 授权是否重置过，界面要跟着重新读一次。历史记录、设置和接口都不动。
    @discardableResult
    static func run() -> Bool {
        _ = SharedPrivacyLock.lexicon.recover { CommonWordStore.disableSourcesLocked() }
        return SharedPrivacyLock.history.recover {
            PrivacyConsent.resetLocked()
            ConsentStore.revokeLocked()
            // 在途的旧会话不能写回。
            SessionStore.revokeLocked()
        }
    }
}
