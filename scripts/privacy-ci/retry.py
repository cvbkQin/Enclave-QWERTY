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
code = (root / "Shared/Consent.swift").read_text() + r"""
final class Defaults {
    var values = [String: Any]()
    func set(_ v: Any, forKey k: String) { values[k] = v }
    func removeObject(forKey k: String) { values[k] = nil }
    func object(forKey k: String) -> Any? { values[k] }
    func string(forKey k: String) -> String? { values[k] as? String }
    func stringArray(forKey k: String) -> [String]? { values[k] as? [String] }
}
enum SharedStorage { static let defaults = Defaults() }
final class Controller { var hasFullAccess = true }
enum Keychain {
    static var syncsToICloud = false, pending = ""
    static func isPending(_ name: String) -> Bool { name == pending }
}
enum PrivacyConsent { static var isAgreed = true }
enum AIAccess {
    struct Current { var allowsAI = true }
    static var current = Current(), uses = 0
    static func recordUse() { uses += 1 }
}
struct EnclaveSettings {
    var baseURL = "https://old.invalid/v1", answerBaseURL = "", separateAnswer = false
    var isConfigured: Bool { !baseURL.isEmpty }
    var usesAnswerEndpoint: Bool { separateAnswer && !answerBaseURL.isEmpty }
    var forAnswers: Self { usesAnswerEndpoint ? Self(baseURL: answerBaseURL) : self }
    func sameEndpoint(as other: Self) -> Bool { baseURL == other.baseURL && answerBaseURL == other.answerBaseURL }
    mutating func adoptEndpoint(from other: Self) { self = other }
}
enum SettingsStore {
    static var stored = EnclaveSettings(), apiKey: String? = nil
    static func load() -> EnclaveSettings { stored }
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
    static var calls = [String]()
    func stream(_ messages: [ChatMessage]) { Self.calls.append(settings.baseURL) }
}
typealias ChatMessage = String
struct EditSession { struct ReplySource {} }
enum SessionStore { static func isValid(_ session: EditSession) -> Bool { true } }
struct SearchProvider {}
final class Model {
    var controller: Controller? = Controller()
    var settings = EnclaveSettings(), debugUnblocked = false, hasFullAccess = true
    var gate: AIGate?, afterConsent: (() -> Void)?, coach: Int?, coachTouched = false
    var errorMessage: String? = "error", partialResult: String?, runOrigin: RunOrigin?
    var isRunning = false, runToken = 42
    enum Status { case running, failed }
    var quickStatus: Status?
    func endQuickMode(_ status: Status) {}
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
        client.stream(messages)
        AIAccess.recordUse()
    }
    init(_ partial: Bool, _ kind: String) {
        if partial { partialResult = "partial" }
        let ask = kind == "main" ? nil : AskRequest(question: "fixture",
            forced: kind == "auto" ? nil : kind == "rewrite" ? .rewrite : .answer, fallbackAnswer: true)
        lastRun = (["fixture"], EditSession(), ask, nil, ask == nil ? .polish : .ask, false)
    }
}
func tap(_ model: Model, _ partial: Bool) {
    if partial { """ + actions[1] + " } else { " + actions[0] + r""" }
}
var failures = 0, checks = 0
for partial in [false, true] {
    func fresh(_ kind: String) -> Model {
        SettingsStore.stored = EnclaveSettings()
        Keychain.syncsToICloud = false; Keychain.pending = ""
        PrivacyConsent.isAgreed = true; AIAccess.current.allowsAI = true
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
        if !condition || LLMClient.calls != expected || BuiltinAPI.debits != expected.count || AIAccess.uses != expected.count {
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
        check(kind, [], m.gate == .consent(endpoint: "answer.invalid", previous: nil, purpose: .answer))
        m.acceptConsent(); m.acceptConsent()
        check(kind + " approved", [kind == "answer" ? SettingsStore.stored.answerBaseURL : SettingsStore.stored.baseURL])
    }
    let rewrite = fresh("rewrite"); tap(rewrite, partial)
    check("explicit rewrite only", [SettingsStore.stored.baseURL])
    let both = fresh("answer"); SettingsStore.stored.baseURL = "https://new.invalid"
    tap(both, partial); both.acceptConsent()
    check("two grants", [], both.gate == .consent(endpoint: "answer.invalid", previous: nil, purpose: .answer))
    both.acceptConsent()
    check("both approved", [SettingsStore.stored.answerBaseURL])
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
        if event == "address" { m.acceptConsent(); check("moved approved", ["https://moved.invalid"]) }
    }
}
print("F01", checks - failures, "/", checks)
exit(failures == 0 ? 0 : 1)
"""
with tempfile.TemporaryDirectory(prefix="retry-") as folder:
    src, exe = Path(folder) / "main.swift", Path(folder) / "retry"
    src.write_text(code)
    subprocess.run(["swiftc", "-suppress-warnings", "-module-cache-path", str(Path(folder) / "modules"), str(src), "-o", str(exe)], check=True)
    raise SystemExit(subprocess.run([str(exe)]).returncode)
