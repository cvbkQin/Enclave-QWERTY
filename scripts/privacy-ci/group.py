"""T147 shared-suite failure replay. No real app groups, credentials or network."""
import os
from pathlib import Path
import subprocess
import tempfile
import uuid

from trace import instrumented

ROUTES = ["polish", "ask", "wait", "center"]


def source():
    # Use the same Foundation, app history and keyboard model as the diagnostic
    # tests. Only simulate failure at the two broad synchronization calls.
    swift = instrumented()
    assert "!denyBoth, CFPreferencesAppSynchronize" in swift
    swift = swift.replace('scenario == "syncDenied" || failAtSave', 'broadFailure || failAtSave')
    swift = swift.replace("var failAtSave = false", r"""
var broadFailure = !["seed", "cleanup"].contains(action)
    && !["saveOnly", "errorRetry", "partialRetry"].contains(scenario)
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

    try:
        run("seed")
        _, before = run("verify")
        assert before == "app 1 true 0 0"
        stages, keyboard = run(route)
        _, after = run("verify")
        assert "C03" in stages and "D01" in stages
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
    failures = 0
    for scenario, expected in cases.items():
        observed = [replay(dest, exe, scenario, route) for route in ROUTES]
        failed = [row for row in observed if row != expected]
        print("T147 shared", scenario, f"{len(ROUTES)-len(failed)}/{len(ROUTES)}", sorted(set(failed)), flush=True)
        failures += len(failed)
    if failures:
        raise SystemExit(1)


if __name__ == "__main__":
    with tempfile.TemporaryDirectory(prefix="ai-group-") as folder:
        run(Path(folder))
