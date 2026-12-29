"""F01 search decisions. Drive real prompts, the request loop and both dispatch paths on fakes."""
from pathlib import Path
from retry import code, section
import subprocess
import tempfile

# No live UI, endpoints, defaults, authorizations or network. The prompt observer
# answers exactly when the continuation is installed, so a missing prompt cannot hang.
prompt = section("    @Published var searchPrompt:", "    /// 上一次「识意」的结果")
prompt = prompt.replace("@Published ", "").replace("var searchPrompt: SearchPrompt?", """
    var searchPrompt: SearchPrompt? {
        didSet { if let prompt = searchPrompt { presented(prompt) } }
    }""")
fixture = code[:code.index("func tap(_ model:")]
fixture = fixture.replace("    var controller:", prompt + section(
    "    func searchAllowed(", "    /// 风格按钮在没开完全访问时") + "    var controller:")
fixture = fixture.replace("    static var calls =", "    var webSearch = false\n    static var calls =")
fixture = fixture.replace("Self.calls.append(settings.baseURL);", "if webSearch { searches += 1 }; Self.calls.append(settings.baseURL);")
swift = fixture + r"""
var scenario = "", searches = 0, prompts = 0, grants = 0, autoSearch: Bool?
var checks = 0, failures = 0, providerConsent = true, forcedTest = false
var beforePrompt = true, promptMatches = true, external = true
func check(_ ok: Bool, _ name: String) {
    checks += 1
    if !ok {
        failures += 1
        print("FAIL F01", external ? "external" : "builtin", scenario, name, "prompts", prompts, "searches", searches,
              "streams", LLMClient.calls.count, "debits", BuiltinAPI.debits, "grants", grants)
    }
}
struct WebSearch {
    var permit: AIWithdrawal.Permit?
    var settings: EnclaveSettings, apiKey: String?
    static func isConsented(_ p: SearchProvider) -> Bool {
        if scenario == "lateAsk" { SettingsStore.stored.webSearchMode = .ask }
        return providerConsent
    }
    static func grantConsent(_ p: SearchProvider) { grants += 1; providerConsent = true }
    static func query(for q: String) -> String { q }
    static func digest(_ results: String) -> String { results }
    func search(_ query: String) async throws -> String { searches += 1; return "fixture" }
}
enum Prompts {
    static func ask(_ q: String, context: String, forceAnswer: Bool, offline: Bool = false,
                    builtinSearch: Bool = false, results: String = "", answerStyle: Int) -> [String] { [q] }
}
func L(_ zh: String, _ en: String, _ ja: String) -> String { en }
struct ForcedSearchFailed: Error {}
extension Model {
    var askSearching: Bool { get { false } set {} }
    func askDecided(_ kind: AskMode) {}
    func presented(_ prompt: SearchPrompt) {
        prompts += 1
        beforePrompt = beforePrompt && searches == 0 && BuiltinAPI.debits == (forcedTest ? 0 : 1)
        let reopen = scenario.hasPrefix("reopen")
        promptMatches = promptMatches && prompt.disabled == (scenario == "disabled" || (reopen && prompts == 1))
            && prompt.provider == SettingsStore.stored.answerSearch
        if reopen && prompts == 1 && prompt.disabled {
            SettingsStore.stored.webSearchMode = scenario == "reopenOn" ? .on : .ask
            settings = SettingsStore.load()
            refreshSearchPrompt()
            if searchPrompt?.disabled == true { resolveSearchPrompt(allow: false) }
            return
        }
        switch scenario {
        case "privacy": PrivacyConsent.isAgreed = false; PrivacyConsent.authorizationID = nil
        case "regrant", "forceRegrant": PrivacyConsent.authorizationID = "second"
        case "address", "forceAddress": SettingsStore.stored.answerBaseURL = "https://moved.invalid"
        case "provider": SettingsStore.stored.answerSearch = nil
        case "access": controller?.hasFullAccess = false
        case "session": SessionStore.valid = false
        case "endpoint": ConsentStore.revoke()
        case "offDuring", "forceOff": SettingsStore.stored.webSearchMode = .off
        case "next": runToken += 1
        case "askToOn": SettingsStore.stored.webSearchMode = .on
        case "onToAsk": SettingsStore.stored.webSearchMode = .ask
        default: break
        }
        resolveSearchPrompt(allow: !["deny", "disabled", "forceDenied"].contains(scenario))
        resolveSearchPrompt(allow: true)  // duplicate callback has no effect
    }
    func searchRun(_ provider: SearchProvider) async throws {
        let pending = EditSession(), runSettings = settings
        struct Context { func permitsStartLocked(_ session: EditSession) -> Bool { SessionStore.valid } }
        let requestContext: Context? = Context()
        let permission = AIWithdrawal.capture(["old.invalid"], needsConsent: true)!
        let requestAuthorization = PrivacyConsent.authorizationID, token = runToken
        let forced = forcedTest, answerKey: String? = nil
        let ask: AskRequest? = AskRequest(question: "fixture", forced: forced ? .answer : nil,
            fallbackAnswer: true, search: provider, forceSearch: forced)
        let answerClient: LLMClient? = LLMClient(settings: runSettings.forAnswers, apiKey: nil)
        let separateAnswer = true, canAnswer = true, answerStyle = 0
        var client = LLMClient(settings: runSettings, apiKey: nil)
        var messages = ["fixture"], mayHandOff = true, answeredByAnswerAPI = false, webSearchMs: Int?
        let firstKind: BuiltinAPI.Kind = forced ? .answer : .polish, firstKey: String? = nil
        let keys: KeyUse = forced ? .answer : .either
        try await Task { [weak self] in
""" + section("            var maySearch = ask?.search", "            func decide(") + r"""
                var first = true
""" + section("                while true {", "                    raw =") + r"""
                    if !first { client.stream(messages); autoSearch = searchAuto; return }
                    first = false
                    if !forceNow { client.stream(messages) }
                    forceNow = false
                    let wantsSearch = true
                    // Simulate a change in the App while the classification was suspended.
                    if scenario == "disabled" || scenario.hasPrefix("reopen") { SettingsStore.stored.webSearchMode = .off }
                    else if !["auto", "first", "onToAsk", "lateAsk"].contains(scenario) {
                        SettingsStore.stored.webSearchMode = .ask
                    }
""" + section("                    guard wantsSearch, let ask", "                // 中途点了停止") + r"""
        }.value
    }
}
for provider in [SearchProvider.test, .other] {
    external = !provider.builtin
    for name in ["allow", "deny", "disabled", "auto", "first", "force", "forceDenied", "forceFirst",
                 "access", "session", "endpoint", "privacy", "regrant", "address", "provider", "next",
                 "offDuring", "askToOn", "onToAsk", "lateAsk", "fresh", "forceRegrant", "forceOff", "forceAddress",
                 "reopenOn", "reopenAsk"] {
        scenario = name
        beforePrompt = true; promptMatches = true
        forcedTest = name.hasPrefix("force")
        providerConsent = ["allow", "deny", "disabled", "auto", "force", "lateAsk", "fresh"].contains(name)
        let m = Model(false, "auto")
        m.settings.separateAnswer = true
        m.settings.answerBaseURL = "https://answer.invalid/v1"
        m.settings.answerSearch = provider
        SettingsStore.stored = m.settings
        SessionStore.valid = true
        ConsentStore.revoke(); ConsentStore.grant("old.invalid"); ConsentStore.grant("answer.invalid")
        PrivacyConsent.isAgreed = true; PrivacyConsent.authorizationID = name == "fresh" ? "second" : "first"
        searches = 0; prompts = 0; grants = 0; BuiltinAPI.debits = 0; LLMClient.calls = []; autoSearch = nil
        let automatic = ["auto", "force"].contains(name)
        let allowed = automatic || ["allow", "first", "forceFirst", "askToOn", "onToAsk", "fresh", "reopenOn", "reopenAsk"].contains(name)
        let offline = ["deny", "disabled"].contains(name)
        do { try await m.searchRun(provider) } catch is CancellationError {} catch { fatalError("unexpected error") }
        let expected = (forcedTest ? [] : [m.settings.baseURL]) + (allowed || offline ? [m.settings.answerBaseURL] : [])
        let expectedPrompts = name.hasPrefix("reopen") ? 2 : (automatic || name == "lateAsk" ? 0 : 1)
        check(prompts == expectedPrompts && m.searchPrompt == nil, "prompt count")
        check(beforePrompt, "no early search or debit")
        check(promptMatches, "fresh prompt")
        check(searches == (allowed ? 1 : 0) && LLMClient.calls == expected, "dispatch")
        check(BuiltinAPI.debits == (forcedTest && !allowed ? 0 : 1), "quota")
        check(grants == (["first", "forceFirst", "reopenOn"].contains(name) ? 1 : 0), "remember only eligible consent")
        check(!allowed || autoSearch == automatic, "history auto")
    }
}
print("F01 search \(checks - failures)/\(checks) passed")
exit(failures == 0 ? 0 : 1)
"""

if __name__ == "__main__":
    with tempfile.TemporaryDirectory(prefix="search-") as folder:
        src, exe = Path(folder) / "main.swift", Path(folder) / "search"
        src.write_text(swift)
        subprocess.run(["swiftc", "-suppress-warnings", "-module-cache-path", str(Path(folder) / "modules"),
                        str(src), "-o", str(exe)], check=True)
        raise SystemExit(subprocess.run([str(exe)], timeout=20).returncode)
