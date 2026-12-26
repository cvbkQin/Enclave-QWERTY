#!/usr/bin/env python3
"""T143 F04: run real history/session stores, reply markers and keyboard save paths in isolation."""

from pathlib import Path
import re
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[2]


def read(path):
    return (ROOT / path).read_text(encoding="utf-8")


def between(source, start, end):
    first = source.index(start)
    return source[first:source.index(end, first + len(start))]


def method(source, name):
    return between(source, "func " + name + "(", "\n    }") + "\n    }"


def reply_marker_source():
    # Keep production encoding, storage and checks. Exclude all credential access
    # and supply a deterministic placeholder digest for the fixed fake field.
    reply = read("Shared/ReplyTyping.swift")
    source = between(reply, "struct ReplyTyping:", "    static func digest(")
    source += '    static func digest(_ text: String) -> String { "fixture" }\n}\n'
    source += reply[reply.index("extension ReplyTyping: Codable"):]
    if "Keychain." in source or "HMAC<" in source:
        raise ValueError("no credential access in the marker fixture")
    return source


def production():
    view = read("App/HistoryView.swift")
    # Inject a competing deletion exactly after the merge has its local snapshot.
    merge = read("App/Backup/BackupMerge.swift")
    merge_step = between(read("App/Backup/Backup.swift"), "        // 7. AI 历史。", "            report.rows.append")
    merge_logic = between(merge, "    struct HistoryResult:", "    /// 设置里属于")
    merge_logic = merge_logic.replace("guard mode == .merge", "onMerge?()\n        guard mode == .merge")
    privacy = read("App/Legal/LegalViews.swift")
    keyboard = read("Keyboard/KeyboardModel.swift")
    history = read("Shared/AIHistory.swift")
    # The only filesystem substitution is the app group container. No entitlements,
    # defaults suite, pasteboard or client are used even when run on a developer Mac.
    container = "FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: id)"
    if container not in history:
        raise ValueError("update the test's App Group substitution")
    lock = ROOT / "Shared/SharedPrivacyLock.swift"
    if lock.exists():
        history += "\n" + lock.read_text(encoding="utf-8")
    history = history.replace(container, "SharedStorage.container(id)")
    buttons = re.findall(r"role: \.destructive\) \{ (store\.clear\(\)) \}", view)
    if len(buttons) != 2 or "store.delete(entry.id)" not in view:
        raise ValueError("expected history list, settings and delete actions")
    privacy_clear = between(privacy, "case .history:\n", "case .learning:")
    model = "\n".join(method(keyboard, name) for name in (
        "showVersion", "finishCardEdit", "markSessionUsed", "markReplyTyping",
        "persistReplyTyping", "storeReplyTyping", "reloadReplyTypingIfCleared",
        "replyTypingApplies", "replyTypingHidingNotice", "compareReplyTyping",
        "replyTypingFieldUnknown", "dropStaleSessionOnAppear", "reappearReplyTyping",
        "finishAppearAfterKey"))
    session = between(keyboard, "var session: EditSession? {", "\n    }") + "\n    }"
    request = between(keyboard, "let requestDocument = hostDocumentLive", "let styleID =")
    # Pause inside the actual completion path, immediately before the marker starts.
    finish = between(keyboard, "guard SessionStore.save(updated)", "// 帮回过一次")
    if finish.count("self.markReplyTyping(") != 1:
        raise ValueError("check the reply completion boundary")
    finish = finish.replace("self.markReplyTyping(", "interrupt()\nself.markReplyTyping(")
    # Stop just before writing to the real pasteboard. The save has already run.
    copy = between(keyboard, "func copy() {", "UIPasteboard.general.string = text")
    if "SessionStore.save(" not in copy:
        raise ValueError("check the copy save path")
    restore = between(keyboard, "func dropStaleSessionOnAppear(", "session = SessionStore.load()")
    if not restore:
        raise ValueError("check the reappearance path")
    return "\n".join([
        between(read("Shared/LLMClient.swift"), "struct ChatMessage:", "\nenum LLMError"),
        read("Shared/EditSession.swift"), history, read("Shared/PrivacyConsent.swift"), reply_marker_source(),
        "var onMerge: (() -> Void)?",
        "enum BackupMerge {", between(merge, "    enum Mode:", "\n"), merge_logic, "}",
        "func restore(_ history: [AIHistoryEntry]?, _ mode: BackupMerge.Mode) {", merge_step, "_ = added" if "let added =" in merge_step else "", "} }",
        "final class HistoryStore { static let shared = HistoryStore()",
        "var entries: [AIHistoryEntry] = []; var loadRevision = 0",
        method(view, "delete"), method(view, "clear"), "}",
        "func remove(_ route: String, _ id: String) { let store = HistoryStore.shared",
        "store.entries = AIHistory.load(); let entry = store.entries.first { $0.id == id }!",
        'switch route { case "list": ' + buttons[0],
        'case "settings": ' + buttons[1],
        'case "privacy": ' + privacy_clear.split("case .history:")[1],
        'case "delete": store.delete(entry.id)',
        'default: fatalError("route") } }',
        KEYBOARD, session, model, copy, "_ = text }",
        "func complete(_ updated: EditSession, isReply: Bool = true, interrupt: () -> Void) throws {",
        "let reply: FakeReply? = isReply ? FakeReply() : nil", request, finish, "}",
        "func reopen() { session = SessionStore.load() }",
        "func replace() { markSessionUsed(.replaced) }", "}",
    ])


FIXTURES = r"""
import Foundation
let fixture = URL(fileURLWithPath: CommandLine.arguments[1], isDirectory: true)
struct FakeDefaults {
    // The two processes share only this disposable fixture. Count marker writes
    // by this process, including any later erased on keyboard reappearance.
    static var writes = 0
    static var accessible = true
    @discardableResult func synchronize() -> Bool { Self.accessible }
    private func url(_ key: String) -> URL { fixture.appendingPathComponent(key) }
    func object(forKey key: String) -> Any? {
        guard let data = try? Data(contentsOf: url(key)) else { return nil }
        return try! PropertyListSerialization.propertyList(from: data, format: nil)
    }
    func data(forKey key: String) -> Data? { object(forKey: key) as? Data }
    func integer(forKey key: String) -> Int { object(forKey: key) as? Int ?? 0 }
    func set(_ value: Any, forKey key: String) {
        if key == ReplyTyping.key { Self.writes += 1 }
        let data = try! PropertyListSerialization.data(fromPropertyList: value, format: .binary, options: 0)
        try! data.write(to: url(key), options: .atomic)
    }
    func removeObject(forKey key: String) {
        try? FileManager.default.removeItem(at: url(key))
    }
}
enum SharedStorage {
    static let defaults = FakeDefaults()
    static let appGroupID: String? = "invalid.fixture"
    static let isShared = true
    static func container(_ id: String) -> URL? { fixture }
}
func L(_ zh: String, _ en: String, _ ja: String) -> String { en }
enum UIPasteboard {
    static let general = FakeReply()
}
struct FakeReply { let changeCount = 12 }
enum ReplyTypingKey {
    static let isLoaded = true
    static func current() -> Int { 0 }
    static var removals = 0
    static func remove() { removals += 1 }
}
"""

KEYBOARD = r"""
final class Keyboard {
    enum Target { case card, host }
    enum ResultUse { case replaced, inserted }
    enum Coach { case versions }
    static var replyTyping: ReplyTyping?
    var replyTypingVerdict = true, replyTypingAwaitingKey = false, replyTypingParked = false
    var hostDocumentID: UUID?, hostDocumentLive: UUID?
    var appearToken = 0
    let replyTypingUnused = true, hostCleared = false
    func hostField() -> ReplyTyping.Field? { "fixture field" }
    func aiLabelMayChange() {}
    func dropStaleSessionAfterAppear() {} // the synthetic host never changes fields
    var target = Target.host, restingTarget = Target.host
    var resultStale = false
    var cardSelection: Int?, cardMenu: Int?, resultUse: ResultUse?
    var resultUses: Set<ResultUse> = []
    var stoppedAnswer: String?
    var hasResult: Bool { session?.current != nil }
    var cardDraft = "synthetic edit"
    func coachTapped(_ step: Coach) {}
    func finishComposition() {}
    func markAskUsed() {}
"""

CASES = r"""
// Stall only the keyboard's private queue so the App can delete while a real
// AIHistory.record is queued. The production lock and queue remain unchanged.
extension AIHistory {
    static func pauseWrites() -> DispatchSemaphore {
        let entered = DispatchSemaphore(value: 0), resume = DispatchSemaphore(value: 0)
        queue.async {
            entered.signal()
            precondition(resume.wait(timeout: .now() + 10) == .success)
        }
        precondition(entered.wait(timeout: .now() + 10) == .success)
        return resume
    }
}
let staleFile = fixture.appendingPathComponent("stale-fixture.json")
if CommandLine.arguments.count > 2 {
    switch CommandLine.arguments[2] {
    case "restart":
        let old = try! JSONDecoder().decode(EditSession.self, from: Data(contentsOf: staleFile))
        SessionStore.save(old)
        AIHistory.record(old)
        _ = AIHistory.load()
    case "regrant":
        PrivacyConsent.revoke()
        PrivacyConsent.agree()
    case "newer", "same-index":
        var updated = SessionStore.load()!
        if CommandLine.arguments[2] == "newer" {
            updated.append("synthetic next version")
            updated.markReply(.init(message: "synthetic next request"))
        } else {
            PrivacyConsent.revoke()
            PrivacyConsent.agree()
        }
        let model = Keyboard()
        model.hostDocumentLive = UUID()
        try! model.complete(updated) {}
        precondition(ReplyTyping.load()?.document == model.hostDocumentLive)
        _ = AIHistory.load()
    default:
        remove(CommandLine.arguments[2], CommandLine.arguments[3])
    }
    exit(0)
}
var failures = 0, checks = 0
func check(_ ok: Bool, _ label: String) {
    checks += 1
    if !ok { print("FAIL F04 \(label)"); failures += 1 }
}
func save(_ label: String) -> EditSession {
    var seed = EditSession(mode: .polish, original: label)
    seed.append("synthetic v1")
    seed.append("synthetic v2")
    SessionStore.save(seed)
    precondition(AIHistory.load().contains { $0.id == seed.historyID })
    return seed
}
func app(_ route: String, _ session: EditSession) {
    // Meanwhile, keep the keyboard process alive with its original in-memory session.
    let task = Process()
    task.executableURL = URL(fileURLWithPath: CommandLine.arguments[0])
    task.arguments = [fixture.path, route, session.historyID!]
    try! task.run()
    task.waitUntilExit()
    precondition(task.terminationStatus == 0)
}
func ids() -> Set<String> { Set(AIHistory.load().map(\.id)) }
// A pre-upgrade session may have neither an ID nor a clear generation.
let legacy = try! JSONDecoder().decode(EditSession.self, from: Data(#"{"mode":"write","original":"fixture","versions":["v1"],"currentIndex":0,"conversation":[]}"#.utf8))
SessionStore.save(legacy)
check(ids().isEmpty && SessionStore.load() == legacy, "legacy/before-first-clear")
AIHistory.clear()
SessionStore.save(legacy)
check(ids().isEmpty && SessionStore.load() == nil, "legacy/after-clear")
for route in ["list", "settings", "privacy", "delete"] {
    for action in ["reopen", "version", "edit", "copy", "replace", "late", "record"] {
        AIHistory.clear()
        let other = save("other")
        let old = save("old")
        let model = Keyboard()
        model.session = old
        app(route, old)
        let expected: Set<String> = route == "delete" ? [other.historyID!] : []
        let name = "\(route)/\(action)"
        precondition(ids() == expected)
        switch action {
        case "reopen": model.reopen()
        case "version": model.showVersion(offset: -1)
        case "edit": model.target = .card; model.finishCardEdit()
        case "copy": model.copy()
        case "replace": model.replace()
        case "late":
            var updated = old
            updated.append("synthetic late result")
            SessionStore.save(updated)
        case "record": AIHistory.record(old)
        default: fatalError()
        }
        let absent = ids() == expected
        let forgotten = SessionStore.load() == nil
        check(absent && forgotten && (action != "reopen" || model.session == nil),
              "\(name) historyAbsent=\(absent) storedSessionAbsent=\(forgotten)")
    }
    AIHistory.clear()
    var queued = save("queued")
    queued.append("queued update")
    let resume = AIHistory.pauseWrites()
    SessionStore.save(queued)
    app(route, queued)
    resume.signal()
    check(ids().isEmpty && SessionStore.load() == nil, "\(route)/queued")
    try! JSONEncoder().encode(queued).write(to: staleFile)
    app("restart", queued)
    check(ids().isEmpty && SessionStore.load() == nil, "\(route)/restart")
    AIHistory.clear()
    let old = save("previous")
    var pending = EditSession(mode: .write, original: "synthetic first request")
    app(route, old)
    pending.append("synthetic delayed result")
    SessionStore.save(pending)
    let expected: Set<String> = route == "delete" ? [pending.historyID!] : []
    check(ids() == expected && SessionStore.load()?.historyID == expected.first, "\(route)/firstInFlight")
    let fresh = save("fresh")
    SessionStore.save(old)
    check(ids() == expected.union([fresh.historyID!]) && SessionStore.load() == fresh, "\(route)/fresh-survives-stale")
}
AIHistory.clear()
let old = save("unrelated")
let current = save("current")
app("delete", old)
check(ids() == [current.historyID!] && SessionStore.load() == current, "delete/unrelated")
var fixtureSession = EditSession(mode: .write, original: "backup-only")
fixtureSession.append("fictional result")
let backupOnly = AIHistoryEntry(session: fixtureSession)!
for route in ["list", "delete"] {
    AIHistory.clear()
    let local = save("local-only")
    let done = DispatchGroup()
    onMerge = {
        // If the restore is serialized, deletion waits for the commit. Otherwise it
        // completes before the old merge writes back. In either order it must stick.
        done.enter()
        DispatchQueue.global().async {
            if route == "list" { AIHistory.clear() } else { AIHistory.delete(local.historyID!) }
            done.leave()
        }
        _ = done.wait(timeout: .now() + 0.5)
    }
    restore([backupOnly], .merge)
    precondition(done.wait(timeout: .now() + 5) == .success)
    onMerge = nil
    check(!ids().contains(local.historyID!), "restore/\(route)/local-only")
    if route == "delete" { check(ids() == [backupOnly.id], "restore/keep-independent") }
    restore([backupOnly], .replace)
    check(ids() == [backupOnly.id], "restore/\(route)/explicit")
}
AIHistory.clear()
let ongoing = save("disabled-current")
AIHistory.isEnabled = false
var edited = ongoing
edited.append("synthetic history disabled")
SessionStore.save(edited)
check(AIHistory.load().first?.versions.count == 2 && SessionStore.load() == edited, "disabled/session-kept")
print("F04 original \(checks - failures)/\(checks) passed")
let previousChecks = checks, previousFailures = failures
AIHistory.isEnabled = true

func resetMarkerTest() {
    AIHistory.clear()
    PrivacyConsent.agree()
    Keyboard.replyTyping = nil
    precondition(!ReplyTyping.stored)
}
func replySession() -> EditSession {
    var session = EditSession(mode: .polish, original: "sample")
    session.append("synthetic reply")
    session.markReply(.init(message: "synthetic request"))
    return session
}
func interrupt(_ event: String, _ session: EditSession) {
    // Privacy withdrawal removes the marker but leaves pre-existing history
    // and the saved session intact. Compare those separately from the marker.
    if event == "revoke" { PrivacyConsent.revoke() }
    else { remove(event, session.historyID!) }
    precondition(!ReplyTyping.stored)
}
func newReply() -> EditSession {
    let session = replySession()
    try! Keyboard().complete(session) {}
    precondition(ReplyTyping.load()?.belongs(to: session) == true)
    return session
}
for event in ["list", "settings", "privacy", "delete", "revoke"] {
    resetMarkerTest()
    let old = replySession(), keyboard = Keyboard()
    var reached = false
    var histories = [AIHistoryEntry](), saved: EditSession?
    var writes = 0, removals = 0
    try! keyboard.complete(old) {
        precondition(SessionStore.load()?.historyID == old.historyID && ids() == [old.historyID!])
        interrupt(event, old)
        reached = true
        histories = AIHistory.load()
        saved = SessionStore.load()
        writes = FakeDefaults.writes
        removals = ReplyTypingKey.removals
    }
    precondition(reached)
    let label = "marker/\(event)"
    let lateStart = FakeDefaults.writes - writes
    check(lateStart == 0 && !ReplyTyping.stored && ReplyTypingKey.removals == removals,
          "\(label)/late-start writes=\(lateStart) stored=\(ReplyTyping.stored)")
    check(Keyboard.replyTyping == nil, "\(label)/late-in-memory")
    let afterStart = FakeDefaults.writes
    keyboard.storeReplyTyping(park: true)
    let laterUpdates = FakeDefaults.writes - afterStart
    check(laterUpdates == 0, "\(label)/park writes=\(laterUpdates)")
    let reopening = Keyboard()
    reopening.dropStaleSessionOnAppear(document: nil)
    check(!ReplyTyping.stored && Keyboard.replyTyping == nil, "\(label)/reopen")
    check(AIHistory.load() == histories && SessionStore.load() == saved, "\(label)/history-session-unchanged")

    // A second keyboard has completed a valid new round before a delayed
    // start/park from the first keyboard. It owns both the marker and its key.
    for action in ["start", "update"] {
        resetMarkerTest()
        let original = replySession(), first = Keyboard()
        var fresh: EditSession!
        func replaceWhileWaiting() {
            interrupt(event, original)
            if event == "revoke" { PrivacyConsent.agree() }
            let suspended = Keyboard.replyTyping
            Keyboard.replyTyping = nil
            fresh = newReply()
            Keyboard.replyTyping = suspended
            writes = FakeDefaults.writes
            removals = ReplyTypingKey.removals
        }
        if action == "start" {
            try! first.complete(original, interrupt: replaceWhileWaiting)
        } else {
            try! first.complete(original) {}
            replaceWhileWaiting()
            first.storeReplyTyping(park: true)
        }
        check(ReplyTyping.load()?.belongs(to: fresh) == true && writes == FakeDefaults.writes
              && removals == ReplyTypingKey.removals, "\(label)/stale-\(action)-over-fresh")
        check(SessionStore.load()?.historyID == fresh.historyID && ids().contains(fresh.historyID!),
              "\(label)/fresh-history-session-\(action)")
    }
}
resetMarkerTest()
let unrelated = save("unrelated"), active = replySession(), keyboard = Keyboard()
try! keyboard.complete(active) { remove("delete", unrelated.historyID!) }
check(ReplyTyping.load()?.belongs(to: active) == true, "marker/delete-other/start")
keyboard.storeReplyTyping(park: true)
keyboard.dropStaleSessionOnAppear(document: nil)
check(ReplyTyping.load()?.belongs(to: active) == true && Keyboard.replyTyping?.belongs(to: active) == true,
      "marker/delete-other/park-reopen")
PrivacyConsent.revoke()
keyboard.storeReplyTyping(park: false)
check(!ReplyTyping.stored && Keyboard.replyTyping == nil, "marker/revoke/existing")
PrivacyConsent.agree()
let allowed = newReply()
check(ReplyTyping.load()?.belongs(to: allowed) == true && ids().contains(allowed.historyID!), "marker/regrant/new")

// The old process still has the same history ID, version and consent level.
// Re-consent must not confer permission on a callback from before withdrawal.
resetMarkerTest()
let waiting = replySession(), suspended = Keyboard()
let beforeRegrant = FakeDefaults.writes
try! suspended.complete(waiting) { app("regrant", waiting) }
check(FakeDefaults.writes == beforeRegrant && !ReplyTyping.stored && Keyboard.replyTyping == nil,
      "marker/regrant/old-start")
check(SessionStore.load() == waiting && PrivacyConsent.isAgreed, "marker/regrant/keep-session")
for route in ["newer", "same-index"] {
    for action in ["start", "update", "park", "background", "reload", "drop"] {
        resetMarkerTest()
        let first = Keyboard(), old = replySession()
        var writes = 0, removals = 0, fresh: ReplyTyping?
        func compete() {
            app(route, old)
            fresh = ReplyTyping.load()
            precondition(fresh?.document != nil && fresh?.historyID == old.historyID)
            writes = FakeDefaults.writes
            removals = ReplyTypingKey.removals
        }
        if action == "start" {
            try! first.complete(old, interrupt: compete)
        } else {
            try! first.complete(old) {}
            compete()
            switch action {
            case "update":
                check(!ReplyTyping.update(Keyboard.replyTyping!), "marker/process/\(route)/reject-update")
                first.reloadReplyTypingIfCleared()
            case "park", "background": first.storeReplyTyping(park: action == "park")
            case "reload": first.reloadReplyTypingIfCleared()
            case "drop": first.session = nil
            default: fatalError()
            }
        }
        let label = "marker/process/\(route)/\(action)"
        check(ReplyTyping.load() == fresh && FakeDefaults.writes == writes && ReplyTypingKey.removals == removals,
              "\(label)/preserve-current")
        check(Keyboard.replyTyping == nil, "\(label)/drop-old")
    }
}
resetMarkerTest()
// An older non-reply must not mark a newer reply on the same keyboard as "left".
let earlier = Keyboard()
var nonReply = replySession()
try! earlier.complete(nonReply) {}
nonReply.append("synthetic non-reply")
var laterMarker: ReplyTyping?
try! earlier.complete(nonReply, isReply: false) {
    var latest = nonReply
    latest.append("synthetic latest reply")
    latest.markReply(.init(message: "synthetic request"))
    try! Keyboard().complete(latest) {}
    laterMarker = ReplyTyping.load()
    precondition(laterMarker?.left == false)
}
check(ReplyTyping.load() == laterMarker && Keyboard.replyTyping?.left == false, "marker/late-non-reply")
resetMarkerTest()
let blocked = replySession()
try! Keyboard().complete(blocked) { FakeDefaults.accessible = false }
FakeDefaults.accessible = true
check(!ReplyTyping.stored && Keyboard.replyTyping == nil, "marker/lock-unavailable")
resetMarkerTest()
var hidden = replySession()
hidden.historyID = nil
let local = Keyboard()
AIHistory.isEnabled = false
try! local.complete(hidden) {}
local.storeReplyTyping(park: true)
local.dropStaleSessionOnAppear(document: nil)
check(ids().isEmpty && SessionStore.load() == hidden && Keyboard.replyTyping?.belongs(to: hidden) == true,
      "marker/no-history/park-reopen")
hidden.append("synthetic non-reply")
try! local.complete(hidden, isReply: false) {}
check(ReplyTyping.load()?.left == true && ReplyTyping.load()?.changeCount == 12,
      "marker/no-history/non-reply-keeps-copy-count")
local.showVersion(offset: -1)
local.storeReplyTyping(park: true)
local.dropStaleSessionOnAppear(document: nil)
check(local.session?.currentIsReply == true && Keyboard.replyTyping?.left == true &&
      Keyboard.replyTyping?.changeCount == 12, "marker/no-history/flip-back")
AIHistory.isEnabled = true
let markerChecks = checks - previousChecks
print("F04 marker \(markerChecks - failures + previousFailures)/\(markerChecks) passed")
print("F04 \(checks - failures)/\(checks) passed")
exit(failures == 0 ? 0 : 1)
"""


def main():
    with tempfile.TemporaryDirectory(prefix="t143-history-") as directory:
        root = Path(directory)
        source = root / "main.swift"
        binary = root / "history-test"
        source.write_text(FIXTURES + production() + CASES, encoding="utf-8")
        subprocess.run(["swiftc", "-module-cache-path", root / "modules", source, "-o", binary],
                       check=True)
        return subprocess.run([binary, root], timeout=60).returncode


if __name__ == "__main__":
    raise SystemExit(main())
