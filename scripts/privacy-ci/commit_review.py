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
    # Do not replace any checks. Wait for the other process at each boundary.
    def insert(anchor, text):
        nonlocal code
        assert code.count(anchor) == 1
        code = code.replace(anchor, text + "\n" + anchor)

    insert('case "agree":', r'''
case "undoGrant", "lastGrant":
    ConsentStore.revoke("a.invalid")
    ConsentStore.grant("a.invalid")
case "thereBack":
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
''')
    insert('    let legacy = m.session?.historyID', r'''
    if ["undoGrant", "thereBack"].contains(scenario) {
        LLMClient.onStream = { app(scenario) }
    }''')
    insert("guard SessionStore.save(updated, request: requestContext)", r'''
                    if ["lastAddress", "lastGrant", "otherDelete"].contains(scenario) { app(scenario) }''')
    assert "URLSession" not in code and "SecItemCopyMatching" not in code
    return code


def run(directory):
    src, exe = directory / "main.swift", directory / "review"
    src.write_text(probe())
    subprocess.run(["swiftc", "-suppress-warnings", "-D", "ENCLAVE_AI_TRACE",
                    "-module-cache-path", directory / "modules", src, "-o", exe], check=True)
    failures = []
    for scenario in ("live", "undoGrant", "thereBack", "lastAddress", "lastGrant", "otherDelete"):
        accepted = scenario in ("live", "otherDelete")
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
                step("published")
                row = step(route) + " " + step("verify")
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
