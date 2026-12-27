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
from ai_run import part, read, revision, root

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
# The extension stops before its queue runs, then these happen before the App reads history.
# Name: (actions before the keyboard, actions after it, expected App row).
RECOVERY = {
    # The keyboard returns in another field. It must recover before it drops the old session.
    "keyboardBack": ([], ["appear"], SAVED),
    "openedTwice": ([], ["verify"], SAVED),
    # Recovery must respect everything the user did, before or after the loss.
    "offThenOn": ([], ["paused", "on"], LOST),
    "offAtSave": (["paused"], ["on"], LOST),
    "clearedAfter": ([], ["lateClear"], "app 0 false 1 1"),
    "deletedAfter": ([], ["verify", "lateDelete"], LOST),
}
KNOWN = {"expired": "app 0 false 1 1"}


def swap(text, old, new):
    assert text.count(old) == 1, (text.count(old), old)
    return text.replace(old, new)


def instrumented():
    swift = source()
    swift = swap(swift, 'var denyBoth: Bool { scenario == "syncDenied"', 'var denyBoth: Bool { Loss.denied || scenario == "syncDenied"')
    swift = swap(swift, "static func inHistory() {", "static func inHistory() {\n        Loss.inHistory()")
    swift = swap(swift, "static func afterCount() {", "static func afterCount() {\n        Loss.afterCount()")
    # The production start of an appearance, up to where the old session may be dropped.
    model = read("Keyboard/KeyboardModel.swift")
    appear = part(model, "    func dropStaleSessionOnAppear(", "    }\n\n    /// 弹出时帮回")
    begin = part(appear, "        replyTypingParked = false\n", "        // 帮回后打的字")
    begin = begin.split("\n", 1)[1]
    assert "session = SessionStore.load()" in begin
    swift = swap(swift, "    func dispatch(_ route: String) async {",
                 "    func beginAppear() {\n" + begin + "    }\n    func dispatch(_ route: String) async {")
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
case "staleView":
    // The App still sees the previous save as unrecorded, while history has a later one.
    let previous = SessionStore.load()!
    var latest = previous
    latest.append("更新的一版")
    precondition(SessionStore.save(latest))
    _ = AIHistory.load()
    defaults.set(try JSONEncoder().encode(previous), forKey: "session.v1")
    defaults.set(defaults.string(forKey: "session.revision"), forKey: "session.unrecorded")
    await HistoryStore.shared.reload()
    print("versions", AIHistory.load().first {{ $0.id == previous.historyID }}!.versions.count == latest.versions.count)
case "on":
    AIHistory.isEnabled = true
    defaults.synchronize()
case "appear":
    // Another message is in the field, so the previous session is dropped.
    let back = Controller()
    let shown = Model()
    shown.controller = back
    shown.host = "完全无关的另一段文字"
    shown.beginAppear()
    precondition(shown.dropSession(unlessItBelongsTo: shown.host))
    _ = AIHistory.load()
    withExtendedLifetime(back) {{}}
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


def replay(dest, exe, scenario, route, paired, before=(), after_loss=()):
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
        for action in before:
            run(action, "normal")
        blocked = {"unreadable": (history / "ai-history.json", 0o000, 0o600), "writeFails": (history, 0o500, 0o700)}
        if scenario in blocked:
            path, during, after = blocked[scenario]
            path.chmod(during)
        try:
            keyboard = run(route)
        finally:
            if scenario in blocked:
                path.chmod(after)
        for action in after_loss:
            run(action, "normal")
        app = run("verify", "normal")
        saved = run("again", "normal")
        return keyboard, app, saved + " " + run("verify", "normal")
    finally:
        run("cleanup", "normal")


def without_keyboard(dest, exe, kind):
    """upgraded: a session from an older build has no sign that it was meant to be recorded.
    staleView: an older view of the session must not replace a later history entry."""
    folder = dest / kind
    folder.mkdir()
    suite = "test.t147." + uuid.uuid4().hex

    def run(action):
        return subprocess.run([exe, folder, suite, action, "normal"], check=True, text=True, timeout=20,
                              stdout=subprocess.PIPE,
                              env=dict(os.environ, HOME=str(dest), CFFIXED_USER_HOME=str(dest))).stdout.strip()

    try:
        run("seed")
        if kind == "staleView":
            return run(kind)
        (folder / "History/ai-history.json").unlink()
        return run("verify")
    finally:
        run("cleanup")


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
            if app == SAVED:  # Saving again updates the entry, it never adds a second one.
                ok = ok and later == "saved true " + SAVED
            wrong += 0 if ok else len(names)
            print(f"{scenario:13} {'as expected' if ok else 'UNEXPECTED '} {'lost' if app != correct else 'correct':8}"
                  f"{','.join(names):24} {keyboard} | {app} | after next save: {later}", flush=True)
    for scenario, (before, after, correct) in RECOVERY.items():
        expected = KNOWN.get(scenario, correct) if known else correct
        for route in ROUTES:
            keyboard, app, _ = replay(dest, exe, "suspended", route, False, before, after)
            ok = keyboard == SHOWN and app == expected
            wrong += not ok
            print(f"{scenario:13} {'as expected' if ok else 'UNEXPECTED '} "
                  f"{'lost' if app != correct else 'correct':8}{route:24} {keyboard} | {app}", flush=True)
    row = without_keyboard(dest, exe, "staleView")
    wrong += row != "versions true"
    print("older session view, later history entry kept:", row, flush=True)
    row = without_keyboard(dest, exe, "upgraded")
    wrong += row != "app 0 false 0 0"
    print("older session, history file absent:", row, flush=True)
    for paired in (False, True)[:1 + can_pair]:
        lost, total = natural(dest, exe, paired)
        wrong += lost
        print(f"unforced, {'paired' if paired else 'not paired'}: {lost} of {total} lost", flush=True)
    print("unexpected:", wrong)
    return 1 if wrong and not revision else 0


if __name__ == "__main__":
    with tempfile.TemporaryDirectory(prefix="history-loss-") as folder:
        sys.exit(main(Path(folder)))
