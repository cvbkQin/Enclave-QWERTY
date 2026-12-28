#!/usr/bin/env python3
"""F03. Follow synthetic lexicon entries through both queues to the three in-memory phrase tables."""

from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory

ROOT = Path(__file__).resolve().parents[2]


def fragment(path, start, stop):
    source = (ROOT / path).read_text(encoding="utf-8")
    begin = source.index(start)
    return source[begin:source.index(stop, begin)]


# No standard or shared UserDefaults, UIKit services, host input or real lexicon.
BOUNDARIES = r'''
import Foundation
import Combine

func L(_ zh: String, _ en: String, _ ja: String) -> String { zh }
extension Notification.Name { static let enclaveSyncDidApply = Notification.Name("fake") }

final class MemoryDefaults {
    var values = [String: Any]()
    var syncAvailable = true
    @discardableResult func synchronize() -> Bool { syncAvailable }
    func set(_ value: Any?, forKey key: String) { values[key] = value }
    func data(forKey key: String) -> Data? { values[key] as? Data }
    func object(forKey key: String) -> Any? { values[key] }
    func string(forKey key: String) -> String? { values[key] as? String }
    func stringArray(forKey key: String) -> [String]? { values[key] as? [String] }
    func removeObject(forKey key: String) { values[key] = nil }
}

enum SharedStorage {
    static let defaults = MemoryDefaults()
    static let isShared = true
    static var reachable = true
    static let appGroupID: String? = "fixture"
    static func containerURL(forSecurityApplicationGroupIdentifier id: String) -> URL? {
        guard id == appGroupID, reachable else { return nil }
        return URL(fileURLWithPath: FileManager.default.currentDirectoryPath, isDirectory: true)
    }
}
struct DoublePinyin {
    static var onBuild: (() -> Void)?
    init?(versionString: String) {
        let hook = Self.onBuild
        Self.onBuild = nil
        hook?()
        return nil
    }
    func encode(pinyin: String) -> String? { fatalError("full pinyin fixture") }
}

// Hold each phase independently so revocations are deterministic and never rely on a sleep.
final class DispatchQueue {
    enum QoS { case utility }
    static let worker = DispatchQueue()
    static let main = DispatchQueue()
    static let rime = DispatchQueue()
    static func global(qos: QoS) -> DispatchQueue { worker }
    var jobs = [() -> Void]()
    func async(_ work: @escaping () -> Void) { jobs.append(work) }
    func drain() { while !jobs.isEmpty { jobs.removeFirst()() } }
}
struct Fixture {
    struct Entry { var userInput: String; var documentText: String }
    var entries = [Entry(userInput: "虚拟甲", documentText: "虚拟甲"),
                   Entry(userInput: "abc", documentText: "示例替换")]
}
final class LexiconProvider {
    var fixture = Fixture()
    var callback: ((Fixture) -> Void)?
    func requestSupplementaryLexicon(_ completion: @escaping (Fixture) -> Void) { callback = completion }
    func returnNow() { callback?(fixture); callback = nil }
}
'''


def phrase_pipeline():
    """Use a distinct path type so neither Foundation read nor write can touch a real dictionary."""
    return "\n".join([
        r'''
struct MemoryPath {
    let name: String
    func appendingPathComponent(_ file: String) -> Self { Self(name: file) }
    static var files = [String: String]()
    static var writes = [(String, String)]()
}
extension String {
    init(contentsOf path: MemoryPath, encoding: Encoding) throws {
        guard let body = MemoryPath.files[path.name] else { throw CocoaError(.fileReadNoSuchFile) }
        self = body
    }
    func write(to path: MemoryPath, atomically: Bool, encoding: Encoding) throws {
        MemoryPath.files[path.name] = self
        MemoryPath.writes.append((path.name, self))
    }
}
enum RimeStore {
    struct Paths { let user = MemoryPath(name: "fixture") }
    static let deployedVersion: String? = "fixture"
}
final class RimeEngine {
    var priorityPhrases = Set<String>()
    var session: UInt64 = 1
    func location() -> (RimeStore.Paths, String)? { (RimeStore.Paths(), "fixture") }
    func prepare() -> Bool { session = 1; return true }
    func enclave_rime_destroy_session(_ id: UInt64) {}
''',
        fragment("Keyboard/RimeEngine.swift", "    func updatePhrases(", "    private var useShared"),
        r'''
}
final class QueuedEngine {
    static var shared = QueuedEngine()
    let inner = RimeEngine()
    let queue = DispatchQueue.rime
''',
        fragment("Keyboard/QueuedEngine.swift", "    func updatePhrases(", "    // MARK: - 同步"),
        "}",
    ])

CHECKS = r'''
@main
struct Regression {
    static var total = 0
    static var failed = 0

    static func expect(_ ok: Bool, _ label: String) {
        total += 1
        if !ok { failed += 1; print("FAIL F03 \(label)") }
    }

    typealias Source = CommonWord.Source
    static let local = [CommonWord(text: "示例手工", pinyin: "shi", source: .manual)]
                      + CommonWordStore.parseImport("示例导入\tshi li dao ru").words
    static let both: Set<Source> = [.contact, .textReplacement]

    static func system(_ words: [CommonWord]) -> Set<Source> {
        Set(words.filter(\.isReadOnly).map(\.source))
    }

    // Inspect persisted bytes separately. Filtering the getter or the candidate list cannot pass.
    static func stored() -> [CommonWord] {
        guard let data = SharedStorage.defaults.data(forKey: "commonWords.lexicon") else { return [] }
        return try! JSONDecoder().decode([CommonWord].self, from: data)
    }

    @MainActor
    static func prepare(_ sources: Set<Source>) -> CommonWordsModel {
        precondition(DispatchQueue.rime.jobs.isEmpty)
        MemoryPath.files.removeAll()
        MemoryPath.writes.removeAll()
        QueuedEngine.shared = QueuedEngine()
        SharedStorage.defaults.values = [:]
        for name in [".history.version", ".lexicon.version", ".history.first", ".lexicon.first"] {
            try? FileManager.default.removeItem(at: SharedStorage.containerURL(forSecurityApplicationGroupIdentifier: "fixture")!
                .appendingPathComponent(name))
        }
        CommonWordStore.save(local)
        let model = CommonWordsModel()
        model.usesContacts = sources.contains(.contact)
        model.usesTextReplacement = sources.contains(.textReplacement)
        return model
    }

    @MainActor
    static func verify(_ label: String, _ expected: Set<Source>) {
        expect(stored().count == expected.count && Set(stored().map(\.source)) == expected, label + " stored")
        let reopened = CommonWordsModel()
        expect(system(reopened.lexicon) == expected, label + " reopen")
        expect(CommonWordStore.load() == local && reopened.words == local, label + " manual/import")
    }

    @MainActor
    static func phraseChecks() {
        typealias Sources = Set<Source>
        let tables = ["enclave_phrase.txt", "enclave_phrase_t9.txt", "enclave_phrase_t9_pinyin.txt"]
        let scenarios: [(String, Sources, Sources, Bool)] = [
            ("both", both, both, false),
            ("contacts", [.contact], [.contact], false),
            ("replacement", [.textReplacement], [.textReplacement], false),
            ("none", [], [], false),
            ("contact-off", [.contact], [], false),
            ("replacement-off", [.textReplacement], [], false),
            ("keep-contact", both, [.contact], false),
            ("keep-replacement", both, [.textReplacement], false),
            ("both-off", both, [], false),
            ("same-text", both, [], true),
        ]
        for (label, requested, allowed, sameText) in scenarios {
            let app = prepare(requested)
            if sameText {
                // A manual homonym must survive, but the system-only code must not.
                app.words += [CommonWord(text: "虚拟甲", pinyin: "zz", source: .manual)]
            }
            CommonWordStore.keyboardPhrases = [KeyboardPhrase(text: "示例简码", shortcut: "kj")]
            let keyboard = KeyboardModel()
            keyboard.refreshCommonWords()
            keyboard.finish(holdRime: true)
            precondition(DispatchQueue.rime.jobs.count == 1 && MemoryPath.files.isEmpty)
            // Opening the settings page reloads the snapshot produced by the keyboard.
            app.reload()
            precondition(system(stored()) == requested && system(app.all) == requested)
            if requested.contains(.contact) && !allowed.contains(.contact) { app.usesContacts = false }
            if requested.contains(.textReplacement) && !allowed.contains(.textReplacement) {
                app.usesTextReplacement = false
            }
            expect(system(stored()) == allowed && system(app.all) == allowed, label + "/snapshot")
            // Observe all writes, including a stale write immediately followed by a clean one.
            DispatchQueue.rime.drain()
            func rows(_ body: String) -> Set<String> {
                Set(body.split(separator: "\n").filter { !$0.hasPrefix("#") }.map {
                    $0.split(separator: "\t").prefix(2).joined(separator: "\t")
                })
            }
            func wanted(_ table: String) -> Set<String> {
                let t9 = table == "enclave_phrase_t9.txt"
                var values: Set<String> = [t9 ? "示例手工\t744" : "示例手工\tshi",
                                           t9 ? "示例导入\t7445432678" : "示例导入\tshilidaoru",
                                           t9 ? "示例简码\t55" : "示例简码\tkj"]
                if sameText { values.insert(t9 ? "虚拟甲\t99" : "虚拟甲\tzz") }
                if allowed.contains(.contact) { values.insert(t9 ? "虚拟甲\t9864542" : "虚拟甲\txunijia") }
                if allowed.contains(.textReplacement) { values.insert(t9 ? "示例替换\t222" : "示例替换\tabc") }
                return values
            }
            for table in tables {
                let output = rows(MemoryPath.files[table] ?? "")
                let expected = wanted(table)
                let transientExtra = MemoryPath.writes.contains { $0.0 == table && !rows($0.1).isSubset(of: expected) }
                expect(expected.isSubset(of: output), "\(label)/\(table)/preserve")
                expect(!transientExtra && output.isSubset(of: expected), "\(label)/\(table)/revoked")
            }
            let active = Set(wanted(tables[0]).map { String($0.prefix { $0 != "\t" }) })
            DispatchQueue.main.drain()
            DispatchQueue.rime.drain()
            expect(keyboard.commonWordTexts == active, label + "/live/candidates")
            // A new keyboard and engine share only the synthetic persisted state.
            QueuedEngine.shared = QueuedEngine()
            let reopened = KeyboardModel()
            reopened.refreshCommonWords()
            reopened.finish()
            expect(system(stored()) == allowed && reopened.commonWordTexts == active, label + "/restart/candidates")
            for table in tables {
                expect(rows(MemoryPath.files[table] ?? "") == wanted(table), "\(label)/restart/\(table)")
            }
        }
    }

    @MainActor
    static func delayedGrantChecks() {
        let tables = ["enclave_phrase.txt", "enclave_phrase_t9.txt", "enclave_phrase_t9_pinyin.txt"]
        for label in ["off-on", "during-build", "fresh-source", "same-system-text"] {
            let app = prepare(both)
            let keyboard = KeyboardModel()
            let sharedText = label == "same-system-text"
            if sharedText {
                keyboard.controller?.fixture.entries[1].documentText = "虚拟甲"
            }
            keyboard.refreshCommonWords()
            keyboard.finish(holdRime: true)
            precondition(DispatchQueue.rime.jobs.count == 1 && MemoryPath.files.isEmpty)
            if label == "during-build" {
                // Change the grant after the queue has started, before the first file comparison.
                DoublePinyin.onBuild = { app.usesContacts = false }
            } else {
                app.usesContacts = false
                if !sharedText { app.usesContacts = true }
                if label == "fresh-source" {
                    let refreshed = CommonWord(text: "虚拟乙", pinyin: "xu ni yi", source: .contact)
                    let names = CommonWordStore.LexiconSources(contacts: CommonWordStore.lexiconSources.contacts)
                    _ = CommonWordStore.commitLexicon([refreshed], requested: names)
                }
            }
            DispatchQueue.rime.drain()
            DispatchQueue.main.drain()
            DispatchQueue.rime.drain()
            precondition(DoublePinyin.onBuild == nil)
            for table in tables {
                let t9 = table == "enclave_phrase_t9.txt"
                let old = "虚拟甲\t" + (t9 ? "9864542" : "xunijia")
                let other = (sharedText ? "虚拟甲" : "示例替换") + (t9 ? "\t222" : "\tabc")
                let contents = MemoryPath.files[table] ?? ""
                expect(!MemoryPath.writes.contains { $0.0 == table && $0.1.contains(old) }, "\(label)/\(table)/no-stale")
                expect(contents.contains(other) && (contents.contains("虚拟乙") == (label == "fresh-source")),
                       "\(label)/\(table)/other-grant")
            }
            expect(!keyboard.commonWordTexts.contains("虚拟甲") || sharedText, label + "/no-old-candidate")
            // The same keyboard can see the very same spelling from a newly authorized request.
            app.usesContacts = true
            keyboard.refreshCommonWords()
            keyboard.finish()
            expect(tables.allSatisfy { MemoryPath.files[$0]?.contains("虚拟甲\t") == true }
                   && keyboard.commonWordTexts.contains("虚拟甲"), label + "/reauthorized")
        }
    }

    @MainActor
    static func unavailableLockChecks() {
        for phase in ["before-read", "before-write"] {
            let app = prepare(both)
            let keyboard = KeyboardModel()
            keyboard.refreshCommonWords()
            keyboard.finish(holdRime: true)
            app.usesContacts = false
            if phase == "before-read" { SharedStorage.reachable = false }
            else { DoublePinyin.onBuild = { SharedStorage.reachable = false } }
            DispatchQueue.rime.drain()
            DispatchQueue.main.drain()
            expect(MemoryPath.writes.isEmpty && DispatchQueue.rime.jobs.isEmpty, phase + "/no-write-or-spin")
            expect(keyboard.commonWordTexts == Set(local.map(\.text)), phase + "/local-only")
            SharedStorage.reachable = true
            app.usesContacts = true
            keyboard.refreshCommonWords()
            keyboard.finish()
            expect(MemoryPath.files.count == 3 && MemoryPath.files.values.allSatisfy {
                $0.contains("虚拟甲") && $0.contains("示例替换")
            }, phase + "/fresh")
        }
    }

    // T147. synchronize() keeps returning false although reads and writes work.
    // Switching a source on and off must still take effect, and an unseen or
    // interrupted switch must not leave a revoked source in use.
    @MainActor
    static func unconfirmedChecks() {
        SharedStorage.defaults.syncAvailable = false
        defer { SharedStorage.defaults.syncAvailable = true }
        let app = prepare(both)
        let keyboard = KeyboardModel()
        keyboard.refreshCommonWords()
        keyboard.finish()
        verify("sync false/on", both)
        app.usesContacts = false
        verify("sync false/off", [.textReplacement])
        // The App has moved on, this process still sees the old switch.
        let before = SharedStorage.defaults.values
        app.usesTextReplacement = false
        SharedStorage.defaults.values = before
        expect(CommonWordStore.lexiconSources.isEmpty && CommonWordStore.lexicon.isEmpty, "sync false/unseen switch")
        // The same state after an interrupted write. Opening the App turns both off, manual words stay.
        expect(SharedPrivacyLock.lexicon.recover { CommonWordStore.disableSourcesLocked() }, "sync false/recover")
        verify("sync false/recovered", [])
        expect(!SharedPrivacyLock.lexicon.recover { fatalError("already recovered") }, "sync false/recover once")
        firstSwitchChecks()
    }

    // The first switch ever, and its version cannot be written: a file cannot replace a folder.
    @MainActor
    static func firstSwitchChecks() {
        let app = prepare(both)
        let keyboard = KeyboardModel()
        keyboard.refreshCommonWords()
        keyboard.finish()
        let folder = SharedStorage.containerURL(forSecurityApplicationGroupIdentifier: "fixture")!
        let version = folder.appendingPathComponent(".lexicon.version")
        // As on a phone whose sources were on before versions existed.
        try? FileManager.default.removeItem(at: version)
        SharedStorage.defaults.values["commonWords.stateVersion"] = nil
        verify("first switch/upgraded", both)
        expect(!SharedPrivacyLock.lexicon.recover { fatalError("nothing to repair") }, "first switch/open")
        verify("first switch/opened", both)
        try! FileManager.default.createDirectory(at: version, withIntermediateDirectories: false)
        let before = SharedStorage.defaults.values
        app.usesContacts = false
        SharedStorage.defaults.values = before
        expect(CommonWordStore.lexiconSources.isEmpty && CommonWordStore.lexicon.isEmpty, "first switch/unseen")
    }

    @MainActor
    static func main() {
        expect(local.map(\.source) == [.manual, .imported], "fixtures")
        for (label, wanted) in [("both", both), ("contact", [.contact]), ("replacement", [.textReplacement]), ("none", [])] {
            let app = prepare(wanted)
            let keyboard = KeyboardModel()
            keyboard.refreshCommonWords()
            expect((keyboard.controller?.callback == nil) == wanted.isEmpty, label + " system read")
            keyboard.finish()
            verify(label, wanted)
            expect(system(keyboard.candidates) == wanted && keyboard.candidates.filter { !$0.isReadOnly } == local,
                   label + " candidates")
            app.reload()
            expect(system(app.all) == wanted, label + " app")
        }
        for remove in [Source.contact, .textReplacement] {
            let app = prepare(both)
            let keyboard = KeyboardModel()
            keyboard.refreshCommonWords()
            keyboard.finish()
            app.reload()
            if remove == .contact { app.usesContacts = false } else { app.usesTextReplacement = false }
            let keep = both.subtracting([remove])
            verify("disable \(remove) immediately", keep)
            expect(system(app.lexicon) == keep, "disable \(remove) in-memory snapshot")
            if remove == .contact { app.usesContacts = true } else { app.usesTextReplacement = true }
            expect(system(app.all) == keep, "reenable \(remove) before fresh request")
            verify("reenable \(remove)", keep)
        }
        for phase in ["before callback", "before commit", "before apply"] {
            let app = prepare(both)
            let keyboard = KeyboardModel()
            keyboard.refreshCommonWords()
            if phase != "before callback" { keyboard.controller?.returnNow() }
            if phase == "before apply" { DispatchQueue.worker.drain() }
            app.usesContacts = false
            app.usesTextReplacement = false
            keyboard.finish()
            verify("revoke both \(phase)", [])
            expect(system(keyboard.candidates).isEmpty, "revoke both \(phase) candidates")
        }
        let app = prepare(both)
        let changed = KeyboardModel()
        changed.refreshCommonWords()
        changed.controller?.returnNow()
        app.usesTextReplacement = false
        changed.finish()
        verify("revoke one while queued", [.contact])
        app.usesTextReplacement = true
        app.usesContacts = false
        app.usesContacts = true
        let pending = KeyboardModel()
        pending.refreshCommonWords()
        app.usesContacts = false
        app.usesContacts = true
        pending.finish()
        expect(!system(stored()).contains(.contact), "toggle off/on with pending callback")
        pending.refreshCommonWords()
        pending.finish()
        verify("fresh after off/on", both)

        // A requested names only. B adds replacements while A is in flight. The App
        // then disables replacements after A commits, but before the main queue runs.
        app.usesTextReplacement = false
        let a = KeyboardModel(), b = KeyboardModel()
        a.refreshCommonWords()
        app.usesTextReplacement = true
        b.refreshCommonWords()
        b.finish()
        a.controller?.returnNow()
        DispatchQueue.worker.drain()
        app.usesTextReplacement = false
        DispatchQueue.main.drain()
        DispatchQueue.rime.drain()
        expect(system(a.candidates) == [.contact], "stale merged snapshot not delivered")
        app.usesTextReplacement = true
        b.refreshCommonWords()
        b.finish()
        let stale = stored()
        restore(["commonWords.useTextReplacement": true])
        verify("restore settings", [.textReplacement])
        SharedStorage.defaults.set(try! JSONEncoder().encode(stale), forKey: "commonWords.lexicon")
        let reopened = CommonWordsModel()
        expect(system(reopened.lexicon) == [.textReplacement], "legacy mixed snapshot in memory")
        verify("legacy mixed snapshot after restart", [.textReplacement])
        print("F03 original \(total - failed)/\(total) passed")
        phraseChecks()
        delayedGrantChecks()
        unavailableLockChecks()
        unconfirmedChecks()
        print("F03 \(total - failed)/\(total) passed, \(failed) failed")
        if failed != 0 { exit(1) }
    }
}
'''


def source():
    keyboard = "Keyboard/KeyboardModel.swift"
    backup = "App/Backup/Backup.swift"
    lock = ROOT / "Shared/SharedPrivacyLock.swift"
    return "\n".join([
        BOUNDARIES,
        (ROOT / "Shared/CommonWords.swift").read_text(encoding="utf-8").replace("import UIKit", ""),
        lock.read_text(encoding="utf-8").replace(
            "FileManager.default.containerURL(", "SharedStorage.containerURL("
        ) if lock.exists() else "",
        fragment("App/CommonWordsView.swift", "@MainActor\nfinal class CommonWordsModel", "\n}"), "}",
        fragment(keyboard, "private enum ContactPinyin", "\n}"), "}",
        phrase_pipeline(),
        "final class KeyboardModel {",
        "var controller: LexiconProvider? = LexiconProvider()",
        "var hasFullAccess = true; var candidates = [CommonWord]()",
        "var commonWordTexts = Set<String>()",
        # Keep observing the argument for the old checks, then execute the entire real method.
        fragment(keyboard, "    private var lastPhraseSignature:", "    /// 选中的候选是填了简码").replace(
            "private func applyCommonWords(_ words: [CommonWord]) {",
            "private func applyCommonWords(_ words: [CommonWord]) {\n        candidates = words",
        ),
        """func finish(holdRime: Bool = false) {
            controller?.returnNow()
            DispatchQueue.worker.drain()
            DispatchQueue.main.drain()
            if !holdRime { DispatchQueue.rime.drain() }
        }""",
        fragment(keyboard, "    func refreshCommonWords()", "\n    }"), "    }\n}",
        "func restore(_ values: [String: Any]) {",
        fragment(backup, "static let settingsDefaultsKeys = [", "\n    ]").replace("static let", "let"), "]",
        'let settingsObject: [String: Any] = ["defaults": values]',
        fragment(backup, 'if let defaults = settingsObject["defaults"]', "\n            }"), "    }\n}",
        CHECKS,
    ])


if __name__ == "__main__":
    with TemporaryDirectory(prefix="f03-") as scratch:
        folder = Path(scratch)
        swift = folder / "Harness.swift"
        swift.write_text(source(), encoding="utf-8")
        binary = folder / "regression"
        subprocess.run(["swiftc", "-parse-as-library", "-module-cache-path", folder / "modules",
                        swift, "-o", binary], check=True)
        raise SystemExit(subprocess.run([binary], cwd=folder).returncode)
