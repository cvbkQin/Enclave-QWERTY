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
    enum Coach { case run, ask }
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
    static var current = Current(), uses = 0, reminderDueToday = false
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
    var values = [String: Any](), syncOK = true, groupOK = true, stale = false
    @discardableResult func synchronize() -> Bool { syncOK }
    func set(_ v: Any, forKey k: String) { values[k] = v }
    func removeObject(forKey k: String) { values[k] = nil }
    func object(forKey k: String) -> Any? { values[k] }
    func integer(forKey k: String) -> Int { values[k] as? Int ?? 0 }
    func data(forKey k: String) -> Data? { values[k] as? Data }
    func string(forKey k: String) -> String? { values[k] as? String }
    func stringArray(forKey k: String) -> [String]? { values[k] as? [String] }
}
enum SharedStorage {
    static var defaults = Defaults(), appGroupID: String? = "invalid.fixture", isShared = true
    static let folder = URL(fileURLWithPath: CommandLine.arguments[1], isDirectory: true)
    static var root = folder
    static func container(_ id: String) -> URL? { root }
}

var checks = 0, failures = 0
let routes = ["enter", "ask", "polish", "reply", "up", "left", "center"]
@MainActor func fresh(_ route: String) -> Model {
    SharedStorage.defaults = Defaults()
    SharedStorage.root = SharedStorage.folder
    SettingsStore.stored = EnclaveSettings()
    PrivacyConsent.agree()
    ConsentStore.grant("a.invalid")
    let model = Model()
    model.setInstruction(route == "wait" ? "" : "示例要求")
    AIHistory.records = 0; AIAccess.uses = 0; UsageStats.success = 0; BuiltinAPI.debits = 0
    LLMClient.onStream = nil; LLMClient.calls = []; LLMClient.messages = []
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
for route in routes + ["wait"] {
    for event in ["normal", "sync", "saveSync", "readOnly"] {
        let model = fresh(route)
        switch event {
        case "sync": SharedStorage.defaults.syncOK = false
        case "readOnly":
            // Same inode as the older build. Reading and taking flock must suffice.
            if !FileManager.default.fileExists(atPath: lockFile.path) { try! Data().write(to: lockFile) }
            try! FileManager.default.setAttributes([.posixPermissions: 0o400], ofItemAtPath: lockFile.path)
        case "saveSync": LLMClient.onStream = { SharedStorage.defaults.syncOK = false }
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
    var lastRunAccepted: Bool { AIAccess.uses == 1 && UsageStats.success == 1 && BuiltinAPI.debits == 1 && AIHistory.records == 1 }
}
print("T147 available/recovered \(checks - failures)/\(checks)")
let beforeBlocks = checks, earlierFailures = failures
for route in routes + ["wait"] {
    for event in ["open", "unverified", "stale", "access", "privacy", "denied"] {
        let model = fresh(route)
        switch event {
        case "open": SharedStorage.root = SharedStorage.folder.appendingPathComponent("missing")
        case "unverified": SharedStorage.defaults.syncOK = false; SharedStorage.defaults.groupOK = false
        case "stale": SharedStorage.defaults.syncOK = false; SharedStorage.defaults.stale = true
        case "access": model.controller?.hasFullAccess = false; model.hasFullAccess = false
        case "privacy": PrivacyConsent.revoke()
        case "denied": ConsentStore.revoke()
        default: fatalError()
        }
        await model.dispatch(route)
        let denied = event != "denied" || model.gate != nil
        model.dismissGate()
        check(denied && !model.isRunning && model.session == nil && LLMClient.calls.isEmpty && AIHistory.records == 0
              && UsageStats.success == 0 && BuiltinAPI.debits == 0 && AIAccess.uses == 0, model, route, event)
        if ["open", "unverified", "stale"].contains(event) {
            SharedStorage.root = SharedStorage.folder
            SharedStorage.defaults.syncOK = true; SharedStorage.defaults.stale = false
            await model.dispatch(route)
            check(model.lastRunAccepted && model.session?.current == "合成结果", model, route, event + "-new-tap")
        }
    }
}
print("T147 required blocks and explicit new taps \(checks - beforeBlocks - failures + earlierFailures)/\(checks - beforeBlocks)")
print("T147 AI routes \(checks - failures)/\(checks) passed")
exit(failures == 0 ? 0 : 1)
