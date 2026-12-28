    // Inject the host, effects and platform APIs. The key handlers, reload, run,
    // Task, result acceptance, consent and file locking are the production code.
    var controller: Controller? = Controller(), settings = EnclaveSettings()
    var gate: AIGate?, afterConsent: (() -> Void)?, coach: Int?, coachTouched = false
    var debugUnblocked = false, hasFullAccess = true, isRunning = false, runToken = 0
    var task: Task<Void, Never>?, runOrigin: RunOrigin?, session: EditSession?
    var aiRow: Int?, aiExpanded = true, isComposing = false, askSelected = false
    var instruction = "", instructionCaret = 0, host = "示例通知", askAutoFill: String?
    var askAuto = false, askChoiceText = "", askChoice: AskMode?, askKind: AskMode?
    var resultUse: Int?, resultUses = [Int](), resultStale = false, stoppedAnswer: String?
    var errorMessage: String?, notice: String?, partialResult: (String, Bool?)?
    var responseSlow = false, streamingText = "", askSearching = false, askRunning = false, replyRunning = false
    var failure: LLMFailure?, failureDetail: String?, failureProvider = "", failureOnAnswerAPI = false, failureDetailShown = false
    var runStyleOverride: StylePreset?, runAnswerStyleOverride: StylePreset?, hostDocumentLive: UUID?
    var target = Target.instruction, lastRunPin: UUID?, helpWait: HelpWait?, enterCross: EnterCrossPopup?
    var helpWaitTimer: DispatchWorkItem?, helpWaitLanded: Date?, helpWaitBrushOn = false, helpWaitFlashing = false
    var quickSource: String?, quickStatus: Status?
    var helpClipboardCheck: UUID?, pinMenu: Int?, cardEditWillAppend = false
    var helpShowsPending = true, copiedSinceReply = false, clipboardSensitiveCount: Int?
    var clipboardHasNew = true, clipboardSensitive = false, clipItems = [String]()
    var requestRewritesReply = false, polishKeyHelps = false, fieldContinuesReply = false, replyTypingUnused = true
    var trialReminder = false, heightMayChange: (() -> Void)?
    static let instructionKey = "instruction", helpPinID = UUID()
    static var replyTyping: ReplyTyping?
    var engine = Engine(), proxy: Proxy? = Proxy(), replyTypingRecords = false
    var editProxy: Proxy? { proxy }
    enum Target { case instruction, host, card }
    enum Status { case running, failed, replaced, changed }
    enum Coach { case run, ask, versions }
    enum Feedback { case space }
    func readField(remember: Bool = false) -> Field { Field(text: host) }
    func setInstruction(_ s: String) { instruction = s; SharedStorage.defaults.set(s, forKey: Self.instructionKey) }
    func setAIExpanded(_ open: Bool) { aiExpanded = open }
    func beginQuickMode(source: String) { quickSource = source; quickStatus = .running }
    func clearQuickStatus() { quickStatus = nil }
    func endQuickMode(_ status: Status) { quickStatus = status }
    func showKeysToast(_ s: String) { notice = s }
    func cardMatchesField(_ s: EditSession) -> Bool { s.belongs(to: host) }
    func finishCardEdit() { target = .instruction }
    func finishComposition() { isComposing = false }
    func focusAsk() { target = .instruction }
    func syncEngine() { isComposing = false }
    func commit(_ s: String) { setInstruction(instruction + s) }
    func replace() -> Bool { false }
    func settleWrite() {}
    func whenWriteSettles(_ action: @escaping (Bool) -> Void) { action(true) }
    func replyTypingApplies(_ t: ReplyTyping) -> Bool { false }
    func markReplyTyping(_ s: EditSession, reply: Bool, copyCount: Int?, document: UUID?, authorizationID: String? = nil) {}
    func markHelpCopyUsed(count: Int) {}
    func noteReplyTyped(_ s: String) {}
    func noteHostTyped(_ n: Int) {}
    func leaveReplyTyping() {}
    func coachTapped(_ c: Coach) {}
    func keyFeedback(for: Feedback) {}
    func refreshHostState() {}
    func refreshAIAccess() {}
    func selectEngine() {}
    func startCoach(_ n: Int) {}
    func celebrate(replaced: Bool) {}
    func endCelebration() {}
    func sparkleTapped() { fatalError("unexpected quick mode") }
    func noteClipboardRefused(_ count: Int, from: ClipboardHistory.ReadSource) { fatalError("unexpected refusal") }
    func beginHelpWait(message: String, changeCount: Int?, fromPin: Bool) {
        helpWait = HelpWait(message: message, changeCount: changeCount, fromPin: fromPin, startedAt: Date())
    }
    func dispatch(_ route: String) async {
        tap(route)
        // Drain the injected clipboard callback, not an arbitrary wall-clock delay.
        if helpClipboardCheck != nil {
            await withCheckedContinuation { c in DispatchQueue.main.async { c.resume() } }
        }
        if route == "wait", helpWait != nil { runHelpWait(landed: true) }
        await task?.value
    }
    func tap(_ route: String) {
        switch route {
        case "enter": returnKey()
        case "ask": askKeyTapped()
        case "polish": polishKeyTapped()
        case "reply", "wait": helpKeyTapped()
        default:
            let key = KeySpec(cap: CGRect(x: 278, y: 105, width: 96, height: 92))
            let origin = CGPoint(x: key.cap.midX, y: key.cap.midY)
            precondition(showEnterCross(for: key, containerWidth: 390, origin: origin))
            let box = route == "up" ? enterCross!.upFrame : enterCross!.leftFrame
            if route != "center" {
                moveEnterCross(to: route == "cancel" ? .zero : CGPoint(x: box.midX, y: box.midY))
            }
            commitEnterCross()
        }
    }
}

final class UIPasteboard {
    enum Pattern { case number }
    static let general = UIPasteboard()
    let changeCount = 2, hasStrings = true, types = ["public.utf8-plain-text"], string: String? = "下周可以吗"
    func detectPatterns(for: Set<Pattern>, completion: (Result<Set<Pattern>, Error>) -> Void) {
        completion(.success([]))
    }
}
struct Field { var text: String }
struct KeySpec: Equatable { let cap: CGRect }
enum KeyboardMetrics { static let sidePadding: CGFloat = 4, topRow: CGFloat = 0 }
struct Engine { func commitComposition() -> String? { "pin" } }
final class Proxy {
    enum ReturnKey { case send }
    var returnKeyType = ReturnKey.send, sent = ""
    func insertText(_ s: String) { sent += s }
}
enum UIAccessibility {
    enum Notification { case announcement }
    static func post(notification: Notification, argument: String) {}
}
enum RimeEngine { static var correctsQwerty = false, correctsNineKey = false }
enum CorrectionMemory { static func isEnabled(nineKey: Bool) -> Bool { false } }
enum EmojiTable { static var enabled = false }
enum EmojiSuggestions { static var isEnabled = false }
enum LabCoachMark { static func take() -> Int? { nil } }
enum KeyboardStatus { static var fullAccess = true, keyboardSeen = true }
enum Loc { static var followSystemOnly = false, nameInSettings = "Test" }
func L(_ zh: String, _ en: String, _ ja: String) -> String { en }
final class Controller { var hasFullAccess = true }
struct StylePreset { var id = UUID(), name = "", displayName = "", prompt = "" }
struct EnclaveSettings {
    enum WebMode { case on, off, ask }
    var webSearchMode: WebMode? = .off, answerSearch: SearchProvider?
    var selectedStyle: StylePreset?, selectedAnswerStyle: StylePreset?, tendency = 2
    var showsPolishKey = true, showsAnswerKey = true, polishAnimation = true, pinyinDisplay = true, helpReplyUsable = true
    var baseURL = "https://a.invalid/v1", answerBaseURL = "", separateAnswer = false
    var model = "model", providerName = "test"
    var isConfigured: Bool { !baseURL.isEmpty }
    var usesAnswerEndpoint: Bool { separateAnswer && !answerBaseURL.isEmpty }
    var forAnswers: Self { usesAnswerEndpoint ? Self(baseURL: answerBaseURL) : self }
    func sameEndpoint(as s: Self) -> Bool { baseURL == s.baseURL && answerBaseURL == s.answerBaseURL && model == s.model }
    mutating func adoptEndpoint(from s: Self) { self = s }
}
enum SettingsStore {
    static var stored = EnclaveSettings(), apiKey: String?
    static func load() -> EnclaveSettings { stored }
    static func answerKey(for: EnclaveSettings) -> String? { nil }
}
enum Keychain {
    static var syncsToICloud = false
    static func isPending(_ key: String) -> Bool { false }
}
enum BuiltinAPI {
    enum Kind { case polish, answer }
    static var debits = 0
    static func take(_ kind: Kind, key: String?) -> Bool { debits += 1; return true }
    static func limitMessage(_ kind: Kind) -> String { "limit" }
}
enum AIAccess {
    struct Current { var allowsAI = true }
    static var stored = Current(), uses = 0, reminderDueToday = false
    static var current: Current {
        defer { Between.fire("access") }
        return stored
    }
    static func recordUse() { uses += 1 }
    static func markReminderShown() {}
}
enum DailyStats {
    static func add(_ name: String) {}
    static func flush() {}
}
enum UsageStats {
    enum Request {
        enum Failure {
            static let empty = "empty", search = "search"
            static func of(_ error: Error) -> String { "failed" }
        }
    }
    static var success = 0
    static func recordPolish(ms: Int, ok: Bool, styleID: UUID?, mainAPI: Bool, styleName: String?,
                             model: String, error: String?, webSearchMs: Int?) { if ok { success += 1 } }
}
enum LLMError {
    case notConfigured
    var errorDescription: String? { "unconfigured" }
}
enum LLMFailure {
    case other
    static func of(_ error: Error) -> Self { .other }
    static func detail(_ error: Error, provider: String) -> String { "detail" }
    func title(provider: String) -> String { "failed" }
}
struct LLMClient {
    var settings: EnclaveSettings, apiKey: String?, webSearch = false
    static var calls = [String](), messages = [ChatMessage](), output = ""
    static var onStream: (() -> Void)?
    func stream(_ input: [ChatMessage]) -> AsyncThrowingStream<String, Error> {
        Self.calls.append(settings.baseURL)
        Self.messages = input
        Self.onStream?()
        return AsyncThrowingStream { $0.yield(Self.output); $0.finish() }
    }
}
enum SearchProvider {
    case test
    var builtin: Bool { false }
    var name: String { "fixture" }
}
struct WebSearch {
    var settings: EnclaveSettings, apiKey: String?
    static func isConsented(_ p: SearchProvider) -> Bool { false }
    static func grantConsent(_ p: SearchProvider) { fatalError("unexpected grant") }
    static func query(for q: String) -> String { q }
    static func digest(_ s: String) -> String { s }
    func search(_ q: String) async throws -> String { fatalError("unexpected search") }
}
struct ReplyTyping {
    var left = true, fieldConfirmed = true
    static func save(_ marker: Self?) {}
    static func clearLocked() {}
    static func loadLocked() -> Self? { nil }
    func belongs(to s: EditSession) -> Bool { false }
}
enum AIHistory {
    static var records = 0
    static func record(_ s: EditSession) { records += 1 }
}
final class Defaults {
    var values = [String: Any](), syncOK = true
    @discardableResult func synchronize() -> Bool { syncOK }
    func set(_ v: Any, forKey k: String) { values[k] = v }
    func removeObject(forKey k: String) { values[k] = nil }
    func object(forKey k: String) -> Any? { values[k] }
    func integer(forKey k: String) -> Int { values[k] as? Int ?? 0 }
    func data(forKey k: String) -> Data? { values[k] as? Data }
    func string(forKey k: String) -> String? { values[k] as? String }
    func stringArray(forKey k: String) -> [String]? {
        let value = values[k] as? [String]
        if k == "consent.endpoints" { Between.fire("address") }
        return value
    }
}
/// Runs once, between two reads of the check that comes right before a request.
enum Between {
    static var point = "", change: (() -> Void)?
    static func fire(_ now: String) {
        guard now == point, let run = change else { return }
        change = nil
        run()
    }
}
enum SharedStorage {
    static var defaults = Defaults(), appGroupID: String? = "invalid.fixture", isShared = true
    static let folder = URL(fileURLWithPath: CommandLine.arguments[1], isDirectory: true)
    static var root = folder
    static func container(_ id: String) -> URL? { root }
}
enum Role {
    static var keyboard = true
    // The App publishes a change. With unseen, the keyboard keeps its old values.
    static func app(unseen: Bool = false, _ change: () -> Void) {
        let before = SharedStorage.defaults.values
        keyboard = false
        change()
        keyboard = true
        if unseen { SharedStorage.defaults.values = before }
    }
    static func forget() {
        for name in [".history.version", ".history.first"] {
            try? FileManager.default.removeItem(at: SharedStorage.folder.appendingPathComponent(name))
        }
    }
}

var checks = 0, failures = 0
let routes = ["enter", "ask", "polish", "reply", "up", "left", "center"]
var publishes = false
@MainActor func fresh(_ route: String) -> Model {
    SharedStorage.defaults = Defaults()
    SharedStorage.root = SharedStorage.folder
    SettingsStore.stored = EnclaveSettings()
    Role.forget()
    PrivacyConsent.agree()
    ConsentStore.grant("a.invalid")
    // Both an install that never published a change and one that did are used by the cases.
    if publishes { Role.app { PrivacyConsent.agree() } }
    let model = Model()
    model.setInstruction(route == "wait" ? "" : "示例要求")
    AIHistory.records = 0; AIAccess.uses = 0; UsageStats.success = 0; BuiltinAPI.debits = 0
    LLMClient.onStream = nil; LLMClient.calls = []; LLMClient.messages = []; Between.change = nil
    LLMClient.output = ["ask", "left"].contains(route) ? "问答\n合成结果" :
                       ["enter", "center"].contains(route) ? "改写\n合成结果" : "合成结果"
    return model
}
@MainActor func check(_ ok: Bool, _ model: Model, _ route: String, _ event: String) {
    checks += 1
    if !ok {
        failures += 1
        print("FAIL", route, event, "calls", LLMClient.calls.count, "debits", BuiltinAPI.debits,
              "uses", AIAccess.uses, "saved", AIHistory.records, "card", model.session?.current != nil,
              "feedback", model.errorMessage != nil || model.gate != nil || model.notice != nil)
    }
}
let lockFile = SharedStorage.folder.appendingPathComponent(".history.lock")
let versionFile = SharedStorage.folder.appendingPathComponent(".history.version")
for route in routes + ["wait"] {
    for event in ["normal", "sync", "saveSync", "readOnly", "app-sync", "app-saveSync"] {
        publishes = event.hasPrefix("app-")
        defer { publishes = false }
        let model = fresh(route)
        switch event {
        case "sync", "app-sync": SharedStorage.defaults.syncOK = false
        case "readOnly":
            // Same inode as the older build. Reading and taking flock must suffice.
            if !FileManager.default.fileExists(atPath: lockFile.path) { try! Data().write(to: lockFile) }
            try! FileManager.default.setAttributes([.posixPermissions: 0o400], ofItemAtPath: lockFile.path)
        case "saveSync", "app-saveSync": LLMClient.onStream = { SharedStorage.defaults.syncOK = false }
        default: break
        }
        await model.dispatch(route)
        if event == "readOnly" {
            try! FileManager.default.setAttributes([.posixPermissions: 0o600], ofItemAtPath: lockFile.path)
        }
        let request = LLMClient.messages.last?.content ?? ""
        let context = request.contains("示例通知") && (route == "wait" || request.contains("示例要求"))
        let reply = ["reply", "wait"].contains(route)
        let shown = model.session?.current == "合成结果" && model.session?.currentIsReply == reply
            && model.session?.currentIsAnswer == ["ask", "left"].contains(route) && model.gate == nil
            && model.errorMessage == nil && model.helpWait == nil && model.lastRunAccepted
        check(!model.isRunning && shown && context && LLMClient.calls == ["https://a.invalid/v1"]
              && SessionStore.load() == model.session, model, route, event)
    }
}
extension Model {
    var pendingID: String? { lastRun?.pending.historyID }
    var lastRunAccepted: Bool { AIAccess.uses == 1 && UsageStats.success == 1 && BuiltinAPI.debits == 1 && AIHistory.records == 1 }
}
print("T147 available/recovered \(checks - failures)/\(checks)")
let beforeBlocks = checks, earlierFailures = failures
for route in routes + ["wait"] {
    for event in ["open", "damaged", "lost", "unseen", "unseen-sync", "access", "privacy", "denied"] {
        publishes = event != "open"
        defer { publishes = false }
        let model = fresh(route)
        switch event {
        case "open": SharedStorage.root = SharedStorage.folder.appendingPathComponent("missing")
        case "damaged": try! Data("x".utf8).write(to: versionFile)
        case "lost": Role.app { SharedPrivacyLock.history.change {} }; Role.forget()
        case "unseen", "unseen-sync":
            // The App withdrew consent. The keyboard still reads the old agreement.
            Role.app(unseen: true) { PrivacyConsent.revoke() }
            SharedStorage.defaults.syncOK = event == "unseen"
        case "access": model.controller?.hasFullAccess = false; model.hasFullAccess = false
        case "privacy": Role.app { PrivacyConsent.revoke() }
        case "denied": Role.app { ConsentStore.revoke() }
        default: fatalError()
        }
        await model.dispatch(route)
        let denied = event != "denied" || model.gate != nil
        model.dismissGate()
        check(denied && !model.isRunning && model.session == nil && LLMClient.calls.isEmpty && AIHistory.records == 0
              && UsageStats.success == 0 && BuiltinAPI.debits == 0 && AIAccess.uses == 0, model, route, event)
        if ["open", "damaged", "lost", "unseen"].contains(event) {
            SharedStorage.root = SharedStorage.folder
            var reset = false
            // Opening the App repairs an unfinished change. Consent has to be given again unless
            // only the version file is missing.
            Role.app {
                reset = SharedPrivacyLock.history.recover { PrivacyConsent.resetLocked() }
                if event == "damaged" || event == "unseen" {
                    precondition(!PrivacyConsent.isAgreed && PrivacyConsent.needsPrompt)
                    PrivacyConsent.agree()
                }
            }
            check(reset == (event == "damaged" || event == "unseen"), model, route, event + "-recover")
            await model.dispatch(route)
            check(model.lastRunAccepted && model.session?.current == "合成结果", model, route, event + "-new-tap")
        }
    }
}
print("T147 required blocks and explicit new taps \(checks - beforeBlocks - failures + earlierFailures)/\(checks - beforeBlocks)")
let beforeEdges = checks, blockedFailures = failures
for key in ["webSearch.consented", "webSearch.consented.kimi", "webSearch.consented.qwen",
            "webSearch.consented.glm", "webSearch.consented.hunyuan", "aiAccess.unlocked", "aiAccess.usesDay",
            "aiAccess.trialStartedAt", "aiAccess.usesCount", "builtin.answer.2001-01-01", "sync.keyBindings"] {
    let m = fresh("ask")
    let defaults = SharedStorage.defaults
    defaults.syncOK = false
    defaults.values[key] = true
    // The App removed a permission still present in the keyboard's cache.
    Role.app(unseen: true) { SharedPrivacyLock.history.change { defaults.removeObject(forKey: key) } }
    await m.dispatch("ask")
    check(LLMClient.calls.isEmpty && BuiltinAPI.debits == 0 && m.session == nil, m, key, "stale")
}
for route in ["enter", "ask", "polish"] {
    for event in ["stop", "access", "revoke", "moved", "stale-grant", "stale-clear", "stale-delete", "seen-grant", "seen-clear", "seen-delete"] {
        let m = fresh(route)
        m.tap(route)
        let pending = m.task
        // No actor suspension between key press and the simulated change in the App.
        let unseen = event.hasPrefix("stale")
        switch event {
        case "stop": m.tap(route)
        case "access": m.controller?.hasFullAccess = false
        case "revoke": Role.app { PrivacyConsent.revoke() }
        case "moved": SettingsStore.stored.baseURL = "https://b.invalid"
        case "stale-grant", "seen-grant": Role.app(unseen: unseen) { PrivacyConsent.revoke(); PrivacyConsent.agree() }
        case "stale-clear", "seen-clear":
            Role.app(unseen: unseen) { SharedPrivacyLock.history.change { SessionStore.revokeLocked() } }
        case "stale-delete", "seen-delete":
            let id = m.pendingID!
            Role.app(unseen: unseen) { SharedPrivacyLock.history.change { SessionStore.revokeLocked(id: id) } }
        default: fatalError()
        }
        SharedStorage.defaults.syncOK = false
        await pending?.value
        check(pending != nil && !m.isRunning && LLMClient.calls.isEmpty && BuiltinAPI.debits == 0
              && AIHistory.records == 0 && AIAccess.uses == 0 && m.session == nil, m, route, event)
    }
    for event in ["new-address", "decline", "old-confirmation"] {
        let m = fresh(route)
        SettingsStore.stored.baseURL = "https://b.invalid"
        m.reload()
        m.tap(route)
        let asked = m.gate != nil && LLMClient.calls.isEmpty && BuiltinAPI.debits == 0
        if event == "decline" { m.dismissGate() }
        else {
            if event == "old-confirmation" { SettingsStore.stored.baseURL = "https://c.invalid" }
            m.acceptConsent()
        }
        await m.task?.value
        let allowed = event == "new-address"
        check(asked && LLMClient.calls == (allowed ? ["https://b.invalid"] : [])
              && BuiltinAPI.debits == (allowed ? 1 : 0) && m.lastRunAccepted == allowed
              && !ConsentStore.isConsented("c.invalid"), m, route, event)
    }
    let m = fresh(route)
    await m.dispatch(route)
    LLMClient.output = "第二个结果"
    await m.dispatch(route)
    m.showVersion(offset: -1)
    check(m.session?.current == "合成结果", m, route, "previous")
    m.showVersion(offset: 1)
    check(m.session?.current == "第二个结果" && SessionStore.load() == m.session
          && BuiltinAPI.debits == 2 && AIAccess.uses == 2 && LLMClient.calls.count == 2, m, route, "next")
}
// An empty field always matches the last session. A reply to a new message must still open its own entry.
for route in ["ask", "polish"] {
    let m = fresh(route)
    if route == "ask" { m.host = "" }
    await m.dispatch(route)
    let earlier = m.session
    m.host = ""
    LLMClient.output = ""
    await m.dispatch("reply")
    check(earlier != nil && m.errorMessage != nil && m.session == earlier && SessionStore.load() == earlier,
          m, route, "failed reply keeps card")
    LLMClient.output = "新的回复"
    await m.dispatch("reply")
    let reply = m.session
    check(reply?.versions == ["新的回复"] && reply?.currentIsReply == true && reply?.historyID != earlier?.historyID
          && SessionStore.load() == reply, m, route, "reply opens entry")
    LLMClient.output = "同一句再回"
    await m.dispatch("reply")
    check(m.session?.versions == ["新的回复", "同一句再回"] && m.session?.historyID == reply?.historyID, m, route, "same message")
}
for event in ["host", "composing", "cancel", "empty", "host-only", "instruction-only"] {
    let m = fresh("ask")
    switch event {
    case "host": m.target = .host; m.returnKey()
    case "composing": m.isComposing = true; m.returnKey()
    case "cancel": m.tap("cancel")
    case "empty": m.setInstruction(""); m.host = ""; m.returnKey()
    case "host-only": m.setInstruction(""); await m.dispatch("ask")
    default: m.host = ""; await m.dispatch("ask")
    }
    let sent = event.hasSuffix("-only")
    check(m.lastRunAccepted == sent && LLMClient.calls.count == (sent ? 1 : 0)
          && m.proxy?.sent == (event == "host" ? "\n" : ""), m, "target", event)
}
// F05: only a separate answer API is set up. Asking uses it alone. Rewriting still needs the main API.
for route in ["ask", "left", "enter", "center", "polish", "up", "reply"] {
    for event in ["consented", "new", "unusable"] {
        let m = fresh(route)
        SettingsStore.stored.baseURL = ""
        SettingsStore.stored.separateAnswer = true
        SettingsStore.stored.answerBaseURL = event == "unusable" ? "" : "https://b.invalid"
        ConsentStore.revoke()
        if event == "consented" { ConsentStore.grant("b.invalid") }
        LLMClient.output = "问答\n合成结果"
        m.reload()
        await m.dispatch(route)
        let asks = ["ask", "left", "enter", "center"].contains(route) && event != "unusable"
        if asks && event == "new" {
            check(m.gate == .consent(endpoint: "b.invalid", previous: nil, purpose: .answer) && LLMClient.calls.isEmpty
                  && BuiltinAPI.debits == 0, m, route, "answer-only-ask-first")
            m.acceptConsent()
            await m.task?.value
        }
        check(LLMClient.calls == (asks ? ["https://b.invalid"] : []) && BuiltinAPI.debits == (asks ? 1 : 0)
              && m.lastRunAccepted == asks && (!asks || m.session?.currentIsAnswer == true)
              && (asks || m.gate != nil || m.errorMessage != nil), m, route, "answer-only-" + event)
    }
}
// F05: revoking the answer address blocks the next question.
for route in ["ask", "enter"] {
    let m = fresh(route)
    SettingsStore.stored.baseURL = ""
    SettingsStore.stored.separateAnswer = true
    SettingsStore.stored.answerBaseURL = "https://b.invalid"
    ConsentStore.revoke(); ConsentStore.grant("b.invalid")
    LLMClient.output = "问答\n合成结果"
    m.reload()
    await m.dispatch(route)
    ConsentStore.revoke()
    await m.dispatch(route)
    check(LLMClient.calls == ["https://b.invalid"] && BuiltinAPI.debits == 1
          && m.gate == .consent(endpoint: "b.invalid", previous: nil, purpose: .answer), m, route, "answer-only-revoked")
}
// F14: with both APIs set up and only the answer address allowed, an explicit question goes there alone.
// Rewriting, replies and automatic detection use the polish address, so they ask first.
for route in ["polish", "up", "reply", "ask", "enter", "center", "left"] {
    let m = fresh(route)
    SettingsStore.stored.separateAnswer = true
    SettingsStore.stored.answerBaseURL = "https://b.invalid"
    ConsentStore.revoke(); ConsentStore.grant("b.invalid")
    m.reload()
    await m.dispatch(route)
    if ["ask", "left"].contains(route) {
        check(LLMClient.calls == ["https://b.invalid"] && BuiltinAPI.debits == 1 && m.gate == nil
              && m.session?.currentIsAnswer == true && !ConsentStore.isConsented("a.invalid"), m, route, "answer-consent-only")
        continue
    }
    check(LLMClient.calls.isEmpty && BuiltinAPI.debits == 0
          && m.gate == .consent(endpoint: "a.invalid", previous: nil, purpose: .polish), m, route, "answer-consent-only")
}
// Another keyboard saved a newer session while this request was running. Keep the newer one.
for route in ["enter", "ask", "polish"] {
    let m = fresh(route)
    SharedStorage.defaults.syncOK = false
    LLMClient.onStream = { SharedStorage.defaults.values["session.revision"] = "newer" }
    await m.dispatch(route)
    check(!m.isRunning && LLMClient.calls.count == 1 && m.session == nil && AIHistory.records == 0
          && AIAccess.uses == 0, m, route, "newer-revision")
}
// The App finishes a change while the keyboard is still going through the check right before the request.
func changeInApp(_ change: String) {
    Role.app {
        switch change {
        case "withdrawn": PrivacyConsent.revoke()
        case "regranted": PrivacyConsent.revoke(); PrivacyConsent.agree()
        case "moved": SharedPrivacyLock.history.change { SettingsStore.stored.baseURL = "https://b.invalid" }
        case "address": ConsentStore.revoke("a.invalid")
        default: PrivacyConsent.agree()
        }
    }
}
let beforeRaces = checks, otherFailures = failures
for published in [false, true] {
    for route in routes where route != "reply" {
        for (point, change) in [("access", "withdrawn"), ("access", "regranted"), ("access", "moved"), ("address", "withdrawn"),
                                ("address", "regranted"), ("address", "moved"), ("address", "address"),
                                ("access", "unrelated"), ("address", "unrelated")] {
            publishes = published
            defer { publishes = false }
            let m = fresh(route)
            m.tap(route)
            let pending = m.task
            Between.point = point
            Between.change = { changeInApp(change) }
            await pending?.value
            let event = "during-check-\(point)-\(change)"
            if change == "unrelated" {
                check(pending != nil && Between.change == nil && m.lastRunAccepted && LLMClient.calls.count == 1, m, route, event)
                continue
            }
            check(pending != nil && Between.change == nil && !m.isRunning && m.session == nil && LLMClient.calls.isEmpty
                  && BuiltinAPI.debits == 0 && AIAccess.uses == 0 && AIHistory.records == 0, m, route, event)
        }
    }
}
// The same while the first answer is being handed over to the answer API: no second debit, no second request.
for (point, change) in [("access", "withdrawn"), ("access", "regranted"), ("address", "withdrawn"), ("address", "regranted"),
                        ("access", "unrelated")] {
    let m = fresh("enter")
    SettingsStore.stored.separateAnswer = true
    SettingsStore.stored.answerBaseURL = "https://c.invalid"
    ConsentStore.grant("c.invalid", retaining: "a.invalid")
    m.reload()
    LLMClient.output = "问答\n合成结果"
    LLMClient.onStream = {
        LLMClient.onStream = nil
        Between.point = point
        Between.change = { changeInApp(change) }
    }
    await m.dispatch("enter")
    let goesOn = change == "unrelated"
    check(Between.change == nil && !m.isRunning && LLMClient.calls == ["https://a.invalid/v1"] + (goesOn ? ["https://c.invalid"] : [])
          && BuiltinAPI.debits == (goesOn ? 2 : 1) && (m.session != nil) == goesOn && AIHistory.records == (goesOn ? 1 : 0),
          m, "enter", "during-handoff-\(point)-\(change)")
}
print("Changes during the last check \(checks - beforeRaces - failures + otherFailures)/\(checks - beforeRaces)")
// The very first change on this phone, and its version cannot be written. The keyboard still reads the old values.
let files = FileManager.default
let firstFile = SharedStorage.folder.appendingPathComponent(".history.first")
/// Files cannot be written over a folder. The production code can still remove it, as on a full disk.
func failing(_ file: URL, _ body: () -> Void) {
    try? files.removeItem(at: file)
    try! files.createDirectory(at: file, withIntermediateDirectories: false)
    body()
    try? files.removeItem(at: file)
}
/// Opening the App. Nothing was interrupted, so nothing may be reset.
func openApp(unseen: Bool = false) {
    Role.app(unseen: unseen) {
        precondition(!SharedPrivacyLock.history.recover { fatalError("nothing to repair") })
    }
}
let beforeFirst = checks, raceFailures = failures
for route in routes + ["wait"] {
    for event in ["revoked", "regranted", "address", "cleared", "no-lock", "no-lock-published", "no-lock-unwritten"] {
        publishes = event == "no-lock-published"
        defer { publishes = false }
        let m = fresh(route)
        openApp()
        let change = {
            Role.app(unseen: true) {
                switch event {
                case "regranted": PrivacyConsent.revoke(); PrivacyConsent.agree()
                case "address": ConsentStore.revoke("a.invalid")
                case "cleared": SharedPrivacyLock.history.enforce { SessionStore.revokeLocked() }
                default: PrivacyConsent.revoke()
                }
            }
        }
        switch event {
        case "no-lock", "no-lock-published": failing(lockFile, change)
        case "no-lock-unwritten": failing(lockFile) { failing(versionFile, change) }
        default: failing(versionFile, change)
        }
        await m.dispatch(route)
        m.dismissGate()
        check(!m.isRunning && m.session == nil && LLMClient.calls.isEmpty && BuiltinAPI.debits == 0
              && AIAccess.uses == 0 && AIHistory.records == 0, m, route, "first-change-" + event)
        // Opening the App, and agreeing again if it asks, brings every entry back.
        Role.app {
            _ = SharedPrivacyLock.history.recover { PrivacyConsent.resetLocked() }
            PrivacyConsent.agree()
            ConsentStore.grant("a.invalid")
        }
        await m.dispatch(route)
        check(m.lastRunAccepted && m.session?.current == "合成结果", m, route, "first-change-" + event + "-new-tap")
    }
    // Nobody changed anything. Whatever happens to the first mark, all entries keep working.
    for event in ["marked", "marked-twice", "unseen", "unseen-later", "unwritten", "unreadable", "sync", "agreed-again", "seen-change"] {
        let m = fresh(route)
        switch event {
        case "marked-twice": openApp(); openApp()
        case "unseen": openApp(unseen: true)
        // The file is there, the preference comes back only at the next opening.
        case "unseen-later": openApp(unseen: true); openApp()
        case "unwritten":
            if !files.fileExists(atPath: lockFile.path) { try! Data().write(to: lockFile) }
            try! files.setAttributes([.posixPermissions: 0o500], ofItemAtPath: SharedStorage.folder.path)
            openApp()
            try! files.setAttributes([.posixPermissions: 0o700], ofItemAtPath: SharedStorage.folder.path)
            precondition(!files.fileExists(atPath: firstFile.path))
        case "unreadable":
            openApp()
            try? files.setAttributes([.posixPermissions: 0], ofItemAtPath: firstFile.path)
        case "sync": SharedStorage.defaults.syncOK = false; openApp()
        case "agreed-again": openApp(); Role.app { PrivacyConsent.agree() }
        case "seen-change": openApp(); Role.app { SharedPrivacyLock.history.change {} }; openApp()
        default: openApp()
        }
        await m.dispatch(route)
        check(m.lastRunAccepted && m.session?.current == "合成结果" && m.gate == nil && LLMClient.calls == ["https://a.invalid/v1"],
              m, route, "never-changed-" + event)
    }
    // A new version of the policy: stop until the person agrees to it, then go on at once.
    for event in ["not-opened", "opened", "unseen"] {
        let m = fresh(route)
        SharedStorage.defaults.values["privacy.agreedVersion"] = PrivacyConsent.currentVersion - 1
        if event != "not-opened" { openApp(unseen: event == "unseen") }
        await m.dispatch(route)
        let stopped = m.gate != nil || m.errorMessage != nil || m.notice != nil
        m.dismissGate()
        check(stopped && LLMClient.calls.isEmpty && BuiltinAPI.debits == 0 && m.session == nil, m, route, "new-policy-" + event)
        Role.app { PrivacyConsent.agree() }
        await m.dispatch(route)
        check(m.lastRunAccepted && m.session?.current == "合成结果", m, route, "new-policy-agreed-" + event)
    }
}
print("First mark \(checks - beforeFirst - failures + raceFailures)/\(checks - beforeFirst)")
let deniedWait = fresh("wait")
deniedWait.tap("wait")
await withCheckedContinuation { c in DispatchQueue.main.async { c.resume() } }
let wasWaiting = deniedWait.helpWait != nil
Role.app { PrivacyConsent.revoke() }
deniedWait.runHelpWait(landed: true)
await deniedWait.task?.value
check(wasWaiting && LLMClient.calls.isEmpty && BuiltinAPI.debits == 0, deniedWait, "wait", "withdraw")
let locked = fresh("enter")
let noCreation = SharedStorage.folder.appendingPathComponent("no-creation")
try! FileManager.default.createDirectory(at: noCreation, withIntermediateDirectories: false)
try! FileManager.default.setAttributes([.posixPermissions: 0o500], ofItemAtPath: noCreation.path)
SharedStorage.root = noCreation
await locked.dispatch("enter")
check(LLMClient.calls.isEmpty && BuiltinAPI.debits == 0, locked, "lock", "creation-denied")
try! FileManager.default.setAttributes([.posixPermissions: 0o700], ofItemAtPath: noCreation.path)
await locked.dispatch("enter")
check(locked.lastRunAccepted && FileManager.default.fileExists(atPath: noCreation.appendingPathComponent(".history.lock").path),
      locked, "lock", "first-create")
print("T147 transitions \(checks - beforeEdges - failures + blockedFailures)/\(checks - beforeEdges)")
print("T147 AI routes \(checks - failures)/\(checks) passed")
exit(failures == 0 ? 0 : 1)
