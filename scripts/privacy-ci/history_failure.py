#!/usr/bin/env python3
"""T147 P2-3: a delete or clear that did not happen must not empty the App's list.

Runs the real history store and list methods on temporary files, and breaks the lock
or the file permissions. No App Group, credentials or network.
"""
from pathlib import Path
import subprocess
import tempfile

from history import FIXTURES, production

CASES = r"""
var failures = 0, checks = 0
func check(_ ok: Bool, _ label: String) {
    checks += 1
    if !ok { print("FAIL history failure \(label)"); failures += 1 }
}
func save(_ label: String) -> EditSession {
    var session = EditSession(mode: .polish, original: label)
    session.append("synthetic result")
    SessionStore.save(session)
    precondition(AIHistory.load().contains { $0.id == session.historyID })
    return session
}
func ids() -> Set<String> { Set(AIHistory.load().map(\.id)) }
func permissions(_ url: URL, _ mode: Int) {
    try! FileManager.default.setAttributes([.posixPermissions: mode], ofItemAtPath: url.path)
}
let lock = fixture.appendingPathComponent(".history.lock")
let folder = AIHistory.fileURL!.deletingLastPathComponent()
let faults: [(name: String, start: () -> Void, stop: () -> Void)] = [
    ("no container", { SharedStorage.reachable = false }, { SharedStorage.reachable = true }),
    ("lock is not a file", {
        try? FileManager.default.removeItem(at: lock)
        try! FileManager.default.createDirectory(at: lock, withIntermediateDirectories: false)
    }, { try! FileManager.default.removeItem(at: lock) }),
]
let screen = HistoryStore.shared
for route in ["list", "settings", "privacy", "delete"] {
    for fault in faults {
        AIHistory.clear()
        let other = save("other"), chosen = save("chosen")
        let both: Set<String> = [other.historyID!, chosen.historyID!]
        fault.start()
        // The fixture reads the list first, which also fails here. Use the rows already on screen.
        screen.entries = [other, chosen].map { AIHistoryEntry(session: $0)! }
        let done = route == "delete" ? removed { screen.delete(chosen.historyID!) } : removed { screen.clear() }
        fault.stop()
        check(Set(screen.entries.map(\.id)) == both, "\(route)/\(fault.name)/rows stay")
        check(!done, "\(route)/\(fault.name)/reported")
        check(ids() == both, "\(route)/\(fault.name)/records stay")
        remove(route, chosen.historyID!)
        let left: Set<String> = route == "delete" ? [other.historyID!] : []
        check(Set(screen.entries.map(\.id)) == left && ids() == left, "\(route)/\(fault.name)/retry")
    }
}
// The lock is fine but the file cannot be removed. The keyboard's session is already revoked.
AIHistory.clear()
let kept = save("kept")
screen.entries = AIHistory.load()
permissions(folder, 0o500)
let clearDone = removed { screen.clear() }
permissions(folder, 0o700)
check(screen.entries.map(\.id) == [kept.historyID!], "clear/undeletable file/rows stay")
check(!clearDone, "clear/undeletable file/reported")
check(ids() == [kept.historyID!] && SessionStore.load() == nil, "clear/undeletable file/records stay")
check(removed { screen.clear() } && screen.entries.isEmpty && ids().isEmpty, "clear/undeletable file/retry")
// Nothing to remove counts as done.
check(removed { screen.clear() } && screen.entries.isEmpty, "clear/no file")
// A single delete that is only queued is hidden from every later read, so it counts as done.
let queued = save("queued")
screen.entries = AIHistory.load()
permissions(AIHistory.fileURL!, 0)
let deleteDone = removed { screen.delete(queued.historyID!) }
permissions(AIHistory.fileURL!, 0o600)
check(deleteDone && screen.entries.isEmpty && ids().isEmpty, "delete/unreadable file")
print("History failure \(checks - failures)/\(checks) passed")
exit(failures == 0 ? 0 : 1)
"""

# Before the fix these methods return nothing, which the App takes as done.
RESULT = """
func removed<T>(_ action: () -> T) -> Bool { action() as? Bool ?? true }
"""


def main():
    with tempfile.TemporaryDirectory(prefix="history-failure-") as directory:
        root = Path(directory)
        source, binary, data = root / "main.swift", root / "history-failure", root / "data"
        data.mkdir()
        source.write_text(FIXTURES + production() + RESULT + CASES, encoding="utf-8")
        subprocess.run(["swiftc", "-module-cache-path", root / "modules", source, "-o", binary], check=True)
        return subprocess.run([binary, data], timeout=60).returncode


if __name__ == "__main__":
    raise SystemExit(main())
