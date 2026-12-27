import Foundation
import Darwin

/// 主 App 与键盘在同一临界区内读取授权、检查旧写入和更新对应数据。
/// 两类存储互不阻塞。同一把锁不可重入，锁内不等待其他队列。
enum SharedPrivacyLock: String {
    case history, lexicon

    private static let historyLock = NSLock()
    private static let lexiconLock = NSLock()

    /// 历史列表只读原子替换的 JSON，不需要偏好写盘成功。涉及授权或写入时仍用 withLock。
    func withFileLock<T>(or fallback: T, _ body: () -> T) -> T {
        let local = self == .history ? Self.historyLock : Self.lexiconLock
        local.lock()
        defer { local.unlock() }
        // 没有共享容器时，两端各用自己的 defaults。
        guard SharedStorage.isShared else {
            #if ENCLAVE_AI_TRACE
            if self == .history { AITrace.localOnly.emit() }
            #endif
            return body()
        }
        guard let id = SharedStorage.appGroupID,
              let folder = FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: id) else {
            #if ENCLAVE_AI_TRACE
            if self == .history { AITrace.containerMissing.emit() }
            #endif
            return fallback
        }
        // 锁住不替换的独立文件，历史 JSON 本身会原子替换或删除。
        let file = folder.appendingPathComponent(".\(rawValue).lock", isDirectory: false)
        let fd = openLock(file.path)
        guard fd >= 0 else { return fallback }
        defer { close(fd) }
        var info = stat()
        guard fstat(fd, &info) == 0 else {
            #if ENCLAVE_AI_TRACE
            if self == .history { AITrace.Fault.stat.emit() }
            #endif
            return fallback
        }
        guard info.st_mode & S_IFMT == S_IFREG else {
            #if ENCLAVE_AI_TRACE
            if self == .history { AITrace.invalidFile.emit() }
            #endif
            return fallback
        }
        while flock(fd, LOCK_EX) != 0 {
            if errno != EINTR {
                #if ENCLAVE_AI_TRACE
                if self == .history { AITrace.Fault.flock.emit() }
                #endif
                return fallback
            }
        }
        defer { flock(fd, LOCK_UN) }
        #if ENCLAVE_AI_TRACE
        if self == .history { AITrace.locked.emit() }
        #endif
        return body()
    }

    /// flock 锁的是文件本身，不改锁文件内容。已有文件不要求写权限，不删除或更换旧锁。
    private func openLock(_ path: String) -> Int32 {
        let flags = O_CLOEXEC | O_NOFOLLOW | O_NONBLOCK
        var fd: Int32
        repeat {
            fd = open(path, O_RDWR | O_CREAT | flags, S_IRUSR | S_IWUSR)
        } while fd < 0 && errno == EINTR
        #if ENCLAVE_AI_TRACE
        if fd < 0, self == .history { AITrace.Fault.open.emit() }
        #endif
        if fd < 0, errno == EACCES || errno == EPERM || errno == EROFS {
            repeat { fd = open(path, O_RDONLY | flags) } while fd < 0 && errno == EINTR
            #if ENCLAVE_AI_TRACE
            if fd < 0, self == .history { AITrace.Fault.openReadOnly.emit() }
            #endif
        }
        return fd
    }

    /// 共享偏好整体同步失败时，只为历史会话复核实际 App Group 域。不能以旧缓存放行，
    /// 也不能把另一个进程撤权、清空、单删或保存的新结果当成本次会话。
    private enum Refresh { case synchronized, unavailable, mismatch }

    private func refreshDefaults() -> Refresh {
        let defaults = SharedStorage.defaults
        if defaults.synchronize() { return .synchronized }
        #if ENCLAVE_AI_TRACE
        if self == .history { AITrace.syncFailed.emit() }
        #endif
        guard self == .history, let id = SharedStorage.appGroupID,
              let domain = defaults.refreshedGroupDomain(id) else {
            #if ENCLAVE_AI_TRACE
            if self == .history { AITrace.unverified.emit() }
            #endif
            return .unavailable
        }
        // 两边的键都要查，撤销后共享域不再有的键也要发现。覆盖按服务商和按日期生成的键。
        let cached = defaults.dictionaryRepresentation()
        for key in Set(domain.keys).union(cached.keys) where Self.protectedKey(key) {
            if domain[key] as? NSObject != cached[key] as? NSObject {
                #if ENCLAVE_AI_TRACE
                AITrace.mismatch.emit()
                #endif
                return .mismatch
            }
        }
        #if ENCLAVE_AI_TRACE
        AITrace.verified.emit()
        #endif
        return .synchronized
    }

    static func protectedKey(_ key: String) -> Bool {
        let prefixes = ["privacy.", "consent.", "webSearch.consented", "aiAccess.", "builtin.",
                        "sync.key", "settings.v1", "history.", "session.", "replyTyping."]
        return prefixes.contains(where: key.hasPrefix)
    }

    func withLock<T>(or fallback: T, _ body: () -> T) -> T {
        withFileLock(or: fallback) {
            guard SharedStorage.isShared else { return body() }
            let synced = refreshDefaults()
            guard synced != .mismatch else { return fallback }
            if self == .history {
                return SharedStorage.defaults.checkedHistory(synced: synced == .synchronized, or: fallback) {
                    defer { _ = refreshDefaults() }
                    return body()
                }
            }
            guard synced == .synchronized else { return fallback }
            defer { _ = refreshDefaults() }
            return body()
        }
    }

    func withLock(_ body: () -> Void) {
        withLock(or: (), body)
    }
}

private extension UserDefaults {
    /// 同一临界区内只重试一次。不能用标准偏好或跨域搜索的结果代替指定套件。
    func refreshedGroupDomain(_ id: String) -> [String: Any]? {
        guard self !== UserDefaults.standard, CFPreferencesAppSynchronize(id as CFString) else { return nil }
        return persistentDomain(forName: id)
    }
}
