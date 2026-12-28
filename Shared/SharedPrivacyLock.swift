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

    // MARK: - 主 App 改动的代号

    /// 撤权、换址、清空等只由主 App 改。每改一次换一个随机代号，先写进容器里的文件，再改偏好，最后把同一个代号写进偏好。
    /// 键盘读到两边一致，就说明已经看到主 App 最近一次改动的全部内容；不一致就是还在用旧值，不能继续。
    /// 不看 synchronize() 的返回值：iOS 27.3 真机上值能正常读写，它仍可能返回 false（T147），Apple 也已不建议依赖它。
    /// 文件里只有代号，没有内容、地址或摘要。
    private enum Version { case none, known(String), damaged, unreadable }

    /// 从没换过代号的手机，主 App 打开时先留一个首次记号：容器里一个空文件，偏好里写 first。第一次换代号时删掉这个文件。
    /// 这样第一次改动时代号写不成，键盘又还读着旧值，也看得出已经改过（#344 审查 P2-2）。
    /// 记号没写成、键盘还没看到偏好里的 first，都照从没换过处理，不能因此拦下没改过设置的人。
    private static let first = "first"
    private var firstFile: URL? { Self.folder?.appendingPathComponent(".\(rawValue).first", isDirectory: false) }
    private var hasFirstFile: Bool { firstFile.map { FileManager.default.fileExists(atPath: $0.path) } ?? false }

    private var versionKey: String { self == .history ? "history.stateVersion" : "commonWords.stateVersion" }
    private var versionFile: URL? { Self.folder?.appendingPathComponent(".\(rawValue).version", isDirectory: false) }
    private var seenVersion: String? { SharedStorage.defaults.object(forKey: versionKey) as? String }

    /// 键盘可能没有共享容器的写权限，也可能看不到主 App 刚写的偏好，不能替主 App 换代号。
    static let isKeyboard = Bundle.main.bundlePath.hasSuffix(".appex")

    private static var folder: URL? {
        guard let id = SharedStorage.appGroupID else { return nil }
        return FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: id)
    }

    /// 只有文件确实不存在才算没换过代号。没权限、还没解锁读不了，不能当成没有。
    private var storedVersion: Version {
        guard let file = versionFile else { return .unreadable }
        do {
            let data = try Data(contentsOf: file)
            guard let text = String(data: data, encoding: .utf8), UUID(uuidString: text) != nil else { return .damaged }
            return .known(text)
        } catch CocoaError.fileReadNoSuchFile {
            return .none
        } catch {
            return .unreadable
        }
    }

    /// 从没换过代号的安装，两边都没有，或者只有首次记号，照常使用。
    var isCurrent: Bool {
        guard SharedStorage.isShared else { return true }
        switch storedVersion {
        case .none: return seenVersion == nil || (seenVersion == Self.first && hasFirstFile)
        case .known(let version): return seenVersion == version
        case .damaged, .unreadable: return false
        }
    }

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

    private func publish(_ version: String) {
        guard let file = versionFile else { return }
        // 写成没写成都不再是首次。放在最后删：中途被打断时，recover 看得到新代号，会按没写完处理。
        defer { if let firstFile { try? FileManager.default.removeItem(at: firstFile) } }
        do {
            try Data(version.utf8).write(to: file, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
        } catch {
            #if ENCLAVE_AI_TRACE
            if self == .history { AITrace.versionUnsaved.emit() }
            #endif
            // 写不进新代号时让旧代号失效。偏好里有代号而文件没有，键盘同样会停下。
            try? FileManager.default.removeItem(at: file)
        }
    }

    func withLock<T>(or fallback: T, _ body: () -> T) -> T {
        withFileLock(or: fallback) {
            guard SharedStorage.isShared else { return body() }
            let synced = SharedStorage.defaults.synchronize()
            #if ENCLAVE_AI_TRACE
            if !synced, self == .history { AITrace.syncFailed.emit() }
            #endif
            guard isCurrent else {
                #if ENCLAVE_AI_TRACE
                if self == .history { AITrace.mismatch.emit() }
                #endif
                return fallback
            }
            #if ENCLAVE_AI_TRACE
            if !synced, self == .history { AITrace.verified.emit() }
            #endif
            defer { SharedStorage.defaults.synchronize() }
            return body()
        }
    }

    func withLock(_ body: () -> Void) {
        withLock(or: (), body)
    }

    /// 改授权、地址、开关或删除记录。主 App 改完换代号，正在用旧值的键盘会停下，等看到新值再继续。
    /// 键盘里点的同意只在看到的是最新状态时才写。返回是否已执行。
    @discardableResult
    func change(_ body: () -> Void) -> Bool {
        if Self.isKeyboard {
            return withLock(or: false) { body(); return true }
        }
        return withFileLock(or: false) {
            guard SharedStorage.isShared else { body(); return true }
            replaceVersion(around: body)
            return true
        }
    }

    private func replaceVersion(around body: () -> Void) {
        SharedStorage.defaults.synchronize()
        // 上次的改动没写完整：这次照样执行，但留给 recover 处理，不能就此当成都写好了。
        let intact = isCurrent
        let version = UUID().uuidString
        publish(version)
        body()
        if intact { SharedStorage.defaults.set(version, forKey: versionKey) }
        SharedStorage.defaults.synchronize()
    }

    /// 撤回、关闭这类收紧的改动，拿不到锁也要生效。同样先换代号，还在用旧值的键盘才会停下。
    func enforce(_ body: () -> Void) {
        if !change(body), !Self.isKeyboard { replaceVersion(around: body) }
    }

    /// 主 App 打开和回到前台时调。上次改动中途被打断，就不知道撤回有没有写进去：按已撤回处理，由用户重新同意。
    /// 只是代号文件不见了（偏好还在）时补一份，不动授权。从没换过代号的，留一个首次记号。返回是否重置过。
    func recover(_ reset: () -> Void) -> Bool {
        guard SharedStorage.isShared, !Self.isKeyboard else { return false }
        return withFileLock(or: false) {
            SharedStorage.defaults.synchronize()
            guard !isCurrent else {
                leaveFirst()
                return false
            }
            let lost: Bool
            switch storedVersion {
            case .unreadable: return false
            case .none: lost = false
            case .known, .damaged: lost = true
            }
            // 开机后还没解锁时偏好整个读不到，这时不能判断。
            if lost, SharedStorage.defaults.object(forKey: versionKey) == nil,
               SharedStorage.defaults.object(forKey: "settings.v1") == nil { return false }
            let version = UUID().uuidString
            publish(version)
            if lost { reset() }
            SharedStorage.defaults.set(version, forKey: versionKey)
            SharedStorage.defaults.synchronize()
            return lost
        }
    }

    /// 先有文件再写偏好。文件写不成就什么都不留，和以前一样照常使用。
    private func leaveFirst() {
        guard seenVersion == nil, case .none = storedVersion, let firstFile else { return }
        do {
            try Data().write(to: firstFile, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
        } catch { return }
        SharedStorage.defaults.set(Self.first, forKey: versionKey)
        SharedStorage.defaults.synchronize()
    }
}
