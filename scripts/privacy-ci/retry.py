"""Run both production retry actions up to the first client call. No app or network."""
from pathlib import Path
import re
import subprocess
import tempfile

root = Path(__file__).resolve().parents[2]
model = (root / "Keyboard/KeyboardModel.swift").read_text()
view = (root / "Keyboard/KeyboardView.swift").read_text()


def section(start, end, source=model):
    begin = source.index(start)
    return source[begin:source.index(end, begin)]


actions = re.findall(r"(?:cardButton\([^\n]+?|Button) \{ (model\.retryLastRun\(\)) \}", view)
assert len(actions) == 2, "Both the error and partial-result cards must use the tested action"
# Keep the actual gating, callback, client choice and built-in quota debit in this build.
# The fake client accepts the first stream and models one successful response.
preflight = section("    func run(_ messages:", "        isRunning = true")
code = (root / "Shared/AIWithdrawal.swift").read_text() + (root / "Shared/Consent.swift").read_text() + r"""
final class Defaults {
    var values = [String: Any]()
    func set(_ v: Any, forKey k: String) { values[k] = v }
    func removeObject(forKey k: String) { values[k] = nil }
    func object(forKey k: String) -> Any? { values[k] }
    func string(forKey k: String) -> String? { values[k] as? String }
    func stringArray(forKey k: String) -> [String]? { values[k] as? [String] }
}
enum SharedStorage { static let defaults = Defaults(); static let isShared = true }
// Locking and staleness are covered by ai_run.py and group.py with the real type.
enum SharedPrivacyLock {
    case history
    static let isKeyboard = true
    static func field(_ key: String) -> Any? { SharedStorage.defaults.object(forKey: key) }
    enum Publication { case published, failed, changed, unknown }
    enum PauseScope: String, Sendable { case all, interfaces }
    enum Verification { case ready }
    func decide(_ scope: PauseScope, pausing: Bool, _ prepare: () -> (() -> Bool)?) -> Publication { .unknown }
    func withVerification<T>(or fallback: T, _ body: (Verification) -> T) -> T { body(.ready) }
    func withLock<T>(or fallback: T, _ body: () -> T) -> T { body() }
    func change(granting: Bool = false, _ body: () -> Void) { body() }
    func enforce(_ body: () -> Void) { body() }
    func mark() -> String? { "" }
    func ifUnchanged(since mark: String, _ body: () -> Bool) -> Bool? { body() }
}
final class Controller { var hasFullAccess = true }
enum Keychain {
    static var syncsToICloud = false, pending = ""
    static func isPending(_ name: String) -> Bool { name == pending }
}
enum PrivacyConsent {
    static func invalidateRequestsLocked() {}
    static func removeAgreementLocked() {}
    static let currentVersion = 9, agreedVersion = 9
    static var isAgreed = true, authorizationID: String? = "first"
    static var permitsAI: Bool { isAgreed }
    static var authorizationIDLocked: String? { authorizationID }
}
enum AIAccess {
    struct Current { var allowsAI = true }
    static var current = Current(), uses = 0
    static func recordUse() { uses += 1 }
}
struct EnclaveSettings {
    enum WebMode { case on, off, ask }
    var webSearchMode: WebMode? = .on
    var answerSearch: SearchProvider? = .test
    var baseURL = "https://old.invalid/v1", answerBaseURL = "", separateAnswer = false
    var isConfigured: Bool { !baseURL.isEmpty }
    var usesAnswerEndpoint: Bool { separateAnswer && !answerBaseURL.isEmpty }
    var forAnswers: Self { usesAnswerEndpoint ? Self(baseURL: answerBaseURL) : self }
    func sameEndpoint(as other: Self) -> Bool { baseURL == other.baseURL && answerBaseURL == other.answerBaseURL }
    mutating func adoptEndpoint(from other: Self) { self = other }
}
enum SettingsStore {
    static var stored = EnclaveSettings(), apiKey: String? = nil
    static var afterLoad: (() -> Void)?
    static func load() -> EnclaveSettings {
        let snapshot = stored
        let change = afterLoad
        afterLoad = nil
        change?()
        return snapshot
    }
    static func answerKey(for: EnclaveSettings) -> String? { nil }
}
enum BuiltinAPI {
    enum Kind { case polish, answer }
    static var debits = 0
    static func take(_ kind: Kind, key: String?) -> Bool { debits += 1; return true }
    static func limitMessage(_ kind: Kind) -> String { "limit" }
}
struct LLMClient {
    var settings: EnclaveSettings, apiKey: String?
    static var calls = [String](), answerClassification = false
    static var onStream: (() -> Void)?
    func stream(_ messages: [ChatMessage]) { Self.calls.append(settings.baseURL); Self.onStream?() }
}
typealias ChatMessage = String
struct EditSession { struct ReplySource {} }
enum SessionStore {
    static var valid = true
    static func isValid(_ session: EditSession) -> Bool { valid }
    static func isValidLocked(_ session: EditSession) -> Bool { valid }
}
enum SearchProvider {
    case test, other
    var builtin: Bool { self == .other }
    var name: String { "fixture" }
}
final class Model {
    var controller: Controller? = Controller()
    var settings = EnclaveSettings(), debugUnblocked = false, hasFullAccess = true
    var gate: AIGate?, afterConsent: (() -> Void)?, coach: Int?, coachTouched = false
    var errorMessage: String? = "error", partialResult: String?, runOrigin: RunOrigin?
    var isRunning = false, runToken = 42
    var beforeDispatch: (() -> Void)?
    enum Status { case running, failed }
    var quickStatus: Status?
    func endQuickMode(_ status: Status) {}
    func settleWrite() {}
    func endCelebration() {}
    func cancelHelpWait() {}
    func clearFailure() { partialResult = nil }
""" + "\n".join([
    section("    enum GatePurpose:", "    /// 同意后接着"),
    section("    enum AskMode ", "\n"),
    section("    enum RunOrigin ", "\n"),
    section("    struct ReplyRequest {", "    /// 出错的那一次"),
    section("    private var lastRun:", "\n    ///"),
    section("    enum KeyUse ", "    /// 模型说要联网"),
    section("    func dismissGate()", "    private func checkCanCallModel"),
    section("    func start(from origin:", "    func stop()"),
    section("    /// 出错卡、没写完", "    /// 出错卡的「去设置」"),
    preflight,
]) + r"""
        isRunning = true
        runToken += 1
        let token = runToken, requestAuthorization = PrivacyConsent.authorizationID
        beforeDispatch?()
        do {
            try { [weak self] in
                let forceNow = false, answerLocked = ask?.forced == .answer
                let builtinApproval: SearchApproval? = nil
                var initialChargePending = true
""" + (section("                while true {", "                    raw =").split("while true {", 1)[1]
       if "mayContinueRequest(" in model else "") + r"""
            }()
        } catch { return }
        client.stream(messages)
        if LLMClient.answerClassification {
            let kind = AskMode.answer
            var handOff = false
            repeat {
""" + section("                            if kind == .answer && mayHandOff", "                            guard show") + r"""
            } while false
            if handOff, let answerClient { answerClient.stream(messages) }
        }
        AIAccess.recordUse()
    }
    init(_ partial: Bool, _ kind: String) {
        if partial { partialResult = "partial" }
        let ask = kind == "main" ? nil : AskRequest(question: "fixture",
            forced: ["auto", "onPolish"].contains(kind) ? nil : kind == "rewrite" ? .rewrite : .answer,
            fallbackAnswer: true, answerOnPolish: kind == "onPolish")
        lastRun = (["fixture"], EditSession(), ask, nil, ask == nil ? .polish : .ask, false)
    }
}
func tap(_ model: Model, _ partial: Bool) {
    if partial { """ + actions[1] + " } else { " + actions[0] + r""" }
}
enum WebSearch {
    static func isConsented(_ provider: SearchProvider) -> Bool { false }
}
var failures = 0, checks = 0
for partial in [false, true] {
    func fresh(_ kind: String) -> Model {
        SettingsStore.stored = EnclaveSettings()
        SettingsStore.afterLoad = nil; SessionStore.valid = true
        LLMClient.answerClassification = false; LLMClient.onStream = nil
        Keychain.syncsToICloud = false; Keychain.pending = ""
        PrivacyConsent.isAgreed = true; PrivacyConsent.authorizationID = "first"; AIAccess.current.allowsAI = true
        ConsentStore.revoke(); ConsentStore.grant("old.invalid")
        BuiltinAPI.debits = 0; AIAccess.uses = 0; LLMClient.calls = []
        if kind != "main" {
            SettingsStore.stored.separateAnswer = true
            SettingsStore.stored.answerBaseURL = "https://answer.invalid/v1"
        }
        return Model(partial, kind)
    }
    func check(_ name: String, _ expected: [String] = [], _ condition: Bool = true) {
        checks += 1
        if !condition || LLMClient.calls != expected || BuiltinAPI.debits != expected.count || AIAccess.uses != (expected.isEmpty ? 0 : 1) {
            failures += 1
            print("FAIL", partial ? "partial" : "error", name, "requests", LLMClient.calls.count,
                  "builtin", BuiltinAPI.debits, "uses", AIAccess.uses)
        }
    }
    for (name, gate, invalidate) in [
        ("full", Model.AIGate.fullAccess, { (m: Model) in m.controller?.hasFullAccess = false }),
        ("privacy", .privacy, { _ in PrivacyConsent.isAgreed = false }),
        ("quota", .quotaUsed, { _ in AIAccess.current.allowsAI = false }),
        ("configuration", .noKey, { _ in SettingsStore.stored.baseURL = "" }),
        ("pending", .keyPending, { _ in Keychain.syncsToICloud = true; Keychain.pending = "apiKey" })
    ] as [(String, Model.AIGate, (Model) -> Void)] {
        let m = fresh("main"); invalidate(m); tap(m, partial)
        check(name, [], m.gate == gate && m.errorMessage != nil && (m.partialResult != nil) == partial)
    }
    let revoked = fresh("main"); ConsentStore.revoke(); tap(revoked, partial)
    check("revoked", [], revoked.gate == .consent(endpoint: "old.invalid", previous: nil, purpose: .polish))
    revoked.acceptConsent(); revoked.acceptConsent(); tap(revoked, partial)
    check("re-consent once", ["https://old.invalid/v1"])
    for sync in [false, true] {
        let m = fresh("main"); Keychain.syncsToICloud = sync
        SettingsStore.stored.baseURL = "https://new.invalid:8443/v1"
        tap(m, partial)
        check("new address sync=\(sync)", [], m.gate == .consent(endpoint: "new.invalid:8443", previous: "old.invalid", purpose: .polish))
        m.acceptConsent(); m.acceptConsent()
        check("new approved sync=\(sync)", [SettingsStore.stored.baseURL])
    }
    for kind in ["answer", "auto"] {
        let m = fresh(kind); tap(m, partial)
        if kind == "auto" {
            check("classify before asking B", [SettingsStore.stored.baseURL], m.gate == nil && !ConsentStore.isConsented("answer.invalid"))
        } else {
            check(kind, [], m.gate == .consent(endpoint: "answer.invalid", previous: nil, purpose: .answer))
        }
        m.acceptConsent(); m.acceptConsent()
        check(kind + " approved", [kind == "answer" ? SettingsStore.stored.answerBaseURL : SettingsStore.stored.baseURL])
    }
    let rewrite = fresh("rewrite"); tap(rewrite, partial)
    check("explicit rewrite only", [SettingsStore.stored.baseURL])
    // 自动识意在 A 完成改写时不得先问 B。指定问答只用问答地址（用户 2026-12-28 定）。
    let both = fresh("auto"); SettingsStore.stored.baseURL = "https://new.invalid"
    tap(both, partial); both.acceptConsent()
    check("only classification grant", [SettingsStore.stored.baseURL], both.gate == nil && !ConsentStore.isConsented("answer.invalid"))
    both.acceptConsent()
    check("no duplicate approval", [SettingsStore.stored.baseURL])
    let direct = fresh("answer"); SettingsStore.stored.baseURL = "https://new.invalid"
    tap(direct, partial)
    check("answer ignores new main", [], direct.gate == .consent(endpoint: "answer.invalid", previous: nil, purpose: .answer))
    direct.acceptConsent()
    check("answer leaves main unapproved", [SettingsStore.stored.answerBaseURL], !ConsentStore.isConsented("new.invalid"))
    for kind in ["rewrite", "onPolish", "auto"] {
        let m = fresh(kind)
        m.settings = SettingsStore.stored
        LLMClient.answerClassification = true
        if kind == "auto" { ConsentStore.grant("answer.invalid") }
        tap(m, partial)
        let routes = kind == "auto" ? [SettingsStore.stored.baseURL, SettingsStore.stored.answerBaseURL]
                                   : [SettingsStore.stored.baseURL]
        check("classification " + kind, routes)
    }
    for change in ["revoked", "moved", "regranted", "obsolete"] {
        let m = fresh("auto")
        m.settings = SettingsStore.stored
        ConsentStore.grant("answer.invalid")
        LLMClient.answerClassification = true
        LLMClient.onStream = {
            switch change {
            case "revoked": ConsentStore.revoke()
            case "regranted": PrivacyConsent.authorizationID = "second"
            case "obsolete": m.runToken += 1
            default: SettingsStore.stored.answerBaseURL = "https://other.invalid"
            }
        }
        tap(m, partial)
        check("during handoff " + change, [SettingsStore.stored.baseURL])
    }
    // F05：只配了独立问答接口。问答只依赖自己的接口和通用授权，润色、自动识意仍要主接口。
    func answerOnly(_ kind: String) -> Model {
        let m = fresh(kind)
        SettingsStore.stored.baseURL = ""
        ConsentStore.revoke(); ConsentStore.grant("answer.invalid")
        m.settings = SettingsStore.stored
        return m
    }
    let answerAPI = "https://answer.invalid/v1"
    let alone = answerOnly("answer"); tap(alone, partial)
    check("answer only", [answerAPI], alone.gate == nil)
    let asking = answerOnly("answer"); ConsentStore.revoke(); tap(asking, partial)
    check("answer only unconsented", [], asking.gate == .consent(endpoint: "answer.invalid", previous: nil, purpose: .answer))
    asking.acceptConsent(); asking.acceptConsent()
    check("answer only consented", [answerAPI])
    for kind in ["main", "rewrite", "auto", "onPolish"] {
        let m = answerOnly(kind); tap(m, partial)
        check("answer only " + kind, [], m.gate == .noKey)
    }
    let sharedEmpty = answerOnly("answer"); SettingsStore.stored.separateAnswer = false; tap(sharedEmpty, partial)
    check("shared without main", [], sharedEmpty.gate == .noKey)
    for (name, gate, invalidate) in [
        ("full", Model.AIGate.fullAccess, { (m: Model) in m.controller?.hasFullAccess = false }),
        ("privacy", .privacy, { _ in PrivacyConsent.isAgreed = false }),
        ("quota", .quotaUsed, { _ in AIAccess.current.allowsAI = false }),
        ("pending", .keyPending, { _ in Keychain.syncsToICloud = true; Keychain.pending = "apiKey.answer" })
    ] as [(String, Model.AIGate, (Model) -> Void)] {
        let m = answerOnly("answer"); invalidate(m); tap(m, partial)
        check("answer only " + name, [], m.gate == gate)
    }
    for change in ["revoked", "moved", "main added"] {
        let m = answerOnly("answer")
        m.beforeDispatch = {
            switch change {
            case "revoked": ConsentStore.revoke()
            case "moved": SettingsStore.stored.answerBaseURL = "https://later.invalid"
            default: SettingsStore.stored.baseURL = "https://later.invalid"
            }
        }
        tap(m, partial)
        check("answer only before dispatch " + change)
    }
    // F14：两个接口都同意过，只撤回其中一个。另一个的同意留着，重新确认时不写「原来是」。
    for revoked in ["old.invalid", "answer.invalid"] {
        let m = fresh("main")
        SettingsStore.stored.separateAnswer = true; SettingsStore.stored.answerBaseURL = answerAPI
        ConsentStore.grant("answer.invalid", retaining: "old.invalid")
        ConsentStore.revoke(revoked)
        tap(m, partial)
        let main = revoked == "old.invalid"
        check("revoke \(revoked) polish", main ? [] : [SettingsStore.stored.baseURL],
              m.gate == (main ? .consent(endpoint: "old.invalid", previous: nil, purpose: .polish) : nil)
              && ConsentStore.isConsented(main ? "answer.invalid" : "old.invalid") && !ConsentStore.isConsented(revoked))
    }
    for kind in ["answer", "auto"] {
        let m = fresh(kind)
        ConsentStore.grant("answer.invalid", retaining: "old.invalid"); ConsentStore.revoke("answer.invalid")
        tap(m, partial)
        if kind == "auto" {
            check("revoked B not needed by rewrite", [SettingsStore.stored.baseURL], m.gate == nil && !ConsentStore.isConsented("answer.invalid"))
        } else {
            check("revoke answer " + kind, [], m.gate == .consent(endpoint: "answer.invalid", previous: nil, purpose: .answer))
        }
        m.acceptConsent(); m.acceptConsent()
        check("revoke answer regranted " + kind, [kind == "answer" ? answerAPI : SettingsStore.stored.baseURL],
              ConsentStore.isConsented("old.invalid"))
    }
    for kind in ["answer", "auto", "rewrite", "onPolish"] {
        let m = fresh(kind)
        ConsentStore.grant("answer.invalid", retaining: "old.invalid"); ConsentStore.revoke("old.invalid")
        tap(m, partial)
        let asks = kind != "answer"
        check("revoke polish " + kind, asks ? [] : [answerAPI],
              m.gate == (asks ? .consent(endpoint: "old.invalid", previous: nil, purpose: .polish) : nil) && !ConsentStore.isConsented("old.invalid"))
    }
    let solo = answerOnly("answer")
    ConsentStore.grant("old.invalid", retaining: "answer.invalid"); ConsentStore.revoke("old.invalid"); tap(solo, partial)
    check("revoke polish answer only", [answerAPI], solo.gate == nil)
    for (kind, revoked) in [("auto", "answer.invalid"), ("auto", "old.invalid")] {
        let m = fresh(kind)
        m.settings = SettingsStore.stored
        ConsentStore.grant("answer.invalid", retaining: "old.invalid")
        LLMClient.answerClassification = true
        LLMClient.onStream = { ConsentStore.revoke(revoked) }
        tap(m, partial)
        // T149：识意依赖第一跳，撤任一地址都不能继续转交。另验原 F14 的独立问答。
        check("revoke \(revoked) during dependent handoff", [SettingsStore.stored.baseURL])
        LLMClient.onStream = nil
        LLMClient.answerClassification = false
        LLMClient.calls = []; BuiltinAPI.debits = 0; AIAccess.uses = 0
        tap(Model(partial, "answer"), partial)
        check("revoke \(revoked) then independent answer", revoked == "old.invalid" ? [answerAPI] : [])
    }
    let moved = fresh("answer"); tap(moved, partial)
    SettingsStore.afterLoad = { SettingsStore.stored.answerBaseURL = "https://second.invalid" }
    moved.acceptConsent()
    check("moved while accepting", [], moved.gate == .consent(endpoint: "second.invalid", previous: nil, purpose: .answer))
    moved.acceptConsent()
    check("moved re-approved", ["https://second.invalid"])
    let incomplete = fresh("answer")
    SettingsStore.stored.answerBaseURL = ""
    tap(incomplete, partial)
    check("missing dedicated interface", [], incomplete.gate == .noKey)
    let disappeared = fresh("answer")
    tap(disappeared, partial); SettingsStore.stored.answerBaseURL = ""; disappeared.acceptConsent()
    check("dedicated interface deleted while confirming", [], disappeared.gate == .noKey)
    for change in ["privacy", "full", "quota", "session", "moved", "auto"] {
        let m = fresh(change == "auto" ? "auto" : "main")
        if change == "auto" { ConsentStore.grant("answer.invalid") }
        m.beforeDispatch = { [weak m] in
            switch change {
            case "privacy": PrivacyConsent.isAgreed = false
            case "full": m?.controller?.hasFullAccess = false
            case "quota": AIAccess.current.allowsAI = false
            case "session": SessionStore.valid = false
            case "auto": ConsentStore.revoke(); ConsentStore.grant("old.invalid")
            default: SettingsStore.stored.baseURL = "https://later.invalid"
            }
        }
        tap(m, partial)
        check("before dispatch " + change)
    }
    let deleted = fresh("main"); SessionStore.valid = false; tap(deleted, partial)
    check("deleted before retry")
    for event in ["privacy", "quota", "full", "address", "newRun", "cancel"] {
        let m = fresh("answer"); tap(m, partial)
        switch event {
        case "privacy": PrivacyConsent.isAgreed = false
        case "quota": AIAccess.current.allowsAI = false
        case "full": m.controller?.hasFullAccess = false
        case "address": SettingsStore.stored.answerBaseURL = "https://moved.invalid"
        case "newRun": m.runToken += 1
        default: m.dismissGate()
        }
        m.acceptConsent()
        check("late " + event)
        if event == "newRun" { check("obsolete grant", [], !ConsentStore.isConsented("answer.invalid")) }
        if event == "address" {
            m.acceptConsent()
            check("old dialog cannot move", [], m.gate == nil && !ConsentStore.isConsented("moved.invalid"))
            tap(m, partial)
            m.acceptConsent()
            check("new action moved approved", ["https://moved.invalid"])
        }
    }
}
print("F01", checks - failures, "/", checks)
exit(failures == 0 ? 0 : 1)
"""
if __name__ == "__main__":
    with tempfile.TemporaryDirectory(prefix="retry-") as folder:
        src, exe = Path(folder) / "main.swift", Path(folder) / "retry"
        src.write_text(code)
        subprocess.run(["swiftc", "-suppress-warnings", "-module-cache-path", str(Path(folder) / "modules"), str(src), "-o", str(exe)], check=True)
        raise SystemExit(subprocess.run([str(exe)]).returncode)
