#!/usr/bin/env python3
"""F03. Run the Swift store, switch observers, restore loop and keyboard callback on synthetic data."""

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
    @discardableResult func synchronize() -> Bool { true }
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
    static let appGroupID: String? = "fixture"
    static func containerURL(forSecurityApplicationGroupIdentifier id: String) -> URL? {
        guard id == appGroupID else { return nil }
        return URL(fileURLWithPath: FileManager.default.currentDirectoryPath, isDirectory: true)
    }
}
struct DoublePinyin { func encode(pinyin: String) -> String? { fatalError("engine not used") } }

// Hold each phase independently so revocations are deterministic and never rely on a sleep.
final class DispatchQueue {
    enum QoS { case utility }
    static let worker = DispatchQueue()
    static let main = DispatchQueue()
    static func global(qos: QoS) -> DispatchQueue { worker }
    var jobs = [() -> Void]()
    func async(_ work: @escaping () -> Void) { jobs.append(work) }
    func drain() { while !jobs.isEmpty { jobs.removeFirst()() } }
}
struct Fixture {
    struct Entry { var userInput: String; var documentText: String }
    let entries = [Entry(userInput: "虚拟甲", documentText: "虚拟甲"),
                   Entry(userInput: "abc", documentText: "示例替换")]
}
final class LexiconProvider {
    var callback: ((Fixture) -> Void)?
    func requestSupplementaryLexicon(_ completion: @escaping (Fixture) -> Void) { callback = completion }
    func returnNow() { callback?(Fixture()); callback = nil }
}
'''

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
        SharedStorage.defaults.values = [:]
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
        "final class KeyboardModel {",
        "var controller: LexiconProvider? = LexiconProvider()",
        "var hasFullAccess = true; var candidates = [CommonWord]()",
        "func applyCommonWords(_ words: [CommonWord]) { candidates = words }",
        "func finish() { controller?.returnNow(); DispatchQueue.worker.drain(); DispatchQueue.main.drain() }",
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
