import Foundation

/// 只在 history 文件锁内使用。UUID 用来标明写入的先后，不能证明授权。
/// 允许继续的依据是指定域同步成功，且读回值、套件和将要使用的值逐项一致。
private final class HistoryCheck {
    struct Record: Codable {
        let version: UUID
        let complete: Bool
    }

    static let key = "history.checkVersion"
    private let store: UserDefaults
    private let id: String
    private let url: URL
    private var expected: [String: Any] = [:]
    private var writing: UUID?
    private var failed = false

    // 仅进程内、仅在原锁内比较 StoreKit 的重复回调。不能作为读取授权的依据。
    private static let storeKeys = ["aiAccess.storeEnvironment", "aiAccess.unlocked", "aiAccess.trialStartedAt"]
    private static var lastStoreState: (version: UUID, values: [String: Any])?

    private func rememberStoreState(_ version: UUID, _ values: [String: Any]) {
        Self.lastStoreState = (version, values.filter { Self.storeKeys.contains($0.key) })
    }

    func repeatedRefresh(_ value: Any?, key: String) -> Bool {
        guard Self.storeKeys.contains(key), let previous = Self.lastStoreState,
              let record = try? read(), record.complete, record.version == previous.version else { return false }
        return previous.values[key] as? NSObject == value as? NSObject
    }

    init(_ store: UserDefaults, id: String, folder: URL) {
        self.store = store
        self.id = id
        self.url = folder.appendingPathComponent(".history.check")
    }

    // 只有确实不存在才算旧版。损坏、保护中、无权限不能按首次打开处理。
    func read() throws -> Record? {
        do { return try JSONDecoder().decode(Record.self, from: Data(contentsOf: url)) }
        catch CocoaError.fileReadNoSuchFile { return nil }
    }

    private func publish(_ version: UUID, complete: Bool) throws {
        let data = try JSONEncoder().encode(Record(version: version, complete: complete))
        try data.write(to: url, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
        var local = url
        var attributes = URLResourceValues()
        attributes.isExcludedFromBackup = true
        try local.setResourceValues(attributes)
    }

    // 只在内存里比较。保留动态的服务商授权、内置额度和会话等所有关键键。
    private func state(_ domain: [String: Any]) -> [String: Any] {
        domain.filter { key, _ in SharedPrivacyLock.protectedKey(key) }
    }

    // NSUserDefaults.h 的 suite 写入 current user / any host。不能换成 current host：
    // 那个域可能同步成功却拿不到本套件。失败、空域或不支持时都不能凭缓存放行。
    private func synchronizedState() -> [String: Any]? {
        guard store !== UserDefaults.standard,
              CFPreferencesSynchronize(id as CFString, kCFPreferencesCurrentUser, kCFPreferencesAnyHost),
              let exact = CFPreferencesCopyMultiple(nil, id as CFString, kCFPreferencesCurrentUser,
                                                    kCFPreferencesAnyHost) as? [String: Any],
              let persisted = store.persistentDomain(forName: id) else { return nil }
        let values = state(exact)
        guard (values as NSDictionary).isEqual(to: state(persisted)),
              (values as NSDictionary).isEqual(to: state(store.dictionaryRepresentation())) else { return nil }
        return values
    }

    /// 仅主 App。写入端先核实所有改动，最后才把随机版本发到指定域。
    /// 若在那之后被中断，可以在精确域重新核实后补上完成位。只有旧版本时不能推断写入意图。
    func prepare(needed: Bool) throws {
        if let record = try read() {
            if !record.complete, let values = synchronizedState(),
               values[Self.key] as? String == record.version.uuidString {
                try publish(record.version, complete: true)
            }
            return
        }
        // 正常同步的既有安装无需启用补救路径，避免额外依赖。
        guard needed, let original = synchronizedState(), original[Self.key] == nil else { return }
        let version = UUID()
        try publish(version, complete: false)
        expected = original
        expected[Self.key] = version.uuidString
        store.set(version.uuidString, forKey: Self.key)
        guard matchesExpected() else { return }
        try publish(version, complete: true)
    }

    func invalidate() {
        // 无法确认原状态时，撤回仍须生效。这一代绝不发布到偏好域。
        try? publish(UUID(), complete: false)
    }

    /// 尚未启用核验或上一次已中断时，启动刷新、键盘布局仍可写入。
    /// 它们既不能初始化版本，也不能替换撤回、清空等留下的未完成位。
    func permitsRoutineWrite() -> Bool {
        do {
            if let record = try read() { return !record.complete }
            return store.object(forKey: Self.key) == nil
        } catch { return false }
    }

    private func matchesExpected() -> Bool {
        guard let values = synchronizedState() else { return false }
        // 购买时间展示、提醒、旧版清理等可独立更新。仍校验实际域与有效值，
        // 但这些键不决定发送权限或会话，不能把旁路更新判成当前事务丢失。
        let advisory = Set(["aiAccess.purchaseDate", "aiAccess.devDefaulted", "aiAccess.reminderDay",
                            "sync.keyPendingSince", "replyTyping.keyChecked"])
        for key in Set(values.keys).union(expected.keys) where !advisory.contains(key) {
            if values[key] as? NSObject != expected[key] as? NSObject { return false }
        }
        return true
    }

    // 一次同步调用内的写入意图。锁内方法会互相调用，不重复取得 flock。
    private static let context = "Enclave.history.change"
    static var current: HistoryCheck? { Thread.current.threadDictionary[context] as? HistoryCheck }

    func perform<T>(_ record: Record, or fallback: T, _ body: () -> T) -> T {
        guard record.complete, let values = synchronizedState(),
              values[Self.key] as? String == record.version.uuidString else { return fallback }
        rememberStoreState(record.version, values)
        expected = values
        Thread.current.threadDictionary[Self.context] = self
        defer { Thread.current.threadDictionary.removeObject(forKey: Self.context) }
        let result = body()
        guard !failed else { return fallback }
        guard let version = writing else { return result }
        // 分两次提交。先核对业务值与写入意图，再发布新代号，最后才能写完成。
        guard matchesExpected() else { return fallback }
        expected[Self.key] = version.uuidString
        store.set(version.uuidString, forKey: Self.key)
        guard matchesExpected() else { return fallback }
        do { try publish(version, complete: true) } catch { return fallback }
        rememberStoreState(version, expected)
        return result
    }

    func begin() -> Bool {
        guard !failed else { return false }
        if writing == nil {
            let version = UUID()
            do { try publish(version, complete: false) }
            catch { failed = true; return false }
            writing = version
        }
        return true
    }

    func set(_ value: Any?, key: String) {
        guard begin() else { return }
        expected[key] = value
        store.set(value, forKey: key)
    }
}

extension UserDefaults {
    private var historyCheck: HistoryCheck? {
        guard self !== UserDefaults.standard, SharedStorage.isShared, let id = SharedStorage.appGroupID,
              let folder = FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: id) else { return nil }
        return HistoryCheck(self, id: id, folder: folder)
    }

    func prepareHistoryCheck() {
        guard SharedStorage.isShared else { return }
        SharedPrivacyLock.history.withFileLock(or: ()) {
            let defaults = self
            try? historyCheck?.prepare(needed: !defaults.synchronize())
        }
    }

    func checkedHistory<T>(synced: Bool, or fallback: T, _ body: () -> T) -> T {
        guard let check = historyCheck else { return fallback }
        do {
            guard let record = try check.read() else {
                return synced && object(forKey: HistoryCheck.key) == nil ? body() : fallback
            }
            return check.perform(record, or: fallback, body)
        } catch { return fallback }
    }

    /// 在清空、单删、调度历史记录等副作用前，必须先能写入未完成位。
    func beginAIWrite() -> Bool { HistoryCheck.current?.begin() ?? true }

    /// 已在同一把 history 锁内。未升级或未共享的存储仍用原写入方式。
    func setAI(_ value: Any?, forKey key: String) {
        if let check = HistoryCheck.current { check.set(value, key: key) }
        else { set(value, forKey: key) }
    }

    /// 先拿锁再看文件，不能拿本地缓存中没有版本当作旧版。
    func changeAI<T>(or fallback: T, _ body: () -> T) -> T {
        // 无共享容器时仍需保留进程内互斥，尤其是撤权与帮回记号写入。
        guard HistoryCheck.current == nil else { return body() }
        return SharedPrivacyLock.history.withLock(or: fallback, body)
    }

    func changeAI(_ body: () -> Void) { changeAI(or: (), body) }

    /// 已发起的删除不能靠稍后重新读到旧偏好复活。
    func invalidateAIWrite() {
        SharedPrivacyLock.history.withFileLock(or: ()) { historyCheck?.invalidate() }
    }

    /// 无法核验时仍保存用户的设置或撤回意图，不得以此生成可用于发送的新版本。
    func enforceAIChange(routine: Bool = false, skipRepeat: () -> Bool = { false }, _ body: () -> Void) {
        if changeAI(or: false, { body(); return true }) { return }
        let saved = SharedPrivacyLock.history.withFileLock(or: false) {
            if routine && skipRepeat() { return true }
            if let check = historyCheck, !routine || !check.permitsRoutineWrite() {
                check.invalidate()
            }
            body()
            return true
        }
        if !saved { body() }
    }

    func saveAI(_ value: Any?, forKey key: String, routine: Bool = false) {
        enforceAIChange(routine: routine, skipRepeat: {
            self.historyCheck?.repeatedRefresh(value, key: key) == true
        }) { setAI(value, forKey: key) }
    }
}
