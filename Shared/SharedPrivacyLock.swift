import Foundation
import Darwin

/// 主 App 与键盘在同一临界区内读取授权、检查旧写入和更新对应数据。
/// 两类存储互不阻塞。同一把锁不可重入，锁内不等待其他队列。
enum SharedPrivacyLock: String {
    case history, lexicon

    private static let historyLock = NSLock()
    private static let lexiconLock = NSLock()

    func withLock<T>(or fallback: T, _ body: () -> T) -> T {
        let local = self == .history ? Self.historyLock : Self.lexiconLock
        local.lock()
        defer { local.unlock() }
        // 没有共享容器时，两端各用自己的 defaults。
        guard SharedStorage.isShared else { return body() }
        guard let id = SharedStorage.appGroupID,
              let folder = FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: id) else { return fallback }
        // 锁住不替换的独立文件，历史 JSON 本身会原子替换或删除。
        let file = folder.appendingPathComponent(".\(rawValue).lock")
        let fd = open(file.path, O_CREAT | O_RDWR | O_CLOEXEC, S_IRUSR | S_IWUSR)
        guard fd >= 0 else { return fallback }
        defer { close(fd) }
        while flock(fd, LOCK_EX) != 0 {
            if errno != EINTR { return fallback }
        }
        defer { flock(fd, LOCK_UN) }
        // 切进另一进程的临界区时刷新共享偏好，交出锁前提交这一次变更。
        guard SharedStorage.defaults.synchronize() else { return fallback }
        defer { SharedStorage.defaults.synchronize() }
        return body()
    }

    func withLock(_ body: () -> Void) {
        withLock(or: (), body)
    }
}
