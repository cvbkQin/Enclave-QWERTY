"""T149. No transport or credentials. Exercise actual settings, consent, save and
history in two processes using disposable preference suites and a real lock."""
from pathlib import Path
import os
import subprocess
import tempfile
import uuid

from group import source, ROUTES, OK


def probe():
    code = source()
    # Only this simulated service crosses processes. The app group itself is read-only
    # during withdrawal, so the substitute lives outside it in the temp directory.
    code = code.replace("static var pending: String?", r'''
    static let marker = URL(fileURLWithPath: CommandLine.arguments[1])
        .deletingLastPathComponent().appendingPathComponent(CommandLine.arguments[2] + ".test-marker")
    static var pending: String? {
        get { try? String(contentsOf: marker, encoding: .utf8) }
        set {
            if let newValue { try! Data(newValue.utf8).write(to: marker, options: .atomic) }
            else { try? FileManager.default.removeItem(at: marker) }
        }
    }''')
    # Do not replace any checks. Wait for the other process at each boundary.
    def insert(anchor, text):
        nonlocal code
        assert code.count(anchor) == 1
        code = code.replace(anchor, text + "\n" + anchor)

    insert('case "agree":', r'''
case "undoGrant", "lastGrant":
    ConsentStore.revoke("a.invalid")
    ConsentStore.grant("a.invalid")
case "thereBack", "lastSwitch":
    var updated = SettingsStore.load()
    updated.baseURL = "https://b.invalid/v1"
    SettingsStore.save(updated)
    updated.baseURL = "https://a.invalid/v1"
    SettingsStore.save(updated)
case "lastAddress": ConsentStore.revoke("a.invalid")
case "otherDelete": precondition(AIHistory.delete("other"))
case "published":
    PrivacyConsent.agree()
    precondition(PrivacyConsent.isAgreed)
case "withdrawFrozen":
    Keychain.writable = scenario != "writeFailure"
    PrivacyConsent.revoke()
    precondition(!PrivacyConsent.isAgreed)
case "checkDenied":
    precondition(SessionStore.requestContext() == nil)
case "cannotRead":
    Keychain.readable = false
    precondition(!PrivacyRecovery.run() && SessionStore.requestContext() == nil)
case "cannotRemove":
    Keychain.removable = false
    precondition(PrivacyRecovery.run() && Keychain.pending != nil && SessionStore.requestContext() == nil)
case "recoverMarker":
    precondition(PrivacyRecovery.run() && Keychain.pending == nil)
    precondition(!PrivacyConsent.isAgreed && !ConsentStore.isConsented("a.invalid"))
    precondition(AIHistory.load().count == 1 && !PrivacyRecovery.run())
    PrivacyConsent.agree()
    ConsentStore.grant("a.invalid")
    precondition(PrivacyConsent.isAgreed && ConsentStore.isConsented("a.invalid"))
case "oldSingle":
    defaults.removeObject(forKey: "consent.endpoints")
    PrivacyConsent.agree()
    precondition(ConsentStore.isConsented("a.invalid"))
''')
    insert('    let legacy = m.session?.historyID', r'''
    if ["undoGrant", "thereBack"].contains(scenario) {
        LLMClient.onStream = { app(scenario) }
    }''')
    insert("guard SessionStore.save(updated, request: requestContext)", r'''
                    if ["lastAddress", "lastGrant", "lastSwitch", "otherDelete"].contains(scenario) { app(scenario) }''')
    assert "URLSession" not in code and "SecItemCopyMatching" not in code
    return code


def run(directory):
    src, exe = directory / "main.swift", directory / "review"
    src.write_text(probe())
    subprocess.run(["swiftc", "-suppress-warnings", "-D", "ENCLAVE_AI_TRACE",
                    "-module-cache-path", directory / "modules", src, "-o", exe], check=True)
    failures = []
    lifecycle = ("marker", "writeFailure", "cleanupFailure")
    for scenario in ("live", "undoGrant", "thereBack", "lastAddress", "lastGrant", "lastSwitch", "otherDelete",
                     "oldSingle", *lifecycle):
        accepted = scenario in ("live", "otherDelete", "oldSingle", *lifecycle)
        expected = OK if accepted else "keyboard true false 1 1 false app 1 true 0 0"
        passed = 0
        for route in ROUTES:
            root = directory / (scenario + route)
            root.mkdir()
            suite = "test.t147." + uuid.uuid4().hex

            def step(action):
                result = subprocess.check_output([exe, root, suite, action, scenario], timeout=20, text=True,
                                                 env=dict(os.environ, HOME=str(root), CFFIXED_USER_HOME=str(root)))
                return " ".join(row for row in result.splitlines() if not row.startswith("T147 "))

            try:
                step("seed")
                step("oldSingle" if scenario == "oldSingle" else "published")
                if scenario in lifecycle:
                    fallback = root / "History/.history.interrupted"
                    marker = directory / (suite + ".test-marker")
                    lock, version = root / ".history.lock", root / ".history.version"
                    old = version.read_bytes()
                    step("cannotRead")
                    try:
                        lock.chmod(0o400)
                        version.chmod(0o400)
                        root.chmod(0o500)
                        step("withdrawFrozen")
                    finally:
                        root.chmod(0o700)
                        lock.chmod(0o600)
                        version.chmod(0o600)
                    assert version.read_bytes() == old
                    assert marker.exists() == (scenario != "writeFailure")
                    assert fallback.exists() == (scenario == "writeFailure")
                    assert uuid.UUID((fallback if fallback.exists() else marker).read_text()).version == 4
                    step("checkDenied")
                    if scenario == "cleanupFailure":
                        step("cannotRemove")
                        step("checkDenied")
                    step("recoverMarker")
                    assert not marker.exists() and not fallback.exists() and version.read_bytes() != old
                row = step(route) + " " + step("verify")
                if scenario in lifecycle:
                    # Recovery deliberately removes the old editing session.
                    expected = "keyboard false false 1 1 true app 2 true 1 1"
                if row == expected:
                    passed += 1
                else:
                    failures.append((scenario, route, row))
            finally:
                step("cleanup")
        print("T149 commit", scenario, passed, "/", len(ROUTES), flush=True)
    if failures:
        raise SystemExit(str(failures))


if __name__ == "__main__":
    with tempfile.TemporaryDirectory(prefix="t149-review-") as temp:
        run(Path(temp))
