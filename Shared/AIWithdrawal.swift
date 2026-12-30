import Foundation

/// 与原授权 ID 同一偏好项、同一次版本发布。旧的纯字符串 ID 仍然有效。
/// 暂停不修改政策同意或地址列表，最后一步才撤回。锁内不调网络或等待 UI。
enum AIWithdrawal {
    typealias Scope = SharedPrivacyLock.PauseScope

    enum Phase: String, Codable, Sendable {
        case choosing, withdrawing, restoring, restored, withdrawn
        var paused: Bool { self == .choosing || self == .withdrawing || self == .restoring }
    }

    struct Entry: Codable, Equatable, Sendable {
        var id = UUID().uuidString
        var phase: Phase
    }

    struct State: Codable, Equatable, Sendable {
        var generation = "legacy"
        var global: Entry?
        var interfaces: Entry?
        // 只在读给操作入口时标记不可用，不写入正常的授权记录。
        var unconfirmedPause = false
        private enum CodingKeys: String, CodingKey { case generation, global, interfaces }

        subscript(scope: Scope) -> Entry? {
            get { scope == .all ? global : interfaces }
            set {
                if scope == .all { global = newValue }
                else { interfaces = newValue }
            }
        }

        var block: Block? {
            if global?.phase == .withdrawn { return .policyWithdrawn }
            if global?.phase.paused == true || interfaces?.phase.paused == true { return .paused }
            if unconfirmedPause { return .unknown }
            return nil
        }

        var stamp: Stamp { Stamp(generation: generation) }
    }

    enum Block: Equatable, Sendable { case unknown, paused, policyWithdrawn, permissionsWithdrawn }

    /// 两种暂停都换代。恢复时不复用任何暂停前的任务，也不持久化主机名或摘要。
    struct Stamp: Codable, Equatable, Sendable {
        let generation: String

        var validLocked: Bool {
            guard let state = stateLocked else { return false }
            return state.stamp == self && state.block == nil
        }
    }

    /// 地址及原同意时间只保留在操作的内存快照中。转交不丢掉第一跳。
    struct Permit: Sendable {
        let endpoints: Set<String>
        let stamp: Stamp
        let grants: [ConsentStore.Record]
        var sessionCurrent: (@Sendable () -> Bool)? = nil

        func validLocked() -> Bool {
            guard PrivacyConsent.permitsAI, stamp.validLocked, !locallyStopped else { return false }
            let current = ConsentStore.records
            return grants.count == endpoints.count && grants.allSatisfy(current.contains)
        }

        var valid: Bool { SharedPrivacyLock.history.withLock(or: false) { validLocked() } }

        /// 和暂停共用 history 锁。body 只做一次同步交付，不跨 await。
        func perform(at address: String, _ body: () -> Void) -> Bool {
            SharedPrivacyLock.history.withLock(or: false) {
                guard endpoints.contains(address), validLocked(), sessionCurrent?() != false, !Task.isCancelled else { return false }
                body()
                return true
            }
        }
    }

    private static let key = "privacy.authorizationID"

    static var stateLocked: State? {
        guard let raw = SharedPrivacyLock.field(key) else { return State() }
        if let id = raw as? String { return State(generation: id) }
        guard let data = raw as? Data else { return nil }
        return try? JSONDecoder().decode(State.self, from: data)
    }

    @discardableResult static func saveLocked(_ state: State) -> Bool {
        guard let data = try? JSONEncoder().encode(state) else { return false }
        SharedStorage.defaults.set(data, forKey: key)
        return stateLocked == state
    }

    static func read() -> State? {
        guard !SharedPrivacyLock.isKeyboard || SharedStorage.isShared else { return nil }
        return SharedPrivacyLock.history.withVerification(or: nil) { status in
            guard var state = stateLocked else { return nil }
            if status != .ready && state.block == nil { state.unconfirmedPause = true }
            return state
        }
    }

    static func capture(_ endpoints: Set<String>, expecting: Stamp? = nil) -> Permit? {
        SharedPrivacyLock.history.withLock(or: nil) {
            guard !SharedPrivacyLock.isKeyboard || SharedStorage.isShared,
                  let state = stateLocked, !endpoints.isEmpty, expecting == nil || expecting == state.stamp else { return nil }
            let grants = ConsentStore.records.filter { endpoints.contains($0.endpoint) }
            let permit = Permit(endpoints: endpoints, stamp: state.stamp, grants: grants)
            return permit.validLocked() ? permit : nil
        }
    }

    static func appPermit(_ url: String, expecting: Stamp? = nil) -> Permit? {
        guard let host = ConsentStore.endpoint(of: url) else { return nil }
        return capture([host], expecting: expecting)
    }

    // 用户点按即挡住当前 App。无法共享时不向用户声称键盘也收到了暂停。
    private static let local = NSLock()
    private static var stopping = Set<Scope>()
    static func hold(_ scope: Scope) { local.withLock { _ = stopping.insert(scope) } }
    static func release(_ scope: Scope) { local.withLock { _ = stopping.remove(scope) } }
    static var locallyStopped: Bool { local.withLock { !stopping.isEmpty } }

    struct Choice: Identifiable, Equatable {
        let scope: Scope
        let id: String
        let generation: String
        let globalID: String?

        init?(_ scope: Scope, in state: State) {
            guard let entry = state[scope], entry.phase.paused else { return nil }
            self.scope = scope
            id = entry.id
            generation = state.generation
            globalID = state.global?.id
        }
    }

    enum Result: Equatable {
        case verified(State), notSaved, unknown, changed
    }

    /// 先记录明确选择，再执行终态。中途失败时只允许重试相同的决定。
    static func pause(_ scope: Scope, expected: State) -> Result {
        update(scope, pausing: true) { state in
            guard state.generation == expected.generation, state.global == expected.global,
                  state[scope] == expected[scope], state[scope]?.phase.paused != true else { return false }
            guard PrivacyConsent.isAgreed, scope == .all || state.global?.phase.paused != true else { return false }
            state.generation = UUID().uuidString
            state[scope] = Entry(phase: .choosing)
            return true
        }
    }

    static func finish(_ choice: Choice, withdraw: Bool) -> Result {
        let scope = choice.scope
        let intent: Phase = withdraw ? .withdrawing : .restoring
        let result = update(scope) { state in
            guard Choice(scope, in: state) == choice,
                  state[scope]?.phase == .choosing || state[scope]?.phase == intent else { return false }
            guard PrivacyConsent.isAgreed, scope == .all || state.global?.phase.paused != true else { return false }
            state[scope]?.phase = intent
            return true
        }
        guard case .verified = result else { return result }
        return update(scope) { state in
            guard Choice(scope, in: state) == choice, state[scope]?.phase == intent else { return false }
            guard PrivacyConsent.isAgreed, scope == .all || state.global?.phase.paused != true else { return false }
            state[scope]?.phase = withdraw ? .withdrawn : .restored
            return true
        }
    }

    private static func update(_ scope: Scope, pausing: Bool = false, _ mutate: (inout State) -> Bool) -> Result {
        var expected: State?
        let publication = SharedPrivacyLock.history.decide(scope, pausing: pausing) {
            guard var state = stateLocked, mutate(&state) else { return nil }
            expected = state
            return {
                if state[scope]?.phase == .withdrawn {
                    if scope == .interfaces {
                        ConsentStore.clearLocked()
                        guard ConsentStore.records.isEmpty else { return false }
                    } else {
                        PrivacyConsent.removeAgreementLocked()
                        guard PrivacyConsent.agreedVersion == 0 else { return false }
                    }
                }
                return saveLocked(state)
            }
        }
        switch publication {
        case .failed: return .notSaved
        case .unknown: return .unknown
        case .changed: return .changed
        case .published:
            guard let expected, verify(scope, expected: expected) else { return .unknown }
            release(scope)
            return .verified(expected)
        }
    }

    static func verify(_ scope: Scope, expected: State) -> Bool {
        SharedPrivacyLock.history.withLock(or: false) {
            guard stateLocked == expected, let entry = expected[scope] else { return false }
            let allowed = entry.phase != .withdrawn
            if scope == .interfaces {
                return PrivacyConsent.isAgreed && (allowed || ConsentStore.records.isEmpty)
            }
            return PrivacyConsent.isAgreed == allowed
        }
    }
}
