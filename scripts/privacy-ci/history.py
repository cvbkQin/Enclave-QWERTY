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
    source += '    static func digest(_ text: String) -> String { text == "sample" ? "fixture" : "other" }\n}\n'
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
    buttons = re.findall(r"role: \.destructive\) \{ (HistoryRemoval\.all\.run\(failure: \$failure\)) \}", view)
    delete = "HistoryRemoval.entry(entry.id).run(failure: $failure)"
    if len(buttons) != 2 or view.count("{ " + delete + " }") != 2:
        raise ValueError("expected history list, settings and delete actions")
    privacy_clear = between(privacy, "case .history:\n", "case .learning:").replace("$historyFailure", "$failure")
    removal = between(view, "enum HistoryRemoval: Equatable {", "    /// ")
    model = "\n".join(method(keyboard, name) for name in (
        "showVersion", "finishCardEdit", "markSessionUsed", "markReplyTyping",
        "persistReplyTyping", "storeReplyTyping", "reloadReplyTypingIfCleared",
        "replyTypingApplies", "replyTypingHidingNotice", "compareReplyTyping",
        "replyTypingFieldUnknown", "dropStaleSessionOnAppear", "reappearReplyTyping",
        "finishAppearAfterKey", "dropStaleSessionAfterAppear", "dropSession"))
    model += "\n" + between(keyboard, "var fieldContinuesReply: Bool {", "\n    }") + "\n    }"
    session = between(keyboard, "var session: EditSession? {", "\n    }") + "\n    }"
    request = between(keyboard, "let requestDocument = hostDocumentLive", "let styleID =")
    request = "let permission: AIWithdrawal.Permit? = nil\n" + request
    # Pause inside the actual completion path, immediately before the marker starts.
    result = between(keyboard, "record(ok: false, error: UsageStats.Request.Failure.empty)", "// 帮回过一次")
    result = result.split("} else {", 1)[1]
    # Preserve the actual order of quota use and acceptance. The synthetic
    # response is already built, so only the result construction is omitted.
    result = result.replace(between(result, "var updated = pending", "guard SessionStore.save(updated"), "")
    finish = result.replace("guard permission.valid else", "guard permission?.valid != false else")
    if any(finish.count(part) != 1 for part in ("self.markReplyTyping(", "record(ok: true)", "AIAccess.recordUse()")):
        raise ValueError("check the reply completion boundary")
    finish = finish.replace("self.markReplyTyping(", "interrupt()\nself.markReplyTyping(")
    # Stop just before writing to the real pasteboard. The save has already run.
    copy = between(keyboard, "func copy() {", "UIPasteboard.general.string = text")
    if "SessionStore.save(" not in copy:
        raise ValueError("check the copy save path")
    restore = between(model, "func dropStaleSessionOnAppear(", "Self.replyTyping = ReplyTyping.load()")
    if restore.count("session = SessionStore.load()") != 1:
        raise ValueError("check the reappearance path")
    model = model.replace(restore, restore.replace("session = SessionStore.load()",
                                                  "session = SessionStore.load()\nafterSessionLoad?()"))
    return "\n".join([
        "enum Keychain {}", read("scripts/privacy-ci/fixtures/LocalMarker.swift"),
        between(read("Shared/LLMClient.swift"), "struct ChatMessage:", "\nenum LLMError"),
        read("Shared/EditSession.swift"), history, read("Shared/AIWithdrawal.swift"), read("Shared/Consent.swift"), read("Shared/PrivacyConsent.swift"), reply_marker_source(),
        "var onMerge: (() -> Void)?",
        "enum BackupMerge {", between(merge, "    enum Mode:", "\n"), merge_logic, "}",
        "func restore(_ history: [AIHistoryEntry]?, _ mode: BackupMerge.Mode) {", merge_step, "_ = added" if "let added =" in merge_step else "", "} }",
        "final class HistoryStore { static let shared = HistoryStore()",
        "var entries: [AIHistoryEntry] = []; var loadRevision = 0",
        method(view, "delete"), method(view, "clear"), "}",
        # SwiftUI's binding and the privacy page's "cleared" mark, without the views.
        "struct Binding<Value> { let get: () -> Value; let set: (Value) -> Void",
        "var wrappedValue: Value { get { get() } nonmutating set { set(newValue) } } }",
        "enum ClearTarget { case history }",
        "var cleared: Set<ClearTarget> = [], removalFailure: HistoryRemoval?",
        removal, method(view, "run"), "}",
        "func remove(_ route: String, _ id: String) { let store = HistoryStore.shared",
        "let failure = Binding<HistoryRemoval?>(get: { removalFailure }, set: { removalFailure = $0 })",
        "store.entries = AIHistory.load(); let entry = store.entries.first { $0.id == id }!",
        'switch route { case "list": ' + buttons[0].replace("$", ""),
        'case "settings": ' + buttons[1].replace("$", ""),
        'case "privacy": ' + privacy_clear.split("case .history:")[1].replace("$", ""),
        'case "delete": ' + delete.replace("$", ""),
        'default: fatalError("route") } }',
        KEYBOARD, session, model, copy, "_ = text }",
        "func complete(_ updated: EditSession, isReply: Bool = true, beforeSave: () -> Void = {},",
        "              interrupt: () -> Void) throws {",
        "let answerStyle: AnswerStyle? = isReply ? nil : AnswerStyle()",
        "let reply: FakeReply? = isReply ? FakeReply() : nil", request, "beforeSave()", finish, "}",
        "func reopen() { session = SessionStore.load() }",
        "func replace() { markSessionUsed(.replaced) }", "}",
    ])


FIXTURES = r"""
import Foundation
let fixture = URL(fileURLWithPath: CommandLine.arguments[1], isDirectory: true)
struct FakeDefaults {
    func persistentDomain(forName name: String) -> [String: Any]? {
        let keys = ["history.stateVersion", "history.completedVersion", "privacy.agreedVersion",
                    "privacy.authorizationID", "history.generation", "history.deletedIDs", "history.enabled",
                    "consent.endpoint", "consent.endpoints", "settings.v1"]
        var result = [String: Any]()
        for key in keys { result[key] = object(forKey: key) }
        return result
    }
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
    func stringArray(forKey key: String) -> [String]? { object(forKey: key) as? [String] }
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
    // T147: a false synchronize() no longer means "unavailable". Lose the lock itself instead.
    static var reachable = true
    static func container(_ id: String) -> URL? { reachable ? fixture : nil }
}
func L(_ zh: String, _ en: String, _ ja: String) -> String { en }
enum UIPasteboard {
    static let general = FakeReply()
}
struct FakeReply { let changeCount = 12 }
struct AnswerStyle { let id = UUID() }
enum DailyStats {
    static var uses = 0
    static func add(_ name: String) { uses += 1 }
    static func flush() {}
}
enum AIAccess {
    static var uses = 0
    static func recordUse() { uses += 1 }
}
enum ReplyTypingKey {
    static var isLoaded = true
    static let entered = DispatchSemaphore(value: 0), resume = DispatchSemaphore(value: 0)
    static func current() -> Int {
        entered.signal()
        precondition(resume.wait(timeout: .now() + 10) == .success)
        return 0
    }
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
    var fieldText = "sample", instruction = "synthetic"
    var refreshes = 0
    enum Kind { case answer }
    var askKind: Kind? = .answer
    var successes = 0
    func record(ok: Bool) { if ok { successes += 1 } }
    func refreshAIAccess() { refreshes += 1 }
    var afterSessionLoad: (() -> Void)?
    func hostField() -> ReplyTyping.Field? { readField() }
    func readField() -> ReplyTyping.Field { .init(before: fieldText) }
    func setInstruction(_ value: String) { instruction = value }
    func aiLabelMayChange() {}
    var target = Target.host, restingTarget = Target.host
    var resultStale = false
    var cardSelection: Int?, cardMenu: Int?, resultUse: ResultUse?
    var resultUses: Set<ResultUse> = []
    var stoppedAnswer: String?
    var hasResult: Bool { session?.current != nil }
    var cardDraft = "synthetic edit"
    func coachTapped(_ step: Coach) {}
    func finishComposition() {}
    func settleWrite() {}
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
    case "fresh":
        _ = newReply()
        _ = AIHistory.load()
    case "newer", "same-index", "same-page":
        var updated = SessionStore.load()!
        if CommandLine.arguments[2] == "newer" {
            updated.append("synthetic next version")
            updated.markReply(.init(message: "synthetic next request"))
        } else if CommandLine.arguments[2] == "same-page" {
            updated.versions[updated.currentIndex] = "synthetic replacement"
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
try! Keyboard().complete(blocked) { SharedStorage.reachable = false }
SharedStorage.reachable = true
check(!ReplyTyping.stored && Keyboard.replyTyping == nil, "marker/lock-unavailable")
// The same completion with only synchronize() reporting failure, as on the phone.
resetMarkerTest()
let unconfirmed = replySession()
FakeDefaults.accessible = false
try! Keyboard().complete(unconfirmed) {}
check(ReplyTyping.load()?.belongs(to: unconfirmed) == true && SessionStore.load() == unconfirmed,
      "marker/sync-false-still-saves")
AIHistory.clear()
check(ids().isEmpty && SessionStore.load() == nil && !SessionStore.isValid(unconfirmed), "marker/sync-false-still-clears")
FakeDefaults.accessible = true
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
let beforeAppearance = checks, priorFailures = failures
// A stale keyboard can finish reopening after another process changed the session.
// Exercise both the gap between the two reads and the real asynchronous callback.
for point in ["between-loads", "during-key"] {
    for route in ["list", "settings", "privacy", "delete", "newer", "unchanged"] {
        resetMarkerTest()
        let original = Keyboard(), old = replySession()
        original.hostDocumentLive = UUID()
        try! original.complete(old) {}
        precondition(ids() == [old.historyID!] && ReplyTyping.load()?.digest != nil)
        let reopening = Keyboard()
        reopening.fieldText = "unrelated field"
        Keyboard.replyTyping = nil
        ReplyTypingKey.isLoaded = point != "during-key"
        var expected: EditSession?, marker: ReplyTyping?, histories = [AIHistoryEntry]()
        var removals = 0
        func compete() {
            if route == "newer" {
                app(route, old)
            } else if route != "unchanged" {
                app(route, old)
                app("fresh", old)
            }
            expected = SessionStore.load()
            marker = ReplyTyping.load()
            histories = AIHistory.load()
            removals = ReplyTypingKey.removals
            precondition(expected != nil && marker != nil && (expected == old) == (route == "unchanged"))
        }
        if point == "between-loads" { reopening.afterSessionLoad = compete }
        reopening.dropStaleSessionOnAppear(document: UUID())
        if point == "during-key" {
            precondition(reopening.replyTypingAwaitingKey && reopening.session == old)
            precondition(ReplyTypingKey.entered.wait(timeout: .now() + 5) == .success)
            compete()
            ReplyTypingKey.isLoaded = true
            ReplyTypingKey.resume.signal()
            let deadline = Date().addingTimeInterval(5)
            while reopening.replyTypingAwaitingKey && Date() < deadline {
                RunLoop.main.run(until: Date().addingTimeInterval(0.01))
            }
            precondition(!reopening.replyTypingAwaitingKey)
        }
        let label = "appearance/\(point)/\(route)"
        check(reopening.session == nil && reopening.instruction.isEmpty && Keyboard.replyTyping == nil,
              "\(label)/local-drop")
        check(AIHistory.load() == histories, "\(label)/history")
        if route == "unchanged" {
            check(SessionStore.load() == nil && !ReplyTyping.stored && ReplyTypingKey.removals == removals + 1,
                  "\(label)/cleanup")
        } else {
            check(SessionStore.load() == expected, "\(label)/session")
            check(ReplyTyping.load() == marker && ReplyTypingKey.removals == removals, "\(label)/marker")
        }
    }
}
let appearances = checks - beforeAppearance
print("F04 appearance \(appearances - failures + priorFailures)/\(appearances) passed")
let beforeResults = checks, previousResultFailures = failures
// The stream is still open, so neither the result nor its marker has been saved.
for kind in ["reply", "ordinary"] {
    for event in ["revoke", "regrant", "regrant-fresh", "fresh", "newer", "same-page",
                  "delete-current", "delete-other", "created-then-deleted", "manual", "clear", "unchanged"] {
        resetMarkerTest()
        let previous = event == "created-then-deleted" ? replySession() : newReply(), sender = Keyboard()
        let uses = AIAccess.uses, styles = DailyStats.uses
        var pending = event == "delete-other" || event == "fresh" ? replySession() : previous
        pending.append("synthetic delayed result")
        if kind == "reply" { pending.markReply(.init(message: "synthetic delayed request")) }
        var saved: EditSession?, marker: ReplyTyping?, histories = [AIHistoryEntry]()
        var removals = 0, writes = 0, cancelled = false
        do {
            try sender.complete(pending, isReply: kind == "reply", beforeSave: {
                switch event {
                case "revoke": PrivacyConsent.revoke()
                case "regrant-fresh": app("regrant", previous); app("fresh", previous)
                case "delete-current", "delete-other": app("delete", previous)
                case "created-then-deleted":
                    app("fresh", previous)
                    app("delete", SessionStore.load()!)
                case "manual":
                    let editor = Keyboard()
                    editor.session = previous
                    editor.target = .card
                    editor.finishCardEdit()
                    precondition(SessionStore.load()?.current == editor.cardDraft)
                case "clear": app("list", previous)
                case "unchanged": break
                default: app(event, previous)
                }
                saved = SessionStore.load()
                marker = ReplyTyping.load()
                histories = AIHistory.load()
                removals = ReplyTypingKey.removals
                writes = FakeDefaults.writes
            }) {}
        } catch is CancellationError { cancelled = true }
        catch { fatalError("unexpected result error") }
        let label = "result/\(kind)/\(event)"
        if event == "unchanged" || event == "delete-other" {
            check(sender.successes == 1 && DailyStats.uses == styles + (kind == "reply" ? 0 : 1), "\(label)/success")
            check(AIAccess.uses == uses + 1 && sender.refreshes == 1, "\(label)/one-use")
            check(!cancelled && sender.session == pending && SessionStore.load() == pending &&
                  ids().contains(pending.historyID!), "\(label)/accepted")
            if kind == "reply" {
                check(ReplyTyping.load()?.belongs(to: pending) == true, "\(label)/new-marker")
            }
        } else {
            check(sender.successes == 0 && DailyStats.uses == styles, "\(label)/no-success")
            check(AIAccess.uses == uses && sender.refreshes == 0, "\(label)/no-use")
            check(cancelled && sender.session == nil, "\(label)/discard")
            check(SessionStore.load() == saved && AIHistory.load() == histories, "\(label)/preserve-session-history")
            check(ReplyTyping.load() == marker && ReplyTypingKey.removals == removals && FakeDefaults.writes == writes,
                  "\(label)/preserve-marker")
        }
    }
}
let results = checks - beforeResults
print("F04 result \(results - failures + previousResultFailures)/\(results) passed")
print("F04 \(checks - failures)/\(checks) passed")

// T147: a blank list can be a read failure. The original bytes must survive a
// concurrent new result, pruning, a delete of another item and backup merge.
let priorChecks = checks, oldFailures = failures
AIHistory.clear()
let keptEntry = save("retained")
let deletedEntry = save("deleted")
app("delete", deletedEntry)
let retained = keptEntry.historyID!
let historyURL = AIHistory.fileURL!
let retainedBytes = try! Data(contentsOf: historyURL)
let lockURL = fixture.appendingPathComponent(".history.lock")
func permissions(_ url: URL, _ mode: Int) {
    try! FileManager.default.setAttributes([.posixPermissions: mode], ofItemAtPath: url.path)
}
FakeDefaults.accessible = false
check(ids() == [retained], "history/read-independent-of-preferences")
FakeDefaults.accessible = true
permissions(lockURL, 0o400)
check(ids() == [retained], "history/readonly-lock")
permissions(lockURL, 0o600)
check((try! Data(contentsOf: historyURL)) == retainedBytes, "history/readonly-bytes")
var newcomer = EditSession(mode: .polish, original: "synthetic other")
newcomer.append("synthetic answer")
for failure in ["unreadable", "undecodable"] {
    for action in ["record", "delete", "merge", "prune"] {
        let before = failure == "unreadable" ? retainedBytes : Data("incomplete-fixture".utf8)
        try! before.write(to: historyURL, options: .atomic)
        if failure == "unreadable" { permissions(historyURL, 0) }
        precondition(ids().isEmpty)
        switch action {
        case "record": AIHistory.record(newcomer)
        case "delete": AIHistory.delete(deletedEntry.historyID!)
        case "merge": restore([backupOnly], .merge)
        default: AIHistory.prune()
        }
        _ = AIHistory.load() // Wait for the real serial queue before checking bytes.
        permissions(historyURL, 0o600)
        let bytes = try! Data(contentsOf: historyURL)
        check(before == bytes, "history/\(failure)/\(action)/unchanged")
        if failure == "unreadable" {
            check(ids() == [retained], "history/return/\(action)")
        }
    }
}
try! retainedBytes.write(to: historyURL, options: .atomic)
AIHistory.record(deletedEntry)
AIHistory.record(newcomer)
check(ids() == [retained, newcomer.historyID!], "history/recovery/keep-and-no-revival")
let faultSession = save("single-delete-during-fault")
let intentionalRestore = AIHistoryEntry(session: faultSession)!
let intact = try! Data(contentsOf: historyURL)
permissions(historyURL, 0)
precondition(ids().isEmpty)
// The user loaded the App list before the failure. The selected row is still present.
let screen = HistoryStore.shared
screen.entries = [intentionalRestore]
_ = screen.delete(faultSession.historyID!)
check(!SessionStore.isValid(faultSession) && SessionStore.load() == nil, "history/delete/invalidates-before-read")
permissions(historyURL, 0o600)
check(try! Data(contentsOf: historyURL) == intact, "history/delete/original-bytes")
check(ids() == [retained, newcomer.historyID!], "history/delete/hidden-on-next-read")
try! JSONEncoder().encode(faultSession).write(to: staleFile)
app("restart", faultSession)
check(ids() == [retained, newcomer.historyID!] && SessionStore.load() == nil, "history/delete/reject-late")
restore([intentionalRestore], .merge)
check(ids() == [retained, newcomer.historyID!, faultSession.historyID!] && !SessionStore.isValid(faultSession),
      "history/delete/explicit-restore-only")
print("T147 history \(checks - priorChecks - failures + oldFailures)/\(checks - priorChecks) passed")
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
