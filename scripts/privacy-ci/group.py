"""T147 shared-suite failure replay. No real app groups, credentials or network."""
import json
import os
from pathlib import Path
import subprocess
import tempfile
import uuid

from trace import instrumented, read

ROUTES = ["polish", "ask", "wait", "center"]

RECOVER = ["normal", "generation", "context", "send", "history", "legacyReply", "upgrade",
           "restart", "unfinished", "denyInit", "launchWrites", "keyboardFirst", "foreground",
           # 99203 on the phone: the keyboard cannot confirm the suite by any API, although it reads
           # the right values. Nothing was withdrawn, so all four entries must still work.
           "noScope"]
BLOCKED = ["wrongGroup", "staleConsent", "staleAccess", "staleQuota", "staleKey", "staleSession",
           "staleSearch", "staleMarker", "stalePrivacy", "pending", "wrongVersion",
           "damaged", "missing"]
CONTROLS = ["single", "replacement", "stopped", "denyClear", "denySingle", "denyRevoke",
            "settingsUnavailable", "lost", "refund", "localRevoke"]


def source():
    # Use the same Foundation, app history and keyboard model as the diagnostic
    # tests. Fail the two broad calls and target the exact domain in controls.
    swift = instrumented()
    if "checkedHistory(" in swift:
        assert "SharedStorage.defaults.prepareHistoryCheck()" in read("App/EnclaveApp.swift")
        assert "UnlockStore.shared.refresh()" in read("App/EnclaveApp.swift")
        for writer in ("recordStoreEnvironment", "recordPurchase", "recordTrial"):
            assert "AIAccess." + writer in read("App/UnlockStore.swift")
        swift = swift.replace('case "verify":', 'case "verify":\n    defaults.prepareHistoryCheck()')
    assert "!denyBoth, CFPreferencesAppSynchronize" in swift
    swift = swift.replace('scenario == "syncDenied" || failAtSave', 'broadFailure || failAtSave')
    swift = swift.replace("var failAtSave = false", r"""
var broadFailure = scenario != "normal" && !["seed", "cleanup"].contains(action)
    && (action == "verify" || !["generation", "context", "send", "history", "saveOnly",
                                 "errorRetry", "partialRetry"].contains(scenario))
var failAtSave = false
""")
    swift = swift.replace("Self.onStream?()", r"""
        Self.onStream?()
        if ["errorRetry", "partialRetry"].contains(scenario), Self.calls.count == 1 {
            return AsyncThrowingStream {
                if scenario == "partialRetry" { $0.yield("synthetic") }
                $0.finish(throwing: URLError(.timedOut))
            }
        }""")
    swift = swift.replace('if scenario == "saveDenied"', 'if scenario == "saveOnly"')
    swift = swift.replace('    _ = AIHistory.load()\n    precondition(!m.isRunning', r"""
    if ["errorRetry", "partialRetry"].contains(scenario) {
        precondition(m.errorMessage != nil && (m.partialResult != nil) == (scenario == "partialRetry"))
        broadFailure = true
        m.retryLastRun()
        await m.task?.value
    }
    _ = AIHistory.load()
    precondition(!m.isRunning""")
    if "checkedHistory(" in swift:
        swift = swift.replace("broadFailure || failAtSave", 'broadFailure || failAtSave || Thread.current.threadDictionary["fail"] != nil')
        faults = Path(__file__).with_name("fixtures").joinpath("GroupFaults.swift").read_text()
        # Keep an isolated suite even while testing the no-container path.
        swift = swift.replace("static let isShared: Bool = {",
                              'static let isShared: Bool = {\n        if CommandLine.arguments[3] == "localRevoke" { return false }')
        swift = swift.replace("if isShared, let id = appGroupID, let shared = UserDefaults(",
                              'if isShared || CommandLine.arguments[3] == "localRevoke", '
                              'let id = appGroupID, let shared = UserDefaults(')
        swift = swift.replace('switch action {\ncase "agree":', faults + r"""
switch action {
case "localRevoke":
    precondition(!SharedStorage.isShared && PrivacyConsent.isAgreed)
    PrivacyConsent.revoke()
    precondition(!PrivacyConsent.isAgreed)
case "probeState": controls()
case "single": AIHistory.delete("old")
case "replacement":
    var next = SessionStore.load()!
    next.historyID = "new"
    precondition(SessionStore.save(next))
    _ = AIHistory.load()
case "stopped": AIHistory.isEnabled = false
case "denyClear", "denySingle", "denyRevoke", "settingsUnavailable":
    exactUnavailable = true
    if action == "denyClear" { AIHistory.clear() }
    if action == "denySingle" { AIHistory.delete("old") }
    if action == "denyRevoke" { PrivacyConsent.revoke() }
    if action == "settingsUnavailable" {
        var s = SettingsStore.load()
        s.baseURL = "https://b.invalid/v1"
        SettingsStore.save(s)
    }
case "lost":
    dropRevocation = true
    PrivacyConsent.revoke()
case "unfinished":
    preventFinish = true
    _ = SessionStore.save(SessionStore.load())
case "denyInit":
    exactUnavailable = true
    defaults.prepareHistoryCheck()
case "launchWrites", "foreground", "refund":
    if action != "launchWrites" {
        AIAccess.recordStoreEnvironment("sandbox")
        AIAccess.recordPurchase(unlocked: action == "refund", date: nil)
        AIAccess.recordTrial(start: nil)
        precondition(SessionStore.requestContext() != nil)
    }
    exactUnavailable = true
    defaults.prepareHistoryCheck()
    AIAccess.recordStoreEnvironment("sandbox")
    AIAccess.recordPurchase(unlocked: false, date: nil)
    AIAccess.recordTrial(start: nil)
    precondition(SessionStore.requestContext() == nil)
    defaults.synchronize()
case "keyboardFirst":
    exactUnavailable = true
    var updated = SettingsStore.load()
    updated.keyboardLayout = .nineKey
    SettingsStore.save(updated)
    defaults.synchronize()
case "savedLayout":
    precondition(SettingsStore.load().keyboardLayout == .nineKey)
case "restart":
    preventFinish = true
    defaults.prepareHistoryCheck()
case "unconfirmed":
    precondition(SessionStore.requestContext() == nil)
case "agree":""")
        swift = swift.replace("CFPreferencesSynchronize(id as CFString,",
                              "!exactUnavailable, CFPreferencesSynchronize(id as CFString,")
        swift = swift.replace("CFPreferencesCopyMultiple(nil, id as CFString,",
                              'CFPreferencesCopyMultiple(nil, (keyboard && scenario == "wrongGroup" ? id + ".other" : id) as CFString,')
        swift = swift.replace("state(store.dictionaryRepresentation())",
                              "state(cachedView(store.dictionaryRepresentation()))")
        swift = swift.replace("try data.write(to: url, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])\n        var local", """
        if (preventPending && !complete) || (preventFinish && complete) { throw CocoaError(.fileWriteUnknown) }
        try data.write(to: url, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
        var local""")
        swift = swift.replace("expected[key] = value\n        store.set", """expected[key] = value
        if dropRevocation && key == "privacy.agreedVersion" { return }
        store.set""")
        swift = swift.replace('case "seed":', '''case "seed":
    if scenario == "legacyReply" { defaults.set(Data([0]), forKey: "replyTyping.v1") }''')
        clean = next(line for line in read("Shared/ReplyTyping.swift").splitlines() if "object(forKey: oldKey)" in line)
        swift = swift.replace('static func loadLocked() -> Self? { nil }',
                              'static func loadLocked() -> Self? {\nlet oldKey = "replyTyping.v1"\n' + clean + '\nreturn nil }')
        swift = swift.replace('static func generation() -> String? {\n        SharedPrivacyLock', '''
    static func generation() -> String? {
        if scenario == "generation" { broadFailure = true }
        defer { if scenario == "generation" { broadFailure = false } }
        return SharedPrivacyLock''')
        swift = swift.replace("let requestContext = SessionStore.requestContext()", """
        if scenario == "context" { broadFailure = true }
        let requestContext = SessionStore.requestContext()
        if scenario == "context" { broadFailure = false }""")
        swift = swift.replace("AITrace.task.emit()", 'AITrace.task.emit(); if scenario == "send" { broadFailure = true }')
        swift = swift.replace("Ordering.inHistory()", 'Ordering.inHistory(); if scenario == "history" { Thread.current.threadDictionary["fail"] = true }')
        assert "return SharedPrivacyLock.history.withLock(or: UUID()" in swift and "func controls()" in swift
        assert "dropRevocation &&" in swift and "preventPending &&" in swift
    return swift


def replay(dest, exe, scenario, route):
    folder = dest / (scenario + route)
    folder.mkdir()
    suite = "test.t147." + uuid.uuid4().hex

    def run(action):
        output = subprocess.check_output([exe, folder, suite, action, scenario], text=True, timeout=20,
                                         env=dict(os.environ, HOME=str(dest), CFFIXED_USER_HOME=str(dest)))
        stages, status = [], []
        for line in output.splitlines():
            if line.startswith("T147 "):
                stages.append(line.split()[1])
            else:
                status.append(line)
        return stages, " ".join(status)

    marker = folder / ".history.check"

    def receipt():
        value = json.loads(marker.read_bytes())
        assert set(value) == {"complete", "version"} and type(value["complete"]) is bool
        assert uuid.UUID(value["version"]).version == 4
        return value

    try:
        run("seed")
        assert not marker.exists()
        if scenario == "localRevoke":
            stages, _ = run(scenario)
            assert "C01" in stages and not marker.exists(), "local withdrawal must hold the process lock"
            return "protected"
        if scenario in ("launchWrites", "keyboardFirst"):
            run(scenario)
            run("unconfirmed")
            if scenario == "keyboardFirst":
                run("savedLayout")
            assert not marker.exists(), scenario
        if scenario == "restart":
            run("restart")
            assert not receipt()["complete"]
            run("unconfirmed")
        if scenario == "denyInit":
            run("denyInit")
            assert not marker.exists()
            run("unconfirmed")
        _, before = run("verify")
        assert before == "app 1 true 0 0"
        if scenario == "normal":
            assert not marker.exists()
        else:
            assert receipt()["complete"]
        if scenario in CONTROLS:
            run("probeState")
            if scenario in ("denyClear", "denySingle", "denyRevoke", "settingsUnavailable", "lost", "refund"):
                assert not receipt()["complete"]
                run("launchWrites")
                run("verify")
                run("unconfirmed")
            return "protected"
        if scenario == "foreground":
            run("foreground")
            run("verify")
            assert receipt()["complete"], "transient refresh invalidated a verified version"
        if scenario == "unfinished":
            run("unfinished")
            assert not receipt()["complete"]
            run("unconfirmed")
            run("verify")
            assert receipt()["complete"]
        if scenario == "stalePrivacy":
            run("revoked")
        if scenario == "upgrade":
            run("agree")
        if scenario == "missing":
            marker.unlink()
        if scenario == "damaged":
            marker.write_bytes(b"invalid")
        if scenario == "pending":
            marker.write_text(json.dumps({"version": str(uuid.uuid4()), "complete": False}))
        if scenario == "wrongVersion":
            marker.write_text(json.dumps({"version": str(uuid.uuid4()), "complete": True}))
        stages, keyboard = run(route)
        _, after = run("verify")
        assert "C03" in stages
        if scenario != "normal":
            assert "D01" in stages, (scenario, stages)
        if scenario in BLOCKED:
            assert keyboard.endswith("0 0 false") and after == "app 1 true 0 0", (scenario, keyboard, after)
            if scenario in ("pending", "damaged", "missing", "wrongVersion"):
                run("unconfirmed")
            return "blocked"
        return keyboard + " " + after
    finally:
        run("cleanup")


def run(dest):
    src = dest / "main.swift"
    exe = dest / "replay"
    src.write_text(source())
    subprocess.run(["swiftc", "-suppress-warnings", "-D", "ENCLAVE_AI_TRACE",
                    "-module-cache-path", dest / "modules", src, "-o", exe], check=True)
    cases = {
        "first": "keyboard true false 1 1 true app 2 true 1 1",
        "saveOnly": "keyboard true false 1 1 true app 2 true 1 1",
        "errorRetry": "keyboard true false 2 2 true app 2 true 2 1",
        "partialRetry": "keyboard true false 2 2 true app 2 true 2 1",
        "revoked": "keyboard true false 1 0 false app 1 true 0 0",
        "regranted": "keyboard true false 1 0 false app 1 true 0 0",
        "changed": "keyboard true false 1 0 false app 1 true 0 0",
        "cleared": "keyboard true false 1 0 false app 0 false 0 0",
        "afterStream": "keyboard true false 1 1 false app 1 true 0 0",
    }
    cases.update(dict.fromkeys(RECOVER, cases["first"]))
    cases["noJournal"] = "keyboard true false 1 1 false app 1 true 0 0"
    cases.update(dict.fromkeys(BLOCKED, "blocked"))
    cases.update(dict.fromkeys(CONTROLS, "protected"))
    failures = 0
    total = 0
    for scenario, expected in cases.items():
        routes = ROUTES[:1] if scenario in CONTROLS else ROUTES
        observed = [replay(dest, exe, scenario, route) for route in routes]
        total += len(observed)
        failed = [row for row in observed if row != expected]
        print("T147 shared", scenario, f"{len(routes)-len(failed)}/{len(routes)}", sorted(set(failed)), flush=True)
        failures += len(failed)
    print("T147 isolated shared suite", total - failures, "/", total, flush=True)
    if failures:
        raise SystemExit(1)


if __name__ == "__main__":
    with tempfile.TemporaryDirectory(prefix="ai-group-") as folder:
        run(Path(folder))
