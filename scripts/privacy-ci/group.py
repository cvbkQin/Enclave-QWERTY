"""T147. App and keyboard in separate processes on a disposable real UserDefaults suite.

Every scenario except "normal" makes synchronize() report failure although reads and
writes work, which is what the phone showed on 99202 and 99203. No real app group,
credentials or network.
"""
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import uuid

from trace import instrumented, read

ROUTES = ["polish", "ask", "wait", "center"]
OK = "keyboard true false 1 1 true app 2 true 1 1"
# Opening the App after an interrupted change drops the old card and asks again.
AGAIN = "keyboard false false 1 1 true app 2 true 1 1"
RETRIED = "keyboard true false 2 2 true app 2 true 2 1"

AVAILABLE = {"normal": OK, "phone": OK, "agreedAgain": OK, "reopened": OK, "refreshDuring": OK,
             "leftover": OK, "fileGone": OK, "errorRetry": RETRIED, "partialRetry": RETRIED}
INTERRUPTED = ["interrupted", "otherVersion", "damaged"]
CONTROLS = ["single", "clear", "revoke", "readdress", "replacement", "staleSave", "quiet"]


def source():
    swift = instrumented()
    assert "PrivacyRecovery.run()" in read("App/EnclaveApp.swift")
    for writer in ("recordStoreEnvironment", "recordPurchase", "recordTrial"):
        assert "AIAccess." + writer in read("App/UnlockStore.swift")

    def swap(old, new):
        nonlocal swift
        assert swift.count(old) == 1, (swift.count(old), old)
        swift = swift.replace(old, new)

    # Do the real write or refresh, then report failure.
    swap("    return store.synchronize()\n}",
         '    let done = store.synchronize()\n    return scenario == "normal" ? done : false\n}')
    # Stop the App between publishing the new version and the actual change.
    swap("            body()\n            if intact {", """\
            if action == "interrupted" { return true }
            body()
            if intact {""")
    # Keep an isolated suite even while testing the no-container path.
    swap("static let isShared: Bool = {",
         'static let isShared: Bool = {\n        if CommandLine.arguments[3] == "localRevoke" { return false }')
    swap("if isShared, let id = appGroupID, let shared = UserDefaults(",
         'if isShared || CommandLine.arguments[3] == "localRevoke", let id = appGroupID, let shared = UserDefaults(')
    swap("Self.onStream?()", r"""
        Self.onStream?()
        if ["errorRetry", "partialRetry"].contains(scenario), Self.calls.count == 1 {
            return AsyncThrowingStream {
                if scenario == "partialRetry" { $0.yield("synthetic") }
                $0.finish(throwing: URLError(.timedOut))
            }
        }""")
    swap('if scenario == "afterStream" {', 'if ["afterStream", "refreshDuring"].contains(scenario) {')
    swap('    _ = AIHistory.load()\n    precondition(!m.isRunning', r"""
    if ["errorRetry", "partialRetry"].contains(scenario) {
        precondition(m.errorMessage != nil && (m.partialResult != nil) == (scenario == "partialRetry"))
        m.retryLastRun()
        await m.task?.value
    }
    _ = AIHistory.load()
    precondition(!m.isRunning""")
    swap('switch action {\ncase "agree":', r"""
enum CommonWordStore { static func disableSourcesLocked() {} }
func storeRefresh() {
    AIAccess.recordStoreEnvironment("sandbox")
    AIAccess.recordPurchase(unlocked: false, date: nil)
    AIAccess.recordTrial(start: nil)
}
func layout() {
    var updated = SettingsStore.load()
    updated.keyboardLayout = .nineKey
    SettingsStore.save(updated)
}
// The keyboard captured this session and request before the App made its change.
func controls() {
    guard let old = SessionStore.load(), let request = SessionStore.requestContext() else { fatalError("seed") }
    app(scenario)
    if scenario == "replacement" {
        precondition(SessionStore.load()?.historyID == "new" && !SessionStore.save(old, request: request))
        precondition(SessionStore.load()?.historyID == "new")
        return
    }
    if scenario == "readdress" {
        precondition(SessionStore.load() == old)
        // The sender compares addresses before each request, as in 0.99. The new one must be visible.
        precondition(SettingsStore.load().baseURL == "https://b.invalid/v1" && !ConsentStore.isConsented("b.invalid"))
        return
    }
    precondition(!SessionStore.save(old, request: request))
    if scenario == "revoke" {
        precondition(!PrivacyConsent.isAgreed && SessionStore.requestContext() == nil && AIHistory.load().count == 1)
        return
    }
    precondition(!SessionStore.isValid(old) && SessionStore.load() == nil && AIHistory.load().isEmpty)
    var next = EditSession(mode: .polish, original: "synthetic")
    next.append("synthetic")
    precondition(SessionStore.save(next, request: SessionStore.requestContext()))
    precondition(AIHistory.load().map { $0.id } == [next.historyID!])
}
switch action {
case "localRevoke":
    precondition(!SharedStorage.isShared && PrivacyConsent.isAgreed)
    PrivacyConsent.revoke()
    precondition(!PrivacyConsent.isAgreed)
case "controls": controls()
case "single": AIHistory.delete("old")
case "clear": AIHistory.clear()
case "revoke", "interrupted": PrivacyConsent.revoke()
case "readdress":
    var s = SettingsStore.load()
    s.baseURL = "https://b.invalid/v1"
    SettingsStore.save(s)
case "replacement":
    var next = SessionStore.load()!
    next.historyID = "new"
    precondition(SessionStore.save(next))
    _ = AIHistory.load()
case "reopened", "refreshDuring", "storeRefresh":
    PrivacyRecovery.run()
    storeRefresh()
case "layout": layout()
case "open":
    print("open", PrivacyRecovery.run(), PrivacyConsent.isAgreed, PrivacyConsent.needsPrompt, AIHistory.load().count)
case "consent":
    PrivacyConsent.agree()
    ConsentStore.grant("a.invalid")
case "staleSave":
    // A keyboard that has not seen the App's last change must not write its old copy back.
    precondition(!SharedPrivacyLock.history.isCurrent)
    Role.pretend = true
    layout()
    precondition(SettingsStore.load().keyboardLayout != .nineKey)
    ConsentStore.grant("c.invalid")
    precondition(!ConsentStore.isConsented("c.invalid") && !PrivacyConsent.isAgreed)
case "agree":""")
    swap('static let keyboard = ["polish", "ask", "wait", "center"].contains(CommandLine.arguments[3])',
         'static var pretend = false\n    static var keyboard: Bool { pretend || '
         '["polish", "ask", "wait", "center", "controls", "replacement"].contains(CommandLine.arguments[3]) }')
    return swift + "\n" + read("Shared/PrivacyRecovery.swift").replace("import Foundation\n", "")


def replay(dest, exe, scenario, route):
    folder = dest / (scenario + route)
    folder.mkdir()
    suite = "test.t147." + uuid.uuid4().hex
    version = folder / ".history.version"

    def run(action):
        result = subprocess.run([exe, folder, suite, action, scenario], text=True, timeout=30,
                                stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                                env=dict(os.environ, HOME=str(dest), CFFIXED_USER_HOME=str(dest)))
        assert result.returncode == 0, (scenario, route, action, result.stdout[-3000:])
        lines = result.stdout.splitlines()
        return ([line.split()[1] for line in lines if line.startswith("T147 ")],
                " ".join(line for line in lines if not line.startswith("T147 ")))

    def use():
        stages, row = run(route)
        if scenario != "normal":
            assert "D01" in stages, stages
        return row + " " + run("verify")[1]

    def blocked():
        stages, row = run(route)
        assert row.endswith(" 0 0 false") and "R02" not in stages, (scenario, route, row, stages)
        assert "G02" in stages, "the block must show the existing card, not stay silent"
        assert run("verify")[1].endswith(" 0 0")

    try:
        run("seed")
        assert run("open")[1] == "open false true true 1" and not version.exists(), "an upgrade alone changes nothing"
        if scenario != "localRevoke":
            assert (folder / ".history.first").exists(), "opening the App leaves the first mark"
        if scenario == "localRevoke":
            stages, _ = run(scenario)
            assert "C01" in stages and not version.exists(), "local withdrawal must hold the process lock"
            return "passed"
        if scenario in ("agreedAgain", "reopened", "fileGone", "refreshDuring", "quiet", "staleSave", *INTERRUPTED):
            run("storeRefresh")  # The first recorded environment is a change and publishes.
            run("regranted")
            assert uuid.UUID(version.read_text())
        if scenario == "quiet":
            before = version.read_bytes()
            for action in ("storeRefresh", "open", "layout"):
                run(action)
                assert version.read_bytes() == before, action
            run("readdress")
            assert version.read_bytes() != before
            return "passed"
        if scenario == "staleSave":
            version.write_text(str(uuid.uuid4()).upper())
            run("staleSave")
            return "passed"
        if scenario in CONTROLS:
            run("controls")
            return "passed"
        if scenario == "reopened":
            run("reopened")
        if scenario == "leftover":
            (folder / ".history.check").write_text('{"version":"%s","complete":false}' % uuid.uuid4())
        if scenario == "fileGone":
            version.unlink()
            blocked()
            assert run("open")[1] == "open false true false 1", "only the file was lost, keep the consent"
        if scenario == "unreadable":
            run("storeRefresh")
            version.chmod(0)
            blocked()
            run("open")
            version.chmod(0o600)
        if scenario in INTERRUPTED:
            if scenario == "interrupted":
                run("interrupted")
            else:
                version.write_text("x" if scenario == "damaged" else str(uuid.uuid4()).upper())
            blocked()
            assert run("open")[1] == "open true false true 1", "keep the history, ask for consent again"
            assert run("open")[1] == "open false false true 1"
            blocked()
            run("consent")
        return use()
    finally:
        if version.exists():
            version.chmod(0o600)
        run("cleanup")


def main(dest):
    src, exe = dest / "main.swift", dest / "replay"
    src.write_text(source())
    subprocess.run(["swiftc", "-suppress-warnings", "-D", "ENCLAVE_AI_TRACE",
                    "-module-cache-path", dest / "modules", src, "-o", exe], check=True)
    cases = dict(AVAILABLE, unreadable=OK, **dict.fromkeys(INTERRUPTED, AGAIN))
    cases.update(dict.fromkeys(CONTROLS + ["localRevoke"], "passed"))
    total = failures = 0
    for scenario, expected in cases.items():
        routes = ROUTES if expected != "passed" else ROUTES[:1]
        rows = []
        for route in routes:
            try:
                rows.append(replay(dest, exe, scenario, route))
            except AssertionError as error:
                rows.append("FAIL " + str(error))
        bad = [row for row in rows if row != expected]
        total += len(rows)
        failures += len(bad)
        print("T147 shared", scenario, f"{len(rows) - len(bad)}/{len(rows)}", *sorted(set(bad)), flush=True)
    print("T147 isolated shared suite", total - failures, "/", total, flush=True)
    # A result that was shown and counted must also reach the history.
    race = subprocess.run([sys.executable, "-B", Path(__file__).with_name("ai_integration.py")],
                          env=dict(os.environ, T147_HISTORY_RACE="1"))
    if failures or race.returncode:
        raise SystemExit(1)


if __name__ == "__main__":
    with tempfile.TemporaryDirectory(prefix="ai-group-") as folder:
        main(Path(folder))
