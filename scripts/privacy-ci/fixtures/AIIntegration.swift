// macOS host-only substitutes. The keyboard and host app have separate lifetimes.
extension SharedStorage {
    static func container(_ id: String) -> URL? {
        // Losing the lock is a real failure to save, unlike a false synchronize().
        failAtSave ? nil : URL(fileURLWithPath: CommandLine.arguments[1], isDirectory: true)
    }
}
enum Role {
    static let keyboard = ["polish", "ask", "wait", "center"].contains(CommandLine.arguments[3])
}
enum UIUserInterfaceStyle { case unspecified, light, dark }
enum FuzzyPinyin: String, Codable { case example }
enum DoublePinyin: String, Codable { case example }
enum DoublePinyinHintMode: String, Codable { case fixed, off }
enum QuickPunctSide: String, Codable { case right }
enum NineKeySide: String, Codable { case right }
enum SavedAPIStore {
    static func name(baseURL: String, model: String) -> String? { nil }
}
enum Keychain {
    static var syncsToICloud = false
    static func isPending(_ key: String) -> Bool { false }
    static func get(_ key: String) -> String? { "fixture" }
    static func set(_ value: String?, for key: String) {}
}
enum DailyStats {
    static func add(_ name: String, _ delta: Int = 1) {}
    static func flush() {}
}

let id = CommandLine.arguments[2], action = CommandLine.arguments[3]
let scenario = CommandLine.arguments[4]
var failAtSave = false
var denyBoth: Bool { scenario == "syncDenied" }

// Older builds interleave quota with the history snapshot. With a combined
// commit the history writer can start, but cannot read until the card is assigned.
enum Ordering {
    static let combined = false
    static let snapshot = DispatchSemaphore(value: 0)
    static let counted = DispatchSemaphore(value: 0)
    static let key = "test.t147.record"
    static func inHistory() {
        if scenario == "ordered" { Thread.current.threadDictionary[key] = true }
        if combined && scenario == "ordered" { snapshot.signal() }
        if ["paused", "lateClear", "lateDelete"].contains(scenario) {
            precondition(counted.wait(timeout: .now() + 5) == .success)
        }
    }
    static func afterDomainRead() {
        guard Thread.current.threadDictionary[key] != nil else { return }
        Thread.current.threadDictionary.removeObject(forKey: key)
        if combined {
            precondition(counted.wait(timeout: .now()) == .success)
            precondition(AIAccess.usesToday == 1)
            return
        }
        snapshot.signal()
        precondition(counted.wait(timeout: .now() + 5) == .success)
    }
    static func beforeCount() {
        if scenario == "ordered" { precondition(snapshot.wait(timeout: .now() + 5) == .success) }
    }
    static func afterCount() {
        if ["paused", "lateClear", "lateDelete"].contains(scenario) { app(scenario) }
        if !combined || scenario != "ordered" { counted.signal() }
    }
}
@discardableResult func syncResult(_ store: UserDefaults) -> Bool {
    if denyBoth || ["ordered", "syncRetry"].contains(scenario) { return false }
    return store.synchronize()
}
func app(_ operation: String) {
    let process = Process()
    process.executableURL = URL(fileURLWithPath: CommandLine.arguments[0])
    process.arguments = [CommandLine.arguments[1], id, operation, scenario]
    // waitUntilExit can pump the main run loop and let the keyboard task race ahead.
    let ended = DispatchSemaphore(value: 0)
    process.terminationHandler = { _ in ended.signal() }
    try! process.run()
    precondition(ended.wait(timeout: .now() + 5) == .success)
    precondition(process.terminationStatus == 0)
}
precondition(id.hasPrefix("test.t147.") && id.count == 42)
let defaults = SharedStorage.defaults
precondition(defaults !== UserDefaults.standard)
func recent() -> Int { UsageStats.polishRecent.count + UsageStats.answerRecent.count }

switch action {
case "agree":
    PrivacyConsent.agree()
    defaults.synchronize()
case "changed":
    var settings = SettingsStore.load()
    settings.baseURL = "https://b.invalid/v1"
    SettingsStore.save(settings)
    defaults.synchronize()
case "revoked", "regranted", "afterStream":
    PrivacyConsent.revoke()
    if action == "regranted" { PrivacyConsent.agree() }
    defaults.synchronize()
case "paused":
    AIHistory.isEnabled = false
    defaults.synchronize()
case "lateDelete":
    AIHistory.delete(SessionStore.load()!.historyID!)
    defaults.synchronize()
case "cleared", "lateClear":
    AIHistory.clear()
    defaults.synchronize()
case "cleanup":
    defaults.removePersistentDomain(forName: id)
    defaults.synchronize()
case "seed":
    // A previous release has recorded consent but no generation, revision or authorization token.
    // The same legacy payload (in particular, no keyPopup) is read by all versions.
    let settings = #"{"baseURL":"https://a.invalid/v1","model":"fixture","webSearchMode":"off"}"#
    defaults.set(Data(settings.utf8), forKey: "settings.v1")
    defaults.set(["v7", "upgrade", "failedUpgrade"].contains(scenario) ? 7 : PrivacyConsent.currentVersion, forKey: "privacy.agreedVersion")
    // Old releases did not know about the new lock or receipt.
    defaults.set("a.invalid", forKey: "consent.endpoint")
    defaults.set(["a.invalid"], forKey: "consent.endpoints")
    defaults.set(Date(), forKey: "consent.date")
    let legacy = #"{"historyID":"old","mode":"polish","original":"old","versions":["text"],"currentIndex":0,"conversation":[]}"#
    defaults.set(Data(legacy.utf8), forKey: "session.v1")
    let path = AIHistory.fileURL!
    let entry = AIHistoryEntry(id: "old", kind: .polish, date: Date(), original: "old",
                               context: "", versions: [.init(text: "text")])
    let encoder = JSONEncoder()
    encoder.outputFormatting = [.sortedKeys]
    encoder.dateEncodingStrategy = .secondsSince1970
    try FileManager.default.createDirectory(at: path.deletingLastPathComponent(), withIntermediateDirectories: true)
    try encoder.encode([entry]).write(to: path, options: .atomic)
    if !defaults.synchronize() { print("temporary suite unavailable"); exit(2) }
case "verify":
    await HistoryStore.shared.reload()
    let records = HistoryStore.shared.entries
    print("app", records.count, records.contains { $0.id == "old" }, recent(), AIAccess.usesToday)
default:
    let controller = Controller()
    let m = Model()
    m.controller = controller
    m.reload()
    let legacy = m.session?.historyID == "old"
    m.setInstruction(action == "wait" ? "" : "示例要求")
    LLMClient.output = action == "ask" ? "问答\n合成结果" : action == "center" ? "改写\n合成结果" : "合成结果"
    if scenario == "afterStream" { LLMClient.onStream = { app(scenario) } }
    if scenario == "saveDenied" { LLMClient.onStream = { failAtSave = true } }
    if ["revoked", "regranted", "cleared", "changed"].contains(scenario) {
        m.tap(action)
        if action == "wait" {
            await withCheckedContinuation { c in DispatchQueue.main.async { c.resume() } }
            if m.helpWait != nil { m.runHelpWait(landed: true) }
        }
        app(scenario)
        precondition(LLMClient.calls.isEmpty)
        await m.task?.value
    } else {
        await m.dispatch(action)
    }
    _ = AIHistory.load()
    precondition(!m.isRunning && LLMClient.calls.allSatisfy { $0 == "https://a.invalid/v1" })
    if ["lockDenied", "keyboardDenied", "revoked", "regranted", "changed", "afterStream", "saveDenied"].contains(scenario) {
        precondition(m.gate == .privacy && m.withdrawalBlock != nil && m.afterConsent == nil)
    }
    print("keyboard", legacy, m.gate != nil, m.runToken, LLMClient.calls.count, m.session?.current == "合成结果")
    withExtendedLifetime(controller) {}
    defaults.synchronize()
}
