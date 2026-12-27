// Synthetic faults at OS boundaries. No real app group, user content or model.
let keyboard = ["polish", "wait", "center", "ask"].contains(action)
var exactUnavailable = scenario == "normal" || scenario == "noScope" && keyboard
var preventPending = scenario == "noJournal" && keyboard
var preventFinish = false
var dropRevocation = false

func cachedView(_ actual: [String: Any]) -> [String: Any] {
    guard keyboard else { return actual }
    var cached = actual
    switch scenario {
    case "staleConsent": cached["consent.endpoints"] = ["b.invalid"]
    case "staleAccess": cached["aiAccess.unlocked"] = true
    case "staleQuota": cached["aiAccess.usesCount"] = 5
    case "staleSearch": cached["webSearch.consented.kimi"] = true
    case "staleKey": cached["sync.keychain"] = true
    case "staleSession": cached["session.revision"] = "stale"
    case "stalePrivacy": cached["privacy.agreedVersion"] = 8
    case "staleMarker": cached["history.checkVersion"] = nil
    default: break
    }
    return cached
}

func controls() {
    // The old session and request are captured before the host writes.
    guard let old = SessionStore.load(), let request = SessionStore.requestContext() else { fatalError("seed") }
    app(scenario)
    switch scenario {
    case "single":
        precondition(!SessionStore.isValid(old) && SessionStore.load() == nil)
        precondition(AIHistory.load().isEmpty)
    case "stopped":
        precondition(SessionStore.save(old, request: request))
        precondition(AIHistory.load().count == 1 && !AIHistory.isEnabled)
        return
    case "replacement":
        precondition(SessionStore.load()?.historyID == "new")
    case "settingsUnavailable":
        precondition(SettingsStore.load().baseURL == "https://b.invalid/v1")
    default: break
    }
    precondition(!SessionStore.save(old, request: request))
    if scenario == "replacement" { precondition(SessionStore.load()?.historyID == "new") }
    if scenario == "single" {
        var next = old
        next.historyID = "new"
        precondition(SessionStore.save(next, request: SessionStore.requestContext()))
        precondition(AIHistory.load().map { $0.id } == ["new"])
    }
    precondition(LLMClient.calls.isEmpty && AIAccess.usesToday == 0)
}
