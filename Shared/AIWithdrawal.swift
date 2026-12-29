import Foundation
import CryptoKit

/// 与原授权 ID 同一偏好项、同一次版本发布。旧的纯字符串 ID 仍然有效。
/// 暂停不修改政策同意或地址列表，最后一步才撤回。锁内不调网络或等待 UI。
enum AIWithdrawal {
    // 限主机和显式端口。授权批次及补写凭据不另存地址、路径、密钥或正文。
    static func identifier(_ host: String) -> String {
        Data(SHA256.hash(data: Data(host.lowercased().utf8))).base64EncodedString()
    }

    enum Scope: Hashable, Sendable {
        case all, address(String)
        var endpoint: String? { if case let .address(value) = self { return value }; return nil }
    }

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
        var hosts: [String: Entry] = [:]

        subscript(scope: Scope) -> Entry? {
            get {
                if let host = scope.endpoint { return hosts[identifier(host)] }
                return global
            }
            set {
                if let host = scope.endpoint { hosts[identifier(host)] = newValue }
                else { global = newValue }
            }
        }

        func block(_ endpoints: Set<String>, includeWithdrawn: Bool) -> Block? {
            if let global, global.phase.paused { return .paused(nil) }
            if global?.phase == .withdrawn { return .withdrawn(nil) }
            for host in endpoints.sorted() {
                if let entry = self[.address(host)], entry.phase.paused { return .paused(host) }
            }
            if includeWithdrawn, let host = endpoints.sorted().first(where: { self[.address($0)]?.phase == .withdrawn }) {
                return .withdrawn(host)
            }
            return nil
        }

        func stamp(_ hosts: Set<String>) -> Stamp {
            stampForIDs(Set(hosts.map(identifier)))
        }

        func stampForIDs(_ ids: Set<String>) -> Stamp {
            Stamp(generation: generation, global: global?.id,
                  hosts: Dictionary(uniqueKeysWithValues: ids.map { ($0, hosts[$0]?.id ?? "") }))
        }
    }

    enum Block: Equatable, Sendable { case unknown, paused(String?), withdrawn(String?) }

    struct Stamp: Codable, Equatable, Sendable {
        let generation: String
        let global: String?
        let hosts: [String: String]

        var validLocked: Bool {
            guard let state = stateLocked, state.stampForIDs(Set(hosts.keys)) == self,
                  state.global?.phase.paused != true, state.global?.phase != .withdrawn else { return false }
            return hosts.keys.allSatisfy { state.hosts[$0] == nil || state.hosts[$0]?.phase == .restored }
        }
    }

    /// 仅在内存保存本次操作实际依赖的地址。分类、转交、搜索不能丢掉前一步的依赖。
    struct Permit: Sendable {
        let endpoints: Set<String>
        let stamp: Stamp
        let needsConsent: Bool
        var sessionCurrent: (@Sendable () -> Bool)? = nil

        func validLocked() -> Bool {
            guard let state = stateLocked, PrivacyConsent.isAgreed,
                  state.stamp(endpoints) == stamp, state.block(endpoints, includeWithdrawn: true) == nil,
                  !locallyStopped(endpoints) else { return false }
            return !needsConsent || endpoints.allSatisfy { ConsentStore.isConsented($0) }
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
        SharedPrivacyLock.history.withLock(or: nil) { stateLocked }
    }

    static func capture(_ endpoints: Set<String>, needsConsent: Bool) -> Permit? {
        SharedPrivacyLock.history.withLock(or: nil) {
            guard let state = stateLocked, !endpoints.isEmpty else { return nil }
            let permit = Permit(endpoints: endpoints, stamp: state.stamp(endpoints), needsConsent: needsConsent)
            return permit.validLocked() ? permit : nil
        }
    }

    static func appPermit(_ url: String) -> Permit? {
        guard let host = ConsentStore.endpoint(of: url) else { return nil }
        return capture([host], needsConsent: false)
    }

    // 用户点按即挡住当前 App。无法共享时不向用户声称键盘也收到了暂停。
    private static let local = NSLock()
    private static var stopping = Set<Scope>()
    static func hold(_ scope: Scope) { local.withLock { _ = stopping.insert(scope) } }
    static func release(_ scope: Scope) { local.withLock { _ = stopping.remove(scope) } }
    private static func locallyStopped(_ endpoints: Set<String>) -> Bool {
        local.withLock { stopping.contains(.all) || endpoints.contains { stopping.contains(.address($0)) } }
    }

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
        update(scope) { state in
            guard state.generation == expected.generation, state.global == expected.global,
                  state[scope] == expected[scope], state[scope]?.phase.paused != true else { return false }
            if let address = scope.endpoint {
                guard ConsentStore.isConsented(address), state.global?.phase.paused != true else { return false }
            } else if !PrivacyConsent.isAgreed { return false }
            if scope == .all { state.generation = UUID().uuidString }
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
            if let address = scope.endpoint {
                guard state.global?.phase.paused != true, ConsentStore.isConsented(address) else { return false }
            }
            state[scope]?.phase = intent
            return true
        }
        guard case .verified = result else { return result }
        return update(scope) { state in
            guard Choice(scope, in: state) == choice, state[scope]?.phase == intent else { return false }
            if let address = scope.endpoint {
                guard ConsentStore.isConsented(address), state.global?.phase.paused != true else { return false }
            } else {
                guard PrivacyConsent.isAgreed else { return false }
            }
            state[scope]?.phase = withdraw ? .withdrawn : .restored
            return true
        }
    }

    private static func update(_ scope: Scope, _ mutate: (inout State) -> Bool) -> Result {
        var expected: State?
        let publication = SharedPrivacyLock.history.decide {
            guard var state = stateLocked, mutate(&state) else { return nil }
            expected = state
            return {
                if state[scope]?.phase == .withdrawn {
                    if let address = scope.endpoint { ConsentStore.removeLocked(address) }
                    else { PrivacyConsent.removeAgreementLocked() }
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
            if let host = scope.endpoint { return ConsentStore.isConsented(host) == allowed }
            return PrivacyConsent.isAgreed == allowed
        }
    }
}
