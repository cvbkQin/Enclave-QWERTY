#!/usr/bin/env python3
"""F02. Compile the real keyboard entry points against a deterministic fake pasteboard."""
import re
import subprocess
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]


def source(name):
    return (ROOT / name).read_text(encoding="utf-8")


def section(code, start, end):
    first = code.index(start)
    return code[first:code.index(end, first)]


reply = source("Keyboard/KeyboardModel+HelpReply.swift")
clipboard = source("Keyboard/KeyboardModel+Clipboard.swift")
history = source("Shared/ClipboardHistory.swift")
prompt = section(source("Keyboard/KeysPanels.swift"), "private var promptRow:", 'Image(systemName: sensitive')
prompt_code = re.search(r"(let sensitive = .+)\n.+\n\s+Button \{ (.+?) \} label:", prompt)
assert prompt_code, "Inspect paste action when changing the clipboard prompt"
swift = r'''
import Foundation

func L(_ cn: String, _ en: String, _ ja: String) -> String { [cn, en, ja].joined(separator: "|") }
let blocked = L("为保护隐私，已停止帮回", "Reply blocked for privacy", "プライバシー保護のため返信を中止しました")

final class UIPasteboard {
    enum Pattern { case number }
    enum Failure: Error { case unknown }
    typealias Detection = Result<Set<Pattern>, Error>
    static var general = UIPasteboard()
    var changeCount = 1, reads = 0
    var types = ["public.utf8-plain-text"]
    var hasStrings = true
    var value: String? = "虚构的一句测试消息"
    var onRead: (() -> Void)?
    var string: String? { reads += 1; onRead?(); return value }
    var callbacks: [(Detection) -> Void] = []
    func detectPatterns(for patterns: Set<Pattern>, completionHandler: @escaping (Detection) -> Void) {
        precondition(patterns.contains(.number))
        callbacks.append(completionHandler)
    }
    @MainActor func finish(_ result: Detection = .success([])) async {
        let pending = callbacks
        callbacks = []
        pending.reversed().forEach { $0(result) }
        // Drain the main actor after the simulated OS completions.
        await withCheckedContinuation { c in DispatchQueue.main.async { c.resume() } }
    }
}
enum ClipboardHistory {
    static var isEnabled = true
    static var lastChangeCount: Int?
    static var saved: [String] = []
    static func add(_ text: String) -> [String] { saved.append(text); return saved }
''' + section(history, "    enum ReadSource", "\n    }") + "\n    }\n" + section(
    history, "    enum ReadResult", "\n    /// 重启后"
) + section(history, "    static let concealedTypes", "\n    /// 键盘里标") + r'''
}
struct StylePreset {}
struct ClipItem { var text: String }
struct EditSession {
    enum Mode { case polish }
    struct ReplySource { var message: String }
    var mode: Mode
    var original: String
    var content: String { original }
    var currentReplySource: ReplySource?
    // Which entry a reply joins is covered by ai_run.py with the real type.
    static func forReply(to message: String, original: String, current: EditSession?, again: Bool) -> EditSession {
        current ?? EditSession(mode: .polish, original: original)
    }
}
enum CommandParser { static func parse(_ text: String) -> EditSession { EditSession(mode: .polish, original: text) } }
''' + source("Shared/HelpWait.swift") + r'''
@MainActor final class KeyboardModel {
    enum Target { case card, host }
    static let helpPinID = UUID()
    var clipMenu: Int?
    func closePanel() {}
    var lastRunPin: UUID?, helpClipboardCheck: UUID?
    var aiRow: Int?, helpWait: HelpWait?, session: EditSession?, askAutoFill: String?
    var helpWaitTimer: DispatchWorkItem?, helpWaitLanded: Date?, runStyleOverride: StylePreset?
    var helpWaitFlashing = false, helpWaitBrushOn = false, askSelected = false
    var aiExpanded = true, helpShowsPending = false, copiedSinceReply = false
    var isRunning = false, cardEditWillAppend = false, target = Target.host
    var clipboardHasNew = true, clipboardSensitive = false, clipboardSensitiveCount: Int?
    var clipItems: [String] = [], pastes: [String] = [], requests: [String] = [], aiHistory: [String] = []
    var instruction = "", waits = 0, notices: [String] = []
    var fullAccess = true, hasFullAccess = true, consent = true, helpReplyAvailable = true
    func refreshRequestSettings() { hasFullAccess = fullAccess }
    func reload() { refreshRequestSettings() }
    func beginHelpPermission() -> Bool { true }
    func checkHelpPermission() -> Bool { true }
    func passGate(then action: @escaping () -> Void) -> Bool { consent && hasFullAccess }
    func endCelebration() {}
    func stop() {}
    func noteClipboardRefused(_ count: Int, from: ClipboardHistory.ReadSource) { notices.append("refused") }
    func markHelpCopyUsed(count: Int) {}
    func showKeysToast(_ text: String) { notices.append(text) }
    func notePastedAsRequest(_ text: String, count: Int?) {}
    func pasteText(_ text: String) { pastes.append(text) }
    func finishCardEdit() {}
    func finishComposition() {}
    // Fake timer. The tests explicitly advance it by calling production runHelpWait().
    func beginHelpWait(message: String, changeCount: Int?, fromPin: Bool) {
        waits += 1
        helpWait = HelpWait(message: message, changeCount: changeCount, fromPin: fromPin, startedAt: Date())
    }
    func readField(remember: Bool) -> (text: String, ignored: Bool) { ("", false) }
    func dropSession(unlessItBelongsTo: String) {}
    func helpReplyPlan(message: String, changeCount: Int?, style: StylePreset?, field: EditSession,
                       again: Bool) -> (String, String) { (message, message) }
    func setAIExpanded(_ v: Bool) { aiExpanded = v }
    func start(from: EditSession.Mode, _ action: () -> Void) { action() }
    func run(_ messages: String, pending: EditSession, reply: String) {
        requests.append(messages)
        aiHistory.append(reply)
    }
    func tapPastePrompt() {
        let model = self
''' + "\n".join(prompt_code.groups()) + "\n    }\n" + section(
    clipboard, "    func pasteNewClipboard(", "\n    /// 点列表里的一条"
) + section(reply, "    func helpFromClip(", "\n    /// 识意框写了要求，点识意") + section(
    reply, "    func runHelpWait(", "\n    /// 点识意框、在框里打字"
) + section(reply, "    func cancelHelpWait(", "\n}\n\nextension KeyboardModel") + r'''
}

@main @MainActor struct Tests {
    static var total = 0, failures = 0
    static func fresh() -> (KeyboardModel, UIPasteboard) {
        UIPasteboard.general = UIPasteboard()
        ClipboardHistory.saved = []
        ClipboardHistory.lastChangeCount = nil
        return (KeyboardModel(), UIPasteboard.general)
    }
    static func check(_ name: String, _ m: KeyboardModel, _ ok: Bool) {
        total += 1
        if !ok {
            failures += 1
            print("FAIL \(name) reads=\(UIPasteboard.general.reads) waits=\(m.waits) "
                  + "saved=\(ClipboardHistory.saved.count) requests=\(m.requests.count) history=\(m.aiHistory.count)")
        }
    }
    static func suppressed(_ m: KeyboardModel) -> Bool {
        m.waits == 0 && m.helpWait == nil && m.requests.isEmpty && m.aiHistory.isEmpty
            && ClipboardHistory.saved.isEmpty && m.clipItems.isEmpty
    }
    static func main() async {
        for kind in ClipboardHistory.concealedTypes + ["digits", "unknown", "changed", "access", "consent", "dismissed"] {
            let (m, board) = fresh()
            if ClipboardHistory.concealedTypes.contains(kind) { board.types.append(kind) }
            if kind == "digits" { board.value = "000001" }
            m.startHelpReply()
            switch kind {
            case "changed": board.changeCount += 1
            case "access": m.fullAccess = false
            case "consent": m.consent = false
            case "dismissed": m.cancelHelpWait()
            default: break
            }
            switch kind {
            case "digits": await board.finish(.success([.number]))
            case "unknown": await board.finish(.failure(UIPasteboard.Failure.unknown))
            default: await board.finish()
            }
            m.runHelpWait()
            let privateCopy = ClipboardHistory.concealedTypes.contains(kind) || ["digits", "unknown"].contains(kind)
            check(kind, m, board.reads == 0 && suppressed(m)
                  && (!privateCopy || (m.notices == [blocked] && m.clipboardSensitive && m.clipboardHasNew)))
        }
        do {
            let (m, board) = fresh()
            board.value = "123456"
            m.instruction = "测试要求"
            m.startHelpReply()
            await board.finish(.success([.number]))
            check("digits with instruction", m, board.reads == 0 && suppressed(m) && m.notices == [blocked])
        }
        do {
            let (m, board) = fresh()
            board.onRead = { [weak board] in board?.changeCount += 1 }
            m.startHelpReply()
            await board.finish()
            m.runHelpWait()
            check("changed during paste prompt", m, suppressed(m))
        }
        for kind in ["revoke on read", "missed digits", "refused", "no text", "missing metadata", "new marker"] {
            let (m, board) = fresh()
            switch kind {
            case "revoke on read": board.onRead = { m.fullAccess = false }
            case "missed digits": board.value = " ０００００１ "
            case "refused": board.value = nil
            case "no text": board.hasStrings = false
            case "missing metadata": board.types = []
            default: break
            }
            m.startHelpReply()
            if kind == "new marker" { board.types.append(ClipboardHistory.concealedTypes[0]) }
            await board.finish()
            m.runHelpWait()
            let reads = ["no text", "missing metadata", "new marker"].contains(kind) ? 0 : 1
            let noticeOK = kind == "refused" ? m.notices == ["refused"]
                : ["missed digits", "missing metadata", "new marker"].contains(kind) ? m.notices == [blocked] : true
            check(kind, m, board.reads == reads && suppressed(m) && noticeOK)
        }
        do {
            let (m, board) = fresh()
            m.session = EditSession(mode: .polish, original: "", currentReplySource: .init(message: "卡片原句"))
            m.startHelpReply(onCard: true)
            await board.finish()
            check("rewrite card", m, board.reads == 0 && m.waits == 0 && m.requests == ["卡片原句"])
        }
        do {
            let (m, board) = fresh()
            m.clipboardSensitiveCount = board.changeCount
            m.startHelpReply()
            await board.finish()
            check("already blocked", m, board.reads == 0 && suppressed(m) && m.notices == [blocked])
        }
        for value in ["１２３４５６", "普通测试记录"] {
            let (m, board) = fresh()
            m.helpFromClip(ClipItem(text: value))
            m.runHelpWait()
            let ok = value == "普通测试记录" ? m.requests == [value] && ClipboardHistory.saved == [value]
                                             : suppressed(m) && m.notices == [blocked]
            check("saved item digits=\(value != "普通测试记录")", m, board.reads == 0 && ok)
        }
        for number in [false, true] {
            let (m, board) = fresh()
            if number { board.value = "000001" } else { board.types.append(ClipboardHistory.concealedTypes[0]) }
            m.clipboardSensitive = true
            m.tapPastePrompt()
            check("explicit paste number=\(number)", m, board.reads == 1 && m.pastes == [board.value!] && suppressed(m))
        }
        for kind in ["normal", "double tap", "immediate", "revoke while waiting"] {
            let (m, board) = fresh()
            if kind == "immediate" { m.instruction = "加一句问候" }
            m.startHelpReply()
            if kind == "double tap" { m.startHelpReply() }
            await board.finish()
            let revoked = kind == "revoke while waiting"
            if revoked { m.consent = false }
            m.runHelpWait()
            let expected: [String] = revoked ? [] : [board.value!]
            check(kind, m, board.reads == 1 && m.waits == (kind == "immediate" ? 0 : 1)
                  && ClipboardHistory.saved == [board.value!] && m.requests == expected && m.aiHistory == expected)
        }
        print("F02: \(total - failures)/\(total) passed")
        if failures != 0 { exit(1) }
    }
}
'''


def run(swift):
    with tempfile.TemporaryDirectory(prefix="privacy-clipboard-") as tmp:
        main = Path(tmp) / "Test.swift"
        main.write_text(swift, encoding="utf-8")
        binary = Path(tmp) / "Test"
        subprocess.run(["swiftc", "-parse-as-library", "-module-cache-path", str(Path(tmp) / "modules"),
                        str(main), "-o", str(binary)], check=True)
        raise SystemExit(subprocess.run([str(binary)], cwd=tmp, timeout=15).returncode)


if __name__ == '__main__':
    run(swift)
