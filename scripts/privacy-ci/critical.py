"""T149. Production request loop, version publication and two-process late history writes.
Includes the real 1.5 s backoff and isolated synthetic clients and storage.
T149_NO_SIGNAL=1 also removes the last independent writable directory in the
marker tests. This is a separate negative control, not a passing CI assertion:
an entirely frozen reader cannot observe revocation until the host recovers.
"""
import os
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory

from ai_run import block, part, production, read, root
import history


def fixture(name):
    return (root / "scripts/privacy-ci/fixtures" / (name + ".swift")).read_text()


def model():
    return "import Foundation\nimport CoreGraphics\n" + production().split('for route in routes + ["wait"] {', 1)[0]


def retry(review=False):
    # Include the real error classifier and retry loop normally replaced in AIRun.
    client = read("Shared/LLMClient.swift")
    failure = part(client, "enum LLMFailure:", "    /// 要去 App 接口页")
    delay = "try? await Task.sleep(nanoseconds: 1_500_000_000)"
    stream = block(client, "    func stream(_ messages:")
    assert delay in stream
    if not review:
        stream = stream.replace(delay, "await MainActor.run { Self.inBackoff?() }")
    mocks = fixture("RetryTransport").replace("// FAILURE", failure)
    mocks = mocks.replace("// LOOP", stream + "\n" + block(client, "    private final class Flag:"))
    code = model()
    if review:
        save = "guard SessionStore.save(updated, request: requestContext, publish: {"
        assert code.count(save) == 1
        code = code.replace(save, "beforeCommit?()\n                    " + save)
        code += "\nvar beforeCommit: (@MainActor () -> Void)?\n"
        return code.replace(part(code, "enum LLMError {", "enum SearchProvider {"), mocks + "\n") + fixture("ReviewChecks")
    return code.replace(part(code, "enum LLMError {", "enum SearchProvider {"), mocks + "\n") + fixture("RetryChecks")


def late():
    # Freeze the keyboard's preference view, but leave the shared files and flock real.
    storage = history.FIXTURES.replace("fixture.appendingPathComponent(key)",
                                       'fixture.appendingPathComponent("prefs").appendingPathComponent(key)')
    storage = storage.replace("struct FakeDefaults {",
                              "var frozen: [String: Any]?\nstruct FakeDefaults {")
    storage = storage.replace("guard let data = try? Data(contentsOf: url(key))",
                              "if let frozen { return frozen[key] }\n        guard let data = try? Data(contentsOf: url(key))")
    return storage + history.production() + history.CASES.split("let staleFile")[0] + fixture("LateHistory")


def withdrawal():
    # Only inject the publication outcome. Never replace consent, matching or dispatch.
    code = model()
    attempt = "private func publishFenced(_ version: String) -> Bool {"
    ack = "return matches(version) && isCurrent ? .published : .unknown"
    assert code.count(attempt) == 1 and code.count(ack) == 1
    return code.replace(attempt, attempt + """
        publicationAttempt += 1
        if publicationAttempt <= failedAttempts || failPublication == publicationAttempt { return false }
        """).replace(ack, """if loseAck == publicationAttempt { return .unknown }
            """ + ack) + fixture("WithdrawalChecks")


def delivery(reload=False):
    code = model()
    anchor = "guard SessionStore.save(updated, request: requestContext, publish: {"
    before = "guard permission.valid else { throw CancellationError() }\n                    " + anchor
    assert code.count(before) == code.count(anchor) == 1
    if reload:
        code = code.replace(before, "inspectResult(0, updated)\n                    " + before)
        code = code.replace(anchor, "inspectResult(1, updated)\n                    " + anchor)
        return code + "\nvar inspectResult: @MainActor (Int, EditSession) -> Void = { _, _ in }\n" + fixture("ReloadChecks")
    code = code.replace(before, "boundary(0)\n                    " + before)
    code = code.replace(anchor, "boundary(1)\n                    " + anchor)
    return code + "\nvar boundary: @MainActor (Int) -> Void = { _ in }\n" + fixture("DeliveryChecks")


def interface_hints():
    # Keep the actual branch order, disabled condition and tap binding for both scopes.
    view = read("App/Legal/WithdrawalViews.swift")
    assert all(s in view for s in ("if let title = flow.policyOutcome", "control(.all)", "control(.interfaces)"))
    control = block(view, "    @ViewBuilder private func control(")
    branch = control[control.index("        } else if "):-len("\n    }")]
    button = block(view, "    private func action(")
    tap = part(button, "            if let command", "\n        } label:")
    disabled = part(button, ".disabled(", "\n")[len(".disabled("):-1]
    agreement = (block(view, "    private var policyAgreed:").replace("private var", "var")
                 if "private var policyAgreed:" in view else "")
    summary = part(view, "value: flow.summary(", "\n")[len("value: "):-1]
    version = part(view, "                if ", ", flow.state != nil {").strip()[len("if "):]
    entry = part(view, "            if flow.state == nil || flow.issues[.all]", " {").strip()[len("if "):]
    assert "Button { router.showsPrivacyWelcome = true }" in view
    return """
@MainActor func policyPage(_ flow: WithdrawalFlow, _ router: AppRouter)
    -> (summary: String, version: Bool, withdraw: Bool) {
""" + agreement + """
    return (""" + summary + """, """ + version + """ && flow.state != nil, """ + entry + """)
}
@MainActor func withdrawalControl(_ flow: WithdrawalFlow, _ scope: AIWithdrawal.Scope, _ router: AppRouter)
    -> (label: String?, detail: String?, button: String?, tap: (() -> Void)?) {
""" + agreement + """
    typealias Copy = WithdrawalCopy
    let global = scope == .all, paused = Copy.paused, risk = Copy.risk
    var label: String?, detail: String?, button: String?, tap: (() -> Void)?
    func hint(_ title: String, _ body: String, error: Bool = false) {
        label = title; detail = body
    }
    func action(_ scope: AIWithdrawal.Scope, _ command: WithdrawalFlow.Action?,
                _ title: String, destructive: Bool = false) {
        if title == Copy.recheck { precondition(command == .check) }
        if title == Copy.retryPause { precondition(command == .pause) }
        button = title
        if !(""" + disabled + """) {
            tap = {
""" + tap + """
            }
        }
    }
    if flow.busy == scope { fatalError("wait for decision")
""" + branch + """
    return (label, detail, button, tap)
}
@MainActor func interfaceHints(_ flow: WithdrawalFlow) -> (String?, String?, String?) {
    let row = withdrawalControl(flow, .interfaces, AppRouter())
    return (row.label, row.detail, row.button)
}
"""


def flow():
    prefix = withdrawal().split('publishes = true\nlet host = "a.invalid"')[0]
    return "\n".join([prefix, read("App/Legal/WithdrawalCopy.swift"),
                       read("App/Legal/WithdrawalFlow.swift").replace("import SwiftUI", "import Combine"),
                       interface_hints(), fixture("WithdrawalFlowChecks")])


def first_pause(name="FirstPauseChecks"):
    # Two roles, one synthetic preference view. Only the App sees its own local hold.
    code = withdrawal().split('publishes = true\nlet host = "a.invalid"')[0]
    local = "local.withLock { !stopping.isEmpty }"
    assert code.count(local) == 1
    return code.replace(local, "!Role.keyboard && " + local) + fixture(name)


def main(folder):
    failures = []
    for name, code, cases in [
        ("retry", retry(), ["transport"]),
        ("delivery", delivery(), ["delivery"]),
        ("reload", delivery(reload=True), ["reload"]),
        ("all-endpoints", model() + fixture("AllEndpointChecks"), ["all-endpoints"]),
        ("withdrawal-flow", flow(), ["flow"]),
        ("withdrawal", withdrawal(), ["withdrawal"]),
        ("first-pause", first_pause(), ["first-pause"]),
        ("backup", first_pause("BackupPauseChecks"), ["backup"]),
        ("withdrawal-history", history.FIXTURES + history.production() + history.CASES.split("let staleFile")[0]
         + fixture("WithdrawalHistory"), [
             "-".join((queue, scope, decision, route)) for queue in ("normal", "recover")
             for scope in ("global", "target") for decision in ("pending", "confirm", "cancel", "backup")
             for route in ("direct", "independentB", "joint")]),
        ("authorization", model() + fixture("ChangeFailures"), ["publication"]),
        ("review", retry(True), ["frozen", "sleep"]),
        ("history", late(), ["delete", "clear", "delete-blocked", "clear-blocked",
                             "recover-delete-blocked", "recover-clear-blocked",
                             "delete-unwritable", "clear-unwritable"] +
         [prefix + "mixed-" + op + suffix for prefix in ("", "recover-")
          for op in ("delete", "clear") for suffix in ("", "-blocked")]),
    ]:
        assert "URLSession" not in code and "SecItemCopyMatching" not in code
        src = folder / "main.swift"
        src.write_text(code)
        exe = folder / name
        subprocess.run(["swiftc", "-suppress-warnings", "-module-cache-path", folder / "modules",
                        src, "-o", exe], check=True)
        for scenario in cases:
            dest = folder / ("data-" + scenario)
            dest.mkdir()
            res = subprocess.run([exe, dest, scenario] if name == "review" else [exe, dest], timeout=120,
                                 env=dict(os.environ, HOME=str(folder), CFFIXED_USER_HOME=str(folder),
                                          T149_CASE=scenario))
            if res.returncode:
                failures.append(scenario)
    if failures:
        raise SystemExit("T149 failed: " + ", ".join(failures))


if __name__ == "__main__":
    with TemporaryDirectory(prefix="privacy-t149-") as temp:
        main(Path(temp))
