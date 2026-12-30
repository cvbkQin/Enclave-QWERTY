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
        guard let folder = Self.folder else {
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

    /// 从不删除或替换锁的 inode。读者可以只读方式加锁。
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

    // MARK: - 主 App 改动的代号

    /// 撤权、换址、清空等只由主 App 改。每改一次换一个随机代号，先写进容器里的文件，再改偏好，最后把同一个代号写进偏好。
    /// 代号不同说明改动还没到齐。只有受同一把锁保护的写端可以发布代号。
    /// 不看 synchronize() 的返回值：iOS 27.3 真机上值能正常读写，它仍可能返回 false（T147），Apple 也已不建议依赖它。
    /// 文件里只有代号，没有内容、地址或摘要。
    private enum Version { case none, known(String), damaged, unreadable }

    private var versionKey: String { self == .history ? "history.stateVersion" : "commonWords.stateVersion" }
    private var versionFile: URL? { Self.folder?.appendingPathComponent(".\(rawValue).version", isDirectory: false) }
    private var lockFile: URL? { Self.folder?.appendingPathComponent(".\(rawValue).lock", isDirectory: false) }
    private var interruptedFile: URL? { Self.folder?.appendingPathComponent(".\(rawValue).interrupted", isDirectory: false) }
    // 顶层目录不可写，历史目录却仍可写时，旧队列也必须能看到未完成标记。
    private var historyInterruption: URL? {
        Self.folder?.appendingPathComponent("History", isDirectory: true)
            .appendingPathComponent(".history.interrupted", isDirectory: false)
    }
    private var seenVersion: String? { SharedStorage.defaults.object(forKey: versionKey) as? String }
    private static let completionKey = "history.completedVersion"
    // 沿用设备本地的中断条目。普通中断是 UUID，备用暂停只加类型和范围，不含业务数据。
    private static let interruptionAccount = "history.pendingRevocation.v1"
    private static let boundKeys = [
        "privacy.agreedVersion", "privacy.authorizationID", "consent.endpoint", "consent.endpoints",
        "history.generation", "history.deletedIDs"
    ]
    private static let checkedKeys = [
        "privacy.agreedVersion", "privacy.authorizationID", "consent.endpoint", "consent.endpoints",
        "history.generation", "history.deletedIDs", "history.enabled", "settings.v1"
    ]

    /// 键盘可能没有共享容器的写权限，也可能看不到主 App 刚写的偏好，不能替主 App 换代号。
    static let isKeyboard = Bundle.main.bundlePath.hasSuffix(".appex")

    private static var folder: URL? {
        guard let id = SharedStorage.appGroupID else { return nil }
        return FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: id)
    }

    /// 只有文件确实不存在才算没换过代号。没权限、还没解锁读不了，不能当成没有。
    private func readVersion(_ url: URL?, emptyIsLegacy: Bool = false) -> Version {
        guard let file = url else { return .unreadable }
        do {
            let data = try Data(contentsOf: file)
            if emptyIsLegacy && data.isEmpty { return .none }
            guard let text = String(data: data, encoding: .utf8), UUID(uuidString: text) != nil else { return .damaged }
            return .known(text)
        } catch CocoaError.fileReadNoSuchFile {
            return .none
        } catch {
            return .unreadable
        }
    }

    /// 旧锁为空。父目录不可写时原锁文件本身仍可能可写，非空后以它为准。
    /// 未能读出有效版本时不能再退回可能已经过期的 .version。
    private var storedVersion: Version {
        guard self == .history else { return readVersion(versionFile) }
        switch readVersion(lockFile, emptyIsLegacy: true) {
        case .none: return readVersion(versionFile)
        case let state: return state
        }
    }

    enum PauseScope: String, Sendable { case all, interfaces }
    enum Verification: Equatable {
        case ready, paused(PauseScope, String), unavailable
    }

    // 共享读取沿用原本就要核对的本机条目。只有完整的专用暂停可保留非 AI 功能。
    private var interruption: Verification {
        guard self == .history else { return .ready }
        guard case .none = readVersion(interruptedFile), case .none = readVersion(historyInterruption) else {
            return .unavailable
        }
        let marker = Keychain.localItem(Self.interruptionAccount)
        guard marker.readable else { return .unavailable }
        guard let value = marker.value else { return .ready }
        let parts = value.split(separator: ":", omittingEmptySubsequences: false)
        guard parts.count == 3, parts[0] == "ai-pause-v1", let scope = PauseScope(rawValue: String(parts[1])),
              UUID(uuidString: String(parts[2])) != nil else { return .unavailable }
        return .paused(scope, value)
    }

    // 主文件和预留的锁文件都不能写时，旧值无法证明没有发生撤回。
    // 任一可写即可，保留已有只读锁、只有目录暂时只读两种正常路径。
    private var canPublish: Bool {
        guard let folder = Self.folder, let lockFile else { return false }
        return access(folder.path, W_OK) == 0 || access(lockFile.path, W_OK) == 0
    }

    private func paired(_ version: String) -> Bool {
        (seenVersion == "v2:" + version || seenVersion == "v3:" + version)
            && SharedStorage.defaults.object(forKey: Self.completionKey) as? String == version
    }

    /// 旧版值可直接读。新版把随机代号和原值作为同一个偏好项保存，撤回时也留下带代号的空值。
    /// 不额外复制地址、删除列表或保存其摘要。外层锁负责检查整批的代号。
    static func field(_ key: String) -> Any? {
        let raw = SharedStorage.defaults.object(forKey: key)
        guard let pair = raw as? [String: Any], pair["stamp"] is String else { return raw }
        return pair["value"]
    }

    private func bind(_ version: String) {
        for key in Self.boundKeys {
            let raw = SharedStorage.defaults.object(forKey: key)
            if (raw as? [String: Any])?["stamp"] as? String == version { continue }
            var pair: [String: Any] = ["stamp": version]
            pair["value"] = Self.field(key)
            SharedStorage.defaults.set(pair, forKey: key)
        }
    }

    private func bound(_ version: String) -> Bool {
        Self.boundKeys.allSatisfy { key in
            (SharedStorage.defaults.object(forKey: key) as? [String: Any])?["stamp"] as? String == version
        }
    }

    // 旧版只有一份代号。新提交将完成标记放在业务更新之后，读到单独的新代号不能继续。
    // 同时核对指定套件中一次取得的关键值和将实际使用的值，不靠 synchronize 的返回码。
    private func matches(_ version: String) -> Bool {
        guard let seen = seenVersion else { return false }
        if seen == version { return self == .lexicon || SharedStorage.defaults.object(forKey: Self.completionKey) == nil }
        guard self == .history, paired(version), let id = SharedStorage.appGroupID else { return false }
        let stamped = seen == "v3:" + version
        if stamped && !bound(version) { return false }
        // 指定域暂缺时，仅新版各业务项本身都带着本次代号才能独立证明归属。
        guard let values = SharedStorage.defaults.persistentDomain(forName: id) else { return stamped }
        guard values[versionKey] as? String == seen, values[Self.completionKey] as? String == version else { return false }
        return Self.checkedKeys.allSatisfy { key in
            values[key] as? NSObject == SharedStorage.defaults.object(forKey: key) as? NSObject
        }
    }

    private func complete(_ version: String) {
        if self == .history {
            bind(version)
            guard bound(version) else { return }
            SharedStorage.defaults.set("v3:" + version, forKey: versionKey)
            SharedStorage.defaults.synchronize()
            SharedStorage.defaults.set(version, forKey: Self.completionKey)
        } else {
            SharedStorage.defaults.set(version, forKey: versionKey)
        }
    }

    /// 从没换过代号的旧安装，两边都没有，照常使用。
    var verification: Verification {
        guard SharedStorage.isShared else { return .ready }
        let status = interruption
        guard status != .unavailable else { return .unavailable }
        switch storedVersion {
        case .none:
            guard seenVersion == nil && (self != .history || SharedStorage.defaults.object(forKey: Self.completionKey) == nil)
                else { return .unavailable }
        case .known(let version): guard matches(version) else { return .unavailable }
        case .damaged, .unreadable: return .unavailable
        }
        return status
    }

    var isCurrent: Bool { verification != .unavailable }

    /// 看到主 App 最近一次改动以后读到的代号，从没换过是空的。看不到、拿不到锁时是 nil，不能继续。
    func mark() -> String? {
        withLock(or: nil) { currentMark }
    }

    /// 记下 mark 以后主 App 有没有又改过：没改过就在同一把锁里做最后的核对。改过、看不到最新改动或拿不到锁时是 nil。
    func ifUnchanged(since mark: String, _ body: () -> Bool) -> Bool? {
        withLock(or: nil) { currentMark == mark ? body() : nil }
    }

    /// 只在 withLock 里读：两边代号一致，读偏好里的就行。
    private var currentMark: String { SharedStorage.isShared ? seenVersion ?? "" : "" }

    /// 锁已持有。只原位写固定长度随机版本，绝不在旧版本可用时截空锁。
    /// 写入不完整或未能读回时绝不开始删除。
    private func publishInLock(_ version: String) -> Bool {
        guard let path = lockFile?.path else { return false }
        let fd = open(path, O_RDWR | O_CLOEXEC | O_NOFOLLOW | O_NONBLOCK)
        guard fd >= 0 else { return false }
        defer { close(fd) }
        var info = stat()
        guard fstat(fd, &info) == 0, info.st_mode & S_IFMT == S_IFREG else { return false }
        let bytes = Array(version.utf8)
        let count = bytes.withUnsafeBytes { pwrite(fd, $0.baseAddress, $0.count, 0) }
        guard count == bytes.count, ftruncate(fd, off_t(count)) == 0, fsync(fd) == 0,
              case .known(version) = storedVersion else { return false }
        return true
    }

    private func publish(_ version: String) -> Bool {
        guard let file = versionFile else { return false }
        if self == .history {
            guard case .none = readVersion(lockFile, emptyIsLegacy: true) else { return publishInLock(version) }
        }
        do {
            try Data(version.utf8).write(to: file, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
            if self == .lexicon { return true }
            guard case .known(version) = storedVersion else { return false }
            return true
        } catch {
            // 词源沿用原发布逻辑，独立于 AI 的版本和锁内后备标记。
            if self == .lexicon {
                try? FileManager.default.removeItem(at: file)
                return true
            }
            if publishInLock(version) { return true }
            #if ENCLAVE_AI_TRACE
            if self == .history { AITrace.versionUnsaved.emit() }
            #endif
            return false
        }
    }

    // 99207 仅读 .version。目录只读时必须在同一文件锁内更新已有版本文件，
    // 不能只改锁内后备代号就宣告暂停或删除成功。
    private func publishFenced(_ version: String) -> Bool {
        guard let file = versionFile else { return false }
        do {
            try Data(version.utf8).write(to: file, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
        } catch {
            let fd = open(file.path, O_RDWR | O_CLOEXEC | O_NOFOLLOW | O_NONBLOCK)
            guard fd >= 0 else { return false }
            defer { close(fd) }
            var info = stat()
            let bytes = Array(version.utf8)
            guard fstat(fd, &info) == 0, info.st_mode & S_IFMT == S_IFREG,
                  bytes.withUnsafeBytes({ pwrite(fd, $0.baseAddress, $0.count, 0) }) == bytes.count,
                  ftruncate(fd, off_t(bytes.count)) == 0, fsync(fd) == 0 else { return false }
        }
        guard case .known(version) = readVersion(file) else { return false }
        if case .none = readVersion(lockFile, emptyIsLegacy: true) { return true }
        return publishInLock(version)
    }

    enum Publication { case published, failed, changed, unknown }

    /// 先在旧版本上验证，再发布读者屏障，最后修改授权。未发布时不执行写入。
    func decide(_ scope: PauseScope, pausing: Bool, _ prepare: () -> (() -> Bool)?) -> Publication {
        guard self == .history, !Self.isKeyboard, SharedStorage.isShared else { return .failed }
        return withFileLock(or: .unknown) {
            SharedStorage.defaults.synchronize()
            let initial = verification
            guard initial != .unavailable else { return .unknown }
            guard let commit = prepare() else { return .changed }
            // 选择已核对，主记录已是本轮暂停。只在完成同一范围时解除备用保护，
            // 即使后续写入失败，主记录仍是暂停。不能清理其他范围或常规中断。
            if !pausing, case .paused(let held, _) = initial, held == scope {
                guard interruption == initial else { return .unknown }
                Keychain.removeLocalItem(Self.interruptionAccount)
                guard interruption == .ready else { return .unknown }
            }
            let version = UUID().uuidString
            if !publishFenced(version) {
                // 首次发布明确没写成才走后备。持锁挡住其他交付，最多重试这次暂停一次。
                guard pausing, verification == initial else { return isCurrent ? .failed : .unknown }
                if initial == .ready {
                    let value = "ai-pause-v1:\(scope.rawValue):\(version)"
                    let written = Keychain.setLocalItem(value, for: Self.interruptionAccount)
                    let observed = interruption
                    guard observed == .paused(scope, value) || (!written && observed == .ready) else { return .unknown }
                }
                guard publishFenced(version) else { return isCurrent ? .failed : .unknown }
            }
            guard commit() else { return .unknown }
            complete(version)
            SharedStorage.defaults.synchronize()
            return matches(version) && isCurrent ? .published : .unknown
        }
    }

    func withLock<T>(or fallback: T, _ body: () -> T) -> T {
        withVerification(or: fallback) { _ in body() }
    }

    func withVerification<T>(or fallback: T, _ body: (Verification) -> T) -> T {
        withFileLock(or: fallback) {
            guard SharedStorage.isShared else { return body(.ready) }
            let synced = SharedStorage.defaults.synchronize()
            #if ENCLAVE_AI_TRACE
            if !synced, self == .history { AITrace.syncFailed.emit() }
            #endif
            // 文件能否更新只在实际拿到锁后判定。尚未创建锁不等于用户撤回同意。
            let status = verification
            guard status != .unavailable, self != .history || canPublish else {
                #if ENCLAVE_AI_TRACE
                if self == .history { AITrace.mismatch.emit() }
                #endif
                return fallback
            }
            #if ENCLAVE_AI_TRACE
            if !synced, self == .history { AITrace.verified.emit() }
            #endif
            defer { SharedStorage.defaults.synchronize() }
            return body(status)
        }
    }

    func withLock(_ body: () -> Void) {
        withLock(or: (), body)
    }

    /// 改授权、地址、开关或删除记录。主 App 改完换代号，正在用旧值的键盘会停下，等看到新值再继续。
    /// 键盘里点的同意只在看到的是最新状态时才写。返回是否已执行。
    @discardableResult
    func change(fenceLegacy: Bool = false, granting: Bool = false, _ body: () -> Void) -> Bool {
        if Self.isKeyboard {
            return withVerification(or: false) { status in
                guard !granting || status == .ready else { return false }
                let stamp = seenVersion
                body()
                if self == .history, let stamp, stamp.hasPrefix("v3:") {
                    bind(String(stamp.dropFirst(3)))
                }
                return true
            }
        }
        return withFileLock(or: false) {
            guard SharedStorage.isShared else { body(); return true }
            SharedStorage.defaults.synchronize()
            // 上次的改动没写完整：这次照样执行，但留给 recover 处理，不能就此当成都写好了。
            let status = verification
            guard !granting || status == .ready else { return false }
            let intact = status != .unavailable
            let version = UUID().uuidString
            guard (fenceLegacy ? publishFenced(version) : publish(version)) else { return false }
            body()
            if intact { complete(version) }
            SharedStorage.defaults.synchronize()
            return true
        }
    }

    /// 拿不到锁时不能并发改锁内版本。先留下独立的未完成标志，只允许主 App 恢复时清掉。
    func enforce(_ body: () -> Void) {
        guard !change(body), !Self.isKeyboard else { return }
        if self == .history, SharedStorage.isShared {
            let pending = UUID().uuidString
            let published = interruptedFile.flatMap { file in
                try? Data(pending.utf8).write(to: file, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
            } != nil
            if !published, !Keychain.setLocalItem(pending, for: Self.interruptionAccount),
               let file = historyInterruption {
                try? Data(pending.utf8).write(to: file, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
            }
            // 独立通道也失效时，至少不能让写端下次见到旧版本一致就直接跳过恢复。
            SharedStorage.defaults.set("pending:" + pending, forKey: versionKey)
            SharedStorage.defaults.synchronize()
        }
        body()
    }

    /// 主 App 打开和回到前台时调。上次改动中途被打断，就不知道撤回有没有写进去：按已撤回处理，由用户重新同意。
    /// 只是代号文件不见了（偏好还在）时补一份，不动授权。返回是否重置过。
    func recover(_ reset: () -> Void) -> Bool {
        guard SharedStorage.isShared, !Self.isKeyboard else { return false }
        return withFileLock(or: false) {
            SharedStorage.defaults.synchronize()
            guard !isCurrent else { return false }
            let lost: Bool
            let marker = self == .history ? Keychain.localItem(Self.interruptionAccount) : (value: nil, readable: true)
            guard marker.readable else { return false }
            if self == .history {
                if case .unreadable = readVersion(interruptedFile) { return false }
                if case .unreadable = readVersion(historyInterruption) { return false }
            }
            let wasInterrupted = interruption == .unavailable || seenVersion?.hasPrefix("pending:") == true
            switch storedVersion {
            case .unreadable: return false
            case .none: lost = wasInterrupted
            case .known(let saved):
                // 配对已完成、仅套件一时不可读或有分歧，等下次重读，不重置用户授权。
                if self == .history && !wasInterrupted && paired(saved) { return false }
                lost = true
            case .damaged: lost = true
            }
            // 开机后还没解锁时偏好整个读不到，这时不能判断。
            if lost, SharedStorage.defaults.object(forKey: versionKey) == nil,
               SharedStorage.defaults.object(forKey: "settings.v1") == nil { return false }
            let version = UUID().uuidString
            guard publish(version) else { return false }
            if lost { reset() }
            complete(version)
            SharedStorage.defaults.synchronize()
            if wasInterrupted, matches(version) {
                if let file = interruptedFile { try? FileManager.default.removeItem(at: file) }
                if let file = historyInterruption { try? FileManager.default.removeItem(at: file) }
                if let pending = marker.value, Keychain.localItem(Self.interruptionAccount).value == pending {
                    Keychain.removeLocalItem(Self.interruptionAccount)
                }
            }
            return lost
        }
    }
}
