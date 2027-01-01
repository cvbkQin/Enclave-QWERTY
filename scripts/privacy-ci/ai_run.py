"""T147. Replay the production key handlers and complete task on synthetic input.
An optional local Git revision allows the same test to be run on a previous build.
"""
import functools
import os
import pathlib
import subprocess
import sys
import tempfile

root = pathlib.Path(__file__).resolve().parents[2]
revision = sys.argv[1] if len(sys.argv) == 2 else None


@functools.lru_cache(None)
def read(name):
    if revision:
        return subprocess.check_output(["git", "show", f"{revision}:{name}"], cwd=root, text=True)
    return (root / name).read_text()


def part(text, start, end):
    pos = text.index(start)
    return text[pos:text.index(end, pos + len(start))]


def block(text, start, closing="\n    }"):
    return part(text, start, closing) + closing


def production():
    model = read("Keyboard/KeyboardModel.swift")
    ask = read("Keyboard/KeyboardModel+Ask.swift")
    help_reply = read("Keyboard/KeyboardModel+HelpReply.swift")
    clipboard = read("Shared/ClipboardHistory.swift")
    client = read("Shared/LLMClient.swift")
    session = read("Shared/EditSession.swift")
    lock = ""
    if "SharedPrivacyLock" in session:
        lock = read("Shared/SharedPrivacyLock.swift")
        container = "FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: id)"
        assert lock.count(container) == 1
        lock = lock.replace(container, "SharedStorage.container(id)")
        # The process role decides who may publish a change. The fixtures switch it.
        role = 'static let isKeyboard = Bundle.main.bundlePath.hasSuffix(".appex")'
        if "func recover(" in lock:
            assert lock.count(role) == 1
            lock = lock.replace(role, "static var isKeyboard: Bool { Role.keyboard }")
    # Only the protocol values, output cleanup and message construction. No transport.
    output = block(client, "enum ModelOutput {", "\n}")
    assert "URLSession" not in output
    handlers = read("Keyboard/AIRowViews.swift")
    for call in ("askKeyTapped()", "polishKeyTapped()"):
        assert call in handlers
    return "\n".join([
        (root / "scripts/privacy-ci/fixtures/LocalMarker.swift").read_text(),
        lock, session, read("Shared/AIWithdrawal.swift"), read("Shared/PrivacyConsent.swift"), read("Shared/Consent.swift"),
        part(client, "struct ChatMessage:", "enum LLMError:"), output, read("Shared/Prompts.swift"),
        block(read("Shared/HelpReply.swift"), "enum HelpReply {", "\n}"),
        read("Shared/HelpWait.swift"),
        "enum ClipboardHistory { static var lastChangeCount: Int?",
        "static func add(_ text: String) -> [String] { [text] }",
        block(clipboard, "    enum ReadSource"),
        part(clipboard, "    enum ReadResult", "\n    /// 重启后"),
        part(clipboard, "    static let concealedTypes", "\n    /// 键盘里标"), "}",
        block(read("Keyboard/KeysPanelData.swift"), "struct EnterCrossPopup:", "\n}"),
        "@MainActor final class Model {",
        part(model, "    enum GatePurpose:", "    /// 同意后接着"),
        part(model, "    enum AskMode ", "\n"), part(model, "    enum RunOrigin ", "\n"),
        part(model, "    @Published var searchPrompt:", "    /// 当前结果已经").replace("@Published ", ""),
        part(model, "    private var lastRun:", "\n    ///"),
        part(model, "    func execute(", "    /// 风格按钮在没开完全访问时"),
        part(model, "    func dismissGate()", "    /// 出错卡的「去设置」"),
        part(model, "    func start(from origin:", "    /// 输入框里光标前后"),
        block(model, "func dropSession(unlessItBelongsTo"),
        block(model, "func showVersion("),
        block(model, "func reload()"),
        part(ask, "    var canAsk:", "    /// 点 AI 栏上固定的风格键"),
        part(ask, "    struct EnterAI:", "    func commitEnterCross()"),
        block(ask, "func commitEnterCross()"),
        block(read("Keyboard/KeyboardModel+Typing.swift"), "func returnKey()"),
        block(help_reply, "func helpKeyTapped()"),
        block(help_reply, "var helpReplyAvailable:"),
        part(help_reply, "    func startHelpReply(", "    private var helpRequest:"),
        block(help_reply, "private var helpRequest:"),
        block(help_reply, "func runHelpWait("), block(help_reply, "func cancelHelpWait()"),
        block(help_reply, "private func runHelpReply("), block(help_reply, "func helpReplyPlan("),
        (root / "scripts/privacy-ci/fixtures/AIRun.swift").read_text(),
    ])


def replay(folder):
    dest = pathlib.Path(folder)
    src, exe = dest / "main.swift", dest / "replay"
    src.write_text("import Foundation\nimport CoreGraphics\n" + production())
    subprocess.run(["swiftc", "-suppress-warnings", "-module-cache-path", str(dest / "modules"),
                    str(src), "-o", str(exe)], check=True)
    env = dict(os.environ, HOME=folder, CFFIXED_USER_HOME=folder)
    sys.exit(subprocess.run([str(exe), folder], env=env, timeout=30).returncode)


if __name__ == "__main__":
    with tempfile.TemporaryDirectory(prefix="ai-trigger-") as folder:
        replay(folder)
