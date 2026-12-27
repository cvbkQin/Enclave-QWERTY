"""T147, separate item. A result card was shown and counted, but history has no entry.

Runs the production save, quota and history code in separate App and keyboard
processes, on macOS with random preference domains, a disposable directory and a
simulated service. It says nothing about how often iOS produces these orderings,
and does not explain an AI key that does nothing: every case here shows a card.

  python3 -B scripts/privacy-ci/history_loss.py            the correct behaviour is required
  python3 -B scripts/privacy-ci/history_loss.py 9e93daab   report an older revision, no verdict
                                                           (99203 needs the scripts of that revision)
  HISTORY_LOSS_KNOWN=1 ...                                 the losses in KNOWN must still occur,
                                                           everything else must be correct
Remove a case from KNOWN together with its fix.
"""
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import uuid

from ai_integration import source
from ai_run import revision, root

ROUTES = ["polish", "ask", "wait", "center"]
SHOWN = "keyboard true false 1 1 true"
SAVED = "app 2 true 1 1"
LOST = "app 1 true 1 1"

# Name: (routes, starts paired, expected App row).
CASES = {
    "normal": (ROUTES, False, SAVED),
    # The ordering first seen in 99201: quota changes between the two reads of the refresh.
    "ordered": (ROUTES, False, SAVED),
    # One short failure or interruption after the card.
    "refreshFails": (ROUTES, False, SAVED),
    "suspended": (ROUTES, False, SAVED),
    "countFails": (ROUTES, True, SAVED),
    "sideWrite": (ROUTES, True, SAVED),
    # The App changes a setting after the card, and the keyboard sees it or does not see it yet.
    "appChange": (ROUTES, True, SAVED),
    "staleVersion": (ROUTES, True, SAVED),
    "unreadable": (ROUTES, False, SAVED),
    "writeFails": (ROUTES, False, SAVED),
    # Continuing a draft that was started before the retention cutoff.
    "expired": (["polish"], False, "app 1 true 1 1"),
    # Protection. A retry must never bring these back.
    "paused": (ROUTES, False, LOST),
    "lateDelete": (ROUTES, False, LOST),
    "lateClear": (ROUTES, False, "app 0 false 1 1"),
}
KNOWN = {name: LOST for name in ("suspended", "staleVersion", "unreadable", "writeFails")}
KNOWN["expired"] = "app 0 false 1 1"


def swap(text, old, new):
    assert text.count(old) == 1, (text.count(old), old)
    return text.replace(old, new)


def instrumented():
    swift = source()
    swift = swap(swift, 'var denyBoth: Bool { scenario == "syncDenied"', 'var denyBoth: Bool { Loss.denied || scenario == "syncDenied"')
    swift = swap(swift, "static func inHistory() {", "static func inHistory() {\n        Loss.inHistory()")
    swift = swap(swift, "static func afterCount() {", "static func afterCount() {\n        Loss.afterCount()")
    # A stopped extension never drains its queue, so do not wait for it here.
    swift = swap(swift, "    _ = AIHistory.load()\n    precondition(!m.isRunning", """
    if scenario == "suspended" {
        print("keyboard", legacy, m.gate != nil, m.runToken, LLMClient.calls.count, m.session?.current == "合成结果")
        defaults.synchronize()
        exit(0)
    }
    _ = AIHistory.load()
    precondition(!m.isRunning""")
    # Builds since T147 let the App publish a version that the keyboard compares.
    paired = "private var seenVersion: String?" in swift
    prepare = "break"
    if paired:
        swift = swap(swift, "private var seenVersion: String? {", "private var seenVersion: String? { Loss.stale ? nil :")
        prepare = "SharedPrivacyLock.history.change {}"
    after_count = "SharedStorage.defaults.set(used + 1, forKey: usesCountKey)"
    if after_count in swift:
        swift = swap(swift, after_count, after_count + "\n        Loss.afterSet(usesCountKey)")
    swift = swap(swift, "static func afterDomainRead() {", "static func afterDomainRead() {\n        Loss.afterRead()")
    swift = swap(swift, 'switch action {\ncase "agree":', f"""switch action {{
case "prepare": {prepare}
case "appChange":
    AIHistory.retention = .forever
    defaults.synchronize()
case "age":
    var old = SessionStore.load()!
    old.original = "示例通知" // The text now in the field, so the next run continues it.
    old.startedAt = Date(timeIntervalSinceNow: -31 * 86_400)
    defaults.set(try JSONEncoder().encode(old), forKey: "session.v1")
    defaults.synchronize()
case "again":
    // Any later save of the same session, such as turning a page on the card.
    print("saved", SessionStore.load().map {{ SessionStore.save($0) }} ?? false)
    _ = AIHistory.load()
case "agree":""")
    # Last, because the fixture repeats some of the names replaced above.
    swift = swap(swift, "let id = CommandLine.arguments[2], action",
                 (root / "scripts/privacy-ci/fixtures/HistoryLoss.swift").read_text()
                 + "\nlet id = CommandLine.arguments[2], action")
    return swift, paired


def replay(dest, exe, scenario, route, paired):
    """Returns the keyboard row, the App row, and the App row after one more save."""
    folder = dest / f"{scenario}-{route}-{uuid.uuid4().hex[:8]}"
    folder.mkdir()
    suite = "test.t147." + uuid.uuid4().hex
    history = folder / "History"

    def run(action, fault=scenario):
        return subprocess.run([exe, folder, suite, action, fault], check=True, text=True, timeout=20,
                              stdout=subprocess.PIPE,
                              env=dict(os.environ, HOME=str(dest), CFFIXED_USER_HOME=str(dest))).stdout.strip()

    try:
        run("seed", "normal")
        if paired:
            run("prepare", "normal")
            assert (folder / ".history.version").exists()
        if scenario == "expired":
            run("age", "normal")
        blocked = {"unreadable": (history / "ai-history.json", 0o000, 0o600), "writeFails": (history, 0o500, 0o700)}
        if scenario in blocked:
            path, during, after = blocked[scenario]
            path.chmod(during)
        try:
            keyboard = run(route)
        finally:
            if scenario in blocked:
                path.chmod(after)
        app = run("verify", "normal")
        saved = run("again", "normal")
        return keyboard, app, saved + " " + run("verify", "normal")
    finally:
        run("cleanup", "normal")


def natural(dest, exe, paired, rounds=25):
    """No forced ordering. Only the ordinary refresh fails, as recorded on the device."""
    rows = [replay(dest, exe, "syncRetry", route, paired) for _ in range(rounds) for route in ROUTES]
    assert all(row[0] == SHOWN for row in rows), set(rows)
    return sum(row[1] != SAVED for row in rows), len(rows)


def main(dest):
    known = os.environ.get("HISTORY_LOSS_KNOWN") == "1"
    swift, can_pair = instrumented()
    src, exe = dest / "main.swift", dest / "replay"
    src.write_text(swift)
    subprocess.run(["swiftc", "-suppress-warnings", "-module-cache-path", dest / "modules", src, "-o", exe], check=True)
    print("source:", revision or "working tree", "| App row: entries, old entry, recent requests, quota used")
    wrong = 0
    for scenario, (routes, paired, correct) in CASES.items():
        if paired and not can_pair:
            print(f"{scenario:13} not applicable to this revision")
            continue
        expected = KNOWN.get(scenario, correct) if known else correct
        groups = {}
        for route in routes:
            groups.setdefault(replay(dest, exe, scenario, route, paired), []).append(route)
        for (keyboard, app, later), names in groups.items():
            ok = keyboard == SHOWN and app == expected
            wrong += 0 if ok else len(names)
            print(f"{scenario:13} {'as expected' if ok else 'UNEXPECTED '} {'lost' if app != correct else 'correct':8}"
                  f"{','.join(names):24} {keyboard} | {app} | after next save: {later}", flush=True)
    for paired in (False, True)[:1 + can_pair]:
        lost, total = natural(dest, exe, paired)
        wrong += lost
        print(f"unforced, {'paired' if paired else 'not paired'}: {lost} of {total} lost", flush=True)
    print("unexpected:", wrong)
    return 1 if wrong and not revision else 0


if __name__ == "__main__":
    with tempfile.TemporaryDirectory(prefix="history-loss-") as folder:
        sys.exit(main(Path(folder)))
