"""F02. Race the real clipboard capture entry points against manual reply."""
from clipboard import clipboard, history, run, section, source, swift

cases = swift[:swift.index("    static func main() async")]
capture = section(clipboard, "    func autoSaveClipboard()", "    /// 剪贴板一栏收起")
save = section(clipboard, "    private func markClipboardSensitive", "    /// 系统说剪贴板里有文字")
guards = section(history, "    static func shouldCapture(", "    /// 读剪贴板读到了什么")
cases = cases.replace("enum ClipboardHistory {", """enum ClipboardHistory {
    static var autoSaveActive = false
    static var refusedChangeCount: Int?
""" + guards)
cases = cases.replace("    func tapPastePrompt()", """
    var clipboardChecking: Int?
    var controller: KeyboardModel? { self }
    var clipboardPanelShowing = true
    enum Animation { case easeOut(duration: Double) }
    func withAnimation(_ animation: Animation, _ body: () -> Void) { body() }
    func capture(_ auto: Bool) {
        if auto { autoSaveClipboard() } else { captureNewClipboard(auto: false) }
    }
""" + capture + save + "    func tapPastePrompt()")
# #333 replaces the count-only in-flight state with an actual panel identity.
if "clipboardCapture.begin(" in capture:
    cases = source("Shared/ClipboardCapture.swift") + "\n" + cases.replace(
        "var clipboardChecking: Int?", "var clipboardCapture = ClipboardCapture()"
    ).replace("if auto { autoSaveClipboard()", "if !auto { _ = clipboardCapture.showColumn() }\n        if auto { autoSaveClipboard()")
run(cases + r'''
    static func main() async {
        for auto in [true, false] {
            ClipboardHistory.autoSaveActive = auto
            for kind in ["withdrawn", "revoked on read", "marked late"] {
                let (m, board) = fresh()
                m.capture(auto)
                if kind == "withdrawn" { m.hasFullAccess = false }
                if kind == "revoked on read" { board.onRead = { m.hasFullAccess = false } }
                if kind == "marked late" { board.types.append(ClipboardHistory.concealedTypes[0]) }
                await board.finish()
                check(kind, m, board.reads == (kind == "revoked on read" ? 1 : 0) && suppressed(m))
            }
            for kind in ["unavailable", "hidden", "number", "missed", "missingTypes", "ordinary"] {
                let (m, board) = fresh()
                let label = (auto ? "auto" : "panel") + "/" + kind
                if kind == "hidden" { board.types += [ClipboardHistory.concealedTypes[0]] }
                if kind == "missingTypes" { board.types = [] }
                if ["number", "missed"].contains(kind) { board.value = " １２３４５６ " }
                m.capture(auto)
                if kind != "ordinary" { m.startHelpReply() }
                if kind == "unavailable" { await board.finish(.failure(UIPasteboard.Failure.unknown)) }
                else if kind == "number" { await board.finish(.success([.number])) }
                else { await board.finish() }
                if kind == "ordinary" {
                    check(label, m, ClipboardHistory.saved == [board.value!] && board.reads == 1)
                    continue
                }
                check(label, m, suppressed(m) && ClipboardHistory.saved.isEmpty && m.clipItems.isEmpty
                      && m.clipboardSensitive && (kind == "missed" || board.reads == 0))
                m.tapPastePrompt()
                check(label + "/explicit", m, m.pastes == [board.value!] && ClipboardHistory.saved.isEmpty)
            }
        }
        print("F02 capture \(total - failures)/\(total) passed")
        if failures != 0 { exit(1) }
    }
}
''')
