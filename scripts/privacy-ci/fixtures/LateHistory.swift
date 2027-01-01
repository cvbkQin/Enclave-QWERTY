// Two processes, separate preference views, one real history file and lock.
let args = CommandLine.arguments
let scenario = ProcessInfo.processInfo.environment["T149_CASE"]!
let fm = FileManager.default
let single = scenario.contains("delete")
if args.count == 3 {
    let session = SessionStore.load()!
    let held = scenario.hasSuffix("blocked")
    if held { try fm.setAttributes([.posixPermissions: 0o500], ofItemAtPath: fixture.path) }
    if single { precondition(AIHistory.delete(session.historyID!)) }
    else { precondition(AIHistory.clear()) }
    if held { try fm.setAttributes([.posixPermissions: 0o700], ofItemAtPath: fixture.path) }
    precondition(AIHistory.load().count == (single ? 1 : 0))
    precondition(!SessionStore.isValid(session))
    exit(0)
}
try fm.createDirectory(at: fixture.appendingPathComponent("prefs"), withIntermediateDirectories: true)
PrivacyConsent.agree()
func save(_ name: String) -> EditSession {
    var s = EditSession(mode: .polish, original: name)
    s.append("one")
    precondition(SessionStore.save(s))
    _ = AIHistory.load()
    return s
}
let retained = save("keep")
var old = save("old")
if scenario.hasSuffix("unwritable") {
    let lock = fixture.appendingPathComponent(".history.lock")
    let marker = fixture.appendingPathComponent(".history.version")
    let original = try Data(contentsOf: AIHistory.fileURL!)
    for f in [lock, marker] { try fm.setAttributes([.posixPermissions: 0o400], ofItemAtPath: f.path) }
    try fm.setAttributes([.posixPermissions: 0o500], ofItemAtPath: fixture.path)
    let done = single ? AIHistory.delete(old.historyID!) : AIHistory.clear()
    try fm.setAttributes([.posixPermissions: 0o700], ofItemAtPath: fixture.path)
    for f in [lock, marker] { try fm.setAttributes([.posixPermissions: 0o600], ofItemAtPath: f.path) }
    precondition(!done && (try? Data(contentsOf: AIHistory.fileURL!)) == original)
    precondition(SessionStore.isValid(old) && AIHistory.load().count == 2)
    precondition(single ? AIHistory.delete(old.historyID!) : AIHistory.clear())
    precondition(AIHistory.load().count == (single ? 1 : 0))
    print("T149", scenario, "failed visibly; no data changed; explicit retry passed")
    exit(0)
}
let paused = AIHistory.pauseWrites()
old.append("two")
precondition(SessionStore.save(old))
let recovering = scenario.hasPrefix("recover")
if recovering {
    SharedStorage.reachable = false
    paused.signal()
    _ = AIHistory.load()
    SharedStorage.reachable = true
    precondition(SessionStore.unrecordedRevision != nil)
}
let barrier = recovering ? AIHistory.pauseWrites() : paused
if recovering { AIHistory.recoverLater() }
var snapshot = [String: Any]()
for name in try fm.contentsOfDirectory(atPath: fixture.appendingPathComponent("prefs").path) {
    snapshot[name] = SharedStorage.defaults.object(forKey: name)
}
let app = Process()
app.executableURL = URL(fileURLWithPath: args[0])
app.arguments = [args[1], "host"]
try app.run()
app.waitUntilExit()
precondition(app.terminationStatus == 0)
if scenario.contains("mixed") {
    // Both preference readers see the same old business fields and only the two new markers.
    for key in ["history.stateVersion", "history.completedVersion"] {
        snapshot[key] = SharedStorage.defaults.object(forKey: key)
    }
}
frozen = snapshot
barrier.signal()
_ = AIHistory.load()
frozen = nil
let expected = Set(single ? [retained.historyID!] : [])
func ids() -> Set<String> { Set(AIHistory.load().map(\.id)) }
let safe = ids() == expected && !SessionStore.isValid(old)
guard safe else {
    print("FAIL T149", scenario, "old entry visible", ids().contains(old.historyID!))
    exit(1)
}
let next = save("next")
precondition(ids() == expected.union([next.historyID!]))
print("T149", scenario, "kept unrelated IDs and accepted fresh session")
