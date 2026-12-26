"""Replay production continuations with an injected classification and a fake search prompt."""
import subprocess
import sys
import tempfile
from pathlib import Path

from retry import code, section

# Start after a successful, authorised first stream. The test controls classification,
# consent decisions and the point at which permissions/settings change.
swift = code[:code.index("func tap(_ model:")] + r"""
enum WebSearch {
    static func isConsented(_ provider: SearchProvider) -> Bool { false }
    static func grantConsent(_ provider: SearchProvider) { fatalError("unexpected grant") }
}
enum Prompts {
    static func ask(_ q: String, context: String, forceAnswer: Bool, offline: Bool, answerStyle: Int) -> [String] { [q] }
}
extension Model {
    func askDecided(_ mode: AskMode) {}
    func handOverToReply(_ followUp: ReplyFollowUp, pending: EditSession) {}
    func searchAllowed(_ provider: SearchProvider, forced: Bool) async -> SearchApproval? {
        if route != "external" { mutate() }
        guard route != "refused" && route != "forceDenied" else { return nil }
        return SearchApproval(provider: provider, forced: forced, automatic: false, remember: false)
    }
    func mutate() {
        switch event {
        case "access": controller?.hasFullAccess = false
        case "privacy": PrivacyConsent.isAgreed = false
        case "quota": AIAccess.current.allowsAI = false
        case "endpoint": ConsentStore.revoke()
        case "address": SettingsStore.stored.answerBaseURL = "https://changed.invalid"
        case "session": SessionStore.valid = false
        case "searchOff": SettingsStore.stored.webSearchMode = .off
        default: break
        }
    }
    func follow() async throws {
        let runSettings = settings, pending = EditSession()
        let token = runToken, requestAuthorization = PrivacyConsent.authorizationID
        let builtinApproval: SearchApproval? = nil
        let forced = route.hasPrefix("force")
        let answerClient: LLMClient? = LLMClient(settings: runSettings.forAnswers, apiKey: nil)
        var client = LLMClient(settings: runSettings, apiKey: nil)
        var reply: ReplyRequest?
        var ask: AskRequest? = AskRequest(question: "fixture", forced: nil, fallbackAnswer: true, search: .test, forceSearch: forced,
              replyFollowUp: ReplyFollowUp(messages: ["fixture"], reply: ReplyRequest(source: .init())))
        var messages = ["fixture"], maySearch = true, mayHandOff = true
        var handedToReply = false, answerLocked = false, answeredByAnswerAPI = false
        let separateAnswer = true, canAnswer = true, answerStyle = 0
        let toReply = route == "reply", wantsSearch = !toReply
        try await Task { [weak self] in
            var first = true
            var initialChargePending = forced
            let forceNow = forced, keys = forced ? Model.KeyUse.answer : .either
            let firstKind: BuiltinAPI.Kind = forced ? .answer : .polish, firstKey: String? = nil
""" + section("                while true {", "                    raw =") + r"""
                    if !first {
                        client.stream(messages)
                        return
                    }
                    first = false
                    if toReply || route == "before" { self?.mutate() }
""" + section("                    if toReply, let followUp", "                    // 换问答模型重问") + section(
    "                    guard wantsSearch, let ask", "                    searchedBy = provider.name"
) + r"""
                    // External search boundary, immediately followed by a simulated second stream.
                    if route == "external" {
                        searches += 1
                        self.mutate()
                    }
                    if route != "external" { client.stream(messages); return }
                }
        }.value
    }
}
var event = "", route = "", searches = 0, checks = 0, failures = 0
for kind in ["before", "allowed", "refused", "reply", "external", "forceAllowed", "forceDenied"] {
    for change in ["access", "privacy", "quota", "endpoint", "address", "session", "valid", "searchOff"] {
        if change == "searchOff" && !["allowed", "before", "forceAllowed"].contains(kind) { continue }
        route = kind; event = change; searches = 0
        let m = Model(false, "auto")
        m.settings.separateAnswer = true; m.settings.answerBaseURL = "https://answer.invalid/v1"
        SettingsStore.stored = m.settings
        ConsentStore.grant("old.invalid"); ConsentStore.grant("answer.invalid")
        PrivacyConsent.isAgreed = true; AIAccess.current.allowsAI = true; SessionStore.valid = true
        BuiltinAPI.debits = 0; LLMClient.calls = []
        // For external search, apply the change at the end of the simulated network wait.
        do { try await m.follow() } catch is CancellationError {} catch { fatalError("unexpected error") }
        let expected = change == "valid" && kind != "forceDenied" ? [kind == "reply" ? m.settings.baseURL : m.settings.answerBaseURL] : []
        checks += 1
        if LLMClient.calls != expected || BuiltinAPI.debits != (kind == "forceAllowed" && change == "valid" ? 1 : 0) || searches != (kind == "external" ? 1 : 0) {
            print("FAIL", kind, change, "next streams", LLMClient.calls.count)
            failures += 1
        }
    }
}
print("F01 continuations \(checks - failures)/\(checks) passed")
exit(failures == 0 ? 0 : 1)
"""
with tempfile.TemporaryDirectory(prefix="followup-") as folder:
    src, exe = Path(folder) / "main.swift", Path(folder) / "followup"
    src.write_text(swift)
    subprocess.run(["swiftc", "-suppress-warnings", "-module-cache-path", str(Path(folder) / "modules"),
                    str(src), "-o", str(exe)], check=True)
    result = subprocess.run([str(exe)], timeout=20)
    if result.returncode:
        raise SystemExit(result.returncode)

# Also run the real prompt and the two production search branches without a network.
raise SystemExit(subprocess.run([sys.executable, "-B", str(Path(__file__).with_name("search.py"))]).returncode)
