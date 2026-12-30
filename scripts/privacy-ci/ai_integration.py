"""T147. Replay a legacy installation in separate App and keyboard processes.
Only random macOS test domains, a disposable directory and synthetic fixtures.
This exercises real Foundation, not iOS App Group entitlements.
Pass a Git revision to compare the historical behavior. With no revision, also
check the current release's prevention of stale calls and quota charges.
T147_HISTORY_RACE=1 isolates the separate post-success write ordering issue.
"""
import os
import pathlib
import subprocess
import tempfile
import uuid

from ai_run import block, part, production, read, revision, root


def source():
    model = read("Keyboard/KeyboardModel.swift")
    fixture = (root / "scripts/privacy-ci/fixtures/AIRun.swift").read_text()
    container = "FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: id)"
    group = block(read("Shared/SharedStorage.swift"), "enum SharedStorage {", "\n}")
    group = group.replace('Bundle.main.object(forInfoDictionaryKey: "EnclaveAppGroup") as? String',
                          "Optional(CommandLine.arguments[2])").replace(container, "SharedStorage.container(id)")
    hooks = production().split("struct StylePreset { var id =", 1)[0]
    # Inject failures at the actual persistence boundary, not in session checks or gate code.
    hooks = hooks.replace("SharedStorage.defaults.synchronize()", "syncResult(SharedStorage.defaults)")
    hooks = hooks.replace("if defaults.synchronize()", "if syncResult(defaults)")
    hooks = hooks.replace("CFPreferencesAppSynchronize(id as CFString)",
                          "!denyBoth, CFPreferencesAppSynchronize(id as CFString)")
    hooks = hooks.replace("let cached = defaults.dictionaryRepresentation()",
                          "Ordering.afterDomainRead()\n        let cached = defaults.dictionaryRepresentation()")
    # The current build compares one version instead of the whole domain.
    hooks = hooks.replace("let synced = syncResult(SharedStorage.defaults)\n",
                          "let synced = syncResult(SharedStorage.defaults)\n            Ordering.afterDomainRead()\n")
    # Current builds commit the session, history enqueue and success together.
    # Force the writer to start before quota use, then assert it cannot read
    # until publication finishes. Keep the old interleavings for old revisions.
    combined = "guard SessionStore.save(updated, request: requestContext, publish: {"
    start = "guard SessionStore.deliver(updated, request: requestContext, {"
    end = "}) else { throw CancellationError() }\n                    #if ENCLAVE_AI_TRACE\n                    AITrace.assigned.emit()"
    if combined in hooks:
        assigned = "                    #if ENCLAVE_AI_TRACE\n                    AITrace.assigned.emit()"
        payload = part(hooks, combined, assigned)
        assert hooks.count(combined) == hooks.count(assigned) == 1
        assert payload.count("AIAccess.recordUse()") == payload.count("record(ok: true)") == 1
        assert payload.count("self.session = updated") == 1
        timed = payload.replace("record(ok: true)", "Ordering.beforeCount(); record(ok: true)")
        timed = timed.replace("self.session = updated", 'self.session = updated\n'
                              '                        if scenario == "ordered" { Ordering.counted.signal() }')
        hooks = hooks.replace(payload, timed + "                    Ordering.afterCount()\n")
    elif not revision or start in hooks:
        post = "guard permission.valid else { throw CancellationError() }\n                    " + start
        assert hooks.count(post) == hooks.count(start) == hooks.count(end) == 1
        payload = part(hooks, start, end)
        assert payload.count("AIAccess.recordUse()") == payload.count("record(ok: true)") == 1
        assert payload.count("self.session = updated") == 1
        hooks = hooks.replace(start, 'if scenario == "ordered" { Ordering.ready.signal() }\n'
                              '                    Ordering.beforeCount()\n'
                              '                    if scenario == "ordered" { Ordering.counted.signal() }\n'
                              '                    ' + start)
        hooks = hooks.replace(end, end.replace("                    #if ENCLAVE_AI_TRACE",
                                              "                    Ordering.afterCount()\n                    #if ENCLAVE_AI_TRACE"))
        assert hooks.count("Ordering.ready.signal()") == hooks.count("Ordering.afterCount()") == 1
    else:
        attempt = 'if scenario == "ordered" { Ordering.counted.signal() }; ' \
            if "SharedStorage.defaults.changeAI" in read("Shared/AIAccess.swift") else ""
        hooks = hooks.replace("AIAccess.recordUse()",
                              "Ordering.beforeCount(); " + attempt + "AIAccess.recordUse(); Ordering.afterCount()")
    history = read("Shared/AIHistory.swift").replace(container, "SharedStorage.container(id)")
    history = history.replace("queue.async {", "queue.async {\n            Ordering.inHistory()")
    host = read("App/HistoryView.swift")
    reload = part(host, "    func reload() async {", "    func delete(_ id:")
    assert "AIHistory.prune()" in reload and "AIHistory.loadIfReadable()" in reload
    store = part(host, "final class HistoryStore:", "    func delete(_ id:") + "\n}"
    hooks = hooks.replace("var controller: Controller? = Controller(), settings = EnclaveSettings()",
                          "weak var controller: Controller?\n" +
                          part(model, "    @Published private(set) var settings =", "    /// 问答中途点了停止") +
                          part(model, "    var showsAILabel:", "    /// 控制器在这里同步") +
                          part(model, "    var aiBlocked:", "\n") + "\n    func markScreen() {}")
    hooks = hooks.replace(", isRunning = false,", ",").replace(", session: EditSession?\n", "\n")
    hooks = hooks.replace(', streamingText = "",', ",").replace('instructionKey = "instruction"',
                                                               "instructionKey = SettingsStore.instructionKey")
    settings = read("Shared/Settings.swift").replace("import UIKit", "")
    settings = settings.replace(part(settings, "    // MARK: - 通过剪贴板同步", "extension EnclaveSettings {"), "}\n")
    probe = ""
    if "WebSearchProbe" in settings:
        # Only the stored verdicts. The network test itself is never compiled in.
        real = read("Shared/WebSearchProbe.swift")
        probe = "\n".join(["enum WebSearchProbe {", block(real, "    enum Verdict:"),
                           part(real, "    private static let storeKey", "    /// 什么时候测的"), "}",
                           "extension SavedAPIStore {",
                           block(read("Shared/SavedAPIs.swift"), "    static func normalized("), "}"])
    main = "\n".join([
        "import Foundation\nimport CoreGraphics\nimport Combine",
        hooks, group, settings, probe, read("Shared/DateOrder.swift"), read("Shared/AIAccess.swift"),
        history, "@MainActor " + store,
        "enum BuiltinAPI { static let isDevBuild = false, isInternalBuild = false",
        'static let model = "", baseURL = "", apiKey = "", answerModel = "", answerBaseURL = "", answerApiKey = ""',
        block(read("Shared/BuiltinAPI.swift"), "    static var available:", "\n}"),
        part(read("Shared/UsageStats.swift"), "enum UsageStats {", "    // MARK: 常用词上屏"), "}",
        part(fixture, "enum LLMError {", "enum SearchProvider {").replace("case other",
             "case other, timeout, network, unauthorized, noBalance, rateLimited, server"),
        part(fixture, "struct WebSearch {", "enum AIHistory {"),
        (root / "scripts/privacy-ci/fixtures/AIIntegration.swift").read_text(),
    ])
    if combined in hooks:
        assert main.count("static let combined = false") == 1
        main = main.replace("static let combined = false", "static let combined = true")
    elif "Ordering.ready.signal()" in main:
        mark = 'if scenario == "ordered" { Thread.current.threadDictionary[key] = true }'
        assert main.count(mark) == 1
        main = main.replace("enum Ordering {", "enum Ordering {\n    static let ready = DispatchSemaphore(value: 0)")
        main = main.replace(mark, 'if scenario == "ordered" { precondition(ready.wait(timeout: .now() + 5) == .success); Thread.current.threadDictionary[key] = true }')
    assert "URLSession" not in main and "FileManager.default.containerURL" not in main
    return main


def replay(dest):
    src, exe = dest / "main.swift", dest / "replay"
    src.write_text(source())
    subprocess.run(["swiftc", "-suppress-warnings", "-module-cache-path", str(dest / "modules"),
                    str(src), "-o", str(exe)], check=True)
    cases = ["normal", "v7", "upgrade", "failedUpgrade", "lockDenied", "keyboardDenied", "hostPrepared", "readOnly",
             "syncRetry", "syncDenied", "saveDenied"]
    if "static func requestContext()" in src.read_text():
        cases += ["revoked", "regranted", "cleared", "changed", "afterStream"]
    if os.environ.get("T147_HISTORY_RACE") == "1":
        assert "Ordering.afterDomainRead()" in src.read_text()
        cases = ["paused", "lateClear", "lateDelete", "ordered"]
    print("keyboard: loaded-old, gate, tasks, simulated calls, displayed | app: history count, old, recent, uses")
    for scenario in cases:
        rows = {}
        for route in ["polish", "ask", "wait", "center"]:
            row = case(dest, exe, scenario, route)
            rows.setdefault(row, []).append(route)
        for row, routes in rows.items():
            print(scenario, ",".join(routes), row, flush=True)
            check(scenario, row)


def check(scenario, row):
    # Report blocked paths separately. A zero-call result is never a successful trigger.
    ok = "keyboard true false 1 1 true app 2 true 1 1"
    if scenario in ("normal", "upgrade", "hostPrepared"):
        assert row == ok
    # A preference API that only reports failure is not a withdrawal. This was the
    # required block up to 99203 and is what stopped every entry on the phone.
    if scenario == "syncDenied" and not revision:
        assert row == ok
    if revision and "T147_HISTORY_RACE" not in os.environ:
        return
    if scenario in ("readOnly", "ordered"):
        assert row == ok
    if scenario == "syncRetry":
        # Activation and quota are independent of the post-success write race.
        assert row in (ok, "keyboard true false 1 1 true app 1 true 1 1")
    if scenario in ("paused", "lateDelete"):
        assert row == "keyboard true false 1 1 true app 1 true 1 1"
    if scenario == "lateClear":
        assert row == "keyboard true false 1 1 true app 0 false 1 1"
    # T149: a blocked action must now surface the read-only hint. Never accept a live consent prompt.
    if scenario in ("revoked", "regranted", "changed"):
        assert row == "keyboard true true 1 0 false app 1 true 0 0", (scenario, row)
    if scenario == "cleared":
        assert row == "keyboard true false 1 0 false app 0 false 0 0"
    if scenario in ("afterStream", "saveDenied"):
        assert row == "keyboard true true 1 1 false app 1 true 0 0", (scenario, row)
    if scenario == "keyboardDenied":
        assert row == "keyboard false true 0 0 false app 1 true 0 0", (scenario, row)
    if scenario == "v7":
        assert row == "keyboard true true 0 0 false app 1 true 0 0"
    if scenario == "lockDenied":
        assert row == "keyboard false true 0 0 false app 0 false 0 0", (scenario, row)
    if scenario == "failedUpgrade":
        assert row == "keyboard false true 0 0 false app 0 false 0 0"


def case(dest, exe, scenario, route, observe=None):
    folder = dest / (route + scenario)
    folder.mkdir()
    suite = "test.t147." + uuid.uuid4().hex

    def run(action):
        result = subprocess.run([str(exe), str(folder), suite, action, scenario],
                                env=dict(os.environ, HOME=str(dest), CFFIXED_USER_HOME=str(dest)),
                                text=True, timeout=15, stdout=subprocess.PIPE)
        if result.returncode:
            raise RuntimeError(action + " " + result.stdout)
        if observe:
            return observe(action, result.stdout)
        return result.stdout.strip()

    lock = folder / ".history.lock"
    history = folder / "History/ai-history.json"
    try:
        run("seed")
        initial = history.read_bytes()
        assert not lock.exists()
        if scenario == "hostPrepared":
            assert run("verify") == "app 1 true 0 0"
        if scenario in ("lockDenied", "keyboardDenied", "failedUpgrade", "hostPrepared"):
            folder.chmod(0o500)
        if scenario in ("upgrade", "failedUpgrade"):
            run("agree")
        if scenario == "readOnly":
            lock.touch(mode=0o400)
        keyboard = run(route)
        if scenario == "keyboardDenied":
            folder.chmod(0o700)
        result = keyboard + " " + run("verify")
        if "app 0" in result and scenario not in ("cleared", "lateClear"):
            assert initial == history.read_bytes()
        return result
    finally:
        folder.chmod(0o700)
        run("cleanup")


if __name__ == "__main__":
    with tempfile.TemporaryDirectory(prefix="ai-integration-") as temp:
        replay(pathlib.Path(temp))
